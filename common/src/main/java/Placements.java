package github.micheanl.mcgltf;

import java.nio.ByteBuffer;
import java.util.Arrays;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Matrix4f;
import org.joml.Vector3d;

record Placements(int count, int[] indices, boolean reversed, WorldLighting[] lighting, int gridCount) {
    long lightingBytes() {
        long vectors = 0;
        if (lighting != null) {
            for (var region : lighting) {
                vectors += 1L + region.vectors();
            }
        }
        return vectors * 4 * Float.BYTES;
    }

    WorldLighting grid(int i) {
        return lighting[lighting.length == 1 ? 0 : i];
    }

    private static int gridCount(WorldLighting[] regions) {
        if (regions != null) {
            for (var region : regions) {
                if (region.vectors() != 0) return regions.length;
            }
        }
        return 0;
    }

    boolean samePose(Placements other) {
        if (other == null || count != other.count || !Arrays.equals(indices, other.indices)) return false;
        if (gridCount != other.gridCount) return false;
        for (int i = 0; i < gridCount; i++) {
            if (!lighting[i].sameTransform(other.lighting[i])) return false;
        }
        return true;
    }

    void write(ByteBuffer target, int offset, ByteBuffer transforms) {
        if (indices == null) {
            target.put(offset, transforms, 0, transforms.remaining());
        } else {
            for (int i = 0; i < count; i++) {
                target.put(offset + i * Geometry.MATRIX_SIZE, transforms, indices[i] * Geometry.MATRIX_SIZE, Geometry.MATRIX_SIZE);
            }
        }
        // Placement changes move the grid without replacing the sampled light texture.
        for (int i = 0; i < gridCount; i++) {
            lighting[i].writeTransform(target, offset + (count + i) * Geometry.MATRIX_SIZE);
        }
    }

    float[] snapshot(ByteBuffer transforms) {
        var data = transforms.asFloatBuffer();
        var result = new float[count * 16];
        if (indices == null) {
            data.get(result);
        } else {
            for (int i = 0; i < count; i++) {
                data.get(indices[i] * 16, result, i * 16, 16);
            }
        }
        return result;
    }

    static final class View {
        private final Level level;
        private final Matrix4dc placement;
        private final Frustum frustum;
        private final Occlusion occlusion;
        private final WorldLighting.Cache cache;
        private final Matrix4d transform = new Matrix4d();
        private final Vector3d min = new Vector3d();
        private final Vector3d max = new Vector3d();

        View(Level level, Matrix4dc placement, Frustum frustum, WorldLighting.Cache cache) {
            if (!placement.isAffine() || !placement.isFinite()) {
                throw new IllegalArgumentException("Expected a finite affine model transform");
            }
            this.level = level;
            this.placement = placement;
            this.frustum = frustum;
            this.occlusion = Occlusion.begin(level, frustum);
            this.cache = cache;
        }

        boolean visible(ModelInstance.Batch batch, Matrix4f local, float radius) {
            placement.mul(local, transform);
            batch.bounds(transform, min, max);
            if (frustum == null) return true;
            var bounds = new AABB(min.x - radius, min.y - radius, min.z - radius,
                    max.x + radius, max.y + radius, max.z + radius);
            return frustum.isVisible(bounds) && (occlusion == null || occlusion.visible(bounds));
        }

        WorldLighting capture() {
            var from = BlockPos.containing(min.x - 0.5, min.y - 0.5, min.z - 0.5);
            var to = BlockPos.containing(max.x + 0.5, max.y + 0.5, max.z + 0.5);
            return cache.sample(level, from, to);
        }
    }

    static final class Selection {
        private final Matrix4f local = new Matrix4f();
        private int[] order = new int[0];
        private WorldLighting[] samples = new WorldLighting[0];
        private int front;
        private int back;
        private int total;
        private WorldLighting[] common;
        private boolean automatic;

        void select(ModelInstance.Batch batch, View view, WorldLighting grid, boolean lit, boolean triangles,
                    boolean mirrored, float radius) {
            total = batch.count();
            front = 0;
            back = total;
            automatic = view != null && lit;
            common = grid == null || !lit ? null : new WorldLighting[]{grid};
            if (order.length < total) {
                order = new int[total];
            }
            if (automatic && samples.length < total) {
                samples = new WorldLighting[total];
            }
            if (view == null && !triangles) {
                front = total;
                return;
            }
            for (int i = 0; i < total; i++) {
                Geometry.matrix(batch.transforms(), i * Geometry.MATRIX_SIZE, local);
                if (view != null && !view.visible(batch, local, radius)) {
                    continue;
                }
                boolean reverse = triangles && (mirrored != (local.determinant3x3() < 0));
                int destination = reverse ? --back : front++;
                order[destination] = i;
                if (view != null && lit) {
                    samples[destination] = view.capture();
                }
            }
        }

        Placements group(boolean reversed) {
            int count = reversed ? total - back : front;
            if (count == 0) {
                return null;
            }
            int[] indices = count == total ? null : new int[count];
            var grids = automatic ? new WorldLighting[count] : common;
            if (indices != null || automatic) {
                for (int i = 0; i < count; i++) {
                    int source = reversed ? total - 1 - i : i;
                    if (indices != null) {
                        indices[i] = order[source];
                    }
                    if (automatic) {
                        grids[i] = samples[source];
                        samples[source] = null;
                    }
                }
            }
            if (automatic && count > 1) {
                int i = 1;
                while (i < count && grids[0].matches(grids[i])) {
                    i++;
                }
                if (i == count) {
                    grids = new WorldLighting[]{grids[0]};
                }
            }
            return new Placements(count, indices, reversed, grids, gridCount(grids));
        }
    }
}
