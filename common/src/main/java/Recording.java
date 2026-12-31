package github.micheanl.mcgltf;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.sun.jna.Pointer;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.client.Minecraft;
import org.joml.Matrix3f;
import org.joml.Matrix4d;
import org.joml.Matrix4f;

public final class Recording implements AutoCloseable {
    public enum Outcome { SUBMITTED, CULLED, MISSING, LOADING, REJECTED, FAILED }
    public enum Pipeline { VANILLA, DEFORMED, SHADER_PACK, OIT, HASHED_COVERAGE, LAYERED, TRANSMISSION }
    public enum Playback { MATCH_PIPELINE, CURRENT_PIPELINE }

    public record Source(String integration, String asset, String view, Appearances.Result mode, int actor) {}
    public record Camera(double x, double y, double z, float qx, float qy, float qz, float qw) {}
    public record Event(Source source, AnimationGraph.Event animation) {}
    public record Sample(Source source, Outcome outcome, long cpuNanos, long geometryBytes, long poseBytes,
                         long lightingBytes, long materialBakes, long submissions, long copies, long templates, List<Pipeline> pipelines) {
        public Sample { pipelines = List.copyOf(pipelines); }
    }
    public record Frame(long number, Camera camera, ModelRenderer.Capabilities capabilities,
                        List<Sample> samples, List<Event> events) {
        public Frame {
            samples = List.copyOf(samples);
            events = List.copyOf(events);
        }
    }

    public record Summary(int frames, long submissions, long instances, long templates, long uploadBytes,
                          long pbrBakes, long fallbacks, long medianNanos, long p95Nanos) {}

    record Group(int batch, Placements copies, boolean deformed) {}
    private record Key(ModelInstance instance, ShaderFormat format, float stroke) {}
    private record State(Pointer nativeFrame, int material, int colors, int clip, double time, Map<Integer, String> textures) {}
    private record Item(Track track, State state, Matrix4f matrix, Matrix3f normal,
                        int light, int overlay, List<Group> groups, Matrix4d world, Map<String, Integer> names) {}
    record Tag(Source source, Map<String, Integer> names, Matrix4d world) {}

    private static final class Track implements AutoCloseable {
        final int scene;
        final int copies;
        final ShaderFormat format;
        final float stroke;
        long revision = -1;
        State last;
        State applied;
        Model retained;
        ModelInstance playback;
        ModelRenderer renderer;

        Track(Key key) {
            scene = key.instance.scene();
            copies = key.instance.placementCount();
            format = key.format;
            stroke = key.stroke;
        }

        ModelInstance restore(State state) {
            if (retained == null) retained = Model.retain(state.nativeFrame);
            if (playback == null) playback = retained.instantiate(scene, copies);
            if (state != applied) {
                playback.restore(state.nativeFrame, state.material, state.clip, state.time);
                playback.selectColors(state.colors);
                playback.shaderTextures(state.textures);
                applied = state;
            }
            return playback;
        }

        void render(Item item, RenderContext destination) {
            var instance = restore(item.state);
            if (renderer == null) renderer = new ModelRenderer(retained, format, stroke);
            var poses = new PoseStack();
            poses.mulPose(item.matrix);
            poses.last().normal().set(item.normal);
            renderer.replay(instance, destination.at(poses, item.light, item.overlay), item.groups);
        }

        @Override
        public void close() {
            try {
                if (renderer != null) renderer.close();
            } finally {
                try {
                    if (playback != null) playback.close();
                } finally {
                    if (retained != null) retained.close();
                }
            }
        }
    }

    private static final class Entry {
        final long number;
        final List<Sample> samples = new ArrayList<>();
        final List<Item> items = new ArrayList<>();
        final List<Event> events = new ArrayList<>();
        final Camera camera;
        final ModelRenderer.Capabilities capabilities = ModelRenderer.capabilities();

        Entry(long number) {
            this.number = number;
            var client = Minecraft.getInstance();
            var eye = Visibility.eye(client);
            var rotation = Visibility.camera(client).rotation();
            camera = new Camera(eye.x, eye.y, eye.z, rotation.x, rotation.y, rotation.z, rotation.w);
        }
    }

    private static final ReferenceQueue<Recording> COLLECTED = new ReferenceQueue<>();
    private static final Set<Resources> OPEN = new HashSet<>();

    private static final class Resources extends WeakReference<Recording> {
        final List<Pointer> states = new ArrayList<>();
        final List<Track> tracks = new ArrayList<>();

        Resources(Recording owner) { super(owner, COLLECTED); }

        Track create(Key key) {
            var track = new Track(key);
            tracks.add(track);
            return track;
        }

