package github.micheanl.mcgltf.game;

import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Map;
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
    private JarRemapper() {}

    public static void main(String[] args) throws IOException {
        var mappings = new MemoryMappingTree();
        try (var reader = Files.newBufferedReader(Path.of(args[0]))) {
            ProGuardFileReader.read(reader, "named", "official", new MappingSourceNsSwitch(mappings, "official"));
        }
        try (var jar = FileSystems.newFileSystem(Path.of(args[1]))) {
            MappingReader.read(jar.getPath("/mappings/mappings.tiny"), mappings);
        }
        var builder = TinyRemapper.newRemapper()
                .withMappings(TinyUtils.createMappingProvider(mappings, args[2], args[3]));
        boolean mod = args[3].equals("intermediary");
        if (mod) {
            builder.extension(new MixinExtension());
        }
        var remapper = builder.build();
        var input = Path.of(args[5]);
        var entries = new ConcurrentSkipListMap<String, byte[]>();
        try {
            if (args.length == 7) {
                remapper.readClassPath(Path.of(args[6]));
            }
            remapper.readInputs(input);
            remapper.apply((name, data) -> entries.put(name + ".class", data));
        } finally {
            remapper.finish();
        }
        if (mod) {
            copyResources(input, entries);
        }
        try (var jar = new JarOutputStream(Files.newOutputStream(Path.of(args[4])))) {
            for (var entry : entries.entrySet()) {
                var file = new JarEntry(entry.getKey());
                file.setTimeLocal(LocalDateTime.of(2010, 1, 1, 0, 0));
                jar.putNextEntry(file);
                jar.write(entry.getValue());
                jar.closeEntry();
            }
        }
    }

    private static void copyResources(Path input, Map<String, byte[]> entries) throws IOException {
        try (var jar = new ZipFile(input.toFile())) {
            for (var file : jar.stream().toList()) {
                if (!file.isDirectory() && !file.getName().endsWith(".class")) {
                    try (var data = jar.getInputStream(file)) {
                        entries.put(file.getName(), data.readAllBytes());
                    }
                }
            }
        }
    }
}
