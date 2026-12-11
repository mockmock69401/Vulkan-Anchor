package dev.vulkanfix.mixin.fragmentum;

import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

/**
 * 2026-12-11 (Prominence II stutter): Aquamirae asks Deferred.get() for its Ship Graveyard Echo in the render-distance check of every
 * item entity, every frame, and each call went through fragmentum's Kotlin lazy holder (about 6% of the render thread's frame
 * samples). A value from a built-in registry (items, blocks, effects) never changes once bound, so the first one is kept; a value
 * of a data-driven registry is asked as before, since a world may bind another.
 */
// Another mod's class, absent from the build's classpath: @Pseudo lets the annotation processor pass it
@Pseudo
@Mixin(targets = "dev.obscuria.fragmentum.registry.DeferredImpl", remap = false)
public abstract class DeferredValueMixin {
    @Shadow(remap = false)
    private Holder<Object> getHolder() {
        throw new AssertionError();
    }

    @Unique
    private volatile Object vulkanfix$value;
    //decided once: a data-driven registry's value is never kept
    @Unique
    private volatile boolean vulkanfix$notKept;

    /**
     * @author vulkanfix
     * @reason the holder's value, kept once bound when its registry is a built-in one
     */
    @Overwrite(remap = false)
    public Object getValue() {
        Object value = this.vulkanfix$value;
        if (value != null) return value;
        value = this.getHolder().value();
        if (value != null && !this.vulkanfix$notKept) {
            if (vulkanfix$builtIn(this.getHolder())) this.vulkanfix$value = value;
            else this.vulkanfix$notKept = true;
        }
        return value;
    }

    @Unique
    private static boolean vulkanfix$builtIn(Holder<?> holder) {
        return holder instanceof Holder.Reference<?> ref && ref.isBound() && BuiltInRegistries.REGISTRY.containsKey(ref.key().registry());
    }
}
