package net.vulkanmod.visuals.shaderpack;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.lwjgl.vulkan.VK10.*;

/** The post passes run in spec 2.1's order, a program's compute stages (name.csh, then name_a.csh to name_z.csh) before its draw. */
class PackPostOrderTest {
    @Test
    void computeStagesRunBeforeTheirProgramsDraw() {
        List<String> names = new ArrayList<>(List.of("final", "composite2", "composite10", "composite2_a.csh", "deferred", "composite2.csh",
                "prepare.csh", "composite99.csh", "composite99", "composite", "prepare1", "setup1.csh", "setup.csh", "shadowcomp1.csh", "shadowcomp.csh", "begin_b.csh", "begin_a.csh"));
        names.sort(java.util.Comparator.comparingLong(PackPost::passKey));
        assertEquals(List.of("setup.csh", "setup1.csh", "begin_a.csh", "begin_b.csh", "shadowcomp.csh", "shadowcomp1.csh", "prepare.csh", "prepare1", "deferred", "composite", "composite2.csh", "composite2_a.csh",
                "composite2", "composite10", "composite99.csh", "composite99", "final"), names);
        // A shadowcomp or begin program that draws is not one of these
        assertEquals(Long.MAX_VALUE, PackPost.passKey("shadowcomp"));
        assertEquals(Long.MAX_VALUE, PackPost.passKey("begin"));
    }

    @Test
    void onlyColorimgImagesBind() {
        assertEquals(5, PackPost.storageImage(new PackGlslTranslator.Opaque("colorimg5", "image2D", 0)));
        assertEquals(-1, PackPost.storageImage(new PackGlslTranslator.Opaque("skyViewLUT", "image2D", 0)));
        assertEquals(-1, PackPost.storageImage(new PackGlslTranslator.Opaque("colorimg5", "image3D", 0)));
    }

    @Test
    void postProgramsBlendAsShadersPropertiesSays() throws Exception {
        // Noble's bloom: each upsample adds the smaller tile onto the tile already in the buffer
        PackProperties properties = PackProperties.parse("""
                blend.composite16 = ONE SRC_ALPHA ONE ONE
                blend.composite17 = ONE SRC_ALPHA ONE ONE
                blend.composite17.colortex2 = off
                blend.composite18.gaux1 = SRC_ALPHA ONE_MINUS_SRC_ALPHA ONE ONE
                """, java.util.Map.of());
        int f16 = VK_FORMAT_R16G16B16A16_SFLOAT;
        int[][] one = PackPost.blends(properties, "composite16", new int[]{5}, new int[]{f16}, null);
        assertArrayEquals(new int[]{VK_BLEND_FACTOR_ONE, VK_BLEND_FACTOR_SRC_ALPHA, VK_BLEND_FACTOR_ONE, VK_BLEND_FACTOR_ONE}, one[0]);
        int[][] two = PackPost.blends(properties, "composite17", new int[]{5, 2, 6}, new int[]{f16, f16, VK_FORMAT_R32_UINT}, null);
        assertArrayEquals(new int[]{VK_BLEND_FACTOR_ONE, VK_BLEND_FACTOR_SRC_ALPHA, VK_BLEND_FACTOR_ONE, VK_BLEND_FACTOR_ONE}, two[0]);
        assertNull(two[1]);
        assertNull(two[2]);
        int[][] alias = PackPost.blends(properties, "composite18", new int[]{4, 0}, new int[]{f16, f16}, null);
        assertArrayEquals(new int[]{VK_BLEND_FACTOR_SRC_ALPHA, VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA, VK_BLEND_FACTOR_ONE, VK_BLEND_FACTOR_ONE}, alias[0]);
        assertNull(alias[1]);
        assertNull(PackPost.blends(properties, "composite", new int[]{0}, new int[]{f16}, null)[0]);
    }
}