        void release() {
            if (!OPEN.remove(this)) return;
            clear();
            try {
                PunctualLights.release(tracks, Track::close);
            } finally {
                for (var state : states) Bindings.releaseFrame(state);
                states.clear();
                tracks.clear();
            }
        }
    }

    static void collect() {
        if (OPEN.isEmpty()) return;
        while (COLLECTED.poll() instanceof Resources abandoned) abandoned.release();
    }

    static void release() {
        PunctualLights.release(List.copyOf(OPEN), resources -> {
            var recording = resources.get();
            if (recording == null) resources.release();
            else recording.close();
        });
    }

    private static Recording active;
    private final Resources resources = new Resources(this);
    private final long limit;
    private final List<Entry> entries = new ArrayList<>();
    private final Map<Key, Track> tracks = new HashMap<>();
    private final Map<Object, Integer> owners = new IdentityHashMap<>();
    private Tag tag;
    private long bytes;
    private boolean full;
    private boolean closed;

    private Recording(long limit) { this.limit = limit; }

    public static Recording start(long byteLimit) {
        RenderSystem.assertOnRenderThread();
        if (byteLimit <= 0) throw new IllegalArgumentException("Expected a positive recording budget");
        if (active != null) throw new IllegalStateException("A recording is already active");
        active = new Recording(byteLimit);
        OPEN.add(active.resources);
        return active;
    }

    public void stop() {
        RenderSystem.assertOnRenderThread();
        if (active == this) active = null;
        tracks.clear();
        owners.clear();
        tag = null;
    }

    static Recording current() { return active; }

    private int actor(Object owner) { return owners.computeIfAbsent(owner, key -> owners.size() + 1); }

    static Tag enter(String source, String asset, String view, Appearances.Result result, Object owner,
                     Map<String, Integer> names, WorldSpace space) {
        if (active == null) return null;
        var previous = active.tag;
        var origin = new Source(source, asset, view, result, active.actor(owner));
        active.tag = new Tag(origin, Map.copyOf(names), space == null ? null : space.matrix(new Matrix4d()));
        return previous;
    }

    static void leave(Tag previous) {
        if (active != null) active.tag = previous;
    }

    static void event(Scene.Subject subject, AnimationGraph.Event event) {
        var recorder = active;
        if (recorder == null || !recorder.reserve(128)) return;
        var source = new Source(subject.source(), subject.asset(), subject.view(),
                Appearances.Result.ATTACHED, recorder.actor(subject.owner()));
        recorder.entry().events.add(new Event(source, event));
    }

    static void fallback(String source, String asset, String view, Outcome outcome) {
        var recorder = active;
        if (recorder == null || !recorder.reserve(128)) return;
        var entry = recorder.entry();
        var origin = new Source(source, asset, view, Appearances.Result.ABSENT, 0);
        entry.samples.add(new Sample(origin, outcome, 0, 0, 0, 0, 0, 0, 0, 0, List.of()));
        entry.items.add(null);
    }

    private Entry entry() {
        long number = TextureResources.frame();
        if (entries.isEmpty() || entries.getLast().number != number) entries.add(new Entry(number));
        return entries.getLast();
    }

    private boolean reserve(long amount) {
        if (amount > limit - bytes) {
            full = true;
            stop();
            return false;
        }
        bytes += amount;
        return true;
    }

    void capture(ModelInstance instance, RenderContext context, ShaderFormat format, float stroke,
                 List<ModelRenderer.Draw> draws, boolean shaders, ModelRenderer.Statistics before,
                 ModelRenderer.Statistics after, long elapsed) {
        if (active != this || closed) return;
        var key = new Key(instance, format, stroke);
        var track = tracks.computeIfAbsent(key, resources::create);
        var groups = new ArrayList<Group>();
        var pipelines = new ArrayList<Pipeline>();
        long size = 256;
        for (var draw : draws) {
            if (draw.pass() == ModelRenderer.Pass.EMISSION) continue;
            boolean gpu = draw.pose() != null;
            var pipeline = shaders ? Pipeline.SHADER_PACK : Pipeline.VANILLA;
            if (gpu) {
                var surface = instance.surface(instance.materialIndex(draw.batchIndex()));
                pipeline = switch (draw.pose().program()) {
                    case LAYERED -> Pipeline.LAYERED;
                    case TRANSMISSION -> Pipeline.TRANSMISSION;
                    case DEFORM -> draw.pose().oit() ? Pipeline.OIT
                            : surface.blended() ? Pipeline.HASHED_COVERAGE : Pipeline.DEFORMED;
                };
            }
            pipelines.add(pipeline);
            var copies = draw.copies();
            groups.add(new Group(draw.batchIndex(), copies, gpu));
            size += 64 + copies.lightingBytes() + (copies.indices() == null ? 0L : Integer.BYTES * (long) copies.count());
        }
        boolean changed = track.last == null || track.revision != instance.revision;
        if (changed) size += Bindings.snapshotBytes(instance.gpuHandle());
        if (!reserve(size)) return;
        if (changed) {
            var snapshot = Bindings.captureFrame(instance.gpuHandle());
            if (snapshot == null) {
                stop();
                throw new IllegalStateException("Failed to capture glTF pose");
            }
            resources.states.add(snapshot);
            track.last = new State(snapshot, instance.variant(), instance.colorSet(), instance.animation(),
                    instance.timeSeconds(), instance.shaderTextures());
            track.revision = instance.revision;
        }
        var pose = context.poses().last();
        var source = tag == null ? new Source(Bootstrap.NAMESPACE, "", "", Appearances.Result.ATTACHED, actor(instance)) : tag.source;
        var item = new Item(track, track.last, new Matrix4f(pose.pose()), new Matrix3f(pose.normal()),
                context.light(), context.overlay(), groups, tag == null ? null : tag.world, tag == null ? Map.of() : tag.names);
        var entry = entry();
        entry.samples.add(new Sample(source, draws.isEmpty() ? Outcome.CULLED : Outcome.SUBMITTED, elapsed,
                after.geometryBytes() - before.geometryBytes(), after.poseBytes() - before.poseBytes(),
                after.lightingBytes() - before.lightingBytes(), after.pbrBakes() - before.pbrBakes(),
                after.submissions() - before.submissions(), after.copies() - before.copies(), after.templates() - before.templates(), pipelines));
        entry.items.add(item);
    }

