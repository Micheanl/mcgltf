package github.micheanl.mcgltf;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.world.phys.Vec3;

public interface Visibility {
    Frustum viewFrustum();

    static Camera camera(Minecraft client) { return client.gameRenderer.getMainCamera(); }

    static Vec3 eye(Minecraft client) {
        return camera(client).getPosition();
    }

    static Frustum current(Minecraft client) {
        Object renderer = client.levelRenderer;
        return renderer instanceof Visibility visibility ? visibility.viewFrustum() : null;
    }
}
