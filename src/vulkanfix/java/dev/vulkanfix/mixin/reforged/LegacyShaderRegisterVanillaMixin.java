package dev.vulkanfix.mixin.reforged;

import dev.vulkanfix.compat.LegacyProjection;
import net.minecraft.client.renderer.ShaderInstance;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** LegacyShaderRegisterMixin on vanilla's String constructor, which reads the shader without Forge (the Fabric build only, CompatGate). */
@Mixin(value = ShaderInstance.class, priority = 1100)
public abstract class LegacyShaderRegisterVanillaMixin {
    @Inject(method = "<init>", at = @At("RETURN"))
    private void vulkanfix$registerLegacyProjection(CallbackInfo ci) {
        LegacyProjection.registerIfLegacy((ShaderInstance) (Object) this);
    }
}
