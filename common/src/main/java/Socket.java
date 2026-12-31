package github.micheanl.mcgltf;

import com.mojang.blaze3d.vertex.PoseStack;
import java.util.OptionalDouble;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

public final class Socket implements Attachment.Anchor {
    private final Matrix4f local;
    private final Matrix4f view;
    private final Matrix4d world;
    private final OptionalDouble fieldOfView;

    Socket(Matrix4f local, Matrix4f view, Matrix4d world, OptionalDouble fieldOfView) {
        this.local = local;
        this.view = view;
        this.world = world;
        this.fieldOfView = fieldOfView;
    }

    static Socket capture(ModelInstance instance, int node, Matrix4f local, Matrix4fc view, Matrix4dc world) {
        int camera = instance.model().nodes().get(node).camera();
        var angle = camera >= 0 && instance.model().cameras().get(camera).perspective()
                ? OptionalDouble.of(instance.verticalFieldOfView(camera)) : OptionalDouble.empty();
        return new Socket(local, view.mul(local, new Matrix4f()), world == null ? null : world.mul(local, new Matrix4d()), angle);
    }

    public Matrix4f local(Matrix4f destination) { return destination.set(local); }
    public Matrix4f view(Matrix4f destination) { return destination.set(view); }
    public OptionalDouble verticalFieldOfView() { return fieldOfView; }

    public boolean world(Matrix4d destination) {
        if (world == null) return false;
        destination.set(world);
        return true;
    }

    @Override
    public boolean apply(PoseStack poses) {
        poses.mulPose(local);
        return true;
    }
}
