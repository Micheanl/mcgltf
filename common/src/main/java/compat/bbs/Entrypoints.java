package github.micheanl.mcgltf.compat.bbs;

import github.micheanl.mcgltf.Bootstrap;
import mchorse.bbs_mod.BBSMod;
import mchorse.bbs_mod.BBSModClient;
import mchorse.bbs_mod.forms.FormUtilsClient;
import mchorse.bbs_mod.resources.Link;
import mchorse.bbs_mod.resources.packs.InternalAssetsSourcePack;
import mchorse.bbs_mod.ui.forms.editors.UIFormEditor;
import net.fabricmc.api.EnvType;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.LanguageAdapter;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.SemanticVersion;

public final class Entrypoints implements LanguageAdapter {
    static boolean modern() {
        return atLeast(6);
    }

    static boolean atLeast(int minor) {
        var version = FabricLoader.getInstance().getModContainer("bbs").orElseThrow().getMetadata().getVersion();
        return version instanceof SemanticVersion sem && (sem.getVersionComponent(0) > 2
                || sem.getVersionComponent(0) == 2 && sem.getVersionComponent(1) >= minor);
    }

    public static void connect() {
        if (modern()) {
            Forms.connect();
        } else {
            Client.install(true);
        }
    }

    @Override
    public <T> T create(ModContainer mod, String value, Class<T> type) {
        if (!modern()) return type.cast(new Legacy(value));
        return switch (value) {
            case "forms" -> type.cast(new Forms());
            case "studio" -> type.cast(new Studio());
            default -> throw new IllegalArgumentException("Unknown BBS entry point " + value);
        };
    }

    public static final class Legacy implements mchorse.bbs_mod.events.BBSAddonMod {
        private final boolean common;

        Legacy(String value) {
            common = value.equals("forms");
            if (common && FabricLoader.getInstance().getEnvironmentType() == EnvType.CLIENT) {
                Client.install(false);
            }
        }

        @mchorse.bbs_mod.events.Subscribe
        public void registerAssets(mchorse.bbs_mod.events.register.RegisterSourcePacksEvent event) {
            if (common) event.provider.register(new InternalAssetsSourcePack(Bootstrap.NAMESPACE,
                    "assets/" + Bootstrap.NAMESPACE + "/assets", Legacy.class));
        }

        @mchorse.bbs_mod.events.Subscribe
        public void registerTranslations(mchorse.bbs_mod.events.register.RegisterL10nEvent event) {
            if (!common) return;
            Assets.translations(event.l10n);
            if (!event.l10n.getStrings().isEmpty()) event.l10n.reload();
        }
    }

    private static final class Client {
        static void install(boolean connector) {
            Assets.listen();
            ClientLifecycleEvents.CLIENT_STARTED.register(client -> {
                if (connector) {
                    BBSMod.getProvider().register(new InternalAssetsSourcePack(Bootstrap.NAMESPACE,
                            "assets/" + Bootstrap.NAMESPACE + "/assets", Client.class));
                    Assets.translations(BBSModClient.getL10n());
                    BBSModClient.getL10n().reload();
                }
                BBSMod.getForms().register(new Link(Bootstrap.NAMESPACE, "model"), ModelForm.class);
                FormUtilsClient.register(ModelForm.class, ModelView<ModelForm>::new);
                UIFormEditor.register(ModelForm.class, Editor::new);
                var categories = BBSModClient.getFormCategories();
                Assets.registerLegacy(categories.getAllCategories());
                categories.markDirty();
            });
        }
    }
}
