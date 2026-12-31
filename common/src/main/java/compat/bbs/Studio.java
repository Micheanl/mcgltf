package github.micheanl.mcgltf.compat.bbs;

import com.mojang.blaze3d.vertex.PoseStack;
import github.micheanl.mcgltf.Bootstrap;
import java.util.List;
import mchorse.bbs_mod.api.BBSAddonMod;
import mchorse.bbs_mod.api.BBSApi;
import mchorse.bbs_mod.api.Subscribe;
import mchorse.bbs_mod.api.client.events.BBSClientReadyEvent;
import mchorse.bbs_mod.api.client.events.FilmEvents;
import mchorse.bbs_mod.api.client.events.FormPoseEvents;
import mchorse.bbs_mod.api.client.events.RegisterFormEditorsEvent;
import mchorse.bbs_mod.api.client.events.RegisterFormRenderersEvent;
import mchorse.bbs_mod.api.client.events.RegisterFormSectionsEvent;
import mchorse.bbs_mod.api.client.events.RegisterL10nEvent;
import mchorse.bbs_mod.cubic.IBoneHierarchy;
import mchorse.bbs_mod.forms.FormCategories;
import mchorse.bbs_mod.forms.categories.FormCategory;
import mchorse.bbs_mod.forms.entities.IEntity;
import mchorse.bbs_mod.forms.renderers.utils.MatrixCache;
import mchorse.bbs_mod.forms.sections.FormSection;
import mchorse.bbs_mod.ui.utils.icons.Icons;

public final class Studio implements BBSAddonMod {
    @Subscribe
    public void registerTranslations(RegisterL10nEvent event) {
        Assets.translations(event.l10n);
    }

    @Subscribe
    public void registerRenderers(RegisterFormRenderersEvent event) {
        event.register(ModelForm.Tracked.class, View::new);
    }

    @Subscribe
    public void registerEditors(RegisterFormEditorsEvent event) {
        event.register(ModelForm.Tracked.class, Editor::new);
    }

    @Subscribe
    public void registerSections(RegisterFormSectionsEvent event) {
        event.register(Models::new);
    }

    @Subscribe
    public void onReady(BBSClientReadyEvent event) {
        Assets.listen();
        FilmEvents.SHUTDOWN.register(controller -> Assets.MODELS.release(controller.getEntities().values()));
    }

    private static final class View extends ModelView<ModelForm.Tracked> {
        private Bones source;
        private IBoneHierarchy hierarchy;

        View(ModelForm.Tracked form) {
            super(form);
        }

        @Override
        public void collectMatrices(IEntity entity, PoseStack stack, MatrixCache matrices, String prefix, float transition) {
            if (BBSApi.isAtLeast(2)) {
                FormPoseEvents.PARENT_FRAME.invoker().capture(form, entity, stack.last().pose(), prefix, transition);
            }
            super.collectMatrices(entity, stack, matrices, prefix, transition);
        }

        @Override
        public IBoneHierarchy getBoneHierarchy() {
            var current = bones();
            if (current != source) {
                source = current;
                hierarchy = current == null ? null : new Bones.Hierarchy(current);
            }
            return hierarchy;
        }
    }

    private static final class Models extends FormSection {
        private final FormCategory models;

        Models(FormCategories parent) {
            super(parent);
            models = new FormCategory(Assets.TITLE, parent.preferences.visible(Bootstrap.NAMESPACE)).icon(Icons.SHAPES);
        }

        @Override
        public void initiate() {
            models.clearForms();
            Assets.populate(models, ModelForm.Tracked::new);
        }

        @Override
        public List<FormCategory> getCategories() { return List.of(models); }
    }
}
