package net.vulkanmod.fabric.mixin;

import net.fabricmc.fabric.api.rendering.data.v1.RenderAttachedBlockView;
import net.minecraft.core.BlockPos;
import net.vulkanmod.loader.ChunkModels;
import net.vulkanmod.render.chunk.build.RenderRegion;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;

/**
 * As Fabric API's chunk region: the section's region is a RenderAttachedBlockView and answers FabricBlockView's render data from what
 * ChunkModels.sectionData took on the render thread. 2026-12-11 (Prominence II): Lootr's barrel model casts the region to
 * RenderAttachedBlockView; the ClassCastException ended the chunk builder threads one by one, and no terrain was drawn after.
 */
@Mixin(value = RenderRegion.class, remap = false)
public abstract class FabricRenderRegionMixin implements RenderAttachedBlockView {
    @Override
    public @Nullable Object getBlockEntityRenderAttachment(BlockPos pos) {
        return ((RenderRegion) (Object) this).getModelData(pos) instanceof ChunkModels.RenderData data ? data.attachment() : null;
    }

    @Override
    public @Nullable Object getBlockEntityRenderData(BlockPos pos) {
        return ((RenderRegion) (Object) this).getModelData(pos) instanceof ChunkModels.RenderData data ? data.renderData() : null;
    }
}
