package dev.vulkanfix.mixin.prominent;

import com.mojang.blaze3d.pipeline.TextureTarget;
import dev.vulkanfix.compat.GlMemoryLayoutFramebuffers;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Prominent (Prominence II) fades its location title cards ("Overworld / Era of Tranquility" as the world opens) by drawing the card
 * into an offscreen TextureTarget and blitting that with a GL texture's UVs (v = 0 at the bottom), so its rows keep GL's layout.
 * 2026-12-11: the card turned upside down the moment its fade-out began (at full alpha it is drawn straight to the screen).
 */
// Another mod's class, absent from the build's classpath: @Pseudo lets the annotation processor pass it
@Pseudo
@Mixin(targets = "elocindev.prominent.client.render.TitleCardCompositor", remap = false)
public abstract class TitleCardLayoutMixin {
    //getFramebuffer makes the target, or resizes it (a new framebuffer name), before it returns it
    @Inject(method = "getFramebuffer", at = @At("RETURN"), remap = false)
    private static void vulkanfix$useGlMemoryLayout(int width, int height, CallbackInfoReturnable<TextureTarget> cir) {
        TextureTarget target = cir.getReturnValue();
        if (target != null) {
            GlMemoryLayoutFramebuffers.register(target.frameBufferId);
        }
    }
}
