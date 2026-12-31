package github.micheanl.mcgltf.compat.bbs;

import github.micheanl.mcgltf.Model;
import github.micheanl.mcgltf.Pose;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import mchorse.bbs_mod.BBSMod;
import mchorse.bbs_mod.forms.FormUtilsClient;
import mchorse.bbs_mod.l10n.L10n;
import mchorse.bbs_mod.l10n.keys.IKey;
import mchorse.bbs_mod.settings.values.core.ValueColor;
import mchorse.bbs_mod.settings.values.core.ValueString;
import mchorse.bbs_mod.settings.values.numeric.ValueBoolean;
import mchorse.bbs_mod.settings.values.numeric.ValueFloat;
import mchorse.bbs_mod.ui.UIKeys;
import mchorse.bbs_mod.ui.forms.editors.forms.UIForm;
import mchorse.bbs_mod.ui.forms.editors.panels.UIFormPanel;
import mchorse.bbs_mod.ui.forms.editors.panels.widgets.UIModelPoseEditor;
import mchorse.bbs_mod.ui.framework.UIContext;
import mchorse.bbs_mod.ui.framework.elements.UIElement;
import mchorse.bbs_mod.ui.framework.elements.buttons.UIIcon;
import mchorse.bbs_mod.ui.framework.elements.buttons.UIToggle;
import mchorse.bbs_mod.ui.framework.elements.input.UIColor;
import mchorse.bbs_mod.ui.framework.elements.input.UIPropTransform;
import mchorse.bbs_mod.ui.framework.elements.input.UITrackpad;
import mchorse.bbs_mod.ui.framework.elements.input.text.UITextbox;
import mchorse.bbs_mod.ui.framework.elements.overlay.UIListOverlayPanel;
import mchorse.bbs_mod.ui.framework.elements.overlay.UIOverlay;
import mchorse.bbs_mod.ui.utils.UI;
import mchorse.bbs_mod.ui.utils.UIFileDialogs;
import mchorse.bbs_mod.ui.utils.icons.Icons;
import mchorse.bbs_mod.ui.utils.pose.UIPoseEditor;
import mchorse.bbs_mod.ui.utils.shapes.UIShapeKeys;
import mchorse.bbs_mod.ui.utils.values.UIValues;
import mchorse.bbs_mod.utils.colors.Color;

final class Editor extends UIForm<ModelForm> {
    private final Panel panel;

    Editor() {
        panel = new Panel(this);
        defaultPanel = panel;
        registerPanel(defaultPanel, Assets.TITLE, Icons.SHAPES);
        registerPanel(new Layers(this), label("layers"), Icons.WRENCH);
        registerPanel(new Surfaces(this), label("materials"), Icons.COLOR);
        registerDefaultPanels();
    }

    @Override
    public UIPropTransform getEditableTransform() {
        if (view == panel && panel.poses.isVisible()) return panel.poses.transform;
        return super.getEditableTransform();
    }

    @Override
    public UIPoseEditor getPoseEditor() { return panel.poses; }

    private static IKey label(String id) {
        return L10n.lang("mcgltf.ui.forms.editors.model." + id);
    }

    private abstract static class Controls extends UIFormPanel<ModelForm> {
        final List<Runnable> readers = new ArrayList<>();
        final boolean modern = Entrypoints.modern();
        Bones displayed;

        Controls(Editor editor) { super(editor); }

        final UIElement select(IKey title, Supplier<ValueString> value, Function<Bones, Collection<String>> values) {
            var field = text(value);
            field.tooltip(title);
            var menu = new UIIcon(Icons.LIST, icon -> {
                if (displayed == null) return;
                var target = value.get();
                var source = displayed;
                var names = values.apply(source);
                String reset = resetLabel(names);
                var list = new UIListOverlayPanel(title, picked -> {
                    if (form == null || value.get() != target || displayed != source) return;
                    String name = picked.equals(reset) ? "" : picked;
                    target.set(name);
                    field.setText(name);
                });
                list.addValues(List.of(reset)).addValues(names).setValue(target.get().isEmpty() ? reset : target.get());
                UIOverlay.addOverlay(getContext(), list);
            });
            menu.tooltip(title);
            return UI.row(UI.label(title), field, menu);
        }

