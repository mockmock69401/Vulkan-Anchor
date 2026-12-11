package dev.vulkanfix.mixin.obe;

import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 2026-12-11 (Prominence II stutter): Optimized Block Entities answers a block state two of its block entity types accept (a sign:
 * sign and hanging_sign) with null, without caching that, after walking every type it supports and logging a warning, on the render,
 * server and worker threads alike (some 1,500 lines in the user's log). The answer depends on the state alone: a state found
 * ambiguous is answered null at once, and the warning is logged once a block.
 */
// Another mod's class, absent from the build's classpath: @Pseudo lets the annotation processor pass it
@Pseudo
@Mixin(targets = "fr.madu59.obe.client.registry.Registry", remap = false)
public abstract class BlockEntityTypeWarningMixin {
    @Unique
    private static final Set<BlockState> vulkanfix$AMBIGUOUS = ConcurrentHashMap.newKeySet();
    @Unique
    private static final Set<Object> vulkanfix$WARNED = ConcurrentHashMap.newKeySet();

    @Inject(method = "getBlockEntityType", at = @At("HEAD"), cancellable = true, remap = false)
    private static void vulkanfix$knownAmbiguous(BlockState state, CallbackInfoReturnable<Object> cir) {
        if (state != null && vulkanfix$AMBIGUOUS.contains(state)) cir.setReturnValue(null);
    }

    @Redirect(method = "getBlockEntityType", at = @At(value = "INVOKE",
            target = "Lorg/slf4j/Logger;warn(Ljava/lang/String;[Ljava/lang/Object;)V", remap = false), remap = false)
    private static void vulkanfix$warnOnce(Logger logger, String message, Object[] args, BlockState state) {
        if (state != null) vulkanfix$AMBIGUOUS.add(state);
        Object block = state != null ? state.getBlock() : args.length > 0 ? args[0] : null;
        if (block == null || vulkanfix$WARNED.add(block)) logger.warn(message, args);
    }
}
