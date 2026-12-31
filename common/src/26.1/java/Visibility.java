package github.micheanl.mcgltf;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.world.phys.Vec3;

final class Visibility {
    private Visibility() {}

    static Camera camera(Minecraft client) { return client.gameRenderer.getMainCamera(); }

    static Vec3 eye(Minecraft client) {
        return camera(client).position();
    }

    static Frustum current(Minecraft client) {
        return client.gameRenderer.getMainCamera().getCullFrustum();
    }
}
