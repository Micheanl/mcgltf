package github.micheanl.mcgltf.compat;

import github.micheanl.mcgltf.Attachment.Anchor;
import traben.entity_model_features.models.animation.EMFAttachment;
import traben.entity_model_features.models.parts.EMFModelPartRoot;

public final class EntityModels {
    private EntityModels() {}

    public static Anchor attachment(EMFModelPartRoot root, EMFAttachment.Type type) {
        return poses -> {
            var position = root.getPositionerForAttachment(type);
            if (position == null) return false;
            position.accept(poses);
            return true;
        };
    }
}
