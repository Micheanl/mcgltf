package github.micheanl.mcgltf;

import java.io.IOException;
import java.time.Duration;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;

public final class ModelLibrary implements AutoCloseable {
    @FunctionalInterface
    public interface Loader {
        Model load(String id) throws IOException;
    }

    public static final class Actor {
        private final Asset asset;
        private final ModelInstance instance;
        private final Pose pose;
        private ShaderFormat format;
        private long lastUse;

        private Actor(Asset asset, ModelInstance instance) {
            this.asset = asset;
            this.instance = instance;
            pose = new Pose(instance.model(), true);
        }

        public ModelInstance instance() { return instance; }
        public Pose pose() { return pose; }
        public void commit() { instance.commit(pose); }
        public Model model() { return instance.model(); }

        public void shaderFormat(ShaderFormat format) { this.format = Objects.requireNonNull(format); }

        public ModelRenderer renderer() {
            instance.requireOpen();
            var selected = format == null ? ShaderPacks.format() : format;
            return asset.renderers.computeIfAbsent(selected, value -> new ModelRenderer(model(), value));
        }

        public void render(RenderContext context) {
            renderer().render(instance, context);
        }

        public void render(RenderContext context, WorldSpace space) {
            if (space == null) render(context);
            else space.render(renderer(), instance, context);
        }

        public void render(RenderContext context, WorldSpace space, Scene.Subject subject, Appearances.Result mode,
                           Map<String, Integer> sockets) {
            var previous = Recording.enter(subject.source(), subject.asset(), subject.view(), mode, subject.owner(), sockets, space);
            try {
                render(context, space);
            } finally {
                Recording.leave(previous);
            }
        }
    }

    private record Slot(Object owner, Object view) {
        @Override
        public int hashCode() {
            return 31 * System.identityHashCode(owner) + System.identityHashCode(view);
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Slot slot && slot.owner == owner && slot.view == view;
        }
    }

    private static final class Asset implements AutoCloseable {
        private final CompletableFuture<Model> loading;
        private final Map<Slot, Actor> actors = new HashMap<>();
        private final Map<ShaderFormat, ModelRenderer> renderers = new EnumMap<>(ShaderFormat.class);
        private long lastUse;
        private Throwable failure;

        Asset(String id, Loader loader, Executor executor) {
            loading = CompletableFuture.supplyAsync(() -> {
                try {
                    return loader.load(id);
                } catch (IOException e) {
                    throw new CompletionException(e);
                }
            }, executor);
        }

        Actor acquire(Slot owner, int scene) {
            lastUse = System.nanoTime();
            if (failure != null) return null;
            var actor = actors.get(owner);
            if (actor == null || actor.instance.isClosed()
                    || actor.instance.scene() != (scene < 0 ? actor.model().defaultScene() : scene)) {
                Model model;
                try {
                    model = loading.getNow(null);
                } catch (CompletionException e) {
                    failure = e.getCause();
                    return null;
                }
                if (model == null) return null;
                int selected = scene == -1 ? model.defaultScene() : scene;
                if (selected < 0 || selected >= model.scenes().size()) return null;
                Actor next;
                try {
                    next = new Actor(this, model.instantiate(selected));
                } catch (IllegalStateException e) {
                    failure = e;
                    return null;
                }
                if (actor != null) actor.instance.close();
                actor = next;
                actors.put(owner, actor);
            }
            actor.lastUse = lastUse;
            return actor;
        }

        @Override
        public void close() {
            try {
                PunctualLights.release(actors.values(), actor -> actor.instance.close());
            } finally {
                actors.clear();
                try {
                    PunctualLights.release(renderers.values(), ModelRenderer::close);
                } finally {
                    renderers.clear();
                    loading.thenAccept(Model::close);
                }
            }
        }
    }

    private final Map<String, Asset> assets = new HashMap<>();
    private final Loader loader;
    private final Executor executor;
    private boolean closed;

    public ModelLibrary(Loader loader, Executor executor) {
        this.loader = Objects.requireNonNull(loader);
        this.executor = Objects.requireNonNull(executor);
    }

    public Optional<Actor> acquire(Object owner, String id, int scene) {
        return acquire(owner, this, id, scene);
    }

    public Optional<Actor> acquire(Object owner, Object view, String id, int scene) {
        if (closed) throw new IllegalStateException("Model library is closed");
        Objects.requireNonNull(owner);
        Objects.requireNonNull(view);
        if (scene < -1) throw new IllegalArgumentException("Invalid glTF scene");
        if (id.isBlank()) return Optional.empty();
        var asset = assets.computeIfAbsent(id, name -> new Asset(name, loader, executor));
        return Optional.ofNullable(asset.acquire(new Slot(owner, view), scene));
    }

    public int sceneCount(String id) {
        var asset = assets.get(id);
        if (asset == null || !asset.loading.isDone() || asset.loading.isCompletedExceptionally()) return 0;
        return asset.loading.join().scenes().size();
    }

    public Optional<Throwable> failure(String id) {
        var asset = assets.get(id);
        return asset == null ? Optional.empty() : Optional.ofNullable(asset.failure);
    }

    public void release(Collection<?> owners) {
        if (owners.isEmpty()) return;
        var removed = Collections.newSetFromMap(new IdentityHashMap<Object, Boolean>());
        removed.addAll(owners);
        for (var asset : assets.values()) {
            asset.actors.entrySet().removeIf(entry -> {
                if (!removed.contains(entry.getKey().owner())) return false;
                entry.getValue().instance.close();
                return true;
            });
        }
    }

    public void invalidate(String id) {
        var asset = assets.remove(id);
        if (asset != null) asset.close();
    }

    public void expire(Duration idle) {
        long timeout = idle.toNanos();
        if (timeout < 0) throw new IllegalArgumentException("Expected a nonnegative idle duration");
        long now = System.nanoTime();
        assets.values().removeIf(asset -> {
            if (now - asset.lastUse >= timeout) {
                asset.close();
                return true;
            }
            asset.actors.values().removeIf(actor -> {
                if (now - actor.lastUse < timeout) return false;
                actor.instance.close();
                return true;
            });
            return false;
        });
    }

    public void clear() {
        try {
            PunctualLights.release(assets.values(), Asset::close);
        } finally {
            assets.clear();
        }
    }

    @Override
    public void close() {
        closed = true;
        clear();
    }
}
