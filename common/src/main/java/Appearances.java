package github.micheanl.mcgltf;

import com.google.gson.JsonObject;
import github.micheanl.mcgltf.compat.MaterialMipmaps;
import github.micheanl.mcgltf.resources.Identifiers;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.ToDoubleFunction;
import net.minecraft.client.Minecraft;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.GsonHelper;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4d;
import org.joml.Matrix4dc;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Quaternionf;
import org.joml.Vector3f;

public final class Appearances<T> implements AutoCloseable {
    public enum Result { ABSENT, ATTACHED, REPLACED }

    private record Mount<T>(String source, String view, String socket, int pivot, int alternate, ToDoubleFunction<T> input) {
        static <T> Mount<T> bind(Model model, JsonObject description, Map<String, Integer> sockets,
                                 Function<String, ToDoubleFunction<T>> inputs) {
            if (!description.has("mount")) return null;
            var mount = description.getAsJsonObject("mount");
            int pivot = pivot(model, mount, sockets, "pivot");
            int alternate = pivot(model, mount, sockets, "alternate");
            ToDoubleFunction<T> input = null;
            if (alternate >= 0) {
                String name = Motion.required(mount, "input").getAsString();
                input = inputs.apply(name);
                if (input == null || pivot < 0) throw new IllegalArgumentException("Invalid mount transition " + name);
            }
            boolean external = mount.has("source") || mount.has("socket") || mount.has("view");
            if (!external && pivot < 0) throw new IllegalArgumentException("Missing mount source or pivot");
            return new Mount<>(external ? Motion.required(mount, "source").getAsString() : null,
                    external ? Motion.required(mount, "view").getAsString() : null,
                    external ? Motion.required(mount, "socket").getAsString() : null, pivot, alternate, input);
        }

        private static int pivot(Model model, JsonObject mount, Map<String, Integer> sockets, String key) {
            if (!mount.has(key)) return -1;
            var value = mount.get(key);
            var target = value.getAsJsonPrimitive().isString() ? sockets.get(value.getAsString()) : null;
            return target == null ? Sockets.node(model, value) : target;
        }

        Matrix4f alignment(ModelInstance instance, T state) {
            var start = instance.nodeTransform(pivot, new Matrix4f());
            if (alternate < 0) return start;
            float progress = (float) Math.clamp(input.applyAsDouble(state), 0, 1);
            if (!Float.isFinite(progress)) throw new IllegalArgumentException("Invalid mount progress");
            if (progress == 0) return start;
            var end = instance.nodeTransform(alternate, new Matrix4f());
            if (progress == 1) return end;
            if (!(start.determinant3x3() > 0) || !(end.determinant3x3() > 0)) {
                throw new IllegalArgumentException("Expected right-handed pivots for a blended mount");
            }
            var translation = start.getTranslation(new Vector3f()).lerp(end.getTranslation(new Vector3f()), progress);
            var scale = start.getScale(new Vector3f()).lerp(end.getScale(new Vector3f()), progress);
            var rotation = start.getUnnormalizedRotation(new Quaternionf()).normalize()
                    .slerp(end.getUnnormalizedRotation(new Quaternionf()).normalize(), progress);
            return start.translationRotateScale(translation, rotation, scale);
        }
    }

    @FunctionalInterface
    public interface Placement<T> {
        void apply(T state, ModelInstance instance, RenderContext context);
    }

    @FunctionalInterface
    public interface Animator<T> {
        boolean apply(T state, Pose pose);
    }

    @FunctionalInterface
    public interface Factory<T> {
        Animator<T> bind(Model model, JsonObject description);
    }

    public static final class Layer {
        private final ModelLibrary.Actor actor;
        private final Matrix4f transform;
        private final Result result;
        private final Scene.Subject subject;
        private final WorldSpace parentSpace;
        private final Socket anchor;
        private final Appearances<?> library;
        private final float lightScale;
        private final Map<String, Integer> names;
        private final long frame;
        private final long revision;

