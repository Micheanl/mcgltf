package github.micheanl.mcgltf;

import com.sun.jna.Pointer;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

final class Directory {
    private final ByteBuffer source;

    static ByteBuffer result() {
        return ByteBuffer.allocateDirect(1024).order(ByteOrder.LITTLE_ENDIAN);
    }

    static String error(ByteBuffer result) {
        int end = 0;
        while (end < result.limit() && result.get(end) != 0) {
            end++;
        }
        return StandardCharsets.UTF_8.decode(result.slice(0, end)).toString();
    }

    Directory(ByteBuffer result) {
        source = view(result.getLong(0), Math.toIntExact(result.getLong(8)));
    }

    private static ByteBuffer view(long address, int length) {
        if (length == 0) {
            return ByteBuffer.allocate(0);
        }
        return new Pointer(address).getByteBuffer(0, length).asReadOnlyBuffer().order(ByteOrder.LITTLE_ENDIAN);
    }

    ByteBuffer buffer() {
        return view(source.getLong(), number());
    }

    int number() {
        return source.getInt();
    }

    float value() {
        return source.getFloat();
    }

    String text() {
        int length = number();
        var bytes = source.slice(source.position(), length);
        source.position(source.position() + length);
        return StandardCharsets.UTF_8.decode(bytes).toString();
    }

    <T> List<T> list(Supplier<T> read) {
        int count = number();
        var items = new ArrayList<T>(count);
        for (int i = 0; i < count; i++) {
            items.add(read.get());
        }
        return List.copyOf(items);
    }

    void finish() {
        if (source.hasRemaining()) {
            throw new IllegalStateException("Unexpected data in MCglTF native result");
        }
    }
}
