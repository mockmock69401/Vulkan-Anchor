package net.vulkanmod.mixin.visuals;

import net.minecraft.client.renderer.ItemInHandRenderer;
import net.vulkanmod.visuals.shaderpack.PackHand;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 2026-12-09: a running shader pack that draws the hand (gbuffers_hand) had PackHand draw it into the pack before the pack ran;
 * GameRenderer.renderItemInHand's own hands are then left out (its fire and in-wall overlays stay).
 */
@Mixin(ItemInHandRenderer.class)
public abstract class ItemInHandRendererPackMixin {
    @Inject(method = "renderHandsWithItems", at = @At("HEAD"), cancellable = true)
    private void vulkananchor$packDrewHands(CallbackInfo ci) {
        if (PackHand.skipsVanillaHands()) ci.cancel();
    }
}
