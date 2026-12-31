package github.micheanl.mcgltf.compat;

import com.mojang.renderpearl.api.commands.RenderPass;
import github.micheanl.mcgltf.mixin.FrontendPassAccess;
import github.micheanl.mcgltf.mixin.VulkanPassAccess;
import java.util.List;
import org.lwjgl.vulkan.EXTMeshShader;

public final class MeshDispatch {
    private MeshDispatch() {}

    public static void drawMeshTasks(RenderPass pass, int groupsX, int instances, int groupsZ) {
        var frontend = (FrontendPassAccess) pass;
        frontend.mcgltf$validateDraw(List.of(), false, false);
        var backend = (VulkanPassAccess) frontend.mcgltf$backend();
        backend.mcgltf$pushDescriptors();
        EXTMeshShader.vkCmdDrawMeshTasksEXT(backend.mcgltf$commandBuffer(), groupsX, instances, groupsZ);
    }
}
