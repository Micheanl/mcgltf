package github.micheanl.mcgltf.compat;

import org.lwjgl.opengl.EXTTextureFilterAnisotropic;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL45C;

final class MipmapFilter implements AutoCloseable {
    enum Content { COLOR, NORMAL, LAB_NORMAL, LAB_SPECULAR, LINEAR }

    record Levels(boolean color, boolean normal, boolean specular) {}

    private record Unit(int index, int texture, int level, boolean layered, int layer, int access, int format) {
        static Unit save(int index) {
            int texture = GL45C.glGetIntegeri(GL45C.GL_IMAGE_BINDING_NAME, index);
            if (texture == 0) return new Unit(index, 0, 0, false, 0, GL45C.GL_READ_ONLY, GL45C.GL_RGBA8);
            return new Unit(index, texture, GL45C.glGetIntegeri(GL45C.GL_IMAGE_BINDING_LEVEL, index),
                    GL45C.glGetIntegeri(GL45C.GL_IMAGE_BINDING_LAYERED, index) != 0,
                    GL45C.glGetIntegeri(GL45C.GL_IMAGE_BINDING_LAYER, index),
                    GL45C.glGetIntegeri(GL45C.GL_IMAGE_BINDING_ACCESS, index),
                    GL45C.glGetIntegeri(GL45C.GL_IMAGE_BINDING_FORMAT, index));
        }

        void restore() {
            GL45C.glBindImageTexture(index, texture, level, layered, layer, access, format);
        }
    }

    private final int program;
    private final int content;
    private final float anisotropy;

    MipmapFilter(String source) {
        int shader = GL45C.glCreateShader(GL45C.GL_COMPUTE_SHADER);
        int linked = GL45C.glCreateProgram();
        try {
            GL45C.glShaderSource(shader, source);
            GL45C.glCompileShader(shader);
            if (GL45C.glGetShaderi(shader, GL45C.GL_COMPILE_STATUS) == 0) {
                throw new IllegalStateException(GL45C.glGetShaderInfoLog(shader));
            }
            GL45C.glAttachShader(linked, shader);
            GL45C.glLinkProgram(linked);
            if (GL45C.glGetProgrami(linked, GL45C.GL_LINK_STATUS) == 0) {
                throw new IllegalStateException(GL45C.glGetProgramInfoLog(linked));
            }
            content = GL45C.glGetUniformLocation(linked, "content");
            anisotropy = GL.getCapabilities().GL_EXT_texture_filter_anisotropic
                    ? Math.min(8, GL45C.glGetFloat(EXTTextureFilterAnisotropic.GL_MAX_TEXTURE_MAX_ANISOTROPY_EXT)) : 1;

            program = linked;
        } catch (RuntimeException | Error failure) {
            GL45C.glDeleteProgram(linked);
            throw failure;
        } finally {
            GL45C.glDeleteShader(shader);
        }
    }

    boolean generateSingle(int texture, Content type) {
        var source = Unit.save(0);
        var destination = Unit.save(1);
        int previous = GL45C.glGetInteger(GL45C.GL_CURRENT_PROGRAM);
        int reader = GL45C.glGetInteger(GL45C.GL_READ_FRAMEBUFFER_BINDING);
        int binding = GL45C.glGetInteger(GL45C.GL_TEXTURE_BINDING_2D);
        int framebuffer = GL45C.glCreateFramebuffers();
        try {
            GL45C.glUseProgram(program);
            GL45C.glBindFramebuffer(GL45C.GL_READ_FRAMEBUFFER, framebuffer);
            return levels(framebuffer, texture, type);
        } finally {
            GL45C.glBindTexture(GL45C.GL_TEXTURE_2D, binding);
            GL45C.glBindFramebuffer(GL45C.GL_READ_FRAMEBUFFER, reader);
            GL45C.glDeleteFramebuffers(framebuffer);
            source.restore();
            destination.restore();
            GL45C.glUseProgram(previous);
        }
    }

