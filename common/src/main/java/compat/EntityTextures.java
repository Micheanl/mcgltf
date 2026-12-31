package github.micheanl.mcgltf.compat;

import github.micheanl.mcgltf.Model;
import github.micheanl.mcgltf.ModelInstance;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import java.util.Map;
import java.util.Objects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.entity.BlockEntity;
import traben.entity_texture_features.ETFApi.ETFVariantSuffixProvider;
import traben.entity_texture_features.features.state.ETFEntityRenderState;

public final class EntityTextures {
    private final Model model;
    private final ETFVariantSuffixProvider provider;
    private final Int2IntOpenHashMap variants;

    public EntityTextures(Model model, ETFVariantSuffixProvider provider, Map<Integer, String> names) {
        this.model = Objects.requireNonNull(model);
        this.provider = Objects.requireNonNull(provider);
        variants = new Int2IntOpenHashMap(names.size());
        variants.defaultReturnValue(-1);
        names.forEach((suffix, name) -> {
            int index = model.variants().indexOf(name);
            if (index < 0) throw new IllegalArgumentException("Unknown material variant " + name);
            variants.put(suffix.intValue(), index);
        });
    }

    public void apply(ModelInstance instance, Entity entity) {
        select(instance, provider.getSuffixForEntity(entity));
    }

    public void apply(ModelInstance instance, BlockEntity entity) {
        select(instance, provider.getSuffixForBlockEntity(entity));
    }

    public void apply(ModelInstance instance, ETFEntityRenderState state) {
        select(instance, provider.getSuffixForETFEntity(state));
    }

    private void select(ModelInstance instance, int suffix) {
        if (instance.model() != model) throw new IllegalArgumentException("Variant mapping belongs to a different model");
        instance.selectVariant(variants.get(suffix));
    }
}
