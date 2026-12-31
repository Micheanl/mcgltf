package github.micheanl.mcgltf.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import github.micheanl.mcgltf.compat.bbs.ModelView;
import java.util.List;
import mchorse.bbs_mod.camera.clips.misc.TrackerClientClip;
import mchorse.bbs_mod.forms.entities.IEntity;
import mchorse.bbs_mod.utils.clips.ClipContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Slice;

@Pseudo
@Mixin(targets = "mchorse.bbs_mod.camera.clips.misc.TrackerClientClip", remap = false)
abstract class CameraLens {
    @ModifyExpressionValue(method = "applyClip", at = @At(value = "INVOKE", target = "Ljava/lang/Float;floatValue()F"),
            slice = @Slice(from = @At(value = "FIELD",
                    target = "Lmchorse/bbs_mod/camera/clips/misc/TrackerClientClip;fov:Lmchorse/bbs_mod/settings/values/numeric/ValueFloat;")),
            require = 0)
    private float useModelLens(float fov, @Local(argsOnly = true) ClipContext<?, ?> context,
                               @Local List<IEntity> targets) {
        if (targets.isEmpty()) return fov;
        var actor = targets.getFirst();
        var tracker = (TrackerClientClip) (Object) this;
        return ModelView.lens(actor.getForm(), actor, tracker.group.get(), context.transition, fov);
    }
}
