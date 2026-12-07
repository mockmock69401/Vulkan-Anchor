package net.vulkanmod.render.vertex;

import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.world.level.block.state.BlockState;
import net.vulkanmod.Initializer;
import net.vulkanmod.render.PipelineManager;
import net.vulkanmod.render.util.SortUtil;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;

public class TerrainBufferBuilder {
    private static final Logger LOGGER = Initializer.LOGGER;
    private static final MemoryUtil.MemoryAllocator ALLOCATOR = MemoryUtil.getAllocator(false);

    private int capacity;
    protected long bufferPtr;
    protected int nextElementByte;
    private int vertexCount;

    private int renderedBufferCount;
    private int renderedBufferPointer;

    private final VertexFormat format;

    private boolean building;

    private final QuadSorter quadSorter = new QuadSorter();

    private boolean needsSorting;
    private boolean indexOnly;

    protected VertexBuilder vertexBuilder;
    /** The compressed vertex's last 4 bytes (CustomVertexFormat's UV2, unused before) carry the terrain flags (see setOpaque). */
    private final boolean flagged;
    private int flags;

    public TerrainBufferBuilder(int size) {
        this.bufferPtr = ALLOCATOR.malloc(size);
        this.capacity = size;

        this.format = PipelineManager.TERRAIN_VERTEX_FORMAT;
        this.vertexBuilder = PipelineManager.TERRAIN_VERTEX_FORMAT == CustomVertexFormat.COMPRESSED_TERRAIN
                ? new VertexBuilder.CompressedVertexBuilder() : new VertexBuilder.DefaultVertexBuilder();
        this.flagged = this.vertexBuilder instanceof VertexBuilder.CompressedVertexBuilder;
    }

    /** The flag bit in UV2.x (terrain.vsh, shadow/vanilla.vert). */
    public static final int TERRAIN_OPAQUE_FLAG = 1;
    /** 2026-12-06 (shader packs): a water quad's flag bit in UV2.x, for the packs' gbuffers_water (PackTerrainGlsl). */
    public static final int TERRAIN_WATER_FLAG = 2;

    /**
     * 2026-11-15 (session 23, Conquest's coal ore): the vertices that follow are a solid-layer block's. Vanilla draws the solid layer
     * without an alpha test or blending, so a texture's alpha means nothing there; we draw the solid layer in the cutout pass
     * (uniqueOpaqueLayer, BuildTask's compaction), where it cut holes (Conquest Reforged's coal ore, Faithful's netherite) and leaked
     * into the scene's mark codes (alpha 245 / 246 read as polished / metal: the ore's specks mirrored the sky). terrain.vsh passes the
     * flag on and the terrain fragment shaders take such texels as opaque.
     */
    public void setOpaque(boolean opaque) {
        this.flags = opaque ? this.flags | TERRAIN_OPAQUE_FLAG : this.flags & ~TERRAIN_OPAQUE_FLAG;
    }

    public boolean isOpaque() {
        return (this.flags & TERRAIN_OPAQUE_FLAG) != 0;
    }

    /** The vertices that follow are water's (LiquidRenderer). */
    public void setWater(boolean water) {
        this.flags = water ? this.flags | TERRAIN_WATER_FLAG : this.flags & ~TERRAIN_WATER_FLAG;
    }

    public void ensureCapacity() {
        this.ensureCapacity(this.format.getVertexSize() * 4);
    }

    private void ensureCapacity(int size) {
        if (this.nextElementByte + size > this.capacity) {
            int capacity = this.capacity;
            int newSize = (capacity + size) * 2;
            this.resize(newSize);
        }
    }

    private void resize(int i) {
        this.bufferPtr = ALLOCATOR.realloc(this.bufferPtr, i);
        LOGGER.debug("Needed to grow BufferBuilder buffer: Old size {} bytes, new size {} bytes.", this.capacity, i);
        if (this.bufferPtr == 0L) {
            throw new OutOfMemoryError("Failed to resize buffer from " + this.capacity + " bytes to " + i + " bytes");
        } else {
            this.capacity = i;
        }
    }

    public void setupQuadSorting(float x, float y, float z) {
        this.quadSorter.setQuadSortOrigin(x, y, z);
        this.needsSorting = true;
    }

    public QuadSorter.SortState getSortState() {
        return this.quadSorter.getSortState();
    }

    public void restoreSortState(QuadSorter.SortState sortState) {
        this.vertexCount = sortState.vertexCount;
        this.nextElementByte = this.renderedBufferPointer;

        this.quadSorter.restoreSortState(sortState);

        this.indexOnly = true;
    }

    public void setIndexOnly() {
        this.indexOnly = true;
    }

    public void begin() {
        if (this.building) {
            throw new IllegalStateException("Already building!");
        } else {
            this.building = true;
        }
    }

    public void setupQuadSortingPoints() {
        this.quadSorter.setupQuadSortingPoints(this.bufferPtr + this.renderedBufferPointer, this.vertexCount, this.format);
    }

    public boolean isCurrentBatchEmpty() {
        return this.vertexCount == 0;
    }

    @Nullable
    public RenderedBuffer end() {
        this.ensureDrawing();
        if (this.isCurrentBatchEmpty()) {
            this.reset();
            return null;
        } else {
            RenderedBuffer renderedBuffer = this.storeRenderedBuffer();
            this.reset();
            return renderedBuffer;
        }
    }

    private void ensureDrawing() {
        if (!this.building) {
            throw new IllegalStateException("Not building!");
        }
    }

