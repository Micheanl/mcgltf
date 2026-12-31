package github.micheanl.mcgltf;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Matrix4fc;

public final class WorldSpace {
    private final Level level;
    private final Matrix4d transform;
    private final boolean cull;

    private WorldSpace(Level level, Matrix4d transform, boolean cull) {
        if (level == null || !transform.isAffine() || !transform.isFinite()) {
            throw new IllegalArgumentException("Expected a level and a finite affine transform");
        }
        this.level = level;
        this.transform = transform;
        this.cull = cull;
    }

    public static WorldSpace at(Level level, Matrix4dc modelToWorld) {
        return new WorldSpace(level, new Matrix4d(modelToWorld), true);
    }

    public static WorldSpace at(Level level, Vec3 origin, Matrix4fc local) {
        return new WorldSpace(level, new Matrix4d().set(local).translateLocal(origin.x, origin.y, origin.z), true);
    }

    public static WorldSpace entity(Entity entity, RenderContext context, boolean firstPerson) {
        var client = Minecraft.getInstance();
        if (entity == null || entity.level() != client.level) return null;
        var eye = Visibility.eye(client);
        var world = new Matrix4d().translation(eye.x, eye.y, eye.z);
        if (firstPerson) world.rotate(Visibility.camera(client).rotation());
        return new WorldSpace(client.level, world.mul(context.poses().last().pose()), !firstPerson);
    }

    public WorldSpace child(Matrix4fc local) {
        if ((local.properties() & Matrix4fc.PROPERTY_IDENTITY) != 0) return this;
        return new WorldSpace(level, transform.mul(local, new Matrix4d()), cull);
    }

    WorldSpace anchor(Socket socket) {
        var matrix = new Matrix4d();
        return socket.world(matrix) ? new WorldSpace(level, matrix, cull) : null;
    }

    public Level level() { return level; }
    public Matrix4d matrix(Matrix4d destination) { return destination.set(transform); }
    Matrix4dc transform() { return transform; }

    boolean active() { return level == Minecraft.getInstance().level; }

    public void render(ModelRenderer renderer, ModelInstance instance, RenderContext context) {
        if (!active() || ShaderPacks.shadowPass()) renderer.render(instance, context);
        else if (cull) renderer.renderWorld(instance, context, level, transform);
        else renderer.renderWorld(instance, context, level, transform, null);
    }
}