        private static String resetLabel(Collection<String> names) {
            String label = UIKeys.GENERAL_NONE.get();
            while (names.contains(label)) label = "[" + label + "]";
            return label;
        }

        final UITrackpad number(IKey title, Supplier<ValueFloat> value) {
            var field = modern ? UIValues.trackpad(value) : new UITrackpad(v -> value.get().set(v.floatValue()));
            readers.add(() -> field.setValue(value.get().get()));
            return field.forcedLabel(title);
        }

        final UIToggle toggle(IKey title, Supplier<ValueBoolean> value) {
            var field = modern ? UIValues.toggle(title, value)
                    : new UIToggle(title, button -> value.get().set(button.getValue()));
            readers.add(() -> field.setValue(value.get().get()));
            return field;
        }

        final UITextbox text(Supplier<ValueString> value) {
            var field = modern ? UIValues.textbox(value) : new UITextbox(v -> value.get().set(v));
            readers.add(() -> field.setText(value.get().get()));
            return field;
        }

        final UIColor color(Supplier<ValueColor> value) {
            var field = modern ? UIValues.color(value) : new UIColor(rgb -> value.get().set(new Color().set(rgb, true)));
            readers.add(() -> field.setColor(value.get().get().getARGBColor()));
            return field.withAlpha();
        }

        @Override
        public void startEdit(ModelForm form) {
            super.startEdit(form);
            displayed = null;
            readers.forEach(Runnable::run);
            bind();
        }

        @Override
        public void render(UIContext context) {
            if (form != null) bind();
            super.render(context);
        }

        final void bind() {
            var renderer = (ModelView<?>) FormUtilsClient.getRenderer(form);
            var bones = renderer.bones();
            if (displayed == bones) return;
            displayed = bones;
            changed(renderer, bones);
        }

        void changed(ModelView<?> renderer, Bones bones) {}
    }

    private static final class Layers extends Controls {
        Layers(Editor editor) {
            super(editor);
            options.add(UI.label(label("layers")),
                    select(label("motion"), () -> form.motion, bones -> Assets.timelines()),
                    UI.label(this::motionStatus),
                    select(label("clip"), () -> form.layer, Bones::clips),
                    select(label("root"), () -> form.layerRoot, Bones::names),
                    UI.row(number(label("weight"), () -> form.layerWeight).limit(0, 1),
                            number(label("seconds"), () -> form.layerOffset)),
                    toggle(label("additive"), () -> form.additive),
                    toggle(label("ping_pong"), () -> form.pingPong));
            if (modern) options.add(toggle(label("tracks"), () -> form.tracks));
            options.add(UI.label(label("speech")),
                    select(label("cues"), () -> form.cues, bones -> Assets.timelines()),
                    select(label("mouth"), () -> form.mouth, Bones::names),
                    number(label("seconds"), () -> form.speechOffset),
                    UI.label(this::speechStatus));
            options.add(UI.label(label("ik")),
                    select(label("end"), () -> form.end, Bones::names),
                    select(UIKeys.CAMERA_PANELS_TARGET, () -> form.goal, Bones::names),
                    number(label("weight"), () -> form.influence).limit(0, 1),
                    UI.label(label("pole")),
                    UI.row(number(() -> "X", () -> form.poleX), number(() -> "Y", () -> form.poleY),
                            number(() -> "Z", () -> form.poleZ)));
        }

        private String motionStatus() {
            if (form == null || form.motion.get().isBlank() || displayed == null) return "";
            return ((ModelView<?>) FormUtilsClient.getRenderer(form)).motionFailed() ? label("motion_invalid").get() : "";
        }

        private String speechStatus() {
            if (form == null || form.cues.get().isBlank() || displayed == null) return "";
            if (displayed.index(form.mouth.get()) < 0) return label("mouth_required").get();
            var renderer = (ModelView<?>) FormUtilsClient.getRenderer(form);
            return renderer.speechFailed() ? label("cues_invalid").get() : "";
        }
    }

