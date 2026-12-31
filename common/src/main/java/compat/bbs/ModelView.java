package github.micheanl.mcgltf.compat.bbs;

import com.mojang.blaze3d.vertex.PoseStack;
import github.micheanl.mcgltf.Appearances;
import github.micheanl.mcgltf.LipSync;
import github.micheanl.mcgltf.Model;
import github.micheanl.mcgltf.ModelLibrary.Actor;
import github.micheanl.mcgltf.ModelRenderer.Picking;
import github.micheanl.mcgltf.Motion;
import github.micheanl.mcgltf.Pose;
import github.micheanl.mcgltf.Scene;
import github.micheanl.mcgltf.ShaderFormat;
import github.micheanl.mcgltf.ShaderPacks;
import github.micheanl.mcgltf.WorldSpace;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import mchorse.bbs_mod.forms.FormUtilsClient;
import mchorse.bbs_mod.forms.entities.IEntity;
import mchorse.bbs_mod.forms.entities.MCEntity;
import mchorse.bbs_mod.forms.forms.BodyPart;
import mchorse.bbs_mod.forms.forms.Form;
import mchorse.bbs_mod.forms.renderers.FormRenderType;
import mchorse.bbs_mod.forms.renderers.FormRenderingContext;
import mchorse.bbs_mod.forms.renderers.utils.MatrixCache;
import mchorse.bbs_mod.utils.MatrixStackUtils;
import mchorse.bbs_mod.utils.StringUtils;
import net.minecraft.SharedConstants;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import org.joml.Matrix4d;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3d;

public class ModelView<T extends ModelForm> extends Preview<T> {
    private final boolean modern = Entrypoints.modern();
    private final boolean inheritActor = Entrypoints.atLeast(4);
    private final Quaternionf rotation = new Quaternionf();
    private Model model;
    private Bones bones;
    private CompletableFuture<LipSync> speech;
    private CompletableFuture<Motion.Program<ActorState>> motion;
    private String motionPath;
    private boolean rejected;
    private String cues;
    private int mouth;
    private final Matrix4f framing = new Matrix4f();
    private int framedScene = -1;

    ModelView(T form) {
        super(form);
    }

    public static float lens(Form parent, IEntity entity, String path, float partialTick, float fallback) {
        while (parent != null && !path.isEmpty()) {
            if (parent instanceof ModelForm model) {
                var view = (ModelView<?>) FormUtilsClient.getRenderer(model);
                var nodes = view.bones();
                if (nodes != null && nodes.index(path) >= 0) return fieldOfView(model, entity, path, partialTick, fallback);
            }
            BodyPart match = null;
            String remaining = "";
            for (var part : parent.parts.getAllTyped()) {
                var prefix = part.getId() + "/";
                if (path.startsWith(prefix)) {
                    match = part;
                    remaining = path.substring(prefix.length());
                    break;
                }
            }
            if (match == null) break;
            parent = match.getForm();
            entity = Entrypoints.atLeast(4) ? match.getRenderEntity(entity) : match.getEntity();
            path = remaining;
        }
        return fallback;
    }

    public static float fieldOfView(ModelForm form, IEntity entity, String group, float partialTick, float fallback) {
        if (!form.useLens.get()) return fallback;
        var view = (ModelView<?>) FormUtilsClient.getRenderer(form);
        var actor = view.prepare(entity, partialTick);
        if (actor == null) return fallback;
        int node = view.bones.index(group);
        if (node < 0 || !actor.instance().isVisible(node)) return fallback;
        int camera = actor.model().nodes().get(node).camera();
        if (camera < 0 || !actor.model().cameras().get(camera).perspective()) return fallback;
        float angle = (float) Math.toDegrees(actor.instance().verticalFieldOfView(camera));
        return angle > 0 && angle < 180 ? angle : fallback;
    }

    @Override
    public List<String> getBones() {
        var current = bones();
        return current == null ? List.of() : current.names();
    }

    final Bones bones() {
        return asset(null) == null ? null : bones;
    }

    private Actor asset(IEntity entity) {
        if (form.scene.get() < -1) return null;
        Object owner = entity == null ? form : entity;
        var actor = Assets.MODELS.acquire(owner, form, form.file.get(), form.scene.get()).orElse(null);
        if (actor != null && actor.model() != model) {
            model = actor.model();
            bones = new Bones(model);
            speech = null;
            motion = null;
            rejected = false;
            framedScene = -1;
        }
        return actor;
    }

    final Actor prepare(IEntity entity, float partialTick) {
        return prepare(entity, partialTick, null);
    }

    private Scene.Subject subject(IEntity entity, WorldSpace space) {
        Object owner = entity instanceof MCEntity wrapper ? wrapper.getMcEntity() : entity;
        return new Scene.Subject("bbs", form.file.get(), "model", owner == null ? form : owner, space);
    }

