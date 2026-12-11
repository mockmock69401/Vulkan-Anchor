package net.vulkanmod.loader;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.fabricmc.fabric.api.client.render.fluid.v1.FluidRenderHandler;
import net.fabricmc.fabric.api.client.render.fluid.v1.FluidRenderHandlerRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ItemBlockRenderTypes;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;

import java.util.List;
import java.util.Map;

/**
 * The chunk builder's model and fluid calls, the Fabric build's side (FABRIC_1.20.1_PLAN.md, 4.4). Vanilla models have no model data and
 * one render type each (ItemBlockRenderTypes); a FRAPI model reads a block entity's render data itself, through the section's region
 * (Fabric API's FabricBlockView), when vanilla's block renderer draws it (renderBatched, where Fabric's renderer takes over). Fluids come
 * from Fabric API's fluid render handlers. Client only.
 */
public final class ChunkModels {
    /** No model data: Fabric models take none. */
    public static final Object NO_DATA = null;

    private ChunkModels() {
    }

    /** Nothing is taken for the section: a FRAPI model asks the region for a block entity's render data while it is drawn. */
    public static Map<BlockPos, Object> sectionData(Level level, int sectionX, int sectionZ) {
        return Map.of();
    }

    public static Object modelData(BakedModel model, BlockAndTintGetter region, BlockPos pos, BlockState state, Object blockEntityData) {
        return NO_DATA;
    }

    /** The block's one render type (vanilla's chunk layer for it). */
    public static Iterable<RenderType> renderTypes(BakedModel model, BlockState state, RandomSource random, Object data) {
        return List.of(ItemBlockRenderTypes.getChunkRenderType(state));
    }

    /** The model's quads on a side (null: the unculled ones). */
    public static List<BakedQuad> quads(BakedModel model, BlockState state, Direction side, RandomSource random, Object data, RenderType renderType) {
        return model.getQuads(state, side, random);
    }

    /** Vanilla's block renderer on a model (Fabric's renderer, Indigo or another, draws FRAPI models there). */
    public static void renderBatched(BlockState state, BlockPos pos, BlockAndTintGetter region, PoseStack pose, VertexConsumer consumer,
                                     boolean checkSides, RandomSource random, Object data, RenderType renderType) {
        Minecraft.getInstance().getBlockRenderer().renderBatched(state, pos, region, pose, consumer, checkSides, random);
    }

    private static FluidRenderHandler handler(FluidState fluid) {
        FluidRenderHandler handler = FluidRenderHandlerRegistry.INSTANCE.get(fluid.getType());
        return handler != null ? handler : FluidRenderHandlerRegistry.INSTANCE.get(Fluids.WATER);
    }

    /** A fluid's tint at a position (ARGB, opaque). */
    public static int fluidTint(FluidState fluid, BlockAndTintGetter region, BlockPos pos) {
        return 0xFF000000 | handler(fluid).getFluidColor(region, pos, fluid);
    }

    /** A fluid's still, flowing and overlay sprites (the overlay null where it has none) into out[0..2]. */
    public static void fluidSprites(FluidState fluid, BlockAndTintGetter region, BlockPos pos, TextureAtlasSprite[] out) {
        TextureAtlasSprite[] sprites = handler(fluid).getFluidSprites(region, pos, fluid);
        out[0] = sprites[0];
        out[1] = sprites[1];
        out[2] = sprites.length > 2 ? sprites[2] : null;
    }
}
