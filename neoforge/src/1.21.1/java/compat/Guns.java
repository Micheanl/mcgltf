package github.micheanl.mcgltf.neoforge.compat;

import com.tacz.guns.api.DefaultAssets;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.client.gameplay.IClientPlayerGunOperator;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.entity.ReloadState;
import com.tacz.guns.api.event.common.GunFirePostEvent;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.api.item.attachment.AttachmentType;
import com.tacz.guns.client.particle.ThirdPersonMuzzleParticleManager;
import com.tacz.guns.client.renderer.item.GunItemRendererWrapper;
import com.tacz.guns.client.renderer.item.GunItemTransforms;
import com.tacz.guns.client.renderer.item.ItemPreviewRenderContext;
import github.micheanl.mcgltf.Appearances;
import github.micheanl.mcgltf.MeshBuffer;
import github.micheanl.mcgltf.RenderContext;
import github.micheanl.mcgltf.Scene;
import github.micheanl.mcgltf.Socket;
import github.micheanl.mcgltf.TextureResources;
import github.micheanl.mcgltf.Visibility;
import github.micheanl.mcgltf.WorldSpace;
import github.micheanl.mcgltf.compat.Avatars;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import java.util.function.ToDoubleFunction;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.common.NeoForge;
import org.joml.Matrix4f;

public final class Guns {
    public record State(ItemStack stack, IGun gun, ItemDisplayContext view, float aim, boolean aiming,
                        boolean bolting, ReloadState.StateType reload, long remainingMillis, float sprint,
                        double shotSeconds, double ageSeconds) {
        public ResourceLocation attachment(AttachmentType slot) {
            var id = gun.getAttachmentId(stack, slot);
            if (id == null || DefaultAssets.isEmptyAttachmentId(id)) id = gun.getBuiltInAttachmentId(stack, slot);
            return id == null ? DefaultAssets.EMPTY_ATTACHMENT_ID : id;
        }
    }

    private record Shot(ResourceLocation gun, double tick) {}
    private record Sample(long frame, int tick, float partialTick, State state) {}

    private static final AttachmentType[] SLOTS = AttachmentType.values();
    private static final Map<LivingEntity, Shot> SHOTS = new WeakHashMap<>();
    private static final Map<LivingEntity, Sample> SAMPLES = new WeakHashMap<>();
    private static final ItemDisplayContext[] DISPLAYS = ItemDisplayContext.values();
    private static final Appearances<State> MODELS = new Appearances<>("tacz", Guns::input, Skeleton::bind);

    private Guns() {}

    public static void listen() {
        Scene.attach("tacz", Guns::locate);
        Avatars.inputs("tacz", key -> {
            var channel = input(key);
            if (channel == null) return null;
            return (player, view, partialTick) -> {
                boolean mainLeft = player.getMainArm() == HumanoidArm.LEFT;
                boolean left = switch (view) {
                    case LEFT_ARM -> true;
                    case RIGHT_ARM -> false;
                    default -> mainLeft;
                };
                var stack = left == mainLeft ? player.getMainHandItem() : player.getOffhandItem();
                var gun = IGun.getIGunOrNull(stack);
                if (gun == null && left != mainLeft) {
                    stack = player.getMainHandItem();
                    gun = IGun.getIGunOrNull(stack);
                    left = mainLeft;
                }
                if (gun == null) return 0;
                var display = view == Avatars.View.BODY
                        ? left ? ItemDisplayContext.THIRD_PERSON_LEFT_HAND : ItemDisplayContext.THIRD_PERSON_RIGHT_HAND
                        : left ? ItemDisplayContext.FIRST_PERSON_LEFT_HAND : ItemDisplayContext.FIRST_PERSON_RIGHT_HAND;
                return channel.applyAsDouble(current(player, gun, stack, display, partialTick));
            };
        });
        NeoForge.EVENT_BUS.addListener(GunFirePostEvent.class, event -> {
            if (!event.getLogicalSide().isClient()) return;
            var stack = event.getGunItemStack();
            var gun = IGun.getIGunOrNull(stack);
            if (gun == null) return;
            var shooter = event.getShooter();
            var id = gun.getGunId(stack);
            var client = Minecraft.getInstance();
            client.execute(() -> {
                SAMPLES.remove(shooter);
                SHOTS.put(shooter, new Shot(id, shooter.tickCount + (double) client.getTimer().getGameTimeDeltaPartialTick(false)));
            });
        });
    }

    private static State current(LivingEntity entity, IGun gun, ItemStack stack, ItemDisplayContext view, float partialTick) {
        if (entity == null) return sample(null, gun, stack, view, partialTick);
        long frame = TextureResources.frame();
        var saved = SAMPLES.get(entity);
        if (saved != null && saved.frame == frame && saved.tick == entity.tickCount && saved.partialTick == partialTick
                && saved.state.view == view && saved.state.stack == stack && saved.state.gun == gun) return saved.state;
        var state = sample(entity, gun, stack, view, partialTick);
        SAMPLES.put(entity, new Sample(frame, entity.tickCount, partialTick, state));
        return state;
    }