        private Layer(ModelLibrary.Actor actor, Matrix4f transform, Result result, Scene.Subject subject, WorldSpace parent, Socket anchor,
                      Appearances<?> library, Map<String, Integer> names, float lightScale) {
            this.subject = subject;
            parentSpace = parent;
            this.anchor = anchor;
            this.library = library;
            this.lightScale = lightScale;
            this.names = names;
            this.actor = actor;
            this.transform = transform;
            this.result = result;
            frame = TextureResources.frame();
            revision = actor.instance().revision;
        }

        public ModelInstance instance() { return actor.instance(); }
        public Result result() { return result; }
        public Map<String, Integer> sockets() { return names; }
        public Scene.Subject subject() { return subject; }

        public boolean local(String name, Matrix4f destination) {
            if (!current()) return false;
            var target = names.get(name);
            int node = target != null ? target : actor.model().rig().find(name).orElse(-1);
            if (node < 0 || !instance().isVisible(node)) return false;
            instance().nodeTransform(node, destination).mulLocal(transform);
            return true;
        }

        public boolean locate(String name, Matrix4d destination) {
            if (!current() || subject.space() == null) return false;
            var target = names.get(name);
            int node = target != null ? target : actor.model().rig().find(name).orElse(-1);
            if (node < 0 || !instance().isVisible(node)) return false;
            subject.space().matrix(destination).mul(instance().nodeTransform(node, new Matrix4f()));
            return true;
        }

        public boolean current() {
            var instance = actor.instance();
            return frame == TextureResources.frame() && !instance.isClosed() && instance.revision == revision;
        }

        public boolean ready(RenderContext context) {
            return current() && (anchor == null || context.poses().last().pose().determinant3x3() != 0);
        }

        public void submit(RenderContext context, Runnable attachments) {
            submit(context, null, attachments == null ? null : space -> attachments.run());
        }

        public void submit(RenderContext context, WorldSpace parent, Consumer<WorldSpace> attachments) {
            submit(context, parent, attachments, null);
        }

        private Result submit(RenderContext context, WorldSpace parent, Consumer<WorldSpace> attachments, Batches batches) {
            if (!ready(context)) return Result.ABSENT;
            var poses = context.poses();
            poses.pushPose();
            try {
                if (anchor != null) {
                    var local = poses.last().pose().invertAffine(new Matrix4f()).mul(anchor.view(new Matrix4f()));
                    if (!local.isFinite()) return Result.ABSENT;
                    poses.mulPose(local);
                }
                poses.mulPose(transform);
                var space = parent == null || parent == parentSpace || anchor != null ? subject.space() : parent.child(transform);
                library.lighting(actor, space, lightScale);
                if (batches == null || anchor != null || attachments != null || !batches.collect(actor, context, space, subject, result)) {
                    actor.render(context, space, subject, result, names);
                }
                library.sockets.capture(subject.owner(), subject.view(), instance(), names, poses.last().pose(),
                        space == null ? null : space.transform());
                if (attachments != null) attachments.accept(space);
                return result;
            } finally {
                poses.popPose();
            }
        }
    }

    private static final List<Appearances<?>> ACTIVE = new CopyOnWriteArrayList<>();
    private static final Duration IDLE = Duration.ofSeconds(30);
    private static final AtomicBoolean INVALIDATED = new AtomicBoolean();

    private final String folder;
    private final Function<String, ToDoubleFunction<T>> inputs;
    private final Factory<T> factory;
    private final Map<String, Optional<Profile>> profiles = new HashMap<>();
    private final Map<String, Throwable> failures = new HashMap<>();
    private final ModelLibrary models;
    private final Sockets sockets = new Sockets();
    private final Map<ModelInstance, Lighting> lights = new IdentityHashMap<>();
    private long lastSweep;
    private boolean closed;

    public Appearances(String folder, Function<String, ToDoubleFunction<T>> inputs) {
        this(folder, inputs, null);
    }

    public Appearances(String folder, Function<String, ToDoubleFunction<T>> inputs, Factory<T> factory) {
        this.factory = factory;
        this.folder = Objects.requireNonNull(folder);
        this.inputs = Objects.requireNonNull(inputs);
        models = new ModelLibrary(id -> ModelResources.load(resources(), id), ForkJoinPool.commonPool());
        ACTIVE.add(this);
    }

    private static ResourceManager resources() {
        return Minecraft.getInstance().getResourceManager();
    }

