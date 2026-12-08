package net.vulkanmod.visuals.shaderpack;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.GameType;
import net.vulkanmod.mixin.visuals.GameRendererHandInvoker;
import net.vulkanmod.visuals.VisualsLog;
import net.vulkanmod.visuals.vk.VkFrames;
import org.joml.Matrix4f;

/**
 * The first-person hand for a running pack's gbuffers_hand (spec 2.1: the hand is a gbuffers program, drawn before the deferred
 * passes), as Iris's HandRenderer does it: right before the pack runs, the hands are drawn with renderItemInHand's own setup (its
 * field of view without the FOV effects, the hurt tilt and the view bobbing in the pose, an identity model-view) while
 * PackEntityCapture keeps their draws as HAND batches; the pack draws them over its terrain with that projection, its depth scaled by
 * MC_HAND_DEPTH (0.125) so the hand stays in front of the level and packs can tell it by depth. renderItemInHand's own hands are
 * then left out for the frame (ItemInHandRendererPackMixin).
 */
public final class PackHand {
    /** OptiFine's MC_HAND_DEPTH: the hand's depth range scale. */
    static final float HAND_DEPTH = 0.125f;
    private static long drawnSerial = Long.MIN_VALUE;
    private static boolean rendering;
    private static boolean failed;

    private PackHand() {
    }

    /**
     * PackRuntime.postProcess, before the pack runs: draws the hands into PackEntityCapture when renderItemInHand would draw them.
     * Returns whether it did.
     */
    static boolean render() {
        Minecraft mc = Minecraft.getInstance();
        GameRenderer gameRenderer = mc.gameRenderer;
        if (failed || mc.player == null || mc.gameMode == null || !(gameRenderer instanceof GameRendererHandInvoker invoker)) return false;
        if (!invoker.vulkananchor$rendersHand() || !mc.options.getCameraType().isFirstPerson() || mc.options.hideGui
                || mc.gameMode.getPlayerMode() == GameType.SPECTATOR) return false;
        if (mc.getCameraEntity() instanceof LivingEntity living && living.isSleeping()) return false;
        float partialTick = mc.getFrameTime();
        Camera camera = gameRenderer.getMainCamera();
        Matrix4f projection = new Matrix4f().scale(1, 1, HAND_DEPTH)
                .mul(gameRenderer.getProjectionMatrix(invoker.vulkananchor$getFov(camera, partialTick, false)));
        PoseStack pose = new PoseStack();
        invoker.vulkananchor$bobHurt(pose, partialTick);
        if (mc.options.bobView().get()) invoker.vulkananchor$bobView(pose, partialTick);
        PackEntityCapture.openHand(projection);
        rendering = true;
        try {
            gameRenderer.lightTexture().turnOnLightLayer();
            var buffers = mc.renderBuffers().bufferSource();
            gameRenderer.itemInHandRenderer.renderHandsWithItems(partialTick, pose, buffers, mc.player,
                    mc.getEntityRenderDispatcher().getPackedLightCoords(mc.player, partialTick));
            buffers.endBatch();
            gameRenderer.lightTexture().turnOffLightLayer();
            drawnSerial = VkFrames.serial();
            return true;
        } catch (RuntimeException e) {
            // Vanilla's hand comes back for good rather than a hand that throws every frame
            VisualsLog.error("Shader pack hand failed; the game draws the hand again", e);
            failed = true;
            return false;
        } finally {
            rendering = false;
            PackEntityCapture.close();
        }
    }

    /** ItemInHandRendererPackMixin: whether renderItemInHand's hands are left out (the pack drew them this frame). */
    public static boolean skipsVanillaHands() {
        return !rendering && drawnSerial == VkFrames.serial();
    }

    /** A new pack: a hand that failed may be tried again. */
    static void reset() {
        failed = false;
    }
}
