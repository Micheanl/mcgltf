package github.micheanl.mcgltf.fabric.compat;

import com.moulberry.flashback.Flashback;
import com.replaymod.replay.ReplayModReplay;
import github.micheanl.mcgltf.AnimationTrack;
import github.micheanl.mcgltf.Pose;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.SemanticVersion;
import net.minecraft.SharedConstants;

public final class Replay {
    private static final boolean FLASHBACK = FabricLoader.getInstance().isModLoaded("flashback");
    private static final boolean REPLAY_MOD = FabricLoader.getInstance().isModLoaded("replaymod");

    private Replay() {}

    public static double seconds(double localTime) {
        if (FLASHBACK && Recording.active()) return Recording.seconds();
        if (REPLAY_MOD) return RecordingSender.seconds(localTime);
        return localTime;
    }

    public static void sample(AnimationTrack track, Pose pose, double localTime) {
        track.sample(pose, seconds(localTime));
    }

    private static final class Recording {
        private static final boolean FRACTIONAL_TICKS = FabricLoader.getInstance().getModContainer("flashback")
                .map(mod -> mod.getMetadata().getVersion() instanceof SemanticVersion version
                        && (version.getVersionComponent(0) > 0 || version.getVersionComponent(1) > 39
                        || version.getVersionComponent(1) == 39 && version.getVersionComponent(2) >= 10))
                .orElse(false);

        static boolean active() {
            return Flashback.isInReplay() && Flashback.getReplayServer() != null;
        }

        static double seconds() {
            var server = Flashback.getReplayServer();
            double tick = FRACTIONAL_TICKS ? server.getPartialReplayTick() : server.getReplayTick();
            return tick / SharedConstants.TICKS_PER_SECOND;
        }
    }

    private static final class RecordingSender {
        static double seconds(double fallback) {
            var mod = ReplayModReplay.instance;
            var handler = mod == null ? null : mod.getReplayHandler();
            if (handler == null || handler.getReplaySender() == null) return fallback;
            return handler.getReplaySender().currentTimeStamp() / 1000.0;
        }
    }
}
