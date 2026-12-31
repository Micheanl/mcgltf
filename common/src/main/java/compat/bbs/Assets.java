package github.micheanl.mcgltf.compat.bbs;

import com.google.gson.JsonObject;
import github.micheanl.mcgltf.Bootstrap;
import github.micheanl.mcgltf.Model;
import github.micheanl.mcgltf.ModelLibrary;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ForkJoinPool;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import mchorse.bbs_mod.BBSMod;
import mchorse.bbs_mod.forms.categories.FormCategory;
import mchorse.bbs_mod.forms.forms.BlockForm;
import mchorse.bbs_mod.l10n.L10n;
import mchorse.bbs_mod.l10n.keys.IKey;
import mchorse.bbs_mod.resources.Link;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.util.GsonHelper;

public final class Assets {
    private Assets() {}

    static final IKey TITLE = () -> "glTF";
    static final ModelLibrary MODELS = new ModelLibrary(Assets::load, ForkJoinPool.commonPool());
    private static final Duration IDLE = Duration.ofMinutes(1);

    public static void registerLegacy(List<FormCategory> categories) {
        if (Entrypoints.modern() || BBSMod.getForms().getTypeClass(new Link(Bootstrap.NAMESPACE, "model")) == null) return;
        for (var category : categories) {
            if (category.getForms().stream().anyMatch(BlockForm.class::isInstance)) {
                if (category.getForms().stream().noneMatch(ModelForm.class::isInstance)) populate(category, ModelForm::new);
                return;
            }
        }
    }

    static void populate(FormCategory models, Supplier<ModelForm> factory) {
        models.addForm(factory.get());
        for (var path : files()) {
            var form = factory.get();
            form.file.set(path);
            models.addForm(form);
        }
    }

    static List<String> files() {
        return files(Assets::supported);
    }

    static List<String> timelines() {
        return files(path -> path.toLowerCase(Locale.ROOT).endsWith(".json"));
    }

    private static List<String> files(Predicate<String> filter) {
        return BBSMod.getProvider().getLinksFromPath(Link.assets(""), true).stream()
                .filter(Link::isAssets).map(link -> link.path).filter(filter)
                .distinct().sorted().toList();
    }

    static void translations(L10n l10n) {
        l10n.registerOne(language -> new Link(Bootstrap.NAMESPACE, "strings/" + language + ".json"));
    }

    static boolean supported(String path) {
        var lower = path.toLowerCase(Locale.ROOT);
        return lower.endsWith(".glb") || lower.endsWith(".gltf");
    }

    private static Model load(String name) throws IOException {
        if (!supported(name)) throw new IOException("Unsupported glTF asset " + name);
        try {
            var root = BBSMod.getAssetsFolder().toPath().toRealPath();
            var file = Path.of(name.replace('\\', '/')).normalize();
            return Model.load(read(root, file, 512 << 20),
                    relative -> read(root, file.resolveSibling(relative).normalize(), 256 << 20));
        } catch (InvalidPathException e) {
            throw new IOException("Invalid asset path", e);
        }
    }

    static <T> CompletableFuture<T> timeline(String name, Function<JsonObject, T> parse) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                if (!name.toLowerCase(Locale.ROOT).endsWith(".json")) throw new IOException("Expected a JSON timeline");
                var root = BBSMod.getAssetsFolder().toPath().toRealPath();
                var data = read(root, Path.of(name.replace('\\', '/')).normalize(), 16 << 20);
                var timeline = GsonHelper.parse(StandardCharsets.UTF_8.decode(data).toString());
                return parse.apply(timeline);
            } catch (IOException e) {
                throw new CompletionException(e);
            }
        });
    }

    private static ByteBuffer read(Path root, Path path, int limit) throws IOException {
        if (path.isAbsolute() || path.startsWith("..") || path.toString().contains(":")) {
            throw new IOException("Expected a relative BBS asset path");
        }
        var provider = BBSMod.getProvider();
        var link = Link.assets(path.toString().replace('\\', '/'));
        var file = provider.getFile(link);
        if (file != null && file.isFile() && !file.toPath().toRealPath().startsWith(root)) {
            throw new IOException("Resource is outside the BBS assets folder");
        }
        try (var input = provider.getAsset(link)) {
            if (input instanceof FileInputStream stream) {
                var channel = stream.getChannel();
                long size = channel.size();
                if (size <= 0 || size > limit) throw new IOException("Invalid BBS asset size");
                return channel.map(FileChannel.MapMode.READ_ONLY, 0, size);
            }
            byte[] bytes = input.readNBytes(limit + 1);
            if (bytes.length > limit) throw new IOException("BBS asset exceeds size limit");
            return ByteBuffer.wrap(bytes);
        }
    }

    static void listen() {
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> MODELS.close());
        ClientTickEvents.END_CLIENT_TICK.register(client -> MODELS.expire(IDLE));
    }
}
