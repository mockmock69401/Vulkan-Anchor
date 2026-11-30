package net.vulkanmod.render.chunk;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 2026-11-30 (audit): the area grid's height came from (sections - minY / 16) with a bit test, which left too few layers for some
 * modded dimensions (an index out of bounds on the render thread when a section above the last layer was placed) and one too many
 * for the overworld. getChunkArea counts layers of 8 sections from the level's bottom, so the grid needs ceil(sections / 8).
 */
class ChunkAreaLayersTest {
    @Test
    void layersCoverEverySectionFromTheBottom() {
        assertEquals(3, ChunkAreaManager.areaLayers(24)); //overworld: -64..320
        assertEquals(2, ChunkAreaManager.areaLayers(16)); //nether, end: 0..256
        assertEquals(2, ChunkAreaManager.areaLayers(12)); //minY 64, 192 blocks: the old formula gave 1
        assertEquals(1, ChunkAreaManager.areaLayers(2));  //a 32-block dimension: the old formula gave 0
        assertEquals(1, ChunkAreaManager.areaLayers(8));
        assertEquals(2, ChunkAreaManager.areaLayers(9));
        assertEquals(32, ChunkAreaManager.areaLayers(254)); //the largest height a datapack may set: 4064 blocks
    }
}
