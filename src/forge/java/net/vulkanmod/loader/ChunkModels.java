package net.vulkanmod.loader;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraftforge.client.extensions.common.IClientFluidTypeExtensions;
import net.minecraftforge.client.model.data.ModelData;
import net.minecraftforge.client.model.data.ModelDataManager;

import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * The chunk builder's model and fluid calls, the Forge build's side (FABRIC_1.20.1_PLAN.md, 4.4): Forge's model data, a model's own
 * render types and quads per render type, and Forge's client fluid extensions. Model data is handed around the shared code as Object
 * (a ModelData here). Client only.
 */
public final class ChunkModels {
    /** No model data. */
    public static final Object NO_DATA = ModelData.EMPTY;

    private ChunkModels() {
    }

    /**
     * The model data of a chunk column's block entities, taken on the thread that makes the section's region, as Forge's own chunk task
     * does (ModelDataManager.getAt refreshes the chunk's entries).
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static Map<BlockPos, Object> sectionData(Level level, int sectionX, int sectionZ) {
        ModelDataManager manager = level.getModelDataManager();
        return manager != null ? (Map) manager.getAt(new ChunkPos(sectionX, sectionZ)) : Map.of();
    }

    /** The model's data at a position, from the block entity's (blockEntityData, NO_DATA where none). */
    public static Object modelData(BakedModel model, BlockAndTintGetter region, BlockPos pos, BlockState state, Object blockEntityData) {
        return model.getModelData(region, pos, state, (ModelData) blockEntityData);
    }

    /** The model's render types (Forge's ChunkRenderTypeSet); the random is seeded as for its quads. */
    public static Iterable<RenderType> renderTypes(BakedModel model, BlockState state, RandomSource random, Object data) {
        return model.getRenderTypes(state, random, (ModelData) data);
    }

    /** The model's quads on a side (null: the unculled ones) for one of its render types. */
    public static List<BakedQuad> quads(BakedModel model, BlockState state, Direction side, RandomSource random, Object data, RenderType renderType) {
        return model.getQuads(state, side, random, (ModelData) data, renderType);
    }

    /** Vanilla's block renderer on one render type of a model (where a FRAPI renderer draws it). */
    public static void renderBatched(BlockState state, BlockPos pos, BlockAndTintGetter region, PoseStack pose, VertexConsumer consumer,
                                     boolean checkSides, RandomSource random, Object data, RenderType renderType) {
        Minecraft.getInstance().getBlockRenderer().renderBatched(state, pos, region, pose, consumer, checkSides, random, (ModelData) data, renderType);
    }

    /** A fluid's tint at a position (ARGB). */
    public static int fluidTint(FluidState fluid, BlockAndTintGetter region, BlockPos pos) {
        return IClientFluidTypeExtensions.of(fluid).getTintColor(fluid, region, pos);
    }

    /** A fluid's still, flowing and overlay sprites (the overlay null where it has none) into out[0..2]. */
    public static void fluidSprites(FluidState fluid, BlockAndTintGetter region, BlockPos pos, TextureAtlasSprite[] out) {
        IClientFluidTypeExtensions extensions = IClientFluidTypeExtensions.of(fluid);
        Function<ResourceLocation, TextureAtlasSprite> atlas = Minecraft.getInstance().getTextureAtlas(InventoryMenu.BLOCK_ATLAS);
        out[0] = atlas.apply(extensions.getStillTexture(fluid, region, pos));
        out[1] = atlas.apply(extensions.getFlowingTexture(fluid, region, pos));
        ResourceLocation overlay = extensions.getOverlayTexture(fluid, region, pos);
        out[2] = overlay != null ? atlas.apply(overlay) : null;
    }
}
