package net.vulkanmod.vulkan.memory;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 2026-11-30 (audit): a staging buffer grew to (size + copy) * 2 in int arithmetic, negative past ~1 GB, and kept the old buffer's used
 * bytes as dead space in the new one; it never shrank after a reload had staged a whole atlas.
 */
class StagingBufferSizeTest {
    private static final int MB = 1024 * 1024;

    @Test
    void aBufferDoublesOrTakesTheCopy() {
        assertEquals(60 * MB, StagingBuffer.grownSize(30 * MB, 10 * MB));
        assertEquals(340 * MB, StagingBuffer.grownSize(30 * MB, 340 * MB), "a whole atlas at once");
    }

    @Test
    void theSizeNeverOverflows() {
        int big = 1200 * MB;
        int grown = StagingBuffer.grownSize(big, 900 * MB);
        assertTrue(grown > 0, "positive: " + grown);
        assertEquals(StagingBuffer.MAX_SIZE, grown);
        assertThrows(IllegalArgumentException.class, () -> StagingBuffer.grownSize(30 * MB, Integer.MAX_VALUE));
    }
}
