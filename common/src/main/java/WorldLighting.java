package github.micheanl.mcgltf;

import java.nio.ByteBuffer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.joml.Matrix4dc;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.joml.Vector3fc;

public final class WorldLighting {
    private final int width;
    private final int height;
    private final int depth;
    private final Matrix4f modelToGrid;
    private final int[] values;

    private WorldLighting(int width, int height, int depth, Matrix4f modelToGrid, int[] values) {
        this.width = width;
        this.height = height;
        this.depth = depth;
        this.modelToGrid = modelToGrid;
        this.values = values;
    }

    public static int sample(Level level, BlockPos position) {
        return Lightmap.sample(level, position);
    }

    // Capture on the level thread. Queued geometry must never query a changing world.
    public static WorldLighting capture(Level level, BlockPos from, BlockPos to, Matrix4dc modelToWorld) {
        if (!modelToWorld.isFinite() || !modelToWorld.isAffine()) {
            throw new IllegalArgumentException("Expected a finite affine model transform");
        }
        int width = extent(from.getX(), to.getX());
        int height = extent(from.getY(), to.getY());
        int depth = extent(from.getZ(), to.getZ());
        var values = new int[Math.multiplyExact(Math.multiplyExact(width, height), depth)];
        var cursor = new BlockPos.MutableBlockPos();
        int index = 0;
        boolean uniform = true;
        for (int z = 0; z < depth; z++) {
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    cursor.set(from.getX() + x, from.getY() + y, from.getZ() + z);
                    values[index] = sample(level, cursor);
                    uniform &= values[index++] == values[0];
                }
            }
        }
        if (uniform) {
            return new WorldLighting(1, 1, 1, new Matrix4f(), new int[]{values[0]});
        }
        // Subtract the block origin in double precision before converting to GPU coordinates.
        var relative = new Matrix4f().set(modelToWorld);
        relative.setTranslation((float) (modelToWorld.m30() - from.getX()),
                (float) (modelToWorld.m31() - from.getY()), (float) (modelToWorld.m32() - from.getZ()));
        return new WorldLighting(width, height, depth, relative, values);
    }

    private static int extent(int first, int last) {
        if (first > last) {
            throw new IllegalArgumentException("Light bounds must be ordered");
        }
        return Math.toIntExact((long) last - first + 1);
    }

    public int lightAt(Vector3fc modelPosition) {
        return sampleGrid(modelToGrid.transformPosition(modelPosition, new Vector3f()));
    }

    boolean uniform() { return values.length == 1; }
    int first() { return values[0]; }

    int sampleGrid(Vector3fc point) {
        int x = Math.clamp((int) point.x(), 0, width - 1);
        int y = Math.clamp((int) point.y(), 0, height - 1);
        int z = Math.clamp((int) point.z(), 0, depth - 1);
        return values[(z * height + y) * width + x];
    }

    void transform(Matrix4fc local, Matrix4f output) {
        modelToGrid.mul(local, output);
    }

    int bytes() {
        return Math.addExact(80, Math.multiplyExact(Math.ceilDiv(values.length, 4), 16));
    }

    void write(ByteBuffer data, int start) {
        data.position(start).putFloat(width).putFloat(height).putFloat(depth).putFloat(0);
        modelToGrid.get(start + 16, data);
        data.position(start + 80);
        for (int light : values) {
            data.putFloat(light);
        }
    }
}
