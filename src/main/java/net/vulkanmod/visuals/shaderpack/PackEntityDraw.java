package net.vulkanmod.visuals.shaderpack;

import net.vulkanmod.visuals.vk.DeferredFree;
import net.vulkanmod.visuals.vk.VkDescriptorRing;
import net.vulkanmod.visuals.vk.VkFrames;
import net.vulkanmod.visuals.vk.VkGpuBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VkCommandBuffer;

import static org.lwjgl.vulkan.VK10.*;

/**
 * The entities PackEntityCapture kept, drawn through a pack's program (gbuffers_entities, gbuffers_block, shadow): their vertices
 * copied into a buffer of the frame's, then each batch with its texture as the program's atlas samplers and the pipeline of its
 * blending. The caller has begun its render pass and set its viewport.
 */
final class PackEntityDraw {
    /** The alpha below which an entity's fragment is dropped, as vanilla's entity shaders do. */
    static final float CUTOUT = 0.1f;

    /** A program's vertex buffers, one per frame in flight. */
    static final class Buffers {
        private final VkGpuBuffer[] ring;
        private final DeferredFree deferred;

        Buffers(int slots, DeferredFree deferred) {
            this.ring = new VkGpuBuffer[slots];
            this.deferred = deferred;
        }

        /** This frame's buffer holding the frame's vertices, grown as needed. */
        VkGpuBuffer upload(PackEntityCapture.Frame frame) {
            int slot = Math.floorMod(VkFrames.recordingSlot(), this.ring.length);
            long bytes = (long) frame.vertices() * PackEntityCapture.STRIDE;
            VkGpuBuffer buffer = this.ring[slot];
            if (buffer == null || buffer.size() < bytes) {
                if (buffer != null) {
                    VkGpuBuffer old = buffer;
                    this.deferred.retire(old::free, VkFrames.serial());
                }
                buffer = VkGpuBuffer.host(Math.max(bytes + bytes / 2, 1 << 20), VK_BUFFER_USAGE_VERTEX_BUFFER_BIT);
                this.ring[slot] = buffer;
            }
            MemoryUtil.memCopy(frame.address(), MemoryUtil.memAddress(buffer.mapped()), bytes);
            return buffer;
        }

        /** Frees the buffers (the caller retires this until no frame can use them). */
        void free() {
            for (VkGpuBuffer b : this.ring) if (b != null) b.free();
        }
    }

    private PackEntityDraw() {
    }

    /**
     * Records the batches whose kind is in kinds (a bit per PackEntityCapture kind) with pipelines[blend], set 0 and a set 1 of
     * set1Layout whose samplers are views/samplers, those at 0 taking the batch's texture; returns how many.
     */
    static int draw(VkCommandBuffer cmd, PackEntityCapture.Frame frame, Buffers buffers, int kinds, long[] pipelines, long layout, long set0,
                    long set1Layout, int[] bindings, long[] views, long[] samplers) {
        VkGpuBuffer buffer = buffers.upload(frame);
        int draws = 0;
        long boundPipeline = 0, boundView = -1, boundSampler = -1;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            vkCmdBindVertexBuffers(cmd, 0, stack.longs(buffer.handle()), stack.longs(0));
            vkCmdPushConstants(cmd, layout, VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT, 0, stack.floats(0, 0, 0, CUTOUT));
            long[] batchViews = views.clone(), batchSamplers = samplers.clone();
            for (int b = 0; b < frame.batches(); b++) {
                if ((kinds & (1 << frame.kind()[b])) == 0) continue;
                long pipeline = pipelines[frame.blend()[b]];
                if (pipeline == 0) continue;
                if (pipeline != boundPipeline) {
                    vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, pipeline);
                    boundPipeline = pipeline;
                }
                if (frame.view()[b] != boundView || frame.sampler()[b] != boundSampler) {
                    for (int i = 0; i < views.length; i++) {
                        if (views[i] != 0) continue;
                        batchViews[i] = frame.view()[b];
                        batchSamplers[i] = frame.sampler()[b];
                    }
                    long set1 = VkDescriptorRing.INSTANCE.allocate(set1Layout);
                    PackVk.writeSamplers(set1, bindings, batchViews, batchSamplers);
                    vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, layout, 0, stack.longs(set0, set1), null);
                    boundView = frame.view()[b];
                    boundSampler = frame.sampler()[b];
                }
                vkCmdDraw(cmd, frame.count()[b], 1, frame.first()[b], 0);
                draws++;
            }
        }
        return draws;
    }
}