    public boolean full() { return full; }
    public long bytes() { return bytes; }
    public int size() { return entries.size(); }

    private Entry get(int index) {
        RenderSystem.assertOnRenderThread();
        if (closed) throw new IllegalStateException("Recording is closed");
        return entries.get(index);
    }

    public Frame frame(int index) {
        var entry = get(index);
        return new Frame(entry.number, entry.camera, entry.capabilities, entry.samples, entry.events);
    }

    public Optional<PoseSnapshot> pose(int index, int sample) {
        var item = get(index).items.get(sample);
        return item == null ? Optional.empty() : Optional.of(item.track.restore(item.state).snapshot());
    }

    public Optional<Socket> socket(int frame, int sample, String name, int placement) {
        var item = get(frame).items.get(sample);
        if (item == null) return Optional.empty();
        var instance = item.track.restore(item.state);
        var mapped = item.names.get(name);
        int node = mapped == null ? instance.model().rig().find(name).orElse(-1) : mapped;
        if (node < 0) return Optional.empty();
        var local = new Matrix4f();
        if (!instance.socket(node, placement, local)) return Optional.empty();
        return Optional.of(Socket.capture(instance, node, local, item.matrix, item.world));
    }

    public Summary summary() {
        RenderSystem.assertOnRenderThread();
        if (closed) throw new IllegalStateException("Recording is closed");
        long submissions = 0, instances = 0, templates = 0, uploaded = 0, bakes = 0, fallbacks = 0;
        long[] times = new long[entries.size()];
        for (int i = 0; i < times.length; i++) {
            for (var sample : entries.get(i).samples) {
                times[i] += sample.cpuNanos;
                submissions += sample.submissions;
                instances += sample.copies;
                templates += sample.templates;
                uploaded += sample.geometryBytes + sample.lightingBytes + sample.poseBytes;
                bakes += sample.materialBakes;
                if (sample.source.mode == Appearances.Result.ABSENT) fallbacks++;
            }
        }
        java.util.Arrays.sort(times);
        long median = times.length == 0 ? 0 : times[(times.length - 1) / 2];
        long high = times.length == 0 ? 0 : times[(int) Math.ceil(0.95 * times.length) - 1];
        return new Summary(times.length, submissions, instances, templates, uploaded, bakes, fallbacks, median, high);
    }

    public void replay(int index, RenderContext context) {
        replay(index, context, Playback.MATCH_PIPELINE);
    }

    public boolean compatible(int index) {
        var expected = get(index).capabilities;
        var actual = ModelRenderer.capabilities();
        return expected.transparency() == actual.transparency() && expected.materialLayers() == actual.materialLayers();
    }

    public void replay(int index, RenderContext context, Playback playback) {
        if (active == this) throw new IllegalStateException("Stop recording before replay");
        if (playback == Playback.MATCH_PIPELINE && !compatible(index)) {
            throw new IllegalStateException("The shader or transparency pipeline changed after recording");
        }
        for (var item : get(index).items) {
            if (item != null && !item.groups.isEmpty()) item.track.render(item, context);
        }
    }

    @Override
    public void close() {
        RenderSystem.assertOnRenderThread();
        if (closed) return;
        stop();
        closed = true;
        entries.clear();
        resources.release();
    }
}
