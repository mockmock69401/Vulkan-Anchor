package net.vulkanmod.fabric.mixin;

import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.server.packs.resources.ResourceProvider;
import net.vulkanmod.interfaces.ShaderMixed;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * ShaderInstanceM's constructor hook on Fabric: vanilla's only constructor (a String name) reads the shader; Fabric API's
 * FabricShaderProgram, for namespaced shaders, calls it. Priority 900 as ShaderInstanceM.
 */
@Mixin(value = ShaderInstance.class, priority = 900)
public class FabricShaderInstanceM {
    @Inject(method = "<init>", at = @At("RETURN"))
    private void vulkanmod$create(ResourceProvider resourceProvider, String name, VertexFormat format, CallbackInfo ci) {
        ((ShaderMixed) this).vulkanmod$create(resourceProvider, format);
    }
}
