package github.micheanl.mcgltf.compat.bbs;

import github.micheanl.mcgltf.Pose;
import java.util.EnumMap;
import mchorse.bbs_mod.data.types.BaseType;
import mchorse.bbs_mod.data.types.MapType;
import mchorse.bbs_mod.settings.values.base.BaseValueGroup;
import mchorse.bbs_mod.settings.values.core.ValueColor;
import mchorse.bbs_mod.settings.values.core.ValueGroup;
import mchorse.bbs_mod.settings.values.numeric.ValueBoolean;
import mchorse.bbs_mod.settings.values.numeric.ValueFloat;
import mchorse.bbs_mod.utils.colors.Color;

final class Materials extends ValueGroup {
    Materials() { super("materials"); }

    static final class Slot extends ValueGroup {
        final int index;
        final ValueBoolean tint = new ValueBoolean("tint", false);
        final ValueColor color = new ValueColor("color", Color.white());
        final ValueColor emission = new ValueColor("emission", Color.white());
        final ValueFloat strength = new ValueFloat("strength", -1f, -1f, Float.MAX_VALUE);
        final EnumMap<Pose.Property, ValueFloat> properties = new EnumMap<>(Pose.Property.class);

        Slot(int index) {
            super(Integer.toString(index));
            this.index = index;
            add(tint);
            add(color);
            add(emission);
            add(strength);
            for (var property : Pose.Property.values()) {
                var value = new ValueFloat(property.name().toLowerCase(java.util.Locale.ROOT), -1f, -1f, 1f);
                properties.put(property, value);
                add(value);
            }
        }

        private static float linear(float value) {
            float c = Math.clamp(value, 0, 1);
            return c <= 0.04045f ? c / 12.92f : (float) Math.pow((c + 0.055) / 1.055, 2.4);
        }

        void apply(Pose pose) {
            if (index >= pose.model().materials().size()) return;
            if (tint.get()) {
                var c = color.get();
                pose.color(index, linear(c.r), linear(c.g), linear(c.b), Math.clamp(c.a, 0, 1));
            }
            if (strength.get() >= 0) {
                var c = emission.get();
                pose.emission(index, linear(c.r), linear(c.g), linear(c.b), strength.get());
            }
            for (var entry : properties.entrySet()) {
                float value = entry.getValue().get();
                if (value >= 0) pose.property(index, entry.getKey(), Math.min(value, 1));
            }
        }
    }

    Slot slot(int index) {
        if (index < 0) throw new IllegalArgumentException("Invalid material index");
        if (get(Integer.toString(index)) instanceof Slot slot) return slot;
        var slot = new Slot(index);
        add(slot);
        return slot;
    }

    void apply(Pose pose) {
        for (var value : getAll()) {
            if (value instanceof Slot slot) slot.apply(pose);
        }
    }

    @Override
    public void fromData(BaseType data) {
        removeAll();
        if (!(data instanceof MapType fields)) return;
        for (var entry : fields) {
            var name = entry.getKey();
            if (!name.isEmpty() && name.length() <= 9 && name.chars().allMatch(Character::isDigit)) {
                slot(Integer.parseInt(name)).fromData(entry.getValue());
            }
        }
    }

    @Override
    public void copy(BaseValueGroup source) {
        if (source == this || !(source instanceof Materials values)) return;
        removeAll();
        for (var field : values.getAll()) {
            if (field instanceof Slot value) slot(value.index).copy(value);
        }
    }
}
