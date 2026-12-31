package github.micheanl.mcgltf.compat;

import de.maxhenkel.voicechat.api.ForgeVoicechatPlugin;
import de.maxhenkel.voicechat.api.VoicechatPlugin;
import de.maxhenkel.voicechat.api.events.ClientReceiveSoundEvent;
import de.maxhenkel.voicechat.api.events.ClientSoundEvent;
import de.maxhenkel.voicechat.api.events.ClientVoicechatConnectionEvent;
import de.maxhenkel.voicechat.api.events.EventRegistration;
import github.micheanl.mcgltf.Bootstrap;
import github.micheanl.mcgltf.Integrations;
import github.micheanl.mcgltf.Pose;
import github.micheanl.mcgltf.Speech;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@ForgeVoicechatPlugin
public final class VoiceChat implements VoicechatPlugin {
    private static final int SAMPLE_RATE = 48_000;
    private static volatile boolean expressions;
    private static final ConcurrentHashMap<UUID, Envelope> SPEAKERS = new ConcurrentHashMap<>();
    private static final Envelope LOCAL = new Envelope();

    @Override
    public String getPluginId() { return Bootstrap.NAMESPACE; }

    @Override
    public void registerEvents(EventRegistration events) {
        events.registerEvent(ClientReceiveSoundEvent.EntitySound.class, event -> {
            UUID speaker = Integrations.voiceEntityIds() ? event.getEntityId() : event.getId();
            SPEAKERS.computeIfAbsent(speaker, id -> new Envelope()).accept(event.getRawAudio());
        });
        events.registerEvent(ClientSoundEvent.class, event -> LOCAL.accept(event.getRawAudio()));
        events.registerEvent(ClientVoicechatConnectionEvent.class, event -> {
            SPEAKERS.clear();
            LOCAL.reset();
        });
    }

    public static float local() { return LOCAL.level(); }

    public static float level(UUID speaker) {
        var envelope = SPEAKERS.get(speaker);
        return envelope == null ? 0 : envelope.level();
    }

    public static float level(UUID speaker, Speech.Channel channel) {
        var envelope = speaker == null ? LOCAL : SPEAKERS.get(speaker);
        if (channel != Speech.Channel.LEVEL) expressions = true;
        if (envelope == null) return 0;
        return channel == Speech.Channel.LEVEL ? envelope.level() : envelope.speech.level(channel);
    }

    public static void animate(Pose pose, int node, int target, UUID speaker, float gain) {
        pose.weight(node, target, Math.clamp(level(speaker) * gain, 0, 1));
    }

    private static final class Envelope {
        private static final double RELEASE_NANOS = 100_000_000;
        private final Speech speech = new Speech();
        private float amplitude;
        private long updated;

        synchronized void reset() {
            amplitude = 0;
            speech.reset();
        }

        void accept(short[] audio) {
            if (audio == null || audio.length == 0) return;
            if (expressions && audio.length <= SAMPLE_RATE) {
                speech.accept(audio, SAMPLE_RATE);
                synchronized (this) {
                    amplitude = Math.max(level(), speech.level(Speech.Channel.LEVEL));
                    updated = System.nanoTime();
                }
                return;
            }
            long squares = 0;
            for (short value : audio) squares += (long) value * value;
            float rms = (float) (Math.sqrt((double) squares / audio.length) / -(double) Short.MIN_VALUE);
            synchronized (this) {
                amplitude = Math.max(level(), rms);
                updated = System.nanoTime();
            }
        }

        synchronized float level() {
            double age = (System.nanoTime() - updated) / RELEASE_NANOS;
            return amplitude * (float) Math.max(0, 1 - age);
        }
    }
}