    private static final class Surfaces extends Controls {
        private int index;

        Surfaces(Editor editor) {
            super(editor);
            var list = new UIIcon(Icons.LIST, icon -> choose());
            list.tooltip(label("materials"));
            options.add(UI.row(UI.label(this::material), list),
                    toggle(label("old_pbr"), () -> form.oldPbr),
                    UI.row(toggle(label("tint"), () -> slot().tint), color(() -> slot().color)),
                    UI.label(label("emission")),
                    UI.row(color(() -> slot().emission), number(label("strength"), () -> slot().strength).limit(-1, Float.MAX_VALUE)),
                    UI.label(label("inherit")));
            for (var property : Pose.Property.values()) {
                var name = label(property.name().toLowerCase(Locale.ROOT));
                options.add(number(name, () -> slot().properties.get(property)).limit(-1, 1));
            }
        }

        @Override
        public void startEdit(ModelForm form) {
            index = 0;
            super.startEdit(form);
        }

        private Materials.Slot slot() { return form.surfaces.slot(index); }

        private String material() {
            if (displayed == null || index >= displayed.materials().size()) return label("materials").get();
            return displayed.materials().get(index);
        }

        @Override
        void changed(ModelView<?> renderer, Bones bones) {
            if (bones != null && index >= bones.materials().size()) {
                index = 0;
                readers.forEach(Runnable::run);
            }
        }

        private void choose() {
            if (displayed == null) return;
            var source = displayed;
            var selected = form;
            var names = source.materials();
            var menu = new UIListOverlayPanel(label("materials"), name -> {
                if (form != selected || source != displayed) return;
                int next = names.indexOf(name);
                if (next < 0) return;
                index = next;
                readers.forEach(Runnable::run);
                options.resize();
            });
            menu.addValues(names).setValue(material());
            UIOverlay.addOverlay(getContext(), menu);
        }
    }

    private static final class Panel extends Controls {
        private final UIModelPoseEditor poses = new UIModelPoseEditor();
        private final UIShapeKeys shapes = new UIShapeKeys();
        private final UIToggle lens;
        private IKey summary = IKey.EMPTY;
        private String rejectedPath;

        Panel(Editor editor) {
            super(editor);
            var file = text(() -> form.file);
            var reload = new UIIcon(Icons.REFRESH, icon -> Assets.MODELS.invalidate(form.file.get()));
            reload.tooltip(L10n.lang("studio.ui.utility.reload"));
            var scene = new UITrackpad(number -> form.scene.set(number.intValue())).integer().limit(-1, Integer.MAX_VALUE);
            scene.tooltip(label("scene-tooltip"));
            readers.add(() -> scene.setValue(form.scene.get()));
            var files = new UIIcon(Icons.LIST, icon -> files(file));
            files.tooltip(UIKeys.FORMS_EDITOR_MODEL_PICK_MODEL);
            var scenes = new UIIcon(Icons.LIST, icon -> scenes(scene));
            scenes.tooltip(label("scene"));
            options.add(UI.label(UIKeys.FORMS_CATEGORIES_MODELS));
            if (Entrypoints.atLeast(5)) {
                var folder = new UIIcon(Icons.FOLDER, icon -> browse(file));
                folder.tooltip(UIKeys.FORMS_EDITOR_MODEL_PICK_MODEL);
                options.add(UI.row(file, files, folder, reload));
            } else {
                options.add(UI.row(file, files, reload));
            }
            options.add(UI.row(scene.forcedLabel(label("scene")), scenes));
            options.add(UI.label(this::status));
            options.add(UI.label(UIKeys.FORMS_EDITORS_ACTIONS_TITLE),
                    select(UIKeys.FORMS_EDITORS_ACTIONS_ANIMATIONS, () -> form.clip, Bones::clips),
                    select(label("next"), () -> form.next, Bones::clips),
                    number(UIKeys.SNOWSTORM_GENERAL_PARTICLES_BLEND, () -> form.blend).limit(0, 1),
                    UI.row(toggle(label("auto"), () -> form.auto), toggle(UIKeys.FILM_REPLAY_LOOPING, () -> form.loop)),
                    UI.row(number(label("seconds"), () -> form.seconds).tooltip(label("seconds-tooltip")),
                            number(UIKeys.FORMS_EDITORS_ACTIONS_SPEED, () -> form.rate)));
            lens = toggle(UIKeys.CAMERA_PANELS_FOV, () -> form.useLens);
            options.add(select(label("variant"), () -> form.variant, Bones::variants), lens, poses, shapes);
        }

