package github.micheanl.mcgltf.compat;

import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import github.micheanl.mcgltf.ModelInstance;
import github.micheanl.mcgltf.ModelRenderer;
import github.micheanl.mcgltf.RenderContext;
import github.micheanl.mcgltf.WorldLighting;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;

public record Sable(ClientSubLevel level) {
    public Matrix4d modelToWorld(float partialTick, Matrix4dc modelToPlot, Matrix4d destination) {
        if (destination == modelToPlot) throw new IllegalArgumentException("Destination aliases the plot transform");
        return level.renderPose(partialTick).bakeIntoMatrix(destination).mul(modelToPlot);
    }

    public WorldLighting capture(BlockPos from, BlockPos to, Matrix4dc modelToPlot, int maxSamples) {
        return WorldLighting.capture(from, to, modelToPlot, maxSamples,
                pos -> level.scaleLightColor(WorldLighting.sample(level.getLevel(), pos)));
    }

    public void renderWorld(ModelRenderer renderer, ModelInstance instance, RenderContext context,
                            Vec3 camera, float partialTick, Matrix4dc modelToPlot) {
        if (level.isRemoved()) return;
        var world = modelToWorld(partialTick, modelToPlot, new Matrix4d());
        renderer.renderWorld(instance, context, level.getLevel(), camera, world);
    }
}
