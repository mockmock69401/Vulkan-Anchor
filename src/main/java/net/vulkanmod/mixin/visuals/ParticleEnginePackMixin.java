package net.vulkanmod.mixin.visuals;

import net.minecraft.client.particle.ParticleEngine;
import net.vulkanmod.visuals.shaderpack.PackEntityCapture;
import net.vulkanmod.visuals.shaderpack.PackRuntime;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 2026-12-09: while a shader pack runs with a particle program (gbuffers_textured_lit, else gbuffers_textured or gbuffers_basic), the
 * particles' draws are kept for it (PackEntityCapture), the opaque ones drawn with the entities and the blended ones after the water,
 * as Iris orders them, and left out of Vulkan Anchor's picture.
 */
@Mixin(ParticleEngine.class)
public abstract class ParticleEnginePackMixin {
    @Inject(method = "render", at = @At("HEAD"), require = 0)
    private void visuals$packParticles(CallbackInfo ci) {
        if (PackRuntime.drawsParticles()) PackEntityCapture.openPhase(PackEntityCapture.PARTICLES, true);
    }

    @Inject(method = "render", at = @At("RETURN"), require = 0)
    private void visuals$packParticlesDone(CallbackInfo ci) {
        PackEntityCapture.closePhase();
    }
}
