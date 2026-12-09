package net.vulkanmod.mixin.visuals;

import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.vulkanmod.visuals.render.VanillaBlobShadows;
import net.vulkanmod.visuals.vk.VkFrames;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 2026-11-19: vanilla's round entity shadow is left out in a frame whose sun or moon shadow maps are drawn (VanillaBlobShadows).
 * Optional: without the target the disc stays. 2026-12-02: and FSR's entity motion learns which entities are drawn.
 */
@Mixin(EntityRenderDispatcher.class)
public abstract class EntityRenderDispatcherShadowMixin {
    @Inject(method = "renderShadow", at = @At("HEAD"), cancellable = true, require = 0)
    private static void visuals$hideBlob(CallbackInfo ci) {
        // 2026-12-09: and while a shader pack draws a shadow map, as Iris and OptiFine leave it out then (Arc drew it as black ovals
        // through gbuffers_entities, whose blend is off)
        if (VanillaBlobShadows.hidden(VkFrames.serial()) || net.vulkanmod.visuals.shaderpack.PackRuntime.drawsShadowMap()) ci.cancel();
    }

    /**
     * 2026-12-02 (FSR upscaling): each entity drawn, in order, so FSR's entity motion pairs only the same entities' draws
     * (FsrMotionCapture.entity counts only inside the level's entity section). Here and not at LevelRenderer.renderEntity: Reforged's
     * LevelRendererMixin draws the entity at that method's head and cancels it, so a later head injection never runs.
     */
    @Inject(method = "render", at = @At("HEAD"), require = 0)
    private void visuals$entityDrawn(net.minecraft.world.entity.Entity entity, double x, double y, double z, float yaw, float partialTick,
                                     com.mojang.blaze3d.vertex.PoseStack poseStack, net.minecraft.client.renderer.MultiBufferSource buffers,
                                     int light, CallbackInfo ci) {
        net.vulkanmod.visuals.fsr.FsrMotionCapture.entity(entity.getId());
    }
}
