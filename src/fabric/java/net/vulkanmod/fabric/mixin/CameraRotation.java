package net.vulkanmod.fabric.mixin;

import net.minecraft.client.Camera;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Camera.setRotation, which Forge's ComputeCameraAngles reaches through its own setter. */
@Mixin(Camera.class)
public interface CameraRotation {
    @Invoker("setRotation")
    void vulkanmod$setRotation(float yaw, float pitch);
}