        private String status() {
            if (form == null) return "";
            if (form.file.get().equals(rejectedPath)) return label("outside").get();
            rejectedPath = null;
            if (form.file.get().isBlank()) return "";
            if (Assets.MODELS.failure(form.file.get()).isPresent()) return label("failure").get();
            if (displayed != null) return summary.get();
            int count = Assets.MODELS.sceneCount(form.file.get());
            if (form.scene.get() < -1 || count > 0 && form.scene.get() >= count) return label("invalid_scene").get();
            return label("loading").get();
        }

        @Override
        void changed(ModelView<?> renderer, Bones bones) {
            if (bones == null) {
                poses.fillGroups(List.of(), true);
                shapes.setShapeKeys("", Set.of(), form.shapeKeys.get());
            } else {
                var model = bones.model();
                summary = label("summary").format(model.scenes().size(), model.animations().size());
                poses.setValuePose(form.pose);
                poses.setPose(form.pose.get(), form.file.get());
                if (modern) poses.fillGroups(renderer.getBoneHierarchy(), Map.of(), true);
                else poses.fillGroups(bones.names(), true);
                shapes.setShapeKeys(form.file.get(), bones.shapes(), form.shapeKeys.get());
            }
            lens.setVisible(bones != null && bones.model().cameras().stream().anyMatch(Model.Camera::perspective));
            poses.setVisible(bones != null);
            shapes.setVisible(bones != null && !bones.shapes().isEmpty());
            options.resize();
        }

        @Override
        public void pickBone(String bone) {
            super.pickBone(bone);
            poses.selectBone(bone);
        }

        private void browse(UITextbox field) {
            var selected = form;
            var root = BBSMod.getAssetsFolder();
            UIFileDialogs.pickFile(UIKeys.FORMS_EDITOR_MODEL_PICK_MODEL, root, new String[]{"*.glb", "*.gltf"}, Assets.TITLE, file -> {
                if (form != selected) return;
                var path = file.toPath().toAbsolutePath().normalize();
                var base = root.toPath().toAbsolutePath().normalize();
                if (!path.startsWith(base)) {
                    rejectedPath = form.file.get();
                    return;
                }
                rejectedPath = null;
                var relative = base.relativize(path).toString().replace('\\', '/');
                form.file.set(relative);
                field.setText(relative);
            });
        }

        private void files(UITextbox field) {
            var selected = form;
            var list = new UIListOverlayPanel(UIKeys.FORMS_EDITOR_MODEL_PICK_MODEL, path -> {
                if (form != selected) return;
                rejectedPath = null;
                form.file.set(path);
                field.setText(path);
            });
            list.addValues(Assets.files()).setValue(form.file.get());
            UIOverlay.addOverlay(getContext(), list);
        }

        private void scenes(UITrackpad field) {
            if (displayed == null) return;
            var selected = form;
            var source = displayed;
            var names = source.scenes();
            var list = new UIListOverlayPanel(label("scene"), name -> {
                if (form != selected || displayed != source) return;
                int index = names.indexOf(name);
                form.scene.set(index);
                field.setValue(index);
            });
            int index = form.scene.get();
            if (index < 0 || index >= names.size()) index = source.model().defaultScene();
            list.addValues(names).setValue(names.get(index));
            UIOverlay.addOverlay(getContext(), list);
        }

        @Override
        public void startEdit(ModelForm form) {
            rejectedPath = null;
            lens.setVisible(false);
            poses.setVisible(false);
            shapes.setVisible(false);
            super.startEdit(form);
        }
    }
}
