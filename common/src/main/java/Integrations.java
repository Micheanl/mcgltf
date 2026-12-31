package github.micheanl.mcgltf;

import java.util.function.BiPredicate;
import java.util.function.Predicate;

public final class Integrations {
    private static volatile Integrations current;

    private final boolean sodium;
    private final boolean spark;
    private final boolean voiceChat;
    private final boolean voiceEntityIds;
    private final boolean playerModels;
    private final boolean playerModelStatus;
    private final boolean immediatelyFast;
    private final boolean enhancedBatching;

    private Integrations(Predicate<String> loaded, BiPredicate<String, String> atLeast) {
        spark = loaded.test("spark");
        playerModels = loaded.test("yes_steve_model");
        playerModelStatus = playerModels && atLeast.test("yes_steve_model", "2.5.0-0");
        voiceChat = loaded.test("voicechat");
        voiceEntityIds = atLeast.test("voicechat_api", "2.5.31");
        sodium = atLeast.test("sodium", SodiumBackend.MINIMUM);
        immediatelyFast = loaded.test("immediatelyfast");
        enhancedBatching = immediatelyFast && atLeast.test("immediatelyfast", "1.13.7");
    }

    public static void initialize(Predicate<String> loaded, BiPredicate<String, String> atLeast) {
        var integrations = new Integrations(loaded, atLeast);
        ShaderPacks.initialize(loaded, atLeast.test("iris", "1.8.0-0"));
        LightSources.initialize(loaded, atLeast);
        WorldLighting.connect(loaded, atLeast);
        if (atLeast.test("entityculling", "1.12.3")) {
            Occlusion.install();
        }
        current = integrations;
    }

    public static boolean playerModels() {
        var integrations = current;
        return integrations != null && integrations.playerModels;
    }

    public static boolean playerModelStatus() {
        var integrations = current;
        return integrations != null && integrations.playerModelStatus;
    }

    public static boolean voiceChat() {
        var integrations = current;
        return integrations != null && integrations.voiceChat;
    }

    public static boolean voiceEntityIds() {
        var integrations = current;
        return integrations != null && integrations.voiceEntityIds;
    }

    public static boolean sparkAvailable() {
        var integrations = current;
        return integrations != null && integrations.spark;
    }

    static boolean bulkVertices() {
        var integrations = current;
        return integrations != null && integrations.sodium && !ShaderPacks.active();
    }

    public static boolean batching() {
        var integrations = current;
        return integrations != null && integrations.immediatelyFast
                && (!integrations.enhancedBatching || Batching.enabled());
    }

    private static final class Batching {
        static boolean enabled() {
            var config = net.raphimc.immediatelyfast.ImmediatelyFast.config;
            return config != null && config.enhanced_batching;
        }
    }
}
