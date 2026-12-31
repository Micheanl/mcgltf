package github.micheanl.mcgltf;

import com.mojang.blaze3d.pipeline.RenderTarget;

final class SceneBuffers {
    static final String COLOR = "scene/color";
    static final String DEPTH = "scene/depth";
    private static RenderTarget snapshot;

    private SceneBuffers() {}

    static boolean available() {
        var target = WorldTarget.current();
        return target.width > 0 && target.height > 0 && WorldTarget.readable(target);
    }

    // Copies happen between game submissions. The sampled target is never the render destination.
    static void capture() {
        var source = WorldTarget.current();
        if (snapshot == null || snapshot.width != source.width || snapshot.height != source.height
                || !WorldTarget.compatible(source, snapshot)) {
            release();
            var target = WorldTarget.allocate(source);
            try {
                PoseTextures.attach(target);
                snapshot = target;
            } catch (RuntimeException | Error error) {
                target.destroyBuffers();
                throw error;
            }
        }
        WorldTarget.copy(source, snapshot);
        Profiling.current().incrementCounter("mcgltf.sceneCopies");
    }

    static void release() {
        if (snapshot == null) return;
        var previous = snapshot;
        snapshot = null;
        try {
            PoseTextures.detach();
        } finally {
            previous.destroyBuffers();
        }
    }
}