    public Optional<Throwable> failure(String id) {
        return Optional.ofNullable(failures.get(id));
    }

    static Optional<Socket> find(String source, Object owner, String view, String name) {
        for (var library : ACTIVE) {
            if (!library.folder.equals(source)) continue;
            var socket = library.socket(owner, view, name);
            if (socket.isPresent()) return socket;
        }
        return Optional.empty();
    }

    public Optional<Socket> socket(Object owner, String view, String name) {
        return sockets.get(owner, view, name);
    }

    public Optional<PoseSnapshot> snapshot(Object owner, String view) {
        return sockets.snapshot(owner, view);
    }

    public boolean contains(String id, String view) {
        return profile(id, view) != null;
    }

    public boolean hasView(String id, String view) {
        var profile = profile(id, view);
        return profile != null && profile != profiles.get(id).orElse(null);
    }

    public boolean usesSkeleton(String id, String view, String source) {
        var selected = profile(id, view);
        return selected != null && selected.skeleton.equals(source);
    }

    public Optional<Layer> prepare(String id, String view, Object owner, T state) {
        return prepare(id, view, owner, state, null);
    }

    public Optional<Layer> prepare(String id, String view, Object owner, T state, WorldSpace parent) {
        var base = profile(id, view);
        if (base == null) return Optional.empty();
        var profile = base;
        if (!base.levels.isEmpty() && parent != null && parent.active()) {
            var world = parent.transform();
            var eye = Visibility.eye(Minecraft.getInstance());
            profile = base.at(eye.distanceToSqr(world.m30(), world.m31(), world.m32()), world);
        }
        var layer = profile.acquire(id, view, owner, state, parent);
        if (layer == null && profile != base) layer = base.acquire(id, view, owner, state, parent);
        return Optional.ofNullable(layer);
    }

    public Result render(String id, String view, Object owner, T state, RenderContext context, Placement<T> placement) {
        return render(id, view, owner, state, context, placement, null);
    }

    public Result render(String id, String view, Object owner, T state, RenderContext context, Placement<T> placement,
                         WorldSpace parent) {
        var layer = prepare(id, view, owner, state, parent).orElse(null);
        if (layer == null) return Result.ABSENT;
        if (placement == null) return layer.submit(context, parent, null, null);
        var poses = context.poses();
        poses.pushPose();
        try {
            var inverse = parent == null ? null : poses.last().pose().invertAffine(new Matrix4f());
            placement.apply(state, layer.instance(), context);
            if (inverse != null && !inverse.isFinite()) return Result.ABSENT;
            var space = inverse == null ? null : parent.child(inverse.mul(poses.last().pose()));
            return layer.submit(context, space, null, null);
        } finally {
            poses.popPose();
        }
    }

    public Result renderWorld(String id, String view, Object owner, T state, RenderContext context,
                              Level level, Vec3 origin, Matrix4fc local) {
        return renderWorld(id, view, owner, state, context, level, origin, local, null);
    }

    public Result renderWorld(String id, String view, Object owner, T state, RenderContext context,
                              Level level, Vec3 origin, Matrix4fc local, Batches batches) {
        var space = level == null ? null : WorldSpace.at(level, origin, local);
        var layer = prepare(id, view, owner, state, space).orElse(null);
        if (layer == null) return Result.ABSENT;
        var poses = context.poses();
        poses.pushPose();
        try {
            poses.mulPose(local instanceof Matrix4f matrix ? matrix : new Matrix4f(local));
            return layer.submit(context, space, null, batches);
        } finally {
            poses.popPose();
        }
    }

    private void lighting(ModelLibrary.Actor actor, WorldSpace space, float scale) {
        var instance = actor.instance();
        if (space != null && scale > 0 && !actor.model().lights().isEmpty()) {
            var lighting = lights.computeIfAbsent(instance, key -> new Lighting());
            lighting.publish(instance, space.level(), space.transform(), scale);
        } else if (!lights.isEmpty()) {
            var previous = lights.remove(instance);
            if (previous != null) previous.close();
        }
    }

    private static final class Lighting {
        private Level level;
        private ModelInstance instance;
        private long frame;
        private float scale;
        private WorldLighting.Sources sources;

