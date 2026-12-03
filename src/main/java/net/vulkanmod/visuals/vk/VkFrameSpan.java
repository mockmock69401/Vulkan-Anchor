package net.vulkanmod.visuals.vk;

import net.vulkanmod.visuals.VisualsLog;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkQueryPoolCreateInfo;

import java.nio.LongBuffer;

import static org.lwjgl.vulkan.VK10.*;

/**
 * 2026-12-03: how long the frame's command buffer took on the GPU, from two timestamps: one at its start, written once the work
 * before it finished, and one at its end (FsrFrame.endFrame, before FSR's prepare). Only while {@link #want} is on (FSR's frame
 * generation swapchain is live; FsrAutoOff weighs it), so a frame without FSR writes nothing. Unlike VkGpuTimer it is on in normal
 * play: two timestamps a frame, not one per pass. Render thread only.
 */
public final class VkFrameSpan {
    private static boolean wanted, tried;
    private static long pool;
    private static int slots;
    private static double nsPerTick;
    private static long validMask;
    /** Per slot: the start and the end were written into the frame that holds it, and that frame's serial (-1 before it has one). */
    private static boolean[] started, ended;
    private static long[] slotSerial;
    private static int armedSlot = -1, startedSlot = -1;
    private static long lastNs = -1L;

    private VkFrameSpan() {
    }

    /** Whether frames write their span from the next frame start on; off forgets the last span. */
    public static void want(boolean on) {
        wanted = on;
        if (!on) {
            startedSlot = -1;
            lastNs = -1L;
        }
    }

    /** The GPU time of the last finished frame that wrote both timestamps, in nanoseconds; -1 when the last finished frame did not. */
    public static long lastNs() {
        return lastNs;
    }

    /** VkFrames: the slot's fence was waited (its frame finished): its span is read, and the next frame start is this slot's. */
    static void onFenceWaited(int slot) {
        armedSlot = slot;
        if (pool == 0L || slot < 0 || slot >= slots) return;
        //a frame that was recorded but never submitted ran no commands: its queries hold nothing
        long serial = slotSerial[slot];
        boolean complete = started[slot] && ended[slot] && serial >= 0L && !VkFrames.isDropped(serial) && VkFrames.completedSerial() >= serial;
        started[slot] = ended[slot] = false;
        slotSerial[slot] = -1L;
        if (!complete) {
            lastNs = -1L;
            return;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            LongBuffer ticks = stack.mallocLong(2);
            //no WAIT bit: a frame that was never submitted has no results and is skipped
            if (vkGetQueryPoolResults(VkContext.device(), pool, slot * 2, 2, ticks, Long.BYTES, VK_QUERY_RESULT_64_BIT) != VK_SUCCESS) {
                lastNs = -1L;
                return;
            }
            lastNs = (long) (((ticks.get(1) - ticks.get(0)) & validMask) * nsPerTick);
        }
    }

    /** VkFrames: the frame's command buffer is begun, its main pass not yet: the start timestamp. */
    static void onFrameStart(VkCommandBuffer cmd, int slot) {
        if (slot != armedSlot) return;//another beginRenderPass call: not a frame start
        armedSlot = -1;
        startedSlot = -1;
        if (!wanted) return;
        if (!tried) init();
        if (pool == 0L || slot < 0 || slot >= slots) return;
        vkCmdResetQueryPool(cmd, pool, slot * 2, 2);
        vkCmdWriteTimestamp(cmd, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, pool, slot * 2);
        started[slot] = true;
        slotSerial[slot] = -1L;
        startedSlot = slot;
    }

    /** VkFrames: the frame being recorded has its serial now (right after its start). */
    static void onRecordingStarted(int slot) {
        if (pool != 0L && slot >= 0 && slot < slots && started[slot] && slotSerial[slot] < 0L) slotSerial[slot] = VkFrames.serial();
    }

    /** FsrFrame.endFrame, outside a render pass and before the command buffer ends: the end timestamp of a frame that wrote a start. */
    public static void end(VkCommandBuffer cmd) {
        int slot = startedSlot;
        startedSlot = -1;
        if (pool == 0L || slot < 0 || !wanted) return;
        vkCmdWriteTimestamp(cmd, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, pool, slot * 2 + 1);
        ended[slot] = true;
    }

    /** VkFrames: the device is idle (a swapchain rebuild): no slot holds a frame. */
    static void onDeviceIdle() {
        armedSlot = startedSlot = -1;
        lastNs = -1L;
        if (pool == 0L) return;
        java.util.Arrays.fill(started, false);
        java.util.Arrays.fill(ended, false);
        java.util.Arrays.fill(slotSerial, -1L);
    }

    /** VkFrames: the frame count changed (after onDeviceIdle, device idle): the next wanted frame makes the pool again. */
    static void onFrameCountChanged() {
        if (tried && VkContext.framesInFlight() != slots) free();
    }

    private static void init() {
        tried = true;
        int bits = VkContext.graphicsTimestampBits();
        float period = VkContext.timestampPeriod();
        int frames = VkContext.framesInFlight();
        if (bits == 0 || period <= 0 || frames <= 0) {
            VisualsLog.info("Visuals: no GPU frame times (timestamp bits " + bits + ", period " + period + "): FSR frame generation stays on");
            return;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            LongBuffer out = stack.mallocLong(1);
            int r = vkCreateQueryPool(VkContext.device(), VkQueryPoolCreateInfo.calloc(stack).sType$Default().queryType(VK_QUERY_TYPE_TIMESTAMP)
                    .queryCount(frames * 2), null, out);
            if (r != VK_SUCCESS) {
                VisualsLog.warn("Visuals: no GPU frame times: vkCreateQueryPool " + r);
                return;
            }
            pool = out.get(0);
        }
        slots = frames;
        nsPerTick = period;
        validMask = bits >= 64 ? -1L : (1L << bits) - 1;
        started = new boolean[slots];
        ended = new boolean[slots];
        slotSerial = new long[slots];
        java.util.Arrays.fill(slotSerial, -1L);
    }

    /** With the device idle (a changed frame count, the render system's shutdown): the pool goes; a later wanted frame makes it again. */
    public static void free() {
        if (pool != 0L) vkDestroyQueryPool(VkContext.device(), pool, null);
        pool = 0L;
        tried = false;
        armedSlot = startedSlot = -1;
        lastNs = -1L;
    }
}