    public static State sample(LivingEntity entity, IGun gun, ItemStack stack, ItemDisplayContext view, float partialTick) {
        if (entity == null) {
            return new State(stack, gun, view, 0, false, false, ReloadState.StateType.NOT_RELOADING, 0, 0, -1, 0);
        }
        var operator = IGunOperator.fromLivingEntity(entity);
        var reload = operator.getSynReloadState();
        var shot = SHOTS.get(entity);
        double tick = entity.tickCount + (double) partialTick;
        double elapsed = shot == null || !shot.gun.equals(gun.getGunId(stack))
                ? -1 : (tick - shot.tick) / SharedConstants.TICKS_PER_SECOND;
        var local = entity instanceof LocalPlayer player && view.firstPerson()
                ? IClientPlayerGunOperator.fromLocalPlayer(player) : null;
        float aim = local == null ? operator.getSynAimingProgress() : local.getClientAimingProgress(partialTick);
        boolean aiming = local == null ? operator.getSynIsAiming() : local.isAim();
        return new State(stack, gun, view, aim, aiming,
                operator.getSynIsBolting(), reload.getStateType(), reload.getCountDown(), operator.getSynSprintTime(),
                elapsed, tick / SharedConstants.TICKS_PER_SECOND);
    }

    public static ToDoubleFunction<State> input(String name) {
        if (name.startsWith("attachment.")) {
            String slot = name.substring("attachment.".length());
            for (var type : SLOTS) {
                if (type != AttachmentType.NONE && type.getSerializedName().equals(slot)) {
                    return state -> DefaultAssets.isEmptyAttachmentId(state.attachment(type)) ? 0 : 1;
                }
            }
        }
        return switch (name) {
            case "aim" -> State::aim;
            case "zoom" -> state -> state.gun.getAimingZoom(state.stack);
            case "heat" -> state -> state.gun.hasHeatData(state.stack) ? state.gun.getHeatAmount(state.stack) : 0;
            case "overheated" -> state -> state.gun.isOverheatLocked(state.stack) ? 1 : 0;
            case "first_person" -> state -> state.view.firstPerson() ? 1 : 0;
            case "left_hand" -> state -> state.view == ItemDisplayContext.FIRST_PERSON_LEFT_HAND
                    || state.view == ItemDisplayContext.THIRD_PERSON_LEFT_HAND ? 1 : 0;
            case "charge" -> state -> state.view.firstPerson() && Minecraft.getInstance().player != null
                    ? IClientPlayerGunOperator.fromLocalPlayer(Minecraft.getInstance().player).getChargeProgress() : 0;
            case "aiming" -> state -> state.aiming ? 1 : 0;
            case "bolt" -> state -> state.bolting ? 1 : 0;
            case "sprint" -> State::sprint;
            case "reload" -> state -> state.reload.isReloading() ? 1 : 0;
            case "reload.empty" -> state -> state.reload.isReloadingEmpty() ? 1 : 0;
            case "reload.tactical" -> state -> state.reload.isReloadingTactical() ? 1 : 0;
            case "reload.finishing" -> state -> state.reload.isReloadFinishing() ? 1 : 0;
            case "reload.remaining" -> state -> Math.max(0, state.remainingMillis) / 1000.0;
            case "ammo" -> state -> state.gun.getCurrentAmmoCount(state.stack);
            case "chambered" -> state -> state.gun.hasBulletInBarrel(state.stack) ? 1 : 0;
            case "shot.elapsed" -> State::shotSeconds;
            case "time" -> State::ageSeconds;
            default -> null;
        };
    }

    public static Optional<Socket> socket(Object owner, ItemDisplayContext view, String name) {
        return MODELS.socket(owner, view.getSerializedName(), name);
    }

    private static String profile(IGun gun, ItemStack stack, String view) {
        var id = gun.getGunDisplayId(stack);
        if (id == null || DefaultAssets.DEFAULT_GUN_DISPLAY_ID.equals(id) || !MODELS.contains(id.toString(), view)) {
            id = gun.getGunId(stack);
        }
        return id != null && MODELS.contains(id.toString(), view) ? id.toString() : null;
    }

    private static boolean locate(Entity owner, String view, String socket, float partialTick, Matrix4f transform) {
        if (!(owner instanceof LivingEntity player)) return false;
        for (var display : DISPLAYS) {
            if (!display.getSerializedName().equals(view)) continue;
            boolean left = display == ItemDisplayContext.FIRST_PERSON_LEFT_HAND || display == ItemDisplayContext.THIRD_PERSON_LEFT_HAND;
            var stack = left == (player.getMainArm() == HumanoidArm.LEFT) ? player.getMainHandItem() : player.getOffhandItem();
            var gun = IGun.getIGunOrNull(stack);
            if (gun == null) return false;
            String id = profile(gun, stack, view);
            if (id == null) return false;
            var layer = MODELS.prepare(id, view, player, current(player, gun, stack, display, partialTick)).orElse(null);
            return layer != null && layer.local(socket, transform);
        }
        return false;
    }

