package github.micheanl.mcgltf.game;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassFileVersion;
import java.lang.classfile.ClassHierarchyResolver;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.zip.ZipFile;
import net.fabricmc.mappingio.MappingReader;
import net.fabricmc.mappingio.adapter.MappingSourceNsSwitch;
import net.fabricmc.mappingio.format.proguard.ProGuardFileReader;
import net.fabricmc.mappingio.tree.MemoryMappingTree;
import net.fabricmc.tinyremapper.TinyRemapper;
import net.fabricmc.tinyremapper.TinyUtils;
import net.fabricmc.tinyremapper.extension.mixin.MixinExtension;

public final class JarRemapper {
    private static final LocalDateTime ENTRY_TIME = LocalDateTime.of(2010, 1, 1, 0, 0);

    private JarRemapper() {}

    static void main(String[] args) throws IOException {
        if (args.length > 3 && args[0].equals("--api")) {
            var classes = new TreeMap<String, byte[]>();
            try (var jar = new ZipFile(args[2])) {
                for (int i = 3; i < args.length; i++) {
                    String path = args[i].replace('.', '/') + ".class";
                    var entry = jar.getEntry(path);
                    if (entry == null) throw new IOException("Missing API class " + args[i]);
                    try (var input = jar.getInputStream(entry)) {
                        classes.put(path, input.readAllBytes());
                    }
                }
            }
            writeJar(Path.of(args[1]), classes);
            return;
        }
        if (args.length == 3 && args[0].equals("--java8-api")) {
            java8Api(Path.of(args[2]), Path.of(args[1]));
            return;
        }
        if (args.length < 6) {
            throw new IllegalArgumentException("Expected at least 6 arguments for JAR remapping, got " + args.length);
        }
        String sourceNamespace = args[2];
        String destinationNamespace = args[3];
        var input = Path.of(args[5]);
        var mappings = new MemoryMappingTree();
        var builder = TinyRemapper.newRemapper()
                .withMappings(TinyUtils.createMappingProvider(mappings, sourceNamespace, destinationNamespace));
        boolean isMod = destinationNamespace.equals("intermediary");
        if (isMod) {
            builder.extension(new MixinExtension());
        }
        var entriesByName = new ConcurrentSkipListMap<String, byte[]>();
        var remapper = builder.build();
        try {
            var pendingReads = remapper.readInputsAsync(input);
            if (args.length > 6) {
                var dependencies = Arrays.stream(args, 6, args.length).map(Path::of).toArray(Path[]::new);
                pendingReads = CompletableFuture.allOf(pendingReads, remapper.readClassPathAsync(dependencies));
            }
            readMappings(mappings, Path.of(args[0]), Path.of(args[1]));
            pendingReads.join();
            remapper.apply((name, data) -> entriesByName.put(name + ".class", data));
        } finally {
            remapper.finish();
        }
        if (isMod) {
            copyResources(input, entriesByName);
        }
        writeJar(Path.of(args[4]), entriesByName);
    }

    // JOML 1.10.9 ships Java 8 type annotations on Java 1.2 classes. Only the compile classpath uses this copy.
    private static void java8Api(Path input, Path output) throws IOException {
        var classes = new TreeMap<String, byte[]>();
        try (var jar = new ZipFile(input.toFile());
             var resources = new URLClassLoader(new URL[]{input.toUri().toURL()}, ClassLoader.getPlatformClassLoader())) {
            var hierarchy = ClassHierarchyResolver.ofResourceParsing(resources).cached();
            var format = ClassFile.of(ClassFile.ConstantPoolSharingOption.NEW_POOL,
                    ClassFile.StackMapsOption.GENERATE_STACK_MAPS, ClassFile.ClassHierarchyResolverOption.of(hierarchy));
            for (var entry : jar.stream().filter(e -> e.getName().endsWith(".class")).toList()) {
                try (var stream = jar.getInputStream(entry)) {
                    var bytes = stream.readAllBytes();
                    var model = format.parse(bytes);
                    if (model.majorVersion() < ClassFile.JAVA_8_VERSION) {
                        bytes = format.transformClass(model, (builder, element) -> {
                            if (element instanceof ClassFileVersion) builder.withVersion(ClassFile.JAVA_8_VERSION, 0);
                            else builder.with(element);
                        });
                    }
                    classes.put(entry.getName(), bytes);
                }
            }
        }
        writeJar(output, classes);
    }

    static void readMappings(MemoryMappingTree mappings, Path mojang, Path intermediary) throws IOException {
        try (var reader = Files.newBufferedReader(mojang)) {
            ProGuardFileReader.read(reader, "named", "official", new MappingSourceNsSwitch(mappings, "official"));
        }
        try (var jar = FileSystems.newFileSystem(intermediary)) {
            MappingReader.read(jar.getPath("/mappings/mappings.tiny"), mappings);
        }
    }

    private static void copyResources(Path input, Map<String, byte[]> entriesByName) throws IOException {
        try (var jar = new ZipFile(input.toFile())) {
            for (var file : jar.stream().toList()) {
                if (file.isDirectory() || file.getName().endsWith(".class")) {
                    continue;
                }
                try (var data = jar.getInputStream(file)) {
                    entriesByName.put(file.getName(), data.readAllBytes());
                }
            }
        }
    }

    private static void writeJar(Path output, SortedMap<String, byte[]> entriesByName) throws IOException {
        try (var jar = new JarOutputStream(new BufferedOutputStream(Files.newOutputStream(output)))) {
            for (var entry : entriesByName.entrySet()) {
                var file = new JarEntry(entry.getKey());
                file.setTimeLocal(ENTRY_TIME);
                jar.putNextEntry(file);
                jar.write(entry.getValue());
                jar.closeEntry();
            }
        }
    }
}
