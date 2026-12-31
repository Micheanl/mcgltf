package github.micheanl.mcgltf.compat;

import github.micheanl.mcgltf.PackScene;
import github.micheanl.mcgltf.resources.Identifiers;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import net.minecraft.client.Minecraft;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL14C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL33C;
import org.lwjgl.opengl.GL42C;
import org.lwjgl.opengl.GL43C;
import org.lwjgl.opengl.GL45C;

public final class WorldEnvironment {
    private static final int ENV_W = 128;
    private static final int ENV_H = 64;
    private static final int ENV_MIPS = 6;
    private static final int IRR_W = 64;
    private static final int IRR_H = 32;

    private static int skyProgram;
    private static int skyZenithLoc;
    private static int skyHorizonLoc;
    private static int sunDirVisLoc;
    private static int twilightLoc;
    private static int worldToPrevClipLoc;
    private static int packEncodingLoc;
    private static int hasWorldFrameLoc;

    private static int filterProgram;
    private static int roughnessLoc;
    private static int texelAngleLoc;
    private static int modeLoc;

    private static int sourceEnvTex;
    private static int radianceTex;
    private static int irradianceTex;
    private static int shadowSampler;
    private static int worldColorCopy;
    private static int worldDepthCopy;
    private static int copyWidth;
    private static int copyHeight;
    private static int copySrcFbo;
    private static int copyDstFbo;
    private static boolean hasWorldFrame;
    private static boolean initialized;
    private static long lastFrame = -1;
    private static final Matrix4f prevViewProj = new Matrix4f();
    private static final float[] matrixScratch = new float[16];

    private WorldEnvironment() {}

