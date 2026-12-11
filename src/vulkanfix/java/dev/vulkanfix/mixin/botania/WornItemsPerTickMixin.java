package dev.vulkanfix.mixin.botania;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.world.Container;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.lang.ref.WeakReference;

/**
 * 2026-12-11 (Prominence II stutter): Botania's bound-block overlay asks for the player's worn items every frame
 * (BoundBlockRenderer.onWorldRenderLast, through EquipmentHandler.getAllWorn), and its Trinkets integration answers with a fresh copy
 * of every trinket, which under Accessories' Trinkets layer (TCLayer) also rebuilds every slot's inventory wrapper: about a fifth of
 * the render thread's allocation. The answer is a snapshot, so on the render thread the same entity in the same game tick gets the
 * tick's snapshot again; other threads, the server's among them, are answered as before.
 */
// Another mod's class, absent from the build's classpath: @Pseudo lets the annotation processor pass it
@Pseudo
@Mixin(targets = "vazkii.botania.fabric.integration.trinkets.TrinketsIntegration", remap = false)
public abstract class WornItemsPerTickMixin {
    @Unique
    private static WeakReference<LivingEntity> vulkanfix$entity = new WeakReference<>(null);
    @Unique
    private static long vulkanfix$tick = Long.MIN_VALUE;
    @Unique
    private static Container vulkanfix$worn;

    @Inject(method = "getAllWornItems", at = @At("HEAD"), cancellable = true, remap = false)
    private void vulkanfix$sameTick(LivingEntity entity, CallbackInfoReturnable<Container> cir) {
        if (entity == null || !RenderSystem.isOnRenderThread()) return;
        if (vulkanfix$worn != null && vulkanfix$entity.get() == entity && vulkanfix$tick == entity.level().getGameTime()) {
            cir.setReturnValue(vulkanfix$worn);
        }
    }

    @Inject(method = "getAllWornItems", at = @At("RETURN"), remap = false)
    private void vulkanfix$keepTick(LivingEntity entity, CallbackInfoReturnable<Container> cir) {
        if (entity == null || !RenderSystem.isOnRenderThread()) return;
        vulkanfix$entity = new WeakReference<>(entity);
        vulkanfix$tick = entity.level().getGameTime();
        vulkanfix$worn = cir.getReturnValue();
    }
}
