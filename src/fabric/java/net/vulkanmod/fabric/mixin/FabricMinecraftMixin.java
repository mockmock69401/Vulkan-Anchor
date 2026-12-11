package net.vulkanmod.fabric.mixin;

import net.minecraft.client.Minecraft;
import net.vulkanmod.loader.ClientLoader;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The frame's start and end around GameRenderer.render, where Forge fires RenderTickEvent START and END (ClientLoader's hooks). */
@Mixin(Minecraft.class)
public class FabricMinecraftMixin {
    @Inject(method = "runTick", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GameRenderer;render(FJZ)V"))
    private void vulkanmod$renderTickStart(boolean tick, CallbackInfo ci) {
        ClientLoader.renderTickStart();
    }

    @Inject(method = "runTick", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GameRenderer;render(FJZ)V", shift = At.Shift.AFTER))
    private void vulkanmod$renderTickEnd(boolean tick, CallbackInfo ci) {
        ClientLoader.renderTickEnd();
    }
}
