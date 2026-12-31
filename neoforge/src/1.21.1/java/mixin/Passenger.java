package github.micheanl.mcgltf.neoforge.mixin;

import github.micheanl.mcgltf.Scene;
import github.micheanl.mcgltf.neoforge.compat.ImmersiveVehicles;
import minecrafttransportsimulator.entities.components.AEntityB_Existing;
import minecrafttransportsimulator.entities.instances.PartSeat;
import net.minecraft.world.entity.Entity;
import org.joml.Matrix4d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;

@Pseudo
@Mixin(targets = "mcinterface1211.BuilderEntityLinkedSeat", remap = false)
abstract class Passenger implements Scene.Carrier {
    @Shadow public AEntityB_Existing entity;

    @Override
    public boolean locateSocket(String source, String view, String name, float partialTick, Matrix4d world) {
        if (!source.equals("mts") || !(entity instanceof PartSeat seat) || !seat.isValid) return false;
        if (view.equals("seat")) return new ImmersiveVehicles(seat, partialTick).locate(name, world);
        return seat.masterEntity != null && new ImmersiveVehicles(seat.masterEntity, partialTick).locate(name, world);
    }

    @Override
    public int seatIndex(Entity rider) {
        if (!(entity instanceof PartSeat seat) || seat.masterEntity == null) return -1;
        int index = 0;
        for (var part : seat.masterEntity.allParts) {
            if (part == seat) return index;
            if (part instanceof PartSeat) index++;
        }
        return -1;
    }

    @Override
    public boolean controlsVehicle(Entity rider) {
        return entity instanceof PartSeat seat && seat.placementDefinition.isController;
    }
}
