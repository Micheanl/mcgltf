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
    private static native Pointer decode(ByteBuffer data, long size, Reader reader, ByteBuffer result);
    static native Pointer instantiate(Pointer model, int scene, ByteBuffer result);
    static native int sample(Pointer instance, int animation, float seconds);
    static native int variant(Pointer instance, int variant);
    static native int weight(Pointer instance, int node, int target, float weight, int enabled);
    static native Pointer bake(Pointer instance, int batch, int format, ByteBuffer result);
    static native void releaseMaps(Pointer maps);
    static native void releaseInstance(Pointer instance);
    static native void releaseModel(Pointer model);

    interface Reader extends Callback {
        Pointer read(Pointer path, int length, Pointer size);
    }

    static ByteBuffer direct(ByteBuffer bytes) {
        if (bytes.isDirect()) {
            return bytes.slice();
        }
        return ByteBuffer.allocateDirect(bytes.remaining()).put(bytes.duplicate()).flip();
    }

    static Pointer load(ByteBuffer source, Model.Resolver resolver, ByteBuffer result) throws IOException {
        var data = direct(source);
        var buffers = new ArrayList<ByteBuffer>();
        class Resources implements Reader {
            private IOException failure;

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
        var resources = new Resources();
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
            Reference.reachabilityFence(buffers);
            Reference.reachabilityFence(resources);
        }
    }
}