        void publish(ModelInstance model, Level level, Matrix4dc transform, float scale) {
            this.scale = scale;
            frame = TextureResources.frame();
            if (this.level != level || instance != model) {
                close();
                instance = model;
                this.level = level;
                sources = WorldLighting.attach(level, model, transform, light -> light.intensity() * (double) this.scale)
                        .orElse(null);
            } else if (sources != null) {
                sources.update(transform);
            }
        }

        void close() {
            if (sources != null) sources.close();
            sources = null;
            level = null;
            instance = null;
        }
    }

    private Profile profile(String id, String view) {
        if (closed) throw new IllegalStateException("Appearance library is closed");
        if (INVALIDATED.get()) {
            Recording.fallback(folder, id, view, Recording.Outcome.LOADING);
            return null;
        }
        var base = profiles.computeIfAbsent(id, this::read).orElse(null);
        var selected = base == null || base.views.isEmpty() ? base : base.views.get(view);
        if (selected == null) Recording.fallback(folder, id, view,
                failures.containsKey(id) ? Recording.Outcome.FAILED : Recording.Outcome.MISSING);
        return selected;
    }

    private Optional<Profile> read(String id) {
        try {
            var key = Identifiers.parse(id);
            var location = Identifiers.parse(key.getNamespace() + ":" + Bootstrap.NAMESPACE + "/"
                    + folder + "/" + key.getPath() + ".json");
            var resource = resources().getResource(location);
            if (resource.isEmpty()) return Optional.empty();
            try (var stream = resource.get().openAsReader()) {
                var json = GsonHelper.parse(stream);
                return Optional.of(new Profile(json, 0));
            }
        } catch (IOException | RuntimeException e) {
            failures.put(id, e);
            return Optional.empty();
        }
    }

    private static JsonObject inherit(JsonObject base, JsonObject fields, String group) {
        var merged = new JsonObject();
        for (var entry : base.entrySet()) {
            if (!entry.getKey().equals(group)) merged.add(entry.getKey(), entry.getValue());
        }
        for (var entry : fields.entrySet()) {
            String key = entry.getKey();
            if (key.equals("views") || key.equals("levels") && group.equals("levels")) {
                throw new IllegalArgumentException("Nested appearance group " + key);
            }
            merged.add(key, entry.getValue());
        }
        return merged;
    }

    private final class Profile {
        private final String modelId;
        private final int scene;
        private final String variant;
        private final ShaderFormat format;
        private final int colorSet;
        private final Result result;
        private final float lightScale;
        private final Matrix4f transform = new Matrix4f();
        private final JsonObject description;
        private Animator<T> animator;
        private final Map<String, Object> slots = new HashMap<>();
        private final Map<String, Profile> views = new HashMap<>();
        private Model bound;
        private Motion.Program<T> motion;
        private Mount<T> mount;
        private Map<String, Integer> sockets;
        private Map<Integer, String> shaderTextures = Map.of();
        private int material;

        private final double distanceSquared;
        private final float deviation;
        private final float shadowError;
        private final String skeleton;
        private final List<Profile> levels = new ArrayList<>();
        private boolean invalid;

