package github.micheanl.mcgltf;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.caffeinemc.mods.sodium.api.vertex.buffer.VertexBufferWriter;
import net.caffeinemc.mods.sodium.api.vertex.format.common.EntityVertex;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.system.MemoryStack;

final class SodiumBackend {
    static final String MINIMUM = "0.9.4";

    private SodiumBackend() {}

    static @Nullable VertexBufferWriter writer(VertexConsumer target) {
        return VertexBufferWriter.sodium$tryOf(target);
    }

    static void push(VertexBufferWriter writer, MemoryStack stack, long address, int count) {
        writer.sodium$push(stack, address, count, EntityVertex.FORMAT);
    }
}
