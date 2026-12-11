package dev.vulkanfix.mixin.ponder;

import it.unimi.dsi.fastutil.longs.Long2IntMap;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.BlockAndTintGetter;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;

/**
 * 2026-12-11 (Prominence II stutter): Create draws contraptions (its airships) on the CPU when Flywheel's backend is off, as under
 * Vulkan Anchor, and catnip's getLight made a BlockPos and a capturing lambda for every vertex before it looked the light up in its
 * cache: about 43 MB a second on the render thread. The cache key is the position's long, so a hit allocates nothing now; only a
 * miss makes the BlockPos and asks the level, as before. An overwrite, not a cancelling inject: that one allocated its callback and
 * a boxed Integer on every vertex.
 */
// Another mod's class, absent from the build's classpath: @Pseudo lets the annotation processor pass it
@Pseudo
@Mixin(targets = "net.createmod.catnip.render.ShadeSeparatingSuperByteBuffer", remap = false)
public abstract class ContraptionLightMixin {
    @Shadow(remap = false)
    @Final
    private static Long2IntMap WORLD_LIGHT_CACHE;

    /**
     * @author vulkanfix
     * @reason the same light from the same cache, without a BlockPos and a lambda for every vertex
     */
    @Overwrite(remap = false)
    private static int getLight(BlockAndTintGetter level, Vector4f pos) {
        //BlockPos.containing(x, y, z): each coordinate floored
        int x = Mth.floor(pos.x()), y = Mth.floor(pos.y()), z = Mth.floor(pos.z());
        long key = BlockPos.asLong(x, y, z);
        Long2IntMap cache = WORLD_LIGHT_CACHE;
        if (cache.containsKey(key)) return cache.get(key);
        int light = LevelRenderer.getLightColor(level, new BlockPos(x, y, z));
        cache.put(key, light);
        return light;
    }
}
