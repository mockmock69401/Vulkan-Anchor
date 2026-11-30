package net.vulkanmod.vulkan.memory;

import net.vulkanmod.render.chunk.util.Util;
import net.vulkanmod.vulkan.util.VUtil;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;

import static org.lwjgl.system.libc.LibCString.nmemcpy;
import static org.lwjgl.vulkan.VK10.*;

public class StagingBuffer extends Buffer {
    /**
     * 2026-11-30 (audit): a grown buffer goes back to its base size after this many resets (frames of its slot) that used no more than
     * the base size. A reload stages a whole atlas between two frames (an 8192 block atlas with mips is some 300 MB) and the slot kept
     * that size, in host-visible memory, for the rest of the session.
     */
    static final int SHRINK_RESETS = 600;
    /** The largest buffer (int sizes): a single copy past it fails with a clear message instead of an overflowed negative size. */
    static final int MAX_SIZE = Integer.MAX_VALUE - 4096;

    private final int baseSize;
    private int quietResets;

    public StagingBuffer(int bufferSize) {
        super(VK_BUFFER_USAGE_TRANSFER_SRC_BIT, MemoryTypes.HOST_MEM);
        this.usedBytes = 0;
        this.offset = 0;
        this.baseSize = bufferSize;

        this.createBuffer(bufferSize);
    }

    @Override
    public void reset() {
        if (this.bufferSize > this.baseSize) {
            this.quietResets = this.usedBytes <= this.baseSize ? this.quietResets + 1 : 0;
            if (this.quietResets >= SHRINK_RESETS) {
                this.quietResets = 0;
                resizeBuffer(this.baseSize);
            }
        }
        this.usedBytes = 0;
    }

    public void copyBuffer(int size, ByteBuffer byteBuffer) {
        copyBuffer(size, MemoryUtil.memAddress(byteBuffer));
    }

    /** Copies size bytes from the native address src. */
    public void copyBuffer(int size, long src) {

        if(size > this.bufferSize - this.usedBytes) {
            resizeBuffer(grownSize(this.bufferSize, size));
        }

        nmemcpy(this.data.get(0) + this.usedBytes, src, size);

        offset = usedBytes;
        usedBytes += size;

        if (net.vulkanmod.compat.observer.CompatProfiler.ENABLED) {
            net.vulkanmod.compat.observer.CompatProfiler.bufferUploadBytes += size;
        }

    }

    public void align(int alignment) {
        int alignedValue = Util.align(usedBytes, alignment);

        if(alignedValue > this.bufferSize) {
            resizeBuffer(grownSize(this.bufferSize, alignment));
            alignedValue = 0;
        }

        usedBytes = alignedValue;
    }

    /**
     * 2026-11-30 (audit): the size a buffer of bufferSize grows to for a copy of needed bytes: twice its size, or the copy's. It was
     * (bufferSize + size) * 2 in int arithmetic, which went negative past ~1 GB, and kept the used bytes of the old buffer, so the new one
     * started that far in (each growth about doubled what a reload had already staged).
     */
    static int grownSize(int bufferSize, int needed) {
        if (needed > MAX_SIZE) throw new IllegalArgumentException("A staging copy of " + needed + " bytes is larger than a staging buffer can be");
        return (int) Math.min(MAX_SIZE, Math.max(2L * bufferSize, needed));
    }

    /** The old buffer keeps what was staged in it until its frame is done (MemoryManager's freeable list); the new one starts empty. */
    private void resizeBuffer(int newSize) {
        if (net.vulkanmod.visuals.dev.FrameRecorder.ON) net.vulkanmod.visuals.dev.FrameRecorder.add(net.vulkanmod.visuals.dev.FrameRecorder.STAGING_GROW, 1);
        MemoryManager.getInstance().addToFreeable(this);
        this.createBuffer(newSize);
        this.usedBytes = 0;
        this.offset = 0;

        if (net.vulkanmod.compat.RuntimeOptions.diagnosticsEnabled()) {
            net.vulkanmod.Initializer.LOGGER.info("Resized staging buffer to {}", newSize);
        }
    }
}

