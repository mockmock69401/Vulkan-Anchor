package net.vulkanmod.forge.mixin;

import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceProvider;
import net.vulkanmod.interfaces.ShaderMixed;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * ShaderInstanceM's constructor hook on Forge: Forge's constructor with a ResourceLocation reads the shader (vanilla's String one
 * calls it). Priority 900 as ShaderInstanceM, between vulkanfix's stage paths (800) and its legacy projection (1100).
 */
@Mixin(value = ShaderInstance.class, priority = 900)
public class ForgeShaderInstanceM {
    @Inject(method = "<init>(Lnet/minecraft/server/packs/resources/ResourceProvider;Lnet/minecraft/resources/ResourceLocation;Lcom/mojang/blaze3d/vertex/VertexFormat;)V",
            at = @At("RETURN"), remap = false)
    private void vulkanmod$create(ResourceProvider resourceProvider, ResourceLocation shaderLocation, VertexFormat format, CallbackInfo ci) {
        ((ShaderMixed) this).vulkanmod$create(resourceProvider, format);
    }
}
