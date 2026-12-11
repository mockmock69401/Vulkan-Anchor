package dev.vulkanfix.mixin.reforged;

import dev.vulkanfix.compat.LegacyProjection;
import net.minecraft.client.renderer.ShaderInstance;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Registers the ProjMat uniform of shaders Reforged built as "legacy" (converted GLSL), whose projection it does not
 * remap to Vulkan's depth range. Priority 1100 runs after Reforged's own constructor hook has built the pipeline.
 * Forge's constructor with a ResourceLocation (the Fabric build's is LegacyShaderRegisterVanillaMixin).
 */
@Mixin(value = ShaderInstance.class, priority = 1100, remap = false)
public abstract class LegacyShaderRegisterMixin {
    @Inject(
            method = "<init>(Lnet/minecraft/server/packs/resources/ResourceProvider;Lnet/minecraft/resources/ResourceLocation;Lcom/mojang/blaze3d/vertex/VertexFormat;)V",
            at = @At("RETURN"),
            remap = false
    )
    private void vulkanfix$registerLegacyProjection(CallbackInfo ci) {
        LegacyProjection.registerIfLegacy((ShaderInstance) (Object) this);
    }
}
