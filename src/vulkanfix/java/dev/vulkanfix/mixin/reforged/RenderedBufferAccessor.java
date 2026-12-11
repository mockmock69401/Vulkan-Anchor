package dev.vulkanfix.mixin.reforged;

import com.mojang.blaze3d.vertex.BufferBuilder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Whether a RenderedBuffer was released; release() throws when called twice. */
@Mixin(BufferBuilder.RenderedBuffer.class)
public interface RenderedBufferAccessor {
    @Accessor("released")
    boolean vulkanfix$released();
}
