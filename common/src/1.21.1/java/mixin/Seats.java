package github.micheanl.mcgltf.mixin;

import github.micheanl.mcgltf.Scene;
import github.micheanl.mcgltf.compat.Automobility;
import io.github.foundationgames.automobility.automobile.render.RenderableAutomobile;
import net.minecraft.world.entity.Entity;
import org.joml.Matrix4d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;

@Pseudo
@Mixin(targets = "io.github.foundationgames.automobility.entity.AutomobileEntity", remap = false)
abstract class Seats implements Scene.Carrier {
    @Override
    public boolean locateSocket(String source, String view, String socket, float partialTick, Matrix4d world) {
        if (!source.equals("automobility")) return false;
        var entity = (Entity) (Object) this;
        return entity instanceof RenderableAutomobile vehicle
                && Automobility.locate(entity, vehicle, view, socket, partialTick, world);
    }
}
