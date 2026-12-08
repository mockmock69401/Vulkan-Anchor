package net.vulkanmod.mixin.visuals;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/** What PackHand needs of GameRenderer to draw the hand as renderItemInHand does, for a shader pack's gbuffers_hand. */
@Mixin(GameRenderer.class)
public interface GameRendererHandInvoker {
    @Invoker("getFov")
    double vulkananchor$getFov(Camera camera, float partialTick, boolean useFovSetting);

    @Invoker("bobHurt")
    void vulkananchor$bobHurt(PoseStack poseStack, float partialTick);

    @Invoker("bobView")
    void vulkananchor$bobView(PoseStack poseStack, float partialTick);

    @Accessor("renderHand")
    boolean vulkananchor$rendersHand();
}