    private Actor prepare(IEntity entity, float partialTick, WorldSpace space) {
        var actor = asset(entity);
        if (actor == null) return null;
        var program = entity == null ? null : motion();
        try {
            if (evaluate(actor, entity, partialTick, space, program)) {
                if (program != null) rejected = false;
                return actor;
            }
        } catch (IllegalArgumentException | IndexOutOfBoundsException e) {
            if (program == null) throw e;
            motion = CompletableFuture.failedFuture(e);
        }
        rejected = true;
        evaluate(actor, entity, partialTick, space, null);
        return actor;
    }

    private boolean evaluate(Actor actor, IEntity entity, float partialTick, WorldSpace space, Motion.Program<ActorState> program) {
        var pose = actor.pose().clear();
        var subject = subject(entity, space);
        Scene.apply(Scene.Stage.BASE, subject, pose);
        double time = form.seconds.get();
        if (form.auto.get() && entity != null) {
            time += (entity.getAge() + (double) partialTick) * form.rate.get() / SharedConstants.TICKS_PER_SECOND;
        }
        var playback = form.pingPong.get() ? Pose.Playback.PING_PONG : form.loop.get() ? Pose.Playback.LOOP : Pose.Playback.ONCE;
        int current = bones.clip(form.clip.get());
        int next = bones.clip(form.next.get());
        if (current >= 0 && next >= 0) {
            pose.crossFade(current, time, playback, next, time, playback, form.blend.get(), null);
        } else if (current >= 0) {
            pose.sample(current, time, playback);
        } else if (next >= 0) {
            pose.layer(next, time, playback, form.blend.get(), Pose.Blend.REPLACE, null);
        }
        Scene.apply(Scene.Stage.MOVEMENT, subject, pose);
        var state = program == null ? null : new ActorState(entity, partialTick, time);
        if (state != null) program.animate(actor, subject, state);
        bones.layer(form, pose, time, playback);
        speech(pose, time);
        Scene.apply(Scene.Stage.EQUIPMENT, subject, pose);
        int node = bones.index(form.bone.get());
        if (node >= 0) {
            if (!form.show.get()) pose.visible(node, false);
            pose.rotate(node, rotation.rotationYXZ((float) Math.toRadians(form.turn.get()),
                    (float) Math.toRadians(form.pitch.get()), (float) Math.toRadians(form.roll.get())));
            int target = model.nodes().get(node).morphTargets().indexOf(form.morph.get());
            if (target >= 0) pose.weight(node, target, form.weight.get());
        }
        Scene.apply(Scene.Stage.CINEMATIC, subject, pose);
        bones.apply(form, pose, modern);
        if (state != null && !program.constrain(subject, pose, partialTick)) return false;
        Scene.apply(Scene.Stage.CONSTRAINTS, subject, pose);
        Scene.apply(Scene.Stage.SECONDARY, subject, pose);
        var instance = actor.instance();
        actor.commit();
        actor.shaderFormat(form.oldPbr.get() ? ShaderFormat.OLD_PBR : ShaderPacks.format());
        instance.selectVariant(bones.variant(form.variant.get()));
        return true;
    }

    private Motion.Program<ActorState> motion() {
        var file = form.motion.get();
        if (file.isBlank()) {
            motion = null;
            return null;
        }
        if (motion == null || !file.equals(motionPath)) {
            var source = model;
            rejected = false;
            motionPath = file;
            motion = Assets.timeline(file, json -> new Motion.Program<>(source, json, ActorState::input));
        }
        return motion.isDone() && !motion.isCompletedExceptionally() ? motion.getNow(null) : null;
    }

    final boolean motionFailed() { return rejected || motion != null && motion.isCompletedExceptionally(); }

    private void speech(Pose pose, double seconds) {
        String file = form.cues.get();
        int node = bones.index(form.mouth.get());
        if (file.isBlank() || node < 0) {
            speech = null;
            return;
        }
        if (speech == null || node != mouth || !file.equals(cues)) {
            mouth = node;
            cues = file;
            var source = model;
            speech = Assets.timeline(file, json -> new LipSync(source, node, json));
        }
        if (!speech.isDone() || speech.isCompletedExceptionally()) return;
        var timeline = speech.getNow(null);
        if (timeline != null) timeline.sample(pose, seconds + form.speechOffset.get());
    }

    final boolean speechFailed() { return speech != null && speech.isCompletedExceptionally(); }

