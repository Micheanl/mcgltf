package github.micheanl.mcgltf.compat.bbs;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import github.micheanl.mcgltf.ModelRenderer.Picking;
import github.micheanl.mcgltf.RenderContext;
import mchorse.bbs_mod.client.BBSShaders;
import mchorse.bbs_mod.forms.CustomVertexConsumerProvider;
import mchorse.bbs_mod.forms.renderers.FormRenderer;
import mchorse.bbs_mod.forms.renderers.FormRenderingContext;
import mchorse.bbs_mod.forms.renderers.ModelFormRenderer;
import mchorse.bbs_mod.ui.framework.UIContext;
import org.joml.Matrix4f;

abstract class Preview<T extends ModelForm> extends FormRenderer<T> {
    Preview(T form) {
        super(form);
    }

    abstract void thumbnail(PoseStack poses, Matrix4f transform, float partialTick);

    final Picking picking() { return Picking.INDEXED; }

    final void pick(FormRenderingContext context, Runnable submit) {
        CustomVertexConsumerProvider.hijackVertexFormat(layer -> {
            setupTarget(context, BBSShaders.getPickerModelsProgram());
            RenderSystem.setShader(BBSShaders::getPickerModelsProgram);
        });
        try {
            submit.run();
            Buffers.source().endBatch();
        } finally {
            CustomVertexConsumerProvider.clearRunnables();
        }
    }

    @Override
    protected void renderInUI(UIContext context, int left, int top, int right, int bottom) {
        thumbnail(context.batcher.getContext().pose(),
                ModelFormRenderer.getUIMatrix(context, left, top, right, bottom), 0);
    }

    final RenderContext context(PoseStack poses, int light, int overlay) {
        return new RenderContext(poses, Buffers.source(), light, overlay);
    }
}
