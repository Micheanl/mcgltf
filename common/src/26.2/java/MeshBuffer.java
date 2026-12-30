package github.micheanl.mcgltf;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexSorting;
import net.minecraft.client.renderer.StagedVertexBuffer;
import net.minecraft.client.renderer.feature.CustomFeatureRenderer.Submit;

public final class MeshBuffer implements VertexStream.Resident {
    public interface Target {
        void bind(MeshBuffer mesh);
        MeshBuffer mesh();
        VertexSorting sorting();
    }

    public interface Staging {
        Target currentMesh();
    }

    private final StagedVertexBuffer buffer;
    private final StagedVertexBuffer.Draw geometry;
    private final PoseStack.Pose pose;
    private final VertexSorting sorting;
    private final long entity;
    private long lastFrame;
    private boolean closed;

    private MeshBuffer(Submit submit, ModelRenderer.Draw draw, VertexSorting sorting, long entity) {
        var type = submit.renderType();
        this.sorting = sorting;
        this.entity = entity;
        pose = submit.pose().copy();
        buffer = new StagedVertexBuffer(() -> "glTF mesh", VertexStream.MIN_ALLOCATION);
        try {
            geometry = buffer.appendDraw(type.format(), type.primitiveTopology(), sorting);
            draw.emit(pose, buffer.getVertexBuilder(geometry));
            buffer.upload();
        } catch (RuntimeException | Error e) {
            buffer.close();
            throw e;
        }
    }

    public static boolean supports(Submit submit) {
        return submit.customGeometryRenderer() instanceof RenderContext.Submission(var draw)
                && draw.cache() != null;
    }

    public static void submit(Submit submit, VertexConsumer writer, Staging staging) {
        if (submit.customGeometryRenderer() instanceof RenderContext.Submission(var draw)) {
            draw.whileOpen(() -> stage(submit, draw, writer, staging));
        }
    }

    private static void stage(Submit submit, ModelRenderer.Draw draw, VertexConsumer writer, Staging staging) {
        var cache = draw.cache();
        if (cache.retired() || !(writer instanceof VertexStream stream) || stream.completedVertices() != 0) {
            draw.emit(submit.pose(), writer);
            return;
        }
        var slot = staging.currentMesh();
        var sorting = slot.sorting();
        long key = stream.entityKey();
        var mesh = (MeshBuffer) cache.resident();
        var pose = submit.pose();
        if (mesh != null && (mesh.entity != key || mesh.sorting != sorting
                || !mesh.pose.pose().equals(pose.pose()) || !mesh.pose.normal().equals(pose.normal()))) {
            if (mesh.lastFrame == TextureResources.frame() || !cache.matches(key, pose)) {
                draw.emit(pose, writer);
                return;
            }
            mesh = null;
        }
        if (mesh == null) {
            mesh = new MeshBuffer(submit, draw, sorting, key);
            cache.replace(mesh);
        }
        mesh.lastFrame = TextureResources.frame();
        slot.bind(mesh);
    }

    public StagedVertexBuffer.ExecuteInfo commands() {
        return closed ? null : buffer.getExecuteInfo(geometry);
    }

    @Override
    public void close() {
        if (!closed) {
            closed = true;
            buffer.close();
        }
    }
}