    public static void captureWorldFrame(int colorTex, int depthTex, int width, int height) {
        if (colorTex <= 0 || width <= 0 || height <= 0 || !GL.getCapabilities().OpenGL45) return;
        int targetW = Math.max(1, width / 2);
        int targetH = Math.max(1, height / 2);
        if (worldColorCopy == 0 || copyWidth != targetW || copyHeight != targetH) {
            releaseFrameCopy();
            copyWidth = targetW;
            copyHeight = targetH;
            worldColorCopy = GL45C.glCreateTextures(GL11C.GL_TEXTURE_2D);
            int mips = Math.max(1, Integer.SIZE - Integer.numberOfLeadingZeros(Math.max(targetW, targetH)));
            GL45C.glTextureStorage2D(worldColorCopy, Math.min(mips, 5), GL30C.GL_RGBA16F, targetW, targetH);
            GL45C.glTextureParameteri(worldColorCopy, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_LINEAR_MIPMAP_LINEAR);
            GL45C.glTextureParameteri(worldColorCopy, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_LINEAR);
            GL45C.glTextureParameteri(worldColorCopy, GL11C.GL_TEXTURE_WRAP_S, GL12C.GL_CLAMP_TO_EDGE);
            GL45C.glTextureParameteri(worldColorCopy, GL11C.GL_TEXTURE_WRAP_T, GL12C.GL_CLAMP_TO_EDGE);
            if (depthTex > 0) {
                worldDepthCopy = GL45C.glCreateTextures(GL11C.GL_TEXTURE_2D);
                GL45C.glTextureStorage2D(worldDepthCopy, 1, GL30C.GL_DEPTH_COMPONENT32F, targetW, targetH);
                GL45C.glTextureParameteri(worldDepthCopy, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_NEAREST);
                GL45C.glTextureParameteri(worldDepthCopy, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_NEAREST);
                GL45C.glTextureParameteri(worldDepthCopy, GL11C.GL_TEXTURE_WRAP_S, GL12C.GL_CLAMP_TO_EDGE);
                GL45C.glTextureParameteri(worldDepthCopy, GL11C.GL_TEXTURE_WRAP_T, GL12C.GL_CLAMP_TO_EDGE);
            }
            copySrcFbo = GL45C.glCreateFramebuffers();
            copyDstFbo = GL45C.glCreateFramebuffers();
        }
        int prevRead = GL11C.glGetInteger(GL30C.GL_READ_FRAMEBUFFER_BINDING);
        int prevDraw = GL11C.glGetInteger(GL30C.GL_DRAW_FRAMEBUFFER_BINDING);
        try {
            GL45C.glNamedFramebufferTexture(copySrcFbo, GL30C.GL_COLOR_ATTACHMENT0, colorTex, 0);
            GL45C.glNamedFramebufferTexture(copyDstFbo, GL30C.GL_COLOR_ATTACHMENT0, worldColorCopy, 0);
            int mask = GL11C.GL_COLOR_BUFFER_BIT;
            if (depthTex > 0 && worldDepthCopy > 0) {
                GL45C.glNamedFramebufferTexture(copySrcFbo, GL30C.GL_DEPTH_ATTACHMENT, depthTex, 0);
                GL45C.glNamedFramebufferTexture(copyDstFbo, GL30C.GL_DEPTH_ATTACHMENT, worldDepthCopy, 0);
            }
            if (GL45C.glCheckNamedFramebufferStatus(copySrcFbo, GL30C.GL_READ_FRAMEBUFFER) == GL30C.GL_FRAMEBUFFER_COMPLETE
                    && GL45C.glCheckNamedFramebufferStatus(copyDstFbo, GL30C.GL_DRAW_FRAMEBUFFER) == GL30C.GL_FRAMEBUFFER_COMPLETE) {
                GL30C.glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, copySrcFbo);
                GL30C.glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, copyDstFbo);
                GL30C.glBlitFramebuffer(0, 0, width, height, 0, 0, targetW, targetH, mask, GL11C.GL_LINEAR);
                if (depthTex > 0 && worldDepthCopy > 0) {
                    GL30C.glBlitFramebuffer(0, 0, width, height, 0, 0, targetW, targetH,
                            GL11C.GL_DEPTH_BUFFER_BIT, GL11C.GL_NEAREST);
                }
                GL45C.glGenerateTextureMipmap(worldColorCopy);
                var client = Minecraft.getInstance();
                float aspect = (float) width / Math.max(1, height);
                float fov = (float) Math.toRadians(client.options.fov().get());
                prevViewProj.setPerspective(fov, aspect, 0.05f, 256f)
                        .rotate(PackScene.cameraRotation(new org.joml.Quaternionf()).conjugate());
                hasWorldFrame = true;
            }
        } finally {
            GL45C.glNamedFramebufferTexture(copySrcFbo, GL30C.GL_COLOR_ATTACHMENT0, 0, 0);
            GL45C.glNamedFramebufferTexture(copySrcFbo, GL30C.GL_DEPTH_ATTACHMENT, 0, 0);
            GL45C.glNamedFramebufferTexture(copyDstFbo, GL30C.GL_COLOR_ATTACHMENT0, 0, 0);
            GL45C.glNamedFramebufferTexture(copyDstFbo, GL30C.GL_DEPTH_ATTACHMENT, 0, 0);
            GL30C.glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, prevRead);
            GL30C.glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, prevDraw);
        }
    }

    public static void invalidateFrame() {
        hasWorldFrame = false;
        lastFrame = -1;
    }

    public static void update(long frame, float sunX, float sunY, float sunZ, float sunVis,
                              float skyR, float skyG, float skyB, float fogR, float fogG, float fogB,
                              boolean hasSky) {
        if (!GL.getCapabilities().OpenGL45) return;
        ensureInitialized();
        if (lastFrame == frame) return;
        lastFrame = frame;

        int prevProg = GL11C.glGetInteger(GL20C.GL_CURRENT_PROGRAM);
        int prevActive = GL11C.glGetInteger(GL13C.GL_ACTIVE_TEXTURE);
        GL13C.glActiveTexture(GL13C.GL_TEXTURE0);
        int prevTex0 = GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D);
        int prevImgTex = GL30C.glGetIntegeri(GL42C.GL_IMAGE_BINDING_NAME, 0);
        int prevImgLvl = GL30C.glGetIntegeri(GL42C.GL_IMAGE_BINDING_LEVEL, 0);
        boolean prevImgLayered = GL30C.glGetIntegeri(GL42C.GL_IMAGE_BINDING_LAYERED, 0) != 0;
        int prevImgLayer = GL30C.glGetIntegeri(GL42C.GL_IMAGE_BINDING_LAYER, 0);
        int prevImgAcc = GL30C.glGetIntegeri(GL42C.GL_IMAGE_BINDING_ACCESS, 0);
        int prevImgFmt = GL30C.glGetIntegeri(GL42C.GL_IMAGE_BINDING_FORMAT, 0);
        try {
            GL20C.glUseProgram(skyProgram);
            GL42C.glBindImageTexture(0, sourceEnvTex, 0, false, 0, GL15C.GL_WRITE_ONLY, GL30C.GL_RGBA16F);
            GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, hasWorldFrame ? worldColorCopy : 0);
            float dusk = hasSky ? Math.clamp(1f - Math.abs(sunY) * 4f, 0f, 1f) : 0f;
            GL20C.glUniform4f(skyZenithLoc, skyR, skyG, skyB, hasSky ? 1f : 0f);
            GL20C.glUniform4f(skyHorizonLoc, fogR, fogG, fogB, hasSky ? 0.2f : 1f);
            GL20C.glUniform4f(sunDirVisLoc, sunX, sunY, sunZ, sunVis);
            GL20C.glUniform4f(twilightLoc, 0.95f, 0.45f, 0.22f, dusk);
            prevViewProj.get(matrixScratch);
            GL20C.glUniformMatrix4fv(worldToPrevClipLoc, false, matrixScratch);
            var enc = PackScene.encoding();
            GL20C.glUniform1i(packEncodingLoc, enc == null ? 0 : enc.ordinal());
            GL20C.glUniform1i(hasWorldFrameLoc, hasWorldFrame && worldColorCopy > 0 ? 1 : 0);
            GL43C.glDispatchCompute(ENV_W / 8, ENV_H / 8, 1);
            GL42C.glMemoryBarrier(GL42C.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT | GL42C.GL_TEXTURE_FETCH_BARRIER_BIT);
            GL45C.glGenerateTextureMipmap(sourceEnvTex);

            GL20C.glUseProgram(filterProgram);
            GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, sourceEnvTex);
            float texelAngle = (float) (4.0 * Math.PI / (ENV_W * ENV_H));
            GL20C.glUniform1f(texelAngleLoc, texelAngle);

            GL20C.glUniform1i(modeLoc, 0);
            int w = ENV_W;
            int h = ENV_H;
            for (int mip = 0; mip < ENV_MIPS; mip++) {
                float rough = mip / (float) (ENV_MIPS - 1);
                GL20C.glUniform1f(roughnessLoc, rough);
                GL42C.glBindImageTexture(0, radianceTex, mip, false, 0, GL15C.GL_WRITE_ONLY, GL30C.GL_RGBA16F);
                GL43C.glDispatchCompute(Math.ceilDiv(w, 8), Math.ceilDiv(h, 8), 1);
                w = Math.max(1, w / 2);
                h = Math.max(1, h / 2);
            }

            GL20C.glUniform1i(modeLoc, 1);
            GL20C.glUniform1f(roughnessLoc, 1f);
            GL42C.glBindImageTexture(0, irradianceTex, 0, false, 0, GL15C.GL_WRITE_ONLY, GL30C.GL_RGBA16F);
            GL43C.glDispatchCompute(IRR_W / 8, IRR_H / 8, 1);
            GL42C.glMemoryBarrier(GL42C.GL_TEXTURE_FETCH_BARRIER_BIT);
        } finally {
            GL42C.glBindImageTexture(0, prevImgTex, prevImgLvl, prevImgLayered, prevImgLayer,
                    prevImgTex == 0 ? GL15C.GL_READ_ONLY : prevImgAcc,
                    prevImgTex == 0 ? GL11C.GL_RGBA8 : prevImgFmt);
            GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, prevTex0);
            GL13C.glActiveTexture(prevActive);
            GL20C.glUseProgram(prevProg);
        }
    }

    public static int radianceTexture() {
        return radianceTex;
    }

    public static int irradianceTexture() {
        return irradianceTex;
    }

    public static int worldColorTexture() {
        return hasWorldFrame ? worldColorCopy : 0;
    }

    public static int worldDepthTexture() {
        return hasWorldFrame ? worldDepthCopy : 0;
    }

    public static Matrix4f previousViewProjection() {
        return prevViewProj;
    }

    public static int shadowSampler() {
        if (shadowSampler == 0 && GL.getCapabilities().OpenGL33) {
            shadowSampler = GL33C.glGenSamplers();
            GL33C.glSamplerParameteri(shadowSampler, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_LINEAR);
            GL33C.glSamplerParameteri(shadowSampler, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_LINEAR);
            GL33C.glSamplerParameteri(shadowSampler, GL11C.GL_TEXTURE_WRAP_S, GL12C.GL_CLAMP_TO_EDGE);
            GL33C.glSamplerParameteri(shadowSampler, GL11C.GL_TEXTURE_WRAP_T, GL12C.GL_CLAMP_TO_EDGE);
            GL33C.glSamplerParameteri(shadowSampler, GL14C.GL_TEXTURE_COMPARE_MODE, GL30C.GL_COMPARE_REF_TO_TEXTURE);
            GL33C.glSamplerParameteri(shadowSampler, GL14C.GL_TEXTURE_COMPARE_FUNC, GL11C.GL_LEQUAL);
        }
        return shadowSampler;
    }

    private static void ensureInitialized() {
        if (initialized) return;
        skyProgram = compileCompute(readShader("shaders/compute/sky_env.comp"));
        skyZenithLoc = GL20C.glGetUniformLocation(skyProgram, "skyZenith");
        skyHorizonLoc = GL20C.glGetUniformLocation(skyProgram, "skyHorizon");
        sunDirVisLoc = GL20C.glGetUniformLocation(skyProgram, "sunDirVis");
        twilightLoc = GL20C.glGetUniformLocation(skyProgram, "twilight");
        worldToPrevClipLoc = GL20C.glGetUniformLocation(skyProgram, "worldToPrevClip");
        packEncodingLoc = GL20C.glGetUniformLocation(skyProgram, "packEncoding");
        hasWorldFrameLoc = GL20C.glGetUniformLocation(skyProgram, "hasWorldFrame");

        filterProgram = compileCompute(readShader("shaders/compute/prefilter_env.comp"));
        roughnessLoc = GL20C.glGetUniformLocation(filterProgram, "roughness");
        texelAngleLoc = GL20C.glGetUniformLocation(filterProgram, "texelAngle");
        modeLoc = GL20C.glGetUniformLocation(filterProgram, "mode");

        sourceEnvTex = GL45C.glCreateTextures(GL11C.GL_TEXTURE_2D);
        GL45C.glTextureStorage2D(sourceEnvTex, ENV_MIPS, GL30C.GL_RGBA16F, ENV_W, ENV_H);
        GL45C.glTextureParameteri(sourceEnvTex, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_LINEAR_MIPMAP_LINEAR);
        GL45C.glTextureParameteri(sourceEnvTex, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_LINEAR);
        GL45C.glTextureParameteri(sourceEnvTex, GL11C.GL_TEXTURE_WRAP_S, GL11C.GL_REPEAT);
        GL45C.glTextureParameteri(sourceEnvTex, GL11C.GL_TEXTURE_WRAP_T, GL12C.GL_CLAMP_TO_EDGE);

        radianceTex = GL45C.glCreateTextures(GL11C.GL_TEXTURE_2D);
        GL45C.glTextureStorage2D(radianceTex, ENV_MIPS, GL30C.GL_RGBA16F, ENV_W, ENV_H);
        GL45C.glTextureParameteri(radianceTex, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_LINEAR_MIPMAP_LINEAR);
        GL45C.glTextureParameteri(radianceTex, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_LINEAR);
        GL45C.glTextureParameteri(radianceTex, GL11C.GL_TEXTURE_WRAP_S, GL11C.GL_REPEAT);
        GL45C.glTextureParameteri(radianceTex, GL11C.GL_TEXTURE_WRAP_T, GL12C.GL_CLAMP_TO_EDGE);

        irradianceTex = GL45C.glCreateTextures(GL11C.GL_TEXTURE_2D);
        GL45C.glTextureStorage2D(irradianceTex, 1, GL30C.GL_RGBA16F, IRR_W, IRR_H);
        GL45C.glTextureParameteri(irradianceTex, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_LINEAR);
        GL45C.glTextureParameteri(irradianceTex, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_LINEAR);
        GL45C.glTextureParameteri(irradianceTex, GL11C.GL_TEXTURE_WRAP_S, GL11C.GL_REPEAT);
        GL45C.glTextureParameteri(irradianceTex, GL11C.GL_TEXTURE_WRAP_T, GL12C.GL_CLAMP_TO_EDGE);

        initialized = true;
    }

    private static String readShader(String path) {
        try (var stream = Minecraft.getInstance().getResourceManager().open(Identifiers.create(path))) {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static int compileCompute(String source) {
        int shader = GL20C.glCreateShader(GL43C.GL_COMPUTE_SHADER);
        int program = GL20C.glCreateProgram();
        try {
            GL20C.glShaderSource(shader, source);
            GL20C.glCompileShader(shader);
            if (GL20C.glGetShaderi(shader, GL20C.GL_COMPILE_STATUS) == 0) {
                throw new IllegalStateException(GL20C.glGetShaderInfoLog(shader));
            }
            GL20C.glAttachShader(program, shader);
            GL20C.glLinkProgram(program);
            if (GL20C.glGetProgrami(program, GL20C.GL_LINK_STATUS) == 0) {
                throw new IllegalStateException(GL20C.glGetProgramInfoLog(program));
            }
            return program;
        } catch (RuntimeException | Error failure) {
            GL20C.glDeleteProgram(program);
            throw failure;
        } finally {
            GL20C.glDeleteShader(shader);
        }
    }

    private static void releaseFrameCopy() {
        if (worldColorCopy != 0) {
            GL11C.glDeleteTextures(worldColorCopy);
            worldColorCopy = 0;
        }
        if (worldDepthCopy != 0) {
            GL11C.glDeleteTextures(worldDepthCopy);
            worldDepthCopy = 0;
        }
        if (copySrcFbo != 0) {
            GL30C.glDeleteFramebuffers(copySrcFbo);
            copySrcFbo = 0;
        }
        if (copyDstFbo != 0) {
            GL30C.glDeleteFramebuffers(copyDstFbo);
            copyDstFbo = 0;
        }
        copyWidth = 0;
        copyHeight = 0;
        hasWorldFrame = false;
    }

    public static void release() {
        releaseFrameCopy();
        if (skyProgram != 0) {
            GL20C.glDeleteProgram(skyProgram);
            skyProgram = 0;
        }
        if (filterProgram != 0) {
            GL20C.glDeleteProgram(filterProgram);
            filterProgram = 0;
        }
        if (sourceEnvTex != 0) {
            GL11C.glDeleteTextures(sourceEnvTex);
            sourceEnvTex = 0;
        }
        if (radianceTex != 0) {
            GL11C.glDeleteTextures(radianceTex);
            radianceTex = 0;
        }
        if (irradianceTex != 0) {
            GL11C.glDeleteTextures(irradianceTex);
            irradianceTex = 0;
        }
        if (shadowSampler != 0) {
            GL33C.glDeleteSamplers(shadowSampler);
            shadowSampler = 0;
        }
        initialized = false;
        lastFrame = -1;
    }
}
