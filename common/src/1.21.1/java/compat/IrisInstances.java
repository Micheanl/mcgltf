package github.micheanl.mcgltf.compat;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL30C;

public final class IrisInstances {
    private static int textureId;
    private static int capacityRows;
    private static ByteBuffer staging = ByteBuffer.allocateDirect(64 * 16).order(ByteOrder.nativeOrder());

    private IrisInstances() {}

    public static int texture() {
        if (textureId == 0 && GL.getCapabilities().OpenGL30) {
            ensureRows(4);
        }
        return textureId;
    }

    public static boolean upload(Matrix4f[] matrices, int count) {
        if (count <= 0 || !GL.getCapabilities().OpenGL30) return false;
        ensureRows(count);
        int needed = count * 64;
        if (staging.capacity() < needed) {
            staging = ByteBuffer.allocateDirect(Math.max(needed, staging.capacity() * 2)).order(ByteOrder.nativeOrder());
        }
        staging.clear();
        for (int i = 0; i < count; i++) {
            int pos = i * 64;
            matrices[i].get(pos, staging);
        }
        staging.limit(needed);
        int prev = GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D);
        try {
            GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, textureId);
            GL11C.glTexSubImage2D(GL11C.GL_TEXTURE_2D, 0, 0, 0, 4, count, GL11C.GL_RGBA, GL11C.GL_FLOAT, staging);
            return true;
        } finally {
            GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, prev);
        }
    }

    private static void ensureRows(int rows) {
        if (textureId != 0 && capacityRows >= rows) return;
        int prev = GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D);
        try {
            if (textureId == 0) {
                textureId = GL11C.glGenTextures();
            }
            capacityRows = Math.max(rows, Math.max(4, capacityRows * 2));
            GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, textureId);
            GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_NEAREST);
            GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_NEAREST);
            GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_WRAP_S, GL12C.GL_CLAMP_TO_EDGE);
            GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_WRAP_T, GL12C.GL_CLAMP_TO_EDGE);
            GL11C.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL30C.GL_RGBA32F, 4, capacityRows, 0,
                    GL11C.GL_RGBA, GL11C.GL_FLOAT, (ByteBuffer) null);
        } finally {
            GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, prev);
        }
    }

    public static void release() {
        if (textureId != 0) {
            GL11C.glDeleteTextures(textureId);
            textureId = 0;
            capacityRows = 0;
        }
    }
}