        Profile(JsonObject json, double distanceSquared) {
            this.distanceSquared = distanceSquared;
            this.description = json;
            deviation = GsonHelper.getAsFloat(json, "deviation", -1);
            shadowError = GsonHelper.getAsFloat(json, "shadow_texels", 0);
            if (!Float.isFinite(deviation) || (deviation < 0 && json.has("deviation"))
                    || !Float.isFinite(shadowError) || shadowError < 0) {
                throw new IllegalArgumentException("Invalid mesh deviation or shadow texel budget");
            }
            skeleton = GsonHelper.getAsString(json, "skeleton", "");
            if (json.has("views")) {
                for (var entry : json.getAsJsonObject("views").entrySet()) {
                    var view = inherit(json, entry.getValue().getAsJsonObject(), "views");
                    views.put(entry.getKey(), new Profile(view, 0));
                }
            }
            if (views.isEmpty() && json.has("levels")) {
                double last = 0;
                for (var element : json.getAsJsonArray("levels")) {
                    var level = element.getAsJsonObject();
                    double distance = Motion.required(level, "distance").getAsDouble();
                    double squared = distance * distance;
                    if (!(distance > last) || !Double.isFinite(squared)) {
                        throw new IllegalArgumentException("Expected increasing, positive LOD distances");
                    }
                    levels.add(new Profile(inherit(json, level, "levels"), squared));
                    last = distance;
                }
            }
            modelId = views.isEmpty() ? Identifiers.parse(Motion.required(json, "model").getAsString()).toString() : "";
            scene = json.has("scene") ? json.get("scene").getAsInt() : -1;
            if (scene < -1) throw new IllegalArgumentException("Invalid glTF scene");
            variant = json.has("variant") ? json.get("variant").getAsString() : "";
            format = json.has("shader_format") ? ShaderFormat.parse(json.get("shader_format").getAsString()) : null;
            colorSet = json.has("color_set") ? json.get("color_set").getAsInt() : 0;
            result = json.has("replace") && json.get("replace").getAsBoolean() ? Result.REPLACED : Result.ATTACHED;
            lightScale = json.has("world_light_scale") ? json.get("world_light_scale").getAsFloat() : 0;
            if (!Float.isFinite(lightScale) || lightScale < 0) throw new IllegalArgumentException("Invalid world light scale");
            if (json.has("translation")) transform.translate(Motion.vector(json.get("translation")));
            if (json.has("rotation")) {
                var angles = Motion.vector(json.get("rotation")).mul((float) Math.toRadians(1));
                transform.rotateXYZ(angles.x, angles.y, angles.z);
            }
            if (json.has("scale")) transform.scale(Motion.vector(json.get("scale")));
            if (!transform.isFinite()) throw new IllegalArgumentException("Invalid view transform");
        }

        private Profile at(double squared, Matrix4dc world) {
            boolean shadowPass = ShaderPacks.shadowPass();
            if (shadowPass && shadowError == 0 && !levels.isEmpty()) return levels.getLast();
            boolean shadow = shadowError > 0 && shadowPass;
            for (int i = levels.size() - 1; i >= 0; i--) {
                var level = levels.get(i);
                if (shadow && level.deviation >= 0) {
                    double density = ShaderPacks.shadowDensity(world, level.transform);
                    if (density > 0 && density * level.deviation <= shadowError) return level;
                } else if (level.distanceSquared <= squared) return level;
            }
            return this;
        }

        Layer acquire(String id, String view, Object owner, T state, WorldSpace parent) {
            if (invalid) {
                Recording.fallback(folder, id, view, Recording.Outcome.FAILED);
                return null;
            }
            try {
                var actor = models.acquire(owner, slots.computeIfAbsent(view, key -> new Object()), modelId, scene).orElse(null);
                if (actor == null) {
                    models.failure(modelId).ifPresent(error -> {
                        invalid = true;
                        failures.put(id, error);
                    });
                    if (!invalid && scene >= 0 && models.sceneCount(modelId) > 0 && scene >= models.sceneCount(modelId)) {
                        invalid = true;
                        failures.put(id, new IllegalArgumentException("Unknown glTF scene " + scene));
                    }
                    Recording.fallback(folder, id, view, invalid ? Recording.Outcome.FAILED : Recording.Outcome.LOADING);
                    return null;
                }
                if (actor.model() != bound) bind(actor.model());
                var anchor = mount == null || mount.source == null || parent == null ? null
                        : Scene.socket(mount.source, owner, mount.view, mount.socket).orElse(null);
                var origin = anchor == null ? parent : parent.anchor(anchor);
                var space = origin != null && origin.active() ? origin.child(transform) : null;
                var subject = new Scene.Subject(folder, id, view, owner, space);
                if (!prepare(actor, state, subject)) {
                    Recording.fallback(folder, id, view, Recording.Outcome.REJECTED);
                    return null;
                }
                var placement = transform;
                if (mount != null && mount.pivot >= 0) {
                    var pivot = mount.alignment(actor.instance(), state);
                    if (pivot.determinant3x3() == 0) {
                        Recording.fallback(folder, id, view, Recording.Outcome.REJECTED);
                        return null;
                    }
                    pivot.invertAffine();
                    placement = transform.mul(pivot, new Matrix4f());
                    if (space != null) subject = new Scene.Subject(folder, id, view, owner, space.child(pivot));
                }
                failures.remove(id);
                return new Layer(actor, placement, result, subject, parent, anchor, Appearances.this, sockets, lightScale);
            } catch (IllegalArgumentException | IllegalStateException | IndexOutOfBoundsException
                     | UnsupportedOperationException | ClassCastException e) {
                invalid = bound == null;
                failures.put(id, e);
                Recording.fallback(folder, id, view, Recording.Outcome.FAILED);
                return null;
            }
        }

