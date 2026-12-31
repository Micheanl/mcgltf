package github.micheanl.mcgltf.mixin;

import com.mojang.renderpearl.backend.vulkan.VulkanRenderPass;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.gen.Invoker;

@Pseudo
@Mixin(value = VulkanRenderPass.class, remap = false)
public interface VulkanPassAccess {
    @Invoker("commandBuffer")
    VkCommandBuffer mcgltf$commandBuffer();

    @Invoker("pushDescriptors")
    void mcgltf$pushDescriptors();
}
