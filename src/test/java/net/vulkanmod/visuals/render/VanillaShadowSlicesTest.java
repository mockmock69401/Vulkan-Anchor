package net.vulkanmod.visuals.render;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 2026-11-30 (framedrop rt2 frame CSVs: the render thread's visuals time rose by 1 to 1.5 ms every 8th frame, and those frames
 * were most of the slowest 1%): the far cascade's refresh drew every vanilla caster out to the render distance in its first slice.
 * A refresh now draws each section column in one slice of the eight (ShadowMath.vanillaSlice), and each cascade visits only the
 * grid columns within its reach (VkVanillaShadows.columns) instead of the whole grid.
 */
class VanillaShadowSlicesTest {
    @Test
    void everyColumnIsDrawnInExactlyOneSliceAndTheSlicesAreEven() {
        int slices = ShadowMath.FAR_SLICES;
        int[] count = new int[slices];
        for (int x = -24; x <= 24; x++) {
            for (int z = -24; z <= 24; z++) {
                int s = ShadowMath.vanillaSlice(x, z, slices);
                assertTrue(s >= 0 && s < slices, "slice " + s);
                count[s]++;
            }
        }
        int total = 49 * 49;
        for (int c : count) {
            assertEquals(total / (double) slices, c, total * 0.02, java.util.Arrays.toString(count));
        }
    }

    @Test
    void anUnslicedDrawTakesEveryColumn() {
        assertEquals(0, ShadowMath.vanillaSlice(5, -7, 1));
        assertEquals(0, ShadowMath.vanillaSlice(-123, 456, 0));
    }

    @Test
    void theColumnsWithinReachAreVisited() {
        int width = 49;
        //camera at block 1000.5, reach 64 + 16: the columns whose centres are within it are 58..67
        int first = VkVanillaShadows.firstColumn(1000.5, 80, width), n = VkVanillaShadows.columnCount(1000.5, 80, width);
        assertTrue(first <= 58 && first + n - 1 >= 67, first + " + " + n);
        assertTrue(n < 15, "n " + n);
    }

    @Test
    void aReachAcrossTheGridVisitsEverySlotOnce() {
        int width = 49;
        int first = VkVanillaShadows.firstColumn(-3000, 400, width), n = VkVanillaShadows.columnCount(-3000, 400, width);
        assertEquals(width, n);
        Set<Integer> slots = new HashSet<>();
        for (int c = first; c < first + n; c++) assertTrue(slots.add(Math.floorMod(c, width)), "slot twice");
        //the camera's column is in the middle
        assertTrue(first <= Math.floorDiv(-3000, 16) && Math.floorDiv(-3000, 16) < first + n);
    }

    @Test
    void theSlicesVisitEveryColumnOfARowOnceBetweenThem() {
        int slices = ShadowMath.FAR_SLICES, x0 = -37, nx = 49;
        for (int z = -5; z <= 5; z++) {
            Set<Integer> seen = new HashSet<>();
            for (int slice = 0; slice < slices; slice++) {
                for (int x = x0 + VkVanillaShadows.firstInSlice(x0, z, slice, slices); x < x0 + nx; x += slices) {
                    assertEquals(slice, ShadowMath.vanillaSlice(x, z, slices), "column " + x + " row " + z);
                    assertTrue(seen.add(x), "twice: " + x);
                }
            }
            assertEquals(nx, seen.size(), "row " + z);
        }
        assertEquals(0, VkVanillaShadows.firstInSlice(x0, 3, 0, 1));
    }
}
