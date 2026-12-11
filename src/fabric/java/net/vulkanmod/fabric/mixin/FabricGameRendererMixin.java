package net.vulkanmod.fabric.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.GameRenderer;
import net.vulkanmod.loader.ClientLoader;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Forge's ViewportEvent hooks as ClientLoader's: the camera's yaw right after the camera is set up for the frame (ComputeCameraAngles),
 * and the field of view from the options at the end of getFov (ComputeFov with usedConfiguredFov).
 */
@Mixin(GameRenderer.class)
public class FabricGameRendererMixin {
    @Shadow @Final private Camera mainCamera;

    @Inject(method = "renderLevel", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Camera;setup(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/world/entity/Entity;ZZF)V", shift = At.Shift.AFTER))
    private void vulkanmod$cameraYaw(float partialTick, long finishNanos, PoseStack poseStack, CallbackInfo ci) {
        if (!ClientLoader.changesCameraYaw()) return;
        Camera camera = this.mainCamera;
        ((CameraRotation) camera).vulkanmod$setRotation((float) ClientLoader.cameraYaw(camera.getYRot()), camera.getXRot());
    }

    @Inject(method = "getFov", at = @At("RETURN"), cancellable = true)
    private void vulkanmod$configuredFov(Camera camera, float partialTick, boolean useFovSetting, CallbackInfoReturnable<Double> cir) {
        if (useFovSetting) cir.setReturnValue(ClientLoader.configuredFov(cir.getReturnValue()));
    }
}
