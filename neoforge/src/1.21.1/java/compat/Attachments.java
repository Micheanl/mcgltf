package github.micheanl.mcgltf.neoforge.compat;

import com.tacz.guns.api.DefaultAssets;
import com.tacz.guns.api.item.IAttachment;
import com.tacz.guns.util.VariantHelper;
import com.tacz.guns.api.item.attachment.AttachmentType;
import github.micheanl.mcgltf.Appearances;
import github.micheanl.mcgltf.RenderContext;
import github.micheanl.mcgltf.WorldSpace;
import java.util.function.ToDoubleFunction;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;

public final class Attachments {
    private record State(IAttachment item, ItemStack stack, Guns.State parent) {}

    private static final Appearances<State> MODELS = new Appearances<>("tacz/attachments", Attachments::input);

    private Attachments() {}

    private static ToDoubleFunction<State> input(String key) {
        if (key.equals("zoom_level")) return state -> state.item.getZoomNumber(state.stack);
        if (key.equals("mounted")) return state -> state.parent == null ? 0 : 1;
        var source = Guns.input(key);
        return source == null ? null : state -> state.parent == null ? 0 : source.applyAsDouble(state.parent);
    }

    static void mount(Guns.State gun, AttachmentType slot, ResourceLocation id, Object owner, String view,
                      RenderContext context, WorldSpace space) {
        var client = Minecraft.getInstance();
        var stack = client.level == null ? ItemStack.EMPTY
                : gun.gun().getAttachment(client.level.registryAccess(), gun.stack(), slot);
        if (stack == null || stack.isEmpty()) stack = gun.gun().getBuiltinAttachment(gun.stack(), slot);
        if (stack == null || stack.isEmpty()) return;
        var item = IAttachment.getIAttachmentOrNull(stack);
        if (item == null) return;
        var result = submit(id, owner, view, new State(item, stack, gun), context, space);
        if (result == Appearances.Result.ABSENT) {
            client.getItemRenderer().renderStatic(stack, ItemDisplayContext.FIXED, context.light(), context.overlay(),
                    context.poses(), context.buffers(), client.level, 0);
        }
    }

    public static boolean render(ItemStack stack, ItemDisplayContext view, RenderContext context) {
        var item = IAttachment.getIAttachmentOrNull(stack);
        if (item == null) return false;
        return submit(item.getAttachmentId(stack), stack, view.getSerializedName(), new State(item, stack, null),
                context, null) == Appearances.Result.REPLACED;
    }

    private static Appearances.Result submit(ResourceLocation id, Object owner, String view, State state,
                                             RenderContext context, WorldSpace space) {
        var skin = VariantHelper.getVariant(state.stack);
        if (skin != null && !skin.equals(DefaultAssets.EMPTY_ATTACHMENT_SKIN_ID)
                && !skin.equals(DefaultAssets.DEFAULT_ATTACHMENT_SKIN_ID) && MODELS.contains(skin.toString(), view)) {
            id = skin;
        }
        if (id == null || DefaultAssets.isEmptyAttachmentId(id)) return Appearances.Result.ABSENT;
        return MODELS.render(id.toString(), view, owner, state, context, null, space);
    }
}
