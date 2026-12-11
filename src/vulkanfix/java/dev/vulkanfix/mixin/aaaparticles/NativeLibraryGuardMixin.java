package dev.vulkanfix.mixin.aaaparticles;

import dev.vulkanfix.compat.EffekseerGuard;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Keeps AAA Particles from loading Effekseer's native OpenGL renderer under VulkanMod; see {@link EffekseerGuard}. */
// Another mod's class, absent from the build's classpath: @Pseudo lets the annotation processor pass it
@Pseudo
@Mixin(targets = "mod.chloeprime.aaaparticles.client.AAAParticlesClient", remap = false)
public abstract class NativeLibraryGuardMixin {
    @Inject(method = "installNativeLibrary", at = @At("HEAD"), cancellable = true, remap = false)
    private static void vulkanfix$skipEffekseerUnderVulkan(CallbackInfo ci) {
        if (EffekseerGuard.markPlatformUnsupported()) {
            ci.cancel();
        }
    }
}