    Levels generate(int color, int normal, int specular, boolean lab) {
        var source = Unit.save(0);
        var destination = Unit.save(1);
        int previous = GL45C.glGetInteger(GL45C.GL_CURRENT_PROGRAM);
        int reader = GL45C.glGetInteger(GL45C.GL_READ_FRAMEBUFFER_BINDING);
        int binding = GL45C.glGetInteger(GL45C.GL_TEXTURE_BINDING_2D);
        int framebuffer = GL45C.glCreateFramebuffers();
        try {
            GL45C.glUseProgram(program);
            GL45C.glBindFramebuffer(GL45C.GL_READ_FRAMEBUFFER, framebuffer);
            return new Levels(levels(framebuffer, color, Content.COLOR),
                    levels(framebuffer, normal, lab ? Content.LAB_NORMAL : Content.NORMAL),
                    levels(framebuffer, specular, lab ? Content.LAB_SPECULAR : Content.LINEAR));
        } finally {
            GL45C.glBindTexture(GL45C.GL_TEXTURE_2D, binding);
            GL45C.glBindFramebuffer(GL45C.GL_READ_FRAMEBUFFER, reader);
            GL45C.glDeleteFramebuffers(framebuffer);
            source.restore();
            destination.restore();
            GL45C.glUseProgram(previous);
        }
    }

    private boolean levels(int framebuffer, int texture, Content type) {
        if (texture == 0 || !GL45C.glIsTexture(texture)) return false;
        int width = GL45C.glGetTextureLevelParameteri(texture, 0, GL45C.GL_TEXTURE_WIDTH);
        int height = GL45C.glGetTextureLevelParameteri(texture, 0, GL45C.GL_TEXTURE_HEIGHT);
        int format = GL45C.glGetTextureLevelParameteri(texture, 0, GL45C.GL_TEXTURE_INTERNAL_FORMAT);
        if (width <= 0 || height <= 0 || (format != GL45C.GL_RGBA8 && format != GL45C.GL_RGBA)
                || GL45C.glGetTextureParameteri(texture, GL45C.GL_TEXTURE_IMMUTABLE_FORMAT) != 0) return false;
        int last = Integer.SIZE - 1 - Integer.numberOfLeadingZeros(Math.max(width, height));
        if (last == 0) return false;
        int scratch = GL45C.glCreateTextures(GL45C.GL_TEXTURE_2D);
        try {
            GL45C.glTextureStorage2D(scratch, last + 1, GL45C.GL_RGBA8, width, height);
            GL45C.glNamedFramebufferTexture(framebuffer, GL45C.GL_COLOR_ATTACHMENT0, texture, 0);
            if (GL45C.glCheckNamedFramebufferStatus(framebuffer, GL45C.GL_READ_FRAMEBUFFER)
                    != GL45C.GL_FRAMEBUFFER_COMPLETE) return false;
            GL45C.glCopyTextureSubImage2D(scratch, 0, 0, 0, 0, 0, width, height);
            GL45C.glBindTexture(GL45C.GL_TEXTURE_2D, texture);
            GL45C.glUniform1i(content, type.ordinal());
            for (int level = 1; level <= last; level++) {
                width = Math.max(1, width / 2);
                height = Math.max(1, height / 2);
                GL45C.glBindImageTexture(0, scratch, level - 1, false, 0, GL45C.GL_READ_ONLY, GL45C.GL_RGBA8);
                GL45C.glBindImageTexture(1, scratch, level, false, 0, GL45C.GL_WRITE_ONLY, GL45C.GL_RGBA8);
                GL45C.glDispatchCompute(Math.ceilDiv(width, 8), Math.ceilDiv(height, 8), 1);
                GL45C.glMemoryBarrier(GL45C.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT | GL45C.GL_FRAMEBUFFER_BARRIER_BIT);
                GL45C.glNamedFramebufferTexture(framebuffer, GL45C.GL_COLOR_ATTACHMENT0, scratch, level);
                GL45C.glCopyTexImage2D(GL45C.GL_TEXTURE_2D, level, format, 0, 0, width, height, 0);
            }
            GL45C.glTextureParameteri(texture, GL45C.GL_TEXTURE_MAX_LEVEL, last);
            GL45C.glTextureParameterf(texture, GL45C.GL_TEXTURE_MAX_LOD, last);
            if (anisotropy > 1) {
                GL45C.glTextureParameterf(texture, EXTTextureFilterAnisotropic.GL_TEXTURE_MAX_ANISOTROPY_EXT, anisotropy);
            }
            return true;
        } finally {
            GL45C.glNamedFramebufferTexture(framebuffer, GL45C.GL_COLOR_ATTACHMENT0, 0, 0);
            GL45C.glDeleteTextures(scratch);
        }
    }

    @Override
    public void close() {
        GL45C.glDeleteProgram(program);
    }
}
