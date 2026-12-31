package github.micheanl.mcgltf;

import com.sun.jna.Callback;
import com.sun.jna.Native;
import com.sun.jna.Platform;
import com.sun.jna.Pointer;
import java.io.IOException;
import java.lang.ref.Reference;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Locale;

final class Bindings {
    static final int VERSION;

    static {
        if (Native.POINTER_SIZE != Long.BYTES || ByteOrder.nativeOrder() != ByteOrder.LITTLE_ENDIAN) {
            throw new UnsatisfiedLinkError("MCglTF requires a 64-bit little-endian platform");
        }
        String system = Platform.isWindows() ? "windows" : Platform.isMac() ? "macos" : "linux";
        String arch = switch (System.getProperty("os.arch").toLowerCase(Locale.ROOT)) {
            case "amd64", "x86_64" -> "x86_64";
            case "arm64", "aarch64" -> "aarch64";
            default -> throw new UnsatisfiedLinkError("Unsupported CPU " + System.getProperty("os.arch"));
        };
        String library = Platform.isWindows() ? "libmcgltf.dll" : System.mapLibraryName("mcgltf");
        String path = "/META-INF/natives/" + system + "-" + arch + "/" + library;
        try {
            var file = Native.extractFromResourcePath(path, Bindings.class.getClassLoader());
            Native.register(Bindings.class, file.getAbsolutePath());
        } catch (IOException e) {
            throw new ExceptionInInitializerError(e);
        }
        VERSION = abi();
    }

    private Bindings() {}

    private static native int abi();
    static native int analyzeVoice(short[] samples, int length, int rate, float[] output);
    static native long snapshotBytes(Pointer instance);
    static native Pointer captureFrame(Pointer instance);
    static native int restoreFrame(Pointer instance, Pointer frame);
    static native Pointer retainModel(Pointer frame, ByteBuffer result);
    static native void releaseFrame(Pointer frame);
    private static native Pointer decode(ByteBuffer data, long size, Reader reader, ByteBuffer result);
    static native Pointer instantiateMany(Pointer model, int scene, int count, ByteBuffer result);
    static native int setPlacements(Pointer instance, int first, ByteBuffer data, int bytes);
    static native int compose(Pointer instance, int animation, float seconds, ByteBuffer data, int bytes);
    static native long deform(Pointer instance, int batch);
    static native int measure(Pointer instance);
    static native int writeGeometry(Pointer instance, int primitive, int tangents, ByteBuffer target, int capacity);
    static native int writeEntity(Pointer instance, int batch, int colors, long ids, int light, int overlay,
                                  ByteBuffer layout, int layoutBytes, ByteBuffer vertices, int capacity);
    static native int writePicking(Pointer instance, int batch, ByteBuffer target, int capacity);
    static native int variant(Pointer instance, int variant);
    static native int weight(Pointer instance, int node, int target, float weight, int enabled);
    static native Pointer materialAtlas(Pointer instance, int material, int limit, ByteBuffer result);
    static native void releaseAtlas(Pointer atlas);
    static native Pointer buildMeshlets(Pointer instance, int colors, ByteBuffer result);
    static native void releaseMeshlets(Pointer meshlets);
    static native Pointer bakeMaterial(Pointer instance, int batch, int format, int channels, ByteBuffer result);
    static native void releaseMaps(Pointer maps);
    static native void releaseInstance(Pointer instance);
    static native void releaseModel(Pointer model);

    @FunctionalInterface
    interface Reader extends Callback {
        Pointer read(Pointer path, int length, Pointer size);
    }

    static ByteBuffer direct(ByteBuffer bytes) {
        if (bytes.isDirect()) {
            return bytes.slice();
        }
        return ByteBuffer.allocateDirect(bytes.remaining()).put(bytes.duplicate()).flip();
    }

    static final class Resources implements Reader {
        private final Model.Resolver resolver;
        private final ArrayList<ByteBuffer> buffers = new ArrayList<>();
        private IOException failure;

        Resources(Model.Resolver resolver) {
            this.resolver = resolver;
        }

        @Override
        public Pointer read(Pointer path, int length, Pointer size) {
            String name = new String(path.getByteArray(0, length), StandardCharsets.UTF_8);
            try {
                var bytes = direct(resolver.read(name));
                buffers.add(bytes);
                size.setLong(0, bytes.remaining());
                return Native.getDirectBufferPointer(bytes);
            } catch (IOException | RuntimeException e) {
                failure = new IOException("Cannot load glTF resource " + name, e);
                return null;
            }
        }
    }

    static Pointer load(ByteBuffer source, Model.Resolver resolver, ByteBuffer result) throws IOException {
        var data = direct(source);
        var resources = new Resources(resolver);
        try {
            var model = decode(data, data.remaining(), resources, result);
            if (model == null) {
                if (resources.failure != null) {
                    throw resources.failure;
                }
                throw new IOException(Directory.error(result));
            }
            return model;
        } finally {
            // The native decoder can still read earlier buffers after the resolver has returned.
            Reference.reachabilityFence(resources.buffers);
            Reference.reachabilityFence(resources);
        }
    }
}