    @Override
    final void thumbnail(PoseStack poses, Matrix4f transform, float partialTick) {
        var actor = prepare(null, partialTick);
        if (actor == null) return;
        var instance = actor.instance();
        if (framedScene != instance.scene()) {
            var low = new Vector3d();
            var high = new Vector3d();
            if (!instance.bounds(new Matrix4d(), low, high)) return;
            double span = Math.max(high.y - low.y, Math.hypot(high.x - low.x, high.z - low.z));
            if (!(span > 0)) return;
            var scale = (float) (form.hitboxHeight.get() / span);
            if (!Float.isFinite(scale)) return;
            framing.scaling(scale).translate((float) (-(low.x + high.x) / 2), (float) -low.y,
                    (float) (-(low.z + high.z) / 2));
            framedScene = instance.scene();
        }
        poses.pushPose();
        try {
            poses.mulPose(transform);
            float zoom = form.uiScale.get();
            poses.scale(zoom, zoom, zoom);
            poses.mulPose(framing);
            var buffers = FormUtilsClient.getProvider();
            buffers.setUI(true);
            try {
                actor.render(context(poses, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY));
                Buffers.source().endBatch();
            } finally {
                buffers.setUI(false);
            }
        } finally {
            poses.popPose();
        }
    }

    private static WorldSpace world(FormRenderingContext context) {
        if (context.ui || context.world == null || context.entity == null
                || context.type != FormRenderType.ENTITY && context.type != FormRenderType.MODEL_BLOCK) return null;
        var level = context.entity.getWorld();
        if (level == null) return null;
        return WorldSpace.at(level, new Matrix4d().set(context.world.last().pose()));
    }

    @Override
    protected void render3D(FormRenderingContext context) {
        var space = world(context);
        var actor = prepare(context.entity, context.getTransition(), space);
        if (actor == null) return;
        if (context.isPicking()) {
            var view = context(context.stack, context.light, context.overlay);
            var mode = context.stencilMap.increment ? picking() : Picking.MODEL;
            actor.renderer().pick(actor.instance(), view, mode, (nodes, submit) -> {
                pick(context, submit);
                if (nodes.isEmpty()) context.stencilMap.addPicking(form);
                for (int node : nodes) context.stencilMap.addPicking(form, bones.names().get(node));
            });
        } else {
            var view = context(context.stack, context.light, context.overlay);
            var actorView = subject(context.entity, space);
            actor.render(view, space, actorView, Appearances.Result.REPLACED, bones.indices());
            if (space != null) Scene.publish(actorView, actor.instance(), view, bones.indices());
            Buffers.source().endBatch();
        }
    }

    @Override
    protected void updateStencilMap(FormRenderingContext context) {
        // Each visible region registered its own ID before the next one was submitted.
    }

    private Matrix4f anchor(Actor actor, BodyPart part) {
        int node = bones.index(part.bone.get());
        if (node < 0) return new Matrix4f();
        if (!actor.instance().isVisible(node)) return null;
        var matrix = actor.instance().nodeTransform(node, new Matrix4f());
        return modern ? part.filterBoneMatrix(matrix) : matrix;
    }

    @Override
    protected void renderBodyPart(BodyPart part, FormRenderingContext context) {
        if (part.getForm() == null) return;
        var actor = asset(context.entity);
        if (actor == null) return;
        var matrix = anchor(actor, part);
        if (matrix == null) return;
        context.stack.pushPose();
        if (context.world != null) context.world.pushPose();
        try {
            context.stack.mulPose(matrix);
            if (context.world != null) context.world.mulPose(matrix);
            super.renderBodyPart(part, context);
        } finally {
            if (context.world != null) context.world.popPose();
            context.stack.popPose();
        }
    }

    @Override
    public void collectMatrices(IEntity entity, PoseStack stack, MatrixCache matrices, String prefix, float transition) {
        var actor = prepare(entity, transition);
        if (actor == null) {
            super.collectMatrices(entity, stack, matrices, prefix, transition);
            return;
        }
        stack.pushPose();
        Matrix4f origin;
        try {
            applyTransforms(stack, true, transition);
            origin = new Matrix4f(stack.last().pose());
        } finally {
            stack.popPose();
        }
        stack.pushPose();
        try {
            applyTransforms(stack, false, transition);
            var base = new Matrix4f(stack.last().pose());
            matrices.put(prefix, base, origin);
            var frame = actor.instance().snapshot();
            for (String name : bones.names()) {
                int node = bones.index(name);
                if (!frame.isVisible(node)) continue;
                var bone = frame.nodeTransform(node, new Matrix4f());
                matrices.put(StringUtils.combinePaths(prefix, name), base.mul(bone, new Matrix4f()),
                        origin.mul(bone, new Matrix4f()));
            }
            for (var part : form.parts.getAllTyped()) {
                if (part.getForm() == null) continue;
                var matrix = anchor(actor, part);
                if (matrix == null) continue;
                stack.pushPose();
                try {
                    stack.mulPose(matrix);
                    MatrixStackUtils.applyTransform(stack, part.transform.get());
                    FormUtilsClient.getRenderer(part.getForm()).collectMatrices(
                            inheritActor ? part.getRenderEntity(entity) : part.getEntity(), stack, matrices,
                            StringUtils.combinePaths(prefix, part.getId()), transition);
                } finally {
                    stack.popPose();
                }
            }
        } finally {
            stack.popPose();
        }
    }
}
