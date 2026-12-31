package github.micheanl.mcgltf;

import java.util.function.IntSupplier;
import net.minecraft.client.Minecraft;
import org.joml.Quaternionf;

public final class PackScene {
    public enum Encoding {
        SRGB,
        SQUARE,
        LINEAR,
        GAMMA;

        public boolean bsl() {
            return this == SQUARE || this == LINEAR;
        }

        public boolean complementary() {
            return this == GAMMA;
        }

        public float exposure() {
            return bsl() ? 4f : 1f;
        }

        public static Encoding detect(String entitiesFragment) {
            if (entitiesFragment == null) return null;
            if (entitiesFragment.contains("GetLighting(albedo.rgb, shadow,")
                    && entitiesFragment.contains("newNormal")) {
                return entitiesFragment.contains("albedo.rgb = sqrt(max(albedo.rgb") ? SQUARE : LINEAR;
            }
            if (entitiesFragment.contains("DoLighting(color, shadowMult,")
                    && entitiesFragment.contains("normalM")) {
                return GAMMA;
            }
            return null;
        }
    }

    private static volatile Encoding active;
    private static volatile boolean handUsesPbr;
    private static volatile IntSupplier shadowDepthSupplier = () -> 0;
    private static volatile float shadowDist;
    private static volatile int shadowRes;
    private static volatile int preTranslucentColor;
    private static volatile int preTranslucentDepth;
    private static volatile int sceneW;
    private static volatile int sceneH;

    private PackScene() {}

    public static void inspect(String entitiesFragment, String handFragment) {
        active = Encoding.detect(entitiesFragment);
        handUsesPbr = handFragment != null && (handFragment.contains("ADVANCED_MATERIALS")
                || handFragment.contains("CUSTOM_PBR") || handFragment.contains("LAB_PBR"));
    }

    public static void shadowSource(IntSupplier depthTex, float distance, int resolution) {
        shadowDepthSupplier = depthTex == null ? () -> 0 : depthTex;
        shadowDist = distance;
        shadowRes = resolution;
    }

    public static void sceneTargets(int colorTex, int depthTex, int width, int height) {
        preTranslucentColor = colorTex;
        preTranslucentDepth = depthTex;
        sceneW = width;
        sceneH = height;
    }

    public static void clear() {
        active = null;
        handUsesPbr = false;
        shadowDepthSupplier = () -> 0;
        shadowDist = 0f;
        shadowRes = 0;
        preTranslucentColor = 0;
        preTranslucentDepth = 0;
        sceneW = 0;
        sceneH = 0;
    }

    public static Encoding encoding() {
        return active;
    }

    public static boolean handPbr() {
        return handUsesPbr;
    }

    public static int shadowTexture() {
        return shadowDepthSupplier.getAsInt();
    }

    public static float shadowDistance() {
        return shadowDist;
    }

    public static int shadowResolution() {
        return shadowRes;
    }

    public static int sceneColorTexture() {
        return preTranslucentColor;
    }

    public static int sceneDepthTexture() {
        return preTranslucentDepth;
    }

    public static int sceneWidth() {
        return sceneW;
    }

    public static int sceneHeight() {
        return sceneH;
    }

    public static Quaternionf cameraRotation(Quaternionf out) {
        return out.set(Visibility.camera(Minecraft.getInstance()).rotation());
    }
}
