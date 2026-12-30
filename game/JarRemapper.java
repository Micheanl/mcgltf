package github.micheanl.mcgltf.game;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.SortedMap;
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

    public static void main(String[] args) throws IOException {
        if (args.length != 6 && args.length != 7) {
            throw new IllegalArgumentException("Expected 6 or 7 arguments for JAR remapping, got " + args.length);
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
            if (args.length == 7) {
                var classpath = remapper.readClassPathAsync(Path.of(args[6]));
                pendingReads = CompletableFuture.allOf(pendingReads, classpath);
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

    private static void readMappings(MemoryMappingTree mappings, Path mojang, Path intermediary) throws IOException {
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
