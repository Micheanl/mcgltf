package github.micheanl.mcgltf.compat.bbs;

import com.mojang.blaze3d.vertex.PoseStack;
import github.micheanl.mcgltf.ModelRenderer.Picking;
import github.micheanl.mcgltf.RenderContext;
import github.micheanl.mcgltf.compat.BufferedLayers;
import java.util.List;
import java.util.Map;
import mchorse.bbs_mod.client.render.picker.PickingReplay;
import mchorse.bbs_mod.forms.FormRenderCapture;
import mchorse.bbs_mod.forms.renderers.FormRenderer;
import mchorse.bbs_mod.forms.renderers.FormRenderingContext;
import mchorse.bbs_mod.ui.framework.UIContext;
import net.minecraft.client.renderer.rendertype.RenderType;
import org.joml.Matrix4f;

abstract class Preview<T extends ModelForm> extends FormRenderer<T> {
    private static final BufferedLayers LAYERS = new BufferedLayers(Buffers::source);

    Preview(T form) {
        super(form);
    }

    abstract void thumbnail(PoseStack poses, Matrix4f transform, float partialTick);

    final Picking picking() {
        // BBS FS 2.5 clears UV2 when replaying captured layers.
        return Entrypoints.modern() ? Picking.INDEXED : Picking.NODE;
    }

    final void pick(FormRenderingContext context, Runnable submit) {
        setupTarget(context);
        Map<RenderType, List<FormRenderCapture.Captured>> layers;
        FormRenderCapture.begin();
        try {
            submit.run();
            Buffers.source().endBatch();
        } finally {
            layers = FormRenderCapture.end();
        }
        PickingReplay.draw(layers);
    }

    @Override
    protected void renderInUI(UIContext context, int left, int top, int right, int bottom) {
        submitUIPreview(context, left, top, right, bottom);
    }

    @Override
    public void renderUIPreview(PoseStack poses, float angle, float partialTick, int left, int top, int right, int bottom) {
        thumbnail(poses, getUIPreviewMatrix(angle, top, bottom), partialTick);
    }

    final RenderContext context(PoseStack poses, int light, int overlay) {
        return new RenderContext(poses, LAYERS, light, overlay);
    }
}
