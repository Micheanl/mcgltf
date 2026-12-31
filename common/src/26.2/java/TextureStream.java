package github.micheanl.mcgltf;

import com.mojang.blaze3d.systems.RenderSystem;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import net.minecraft.client.renderer.MappableRingBuffer;

final class TextureStream implements AutoCloseable {
    private final int limit = persistentLimit();
    private MappableRingBuffer ring;
    private ByteBuffer mapped;
    private Runnable unmap;
    private ByteBuffer pending;
    private int offset;
    private long frame = -1;
    private long demand;

    static int persistentLimit() {
        var info = RenderSystem.getDevice().getDeviceInfo();
        return info.features().persistentMapping()
                ? (int) Math.min(info.limits().maxMemoryAllocationSize(), ModelRenderer.CACHE_BYTES) : 0;
    }

    ByteBuffer begin(ByteBuffer data) {
        pending = null;
        int bytes = data.capacity();
        if (bytes > limit) {
            return data.clear();
        }
        long current = TextureResources.frame();
        if (frame != current) {
            rotate(current, bytes);
        }
        demand += bytes;
        if (demand > mapped.capacity()) {
            return data.clear();
        }
        offset = (int) demand - bytes;
        pending = mapped.slice(offset, bytes).order(ByteOrder.nativeOrder());
        return pending;
    }

    private void rotate(long current, int bytes) {
        int minimum = Math.min(VertexStream.MIN_ALLOCATION, limit);
        int size = Math.clamp(Math.max(demand, bytes), minimum, limit);
        if (mapped != null) {
            unmap.run();
            mapped = null;
            unmap = null;
            ring.rotate();
        }
        if (ring == null || ring.size() < size) {
            var replacement = new MappableRingBuffer(() -> "glTF frame data", ShaderLayout.TRANSFER, size);
            if (ring != null) {
                ring.close();
            }
            ring = replacement;
        }
        var view = ring.currentBuffer().map(false, true);
        mapped = view.data();
        unmap = view::close;
        frame = current;
        demand = 0;
    }

    void submit(FloatTexture texture) {
        if (pending == null) {
            texture.update();
            return;
        }
        var data = pending.clear();
        pending = null;
        texture.transfer(ring, offset, data);
    }

    @Override
    public void close() {
        if (unmap != null) {
            unmap.run();
            unmap = null;
            mapped = null;
            pending = null;
        }
        if (ring != null) {
            ring.close();
            ring = null;
        }
    }
}
