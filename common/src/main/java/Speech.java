package github.micheanl.mcgltf;

import java.util.Arrays;

public final class Speech {
    public enum Channel { LEVEL, OPEN, ROUND, WIDE, HISS }

    private static final long RELEASE_NANOS = 100_000_000;
    private final float[] current = new float[Channel.values().length];
    private final float[] sample = new float[current.length];
    private long updated;

    public synchronized void reset() {
        Arrays.fill(current, 0);
        updated = 0;
    }

    public synchronized void accept(short[] samples, int sampleRate) {
        if (samples == null || samples.length == 0) return;
        if (Bindings.analyzeVoice(samples, samples.length, sampleRate, sample) != 0) {
            throw new IllegalArgumentException("Expected up to one second of mono PCM samples");
        }
        long now = System.nanoTime();
        float decay = release(now);
        for (int i = 0; i < current.length; i++) current[i] = Math.max(current[i] * decay, sample[i]);
        updated = now;
    }

    private float release(long now) {
        return Math.clamp(1 - (now - updated) / (float) RELEASE_NANOS, 0, 1);
    }

    public synchronized float level(Channel channel) {
        return current[channel.ordinal()] * release(System.nanoTime());
    }
}
