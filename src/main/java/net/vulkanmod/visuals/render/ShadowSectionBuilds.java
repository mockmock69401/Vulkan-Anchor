package net.vulkanmod.visuals.render;

import net.vulkanmod.render.chunk.ChunkStatusMap;
import net.vulkanmod.render.chunk.RenderSection;
import net.vulkanmod.render.chunk.SectionGrid;
import net.vulkanmod.render.chunk.WorldRenderer;
import net.vulkanmod.visuals.shaderpack.PackRuntime;
import org.joml.Matrix4f;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 2026-12-07 (the user: the shadow map behind the player, then the same for Vulkan Anchor's own sun shadows): which unbuilt terrain
 * sections SectionGraph builds though its walk from the camera did not reach them, because a shadow map draws them. VulkanMod
 * builds a section once the camera sees it, so a tree behind the player cast no shadow in front of them until they had turned
 * round. The sections asked for are those in a running shader pack's shadow box (PackRuntime) and in the light box of Vulkan
 * Anchor's close and near sun cascades, out to the shadow distance. The far cascade is left out: its vanilla casters reach the
 * render distance, so it would build nearly every section around the player.
 * <p>
 * Render thread only.
 */
public final class ShadowSectionBuilds {
    /** A cascade's box counts this long after it was last drawn (a near cascade refreshes every few seconds while shadows are on). */
    private static final long FRESH_NANOS = 10_000_000_000L;

    private record Box(Matrix4f viewProjection, double camX, double camY, double camZ, float reach, long nanos) {
    }

    private static final Map<ShadowMath.Which, Box> BOXES = new HashMap<>();

    private ShadowSectionBuilds() {
    }

    /** VkShadowMaps: a cascade's vanilla casters were drawn with this box and caster radius. */
    static void drawn(ShadowMath.Which which, ShadowMath.Cascade cascade, float casterRadius) {
        if (which == ShadowMath.Which.FAR || cascade == null) return;
        long now = System.nanoTime();
        Box old = BOXES.put(which, new Box(new Matrix4f(cascade.viewProjection()), cascade.cameraX(), cascade.cameraY(), cascade.cameraZ(),
                casterRadius + 16, now));
        //A new box: the graph may be idle (every visible section built), so it walks again and queues the box's sections
        if (old == null || now - old.nanos > FRESH_NANOS) {
            WorldRenderer world = WorldRenderer.getInstance();
            if (world != null) world.scheduleGraphUpdate();
        }
    }

    /** SectionGraph: whether any shadow map asks for sections (else wanted is never true). */
    public static boolean any() {
        if (PackRuntime.drawsShadowMap()) return true;
        long now = System.nanoTime();
        for (Box b : BOXES.values()) {
            if (now - b.nanos <= FRESH_NANOS) return true;
        }
        return false;
    }

    /**
     * SectionGraph, a few times a second: the grid's unbuilt sections over ready chunks that a shadow map draws, into out. Only
     * the section columns within the maps' reach of the camera are looked at (VkVanillaShadows.sections' way): the whole grid
     * (26,000 sections at render distance 16, most of them unbuilt outside the view) cost the render thread half a millisecond
     * on every graph update.
     */
    public static void collect(SectionGrid sectionGrid, double camX, double camZ, List<RenderSection> out) {
        RenderSection[] grid = sectionGrid.sections;
        int width = sectionGrid.getGridWidth(), height = sectionGrid.getGridHeight();
        if (grid == null || width <= 0 || height <= 0 || grid.length != width * height * width) return;
        float reach = (float) reach(camX, camZ);
        if (reach <= 0) return;
        int x0 = VkVanillaShadows.firstColumn(camX, reach, width), nx = VkVanillaShadows.columnCount(camX, reach, width);
        int z0 = VkVanillaShadows.firstColumn(camZ, reach, width), nz = VkVanillaShadows.columnCount(camZ, reach, width);
        ChunkStatusMap ready = ChunkStatusMap.INSTANCE;
        for (int z = z0; z < z0 + nz; z++) {
            int gz = Math.floorMod(z, width);
            for (int x = x0; x < x0 + nx; x++) {
                int gx = Math.floorMod(x, width);
                for (int y = 0; y < height; y++) {
                    RenderSection s = grid[(gz * height + y) * width + gx];
                    if (s == null || !s.isDirty()) continue;
                    if (ready != null && !ready.chunkRenderReady(s.xOffset() >> 4, s.zOffset() >> 4)) continue;
                    if (wanted(s.xOffset(), s.yOffset(), s.zOffset())) out.add(s);
                }
            }
        }
    }

    /** How far from (camX, camZ), horizontally, a section wanted can be. */
    static double reach(double camX, double camZ) {
        double reach = PackRuntime.shadowReach(camX, camZ);
        long now = System.nanoTime();
        for (Box b : BOXES.values()) {
            if (now - b.nanos > FRESH_NANOS) continue;
            reach = Math.max(reach, b.reach + Math.max(Math.abs(b.camX - camX), Math.abs(b.camZ - camZ)));
        }
        return reach;
    }

    /** SectionGraph: whether a shadow map draws the section whose corner is block (x, y, z). */
    static boolean wanted(int x, int y, int z) {
        if (PackRuntime.castsShadow(x, y, z)) return true;
        long now = System.nanoTime();
        for (Box b : BOXES.values()) {
            if (now - b.nanos > FRESH_NANOS) continue;
            //As VkVanillaShadows.sections and VanillaShadowCasters.inLightBox pick the casters
            if (Math.abs(x + 8 - b.camX) > b.reach || Math.abs(z + 8 - b.camZ) > b.reach) continue;
            if (VanillaShadowCasters.inLightBox(b.viewProjection, (float) (x + 8 - b.camX), (float) (y + 8 - b.camY), (float) (z + 8 - b.camZ))) {
                return true;
            }
        }
        return false;
    }
}
