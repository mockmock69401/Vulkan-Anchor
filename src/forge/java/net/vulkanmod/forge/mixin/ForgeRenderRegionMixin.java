package net.vulkanmod.forge.mixin;

import net.minecraft.world.level.Level;
import net.minecraftforge.client.model.data.ModelDataManager;
import net.minecraftforge.common.extensions.IForgeBlockGetter;
import net.vulkanmod.render.chunk.build.RenderRegion;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/** As Forge's chunk region: the section's region hands out the level's model data manager, for models and renderers that look it up. */
@Mixin(value = RenderRegion.class, remap = false)
public abstract class ForgeRenderRegionMixin implements IForgeBlockGetter {
    @Shadow @Final private Level level;

    @Override
    public ModelDataManager getModelDataManager() {
        return this.level.getModelDataManager();
    }
}
