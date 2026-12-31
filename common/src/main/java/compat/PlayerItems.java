package github.micheanl.mcgltf.compat;

import com.elfmcys.yesstevemodel.YesSteveModel;
import github.micheanl.mcgltf.Appearances;
import github.micheanl.mcgltf.Integrations;
import github.micheanl.mcgltf.RenderContext;
import github.micheanl.mcgltf.WorldSpace;
import java.util.function.ToDoubleFunction;
import net.minecraft.SharedConstants;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;

public record PlayerItems(float ageTicks, float swing, float useTicks, boolean crouching, boolean riding,
                          boolean leftHand, boolean firstPerson) {
    private static final Appearances<PlayerItems> ITEMS = new Appearances<>("yes_steve_model", PlayerItems::input);

    public static ToDoubleFunction<PlayerItems> input(String name) {
        return switch (name) {
            case "time" -> state -> state.ageTicks / SharedConstants.TICKS_PER_SECOND;
            case "swing" -> PlayerItems::swing;
            case "using" -> state -> state.useTicks > 0 ? 1 : 0;
            case "use_time" -> state -> state.useTicks / SharedConstants.TICKS_PER_SECOND;
            case "crouching" -> state -> state.crouching ? 1 : 0;
            case "riding" -> state -> state.riding ? 1 : 0;
            case "left_hand" -> state -> state.leftHand ? 1 : 0;
            case "first_person" -> state -> state.firstPerson ? 1 : 0;
            default -> null;
        };
    }

    public static boolean held(LivingEntity player, ItemStack item, ItemDisplayContext view,
                               float partialTick, RenderContext context) {
        if (item.isEmpty()) return false;
        boolean left = view == ItemDisplayContext.FIRST_PERSON_LEFT_HAND || view == ItemDisplayContext.THIRD_PERSON_LEFT_HAND;
        float use = player.isUsingItem() && player.getUseItem() == item ? player.getTicksUsingItem() + partialTick : 0;
        var state = new PlayerItems(player.tickCount + partialTick, player.getAttackAnim(partialTick), use,
                player.isCrouching(), player.isPassenger(), left, view.firstPerson());
        return state.render(player, item, view, context);
    }

    public boolean render(Object owner, ItemStack item, ItemDisplayContext view, RenderContext context) {
        String id = BuiltInRegistries.ITEM.getKey(item.getItem()).toString();
        String slot = view.getSerializedName();
        if (!ITEMS.contains(id, slot)) return false;
        if (Integrations.playerModelStatus() && !YesSteveModel.isAvailable()) return false;
        var space = owner instanceof LivingEntity entity ? WorldSpace.entity(entity, context, firstPerson) : null;
        return ITEMS.render(id, slot, owner, this, context, null, space) == Appearances.Result.REPLACED;
    }
}
