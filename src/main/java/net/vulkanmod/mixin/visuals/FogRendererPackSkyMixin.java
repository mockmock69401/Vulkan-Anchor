package net.vulkanmod.mixin.visuals;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.FogRenderer;
import net.vulkanmod.visuals.shaderpack.PackSky;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 2026-12-09: FogRenderer.setupColor sets the colour the level's picture is cleared to (the fog's); while a running shader pack
 * draws the sky (LevelRendererPackSkyMixin) the picture starts transparent black instead, so what the game draws over the sky after
 * (clouds, rain) keeps its coverage in alpha for PackPost's merge.
 */
@Mixin(FogRenderer.class)
public abstract class FogRendererPackSkyMixin {
    @Inject(method = "setupColor", at = @At("TAIL"))
    private static void vulkananchor$packSkyClear(Camera camera, float partialTick, ClientLevel level, int renderDistance,
                                                  float darken, CallbackInfo ci) {
        if (PackSky.takes(camera)) RenderSystem.clearColor(0, 0, 0, 0);
    }
}
