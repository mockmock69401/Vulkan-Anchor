package net.vulkanmod.mixin.visuals;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.LevelRenderer;
import net.vulkanmod.visuals.shaderpack.PackSky;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 2026-12-09: a running shader pack draws the sky (gbuffers_skybasic, gbuffers_skytextured): renderSky builds PackSky's geometry
 * instead of drawing vanilla's into Vulkan Anchor's picture.
 */
@Mixin(LevelRenderer.class)
public abstract class LevelRendererPackSkyMixin {
    @Inject(method = "renderSky", at = @At("HEAD"), cancellable = true)
    private void vulkananchor$packSky(PoseStack poseStack, Matrix4f projection, float partialTick, Camera camera, boolean thickFog,
                                      Runnable setupFog, CallbackInfo ci) {
        if (net.vulkanmod.loader.ClientLoader.levelDrawsOwnSky() || !PackSky.takes(camera)) return;
        PackSky.build(camera, partialTick);
        ci.cancel();
    }

}