    public static boolean render(ItemStack stack, ItemDisplayContext view, RenderContext context) {
        var gun = IGun.getIGunOrNull(stack);
        if (gun == null) return false;
        boolean preview = ItemPreviewRenderContext.isPreview();
        if (preview && ItemPreviewRenderContext.alpha() != 1) return false;
        String selection = preview ? "preview" : view.getSerializedName();
        String id = profile(gun, stack, selection);
        if (id == null || MODELS.usesSkeleton(id, selection, Skeleton.SOURCE)) return false;
        if (view == ItemDisplayContext.THIRD_PERSON_LEFT_HAND && !MODELS.hasView(id, selection)) return false;
        return render(stack, gun, view, context, id, selection, preview, false);
    }

    public static boolean bound(ItemStack stack, ItemDisplayContext view) {
        var gun = IGun.getIGunOrNull(stack);
        if (gun == null) return false;
        String selection = ItemPreviewRenderContext.isPreview() ? "preview" : view.getSerializedName();
        String id = profile(gun, stack, selection);
        return id != null && MODELS.usesSkeleton(id, selection, Skeleton.SOURCE);
    }

    static void submit(ItemStack stack, ItemDisplayContext view, RenderContext context) {
        var gun = IGun.getIGunOrNull(stack);
        if (gun == null) return;
        boolean preview = ItemPreviewRenderContext.isPreview();
        String selection = preview ? "preview" : view.getSerializedName();
        String id = profile(gun, stack, selection);
        if (id != null) render(stack, gun, view, context, id, selection, preview, true);
    }

    private static boolean render(ItemStack stack, IGun gun, ItemDisplayContext view, RenderContext context,
                                  String id, String selection, boolean preview, boolean positioned) {
        var client = Minecraft.getInstance();
        var holder = view.firstPerson() ? client.player
                : view == ItemDisplayContext.THIRD_PERSON_RIGHT_HAND || view == ItemDisplayContext.THIRD_PERSON_LEFT_HAND
                ? ThirdPersonMuzzleParticleManager.currentEntity : null;
        var state = current(holder, gun, stack, view, client.getTimer().getGameTimeDeltaPartialTick(false));
        Object owner = holder == null ? stack : holder;
        var poses = context.poses();
        poses.pushPose();
        try {
            if (!positioned && !view.firstPerson() && view != ItemDisplayContext.GUI) {
                var display = TimelessAPI.getGunDisplay(stack).orElse(null);
                if (display == null || display.getGunModel() == null) return false;
                GunItemTransforms.apply(view, display.getTransform().getScale(), display.getGunModel(), poses);
            }
            var space = preview ? null : WorldSpace.entity(holder, context, view.firstPerson());
            if (positioned && !preview && client.level != null
                    && (view == ItemDisplayContext.GROUND || view == ItemDisplayContext.FIXED)) {
                space = WorldSpace.at(client.level, Visibility.eye(client), poses.last().pose());
            }
            var layer = MODELS.prepare(id, selection, owner, state, space).orElse(null);
            if (layer == null || !layer.ready(context)) return false;
            var target = !preview && view != ItemDisplayContext.GUI ? MeshBuffer.indexed(context) : context;
            if (positioned) layer.submit(target, space, null);
            else layer.submit(target, space, parent -> equipment(layer, state, context, owner, selection, parent));
            return layer.result() == Appearances.Result.REPLACED;
        } finally {
            poses.popPose();
        }
    }

    private static void equipment(Appearances.Layer layer, State state, RenderContext context, Object owner,
                                  String view, WorldSpace parent) {
        var sockets = layer.sockets();
        if (sockets.isEmpty()) return;
        if (layer.result() == Appearances.Result.REPLACED && state.view == ItemDisplayContext.THIRD_PERSON_RIGHT_HAND
                && sockets.containsKey("muzzle_flash")) {
            MODELS.socket(owner, view, "muzzle_flash").ifPresent(socket ->
                    GunItemRendererWrapper.captureThirdPersonMuzzle(socket.view(new Matrix4f())));
        }
        for (var slot : SLOTS) {
            if (slot == AttachmentType.NONE) continue;
            var node = sockets.get(slot.getSerializedName());
            if (node == null || !layer.instance().isVisible(node)) continue;
            var id = state.attachment(slot);
            if (DefaultAssets.isEmptyAttachmentId(id)) continue;
            var poses = context.poses();
            poses.pushPose();
            try {
                var anchor = layer.instance().nodeTransform(node, new Matrix4f());
                poses.mulPose(anchor);
                Attachments.mount(state, slot, id, owner, view, context, parent == null ? null : parent.child(anchor));
            } finally {
                poses.popPose();
            }
        }
    }
}