    private RenderedBuffer storeRenderedBuffer() {
        int indexCount = this.vertexCount / 4 * 6;
        int vertexBufferSize = !this.indexOnly ? this.vertexCount * this.format.getVertexSize() : 0;
        VertexFormat.IndexType indexType = VertexFormat.IndexType.least(indexCount);

        boolean sequentialIndexing;
        int size;

        if (this.needsSorting) {
            int indexBufferSize = indexCount * indexType.bytes;
            this.ensureCapacity(indexBufferSize);

            this.quadSorter.putSortedQuadIndices(this, indexType);

            sequentialIndexing = false;
            this.nextElementByte += indexBufferSize;
            size = vertexBufferSize + indexBufferSize;
        } else {
            sequentialIndexing = true;
            size = vertexBufferSize;
        }

        int ptr = this.renderedBufferPointer;
        this.renderedBufferPointer += size;
        ++this.renderedBufferCount;

        DrawState drawState = new DrawState(this.format.getVertexSize(), this.vertexCount, indexCount, indexType, this.indexOnly, sequentialIndexing);
        return new RenderedBuffer(ptr, drawState);
    }

    public void reset() {
        this.building = false;
        this.vertexCount = 0;

        this.indexOnly = false;
        this.needsSorting = false;
    }

    void releaseRenderedBuffer() {
        if (this.renderedBufferCount > 0 && --this.renderedBufferCount == 0) {
            this.clear();
        }

    }

    public void clear() {
        if (this.renderedBufferCount > 0) {
            LOGGER.warn("Clearing BufferBuilder with unused batches");
        }

        this.discard();
    }

    public void close() {
        if (this.bufferPtr != 0L) {
            ALLOCATOR.free(this.bufferPtr);
            this.bufferPtr = 0L;
        }

        this.capacity = 0;
        this.discard();
        this.building = false;
    }

    public void discard() {
        this.renderedBufferCount = 0;
        this.renderedBufferPointer = 0;
        this.nextElementByte = 0;
    }

    public boolean building() {
        return this.building;
    }

    public void endVertex() {
        this.nextElementByte += this.vertexBuilder.getStride();
        ++this.vertexCount;
    }

    public void vertex(float x, float y, float z, int color, float u, float v, int light, int packedNormal) {
        final long ptr = this.bufferPtr + this.nextElementByte;
        this.vertexBuilder.vertex(ptr, x, y, z, color, u, v, light, packedNormal);
        //2026-12-06 (shader packs): the quad's normal rides in the flags' upper bytes (UV2.x bits 8..15 its x, UV2.y its y and z, each a
        // signed byte, any scale; all zero when the caller gave none), for the packs' gbuffers; bit 0 stays the opaque flag
        if (this.flagged) MemoryUtil.memPutInt(ptr + 16, this.flags | (packedNormal & 0xFFFFFF) << 8);
        this.endVertex();
    }

    public void setBlockAttributes(BlockState blockState) {
    }

    public long getPtr() {
        return this.bufferPtr + this.nextElementByte;
    }

    public int getVertexCount() {
        return vertexCount;
    }

    public class RenderedBuffer {
        private final int pointer;
        private final DrawState drawState;
        private boolean released;

        RenderedBuffer(int pointer, DrawState drawState) {
            this.pointer = pointer;
            this.drawState = drawState;
        }

        public ByteBuffer vertexBuffer() {
            int start = this.pointer + this.drawState.vertexBufferStart();
            int end = this.pointer + this.drawState.vertexBufferEnd();
            return MemoryUtil.memByteBuffer(TerrainBufferBuilder.this.bufferPtr + start, end - start);
        }

        public ByteBuffer indexBuffer() {
            int start = this.pointer + this.drawState.indexBufferStart();
            int end = this.pointer + this.drawState.indexBufferEnd();
            return MemoryUtil.memByteBuffer(TerrainBufferBuilder.this.bufferPtr + start, end - start);
        }

        public DrawState drawState() {
            return this.drawState;
        }

        public boolean isEmpty() {
            return this.drawState.vertexCount == 0;
        }

        public void release() {
            if (this.released) {
                throw new IllegalStateException("Buffer has already been released!");
            } else {
                TerrainBufferBuilder.this.releaseRenderedBuffer();
                this.released = true;
            }
        }
    }

    public record DrawState(int vertexSize, int vertexCount, int indexCount, VertexFormat.IndexType indexType,
                            boolean indexOnly, boolean sequentialIndex) {

        public int vertexBufferSize() {
            return this.vertexCount * this.vertexSize;
        }

        public int vertexBufferStart() {
            return 0;
        }

        public int vertexBufferEnd() {
            return this.vertexBufferSize();
        }

        public int indexBufferStart() {
            return this.indexOnly ? 0 : this.vertexBufferEnd();
        }

        public int indexBufferEnd() {
            return this.indexBufferStart() + this.indexBufferSize();
        }

        private int indexBufferSize() {
            return this.sequentialIndex ? 0 : this.indexCount * this.indexType.bytes;
        }

        public int bufferSize() {
            return this.indexBufferEnd();
        }

        public int vertexCount() {
            return this.vertexCount;
        }

        public int indexCount() {
            return this.indexCount;
        }

        public VertexFormat.IndexType indexType() {
            return this.indexType;
        }

        public boolean indexOnly() {
            return this.indexOnly;
        }

        public boolean sequentialIndex() {
            return this.sequentialIndex;
        }
    }
}

