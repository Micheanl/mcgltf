package github.micheanl.mcgltf.compat.bbs;

import mchorse.bbs_mod.forms.forms.Form;
import mchorse.bbs_mod.forms.forms.IPosedForm;
import mchorse.bbs_mod.forms.values.ValueShapeKeys;
import mchorse.bbs_mod.obj.shapes.ShapeKeys;
import mchorse.bbs_mod.settings.values.core.ValuePose;
import mchorse.bbs_mod.settings.values.core.ValueString;
import mchorse.bbs_mod.settings.values.numeric.ValueBoolean;
import mchorse.bbs_mod.settings.values.numeric.ValueFloat;
import mchorse.bbs_mod.settings.values.numeric.ValueInt;
import mchorse.bbs_mod.ui.utils.icons.Icon;
import mchorse.bbs_mod.ui.utils.icons.Icons;
import mchorse.bbs_mod.utils.pose.Pose;

public sealed class ModelForm extends Form permits ModelForm.Tracked {
    public static final class Tracked extends ModelForm implements IPosedForm {
        @Override public ValuePose getPose() { return pose; }
        @Override public ValuePose getPoseOverlay() { return overlay; }
        @Override public boolean hasBoneTracks() { return tracks.get(); }
    }

    final ValueString file = new ValueString("asset", "");
    final ValueInt scene = new ValueInt("scene", -1);
    final ValueString clip = new ValueString("clip", "");
    final ValueString next = new ValueString("blend_clip", "");
    final ValueFloat blend = new ValueFloat("blend", 0f, 0f, 1f);
    final ValueFloat seconds = new ValueFloat("seconds", 0f);
    final ValueFloat rate = new ValueFloat("rate", 1f);
    final ValueBoolean useLens = new ValueBoolean("camera_fov", false);
    final ValueBoolean loop = new ValueBoolean("loop", true);
    final ValueBoolean auto = new ValueBoolean("autoplay", true);
    final ValueString variant = new ValueString("material_variant", "");
    final ValueBoolean oldPbr = new ValueBoolean("old_pbr", false);
    final ValuePose pose = new ValuePose("pose", new Pose());
    final ValuePose overlay = new ValuePose("poseOverlay", new Pose());
    final ValueBoolean tracks = new ValueBoolean("boneTracks", true);
    final ValueBoolean pingPong = new ValueBoolean("ping_pong", false);
    final ValueString layer = new ValueString("layer", "");
    final ValueString layerRoot = new ValueString("layer_root", "");
    final ValueFloat layerWeight = new ValueFloat("layer_weight", 1f, 0f, 1f);
    final ValueFloat layerOffset = new ValueFloat("layer_offset", 0f);
    final ValueBoolean additive = new ValueBoolean("additive", true);
    final ValueString motion = new ValueString("motion", "");
    final ValueString cues = new ValueString("mouth_cues", "");
    final ValueString mouth = new ValueString("mouth_node", "");
    final ValueFloat speechOffset = new ValueFloat("speech_offset", 0f);
    final ValueString end = new ValueString("ik_end", "");
    final ValueString goal = new ValueString("ik_target", "");
    final ValueFloat influence = new ValueFloat("ik_weight", 1f, 0f, 1f);
    final ValueFloat poleX = new ValueFloat("ik_pole_x", 0f);
    final ValueFloat poleY = new ValueFloat("ik_pole_y", 1f);
    final ValueFloat poleZ = new ValueFloat("ik_pole_z", 0f);
    final Materials surfaces = new Materials();
    final ValueShapeKeys shapeKeys = new ValueShapeKeys("shape_keys", new ShapeKeys());
    final ValueString bone = new ValueString("node", "");
    final ValueBoolean show = new ValueBoolean("node_visible", true);
    final ValueString morph = new ValueString("morph", "");
    final ValueFloat weight = new ValueFloat("weight", 0f);
    final ValueFloat turn = new ValueFloat("rotation_y", 0f);
    final ValueFloat pitch = new ValueFloat("rotation_x", 0f);
    final ValueFloat roll = new ValueFloat("rotation_z", 0f);

    public ModelForm() {
        add(file);
        add(scene);
        add(clip);
        add(next);
        add(blend);
        add(seconds);
        add(rate);
        add(useLens);
        add(loop);
        add(auto);
        add(variant);
        add(oldPbr);
        add(pose);
        add(overlay);
        add(tracks);
        add(pingPong);
        add(layer);
        add(layerRoot);
        add(layerWeight);
        add(layerOffset);
        add(additive);
        add(motion);
        add(cues);
        add(mouth);
        add(speechOffset);
        add(end);
        add(goal);
        add(influence);
        add(poleX);
        add(poleY);
        add(poleZ);
        add(surfaces);
        add(shapeKeys);
        add(bone.invisible());
        add(show.invisible());
        add(morph.invisible());
        add(weight.invisible());
        add(turn.invisible());
        add(pitch.invisible());
        add(roll.invisible());
    }

    @Override
    protected String getDefaultDisplayName() {
        String path = file.get();
        return path.isBlank() ? "glTF" : path.substring(path.lastIndexOf('/') + 1);
    }

    @Override
    public Icon getIcon() {
        return Icons.SHAPES;
    }
}