        private void bind(Model model) {
            bound = null;
            int index = variant.isEmpty() ? -1 : model.variants().indexOf(variant);
            if (index < 0 && !variant.isEmpty()) throw new IllegalArgumentException("Unknown variant " + variant);
            motion = new Motion.Program<>(model, description, inputs);
            if (description.has("shader_textures")) {
                var textures = new HashMap<Integer, String>();
                for (var entry : description.getAsJsonObject("shader_textures").entrySet()) {
                    var name = entry.getKey();
                    int materialIndex = model.materials().indexOf(name);
                    if (materialIndex < 0 || materialIndex != model.materials().lastIndexOf(name)) {
                        throw new IllegalArgumentException("Missing or ambiguous material " + name);
                    }
                    var texture = Identifiers.parse(entry.getValue().getAsString());
                    if (resources().getResource(texture).isPresent()) textures.put(materialIndex, texture.toString());
                }
                shaderTextures = Map.copyOf(textures);
            }
            sockets = Sockets.bind(model, description);
            mount = Mount.bind(model, description, sockets, inputs);
            if (factory != null) animator = factory.bind(model, description);
            material = index;
            bound = model;
        }

        private boolean prepare(ModelLibrary.Actor actor, T state, Scene.Subject subject) {
            var pose = actor.pose().clear();
            Scene.apply(Scene.Stage.BASE, subject, pose);
            if (animator != null && !animator.apply(state, pose)) return false;
            Scene.apply(Scene.Stage.MOVEMENT, subject, pose);
            motion.animate(actor, subject, state);
            Scene.apply(Scene.Stage.EQUIPMENT, subject, pose);
            Scene.apply(Scene.Stage.CINEMATIC, subject, pose);
            if (!motion.constrain(subject, pose, state)) return false;
            Scene.apply(Scene.Stage.CONSTRAINTS, subject, pose);
            Scene.apply(Scene.Stage.SECONDARY, subject, pose);
            actor.commit();
            actor.instance().selectVariant(material);
            actor.instance().selectColors(colorSet);
            actor.instance().shaderTextures(shaderTextures);
            if (format != null) actor.shaderFormat(format);
            return true;
        }
    }

    public static void invalidate() {
        INVALIDATED.set(true);
    }

    static void beginFrame() {
        boolean reloading = INVALIDATED.getAndSet(false);
        if (reloading || !ShaderPacks.active()) SceneBuffers.release();
        if (ACTIVE.isEmpty()) return;
        long now = System.nanoTime();
        long frame = TextureResources.frame();
        for (var library : ACTIVE) {
            if (reloading) {
                library.clear();
                continue;
            }
            library.sockets.beginFrame(frame);
            if (!library.lights.isEmpty()) {
                library.lights.entrySet().removeIf(entry -> {
                    var light = entry.getValue();
                    if (light.instance != null && light.frame + 1 >= frame && !light.instance.isClosed()) return false;
                    light.close();
                    return true;
                });
            }
            if (now - library.lastSweep > IDLE.toNanos()) {
                library.models.expire(IDLE);
                library.lastSweep = now;
            }
        }
    }

    public static void release() {
        try {
            MaterialMipmaps.release();
            WorldMaterials.release();
            PunctualLights.release(ACTIVE, Appearances::close);
        } finally {
            Recording.release();
        }
    }

    private void clear() {
        sockets.clear();
        lights.values().forEach(Lighting::close);
        lights.clear();
        models.clear();
        profiles.clear();
        failures.clear();
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        ACTIVE.remove(this);
        clear();
        models.close();
    }
}
