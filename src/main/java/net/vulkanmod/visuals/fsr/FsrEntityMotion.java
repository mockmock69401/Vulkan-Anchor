package net.vulkanmod.visuals.fsr;

import net.vulkanmod.visuals.vk.DeferredFree;
import net.vulkanmod.visuals.vk.LooseUniformWriter;
import net.vulkanmod.visuals.vk.VkBindings;
import net.vulkanmod.visuals.vk.VkContext;
import net.vulkanmod.visuals.vk.VkFrames;
import net.vulkanmod.visuals.vk.VkGpuBuffer;
import net.vulkanmod.visuals.vk.VkGraphicsProgram;
import net.vulkanmod.visuals.vk.VkImage2D;
import net.vulkanmod.visuals.vk.VkSamplers;
import org.joml.Matrix4fc;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.*;

import java.nio.FloatBuffer;
import java.nio.LongBuffer;

import static org.lwjgl.vulkan.VK10.*;

/**
 * FSR upscaling (2026-12-02, phase 4): the moved entities' own motion over FSR's camera motion vectors. After FsrInputs wrote the
 * camera motion, the corners FsrMotionCapture paired (clip position now and a frame ago) are drawn into the motion image (a colour
 * attachment, loaded) where vanilla drew them, this frame's jitter added back; a fragment writes only where its distance matches the
 * main depth's (fsr_entity_motion.frag), so what covers an entity keeps its own motion. The corners go through a host-visible vertex
 * buffer per frame in flight, grown to fit. Render thread only.
 */
final class FsrEntityMotion {
    static final int STRIDE = 32;
    static final VkGraphicsProgram.VertexLayout LAYOUT = new VkGraphicsProgram.VertexLayout(STRIDE, new int[]{0, 1},
            new int[]{VK_FORMAT_R32G32B32A32_SFLOAT, VK_FORMAT_R32G32B32A32_SFLOAT}, new int[]{0, 16});
    /** No depth attachment (the fragment shader compares with the main depth), no blending, red and green only, no culling. */
    static final VkGraphicsProgram.State STATE = new VkGraphicsProgram.State(false, false, VK_COMPARE_OP_ALWAYS,
            VK_COLOR_COMPONENT_R_BIT | VK_COLOR_COMPONENT_G_BIT, false, VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST);
    private static final int MAIN_DEPTH = 0, PARAMS = 0;

    private final DeferredFree deferred;
    private final long renderPass;
    private final VkGraphicsProgram program;
    private final LooseUniformWriter loose;
    private final long nearest;
    private VkGpuBuffer[] vertices = new VkGpuBuffer[0];
    private long framebuffer;
    private VkImage2D framebufferImage;

    FsrEntityMotion(DeferredFree deferred) {
        long pass = createRenderPass(FsrInputs.MOTION_FORMAT);
        VkGraphicsProgram p;
        try {
            p = VkGraphicsProgram.of("fsrEntityMotion", STATE, LAYOUT);
        } catch (RuntimeException | LinkageError e) {
            vkDestroyRenderPass(VkContext.device(), pass, null);
            throw e;
        }
        LooseUniformWriter w = p.looseUniforms();
        if (w.inUniformBuffer()) {
            p.free();
            vkDestroyRenderPass(VkContext.device(), pass, null);
            throw new FsrException("fsrEntityMotion: loose uniforms too large for push constants");
        }
        this.deferred = deferred;
        this.renderPass = pass;
        this.program = p;
        this.loose = w;
        this.nearest = VkSamplers.nearestClamp();
    }

    /**
     * Outside a render pass, after FsrInputs.record (motion in SHADER_READ_ONLY_OPTIMAL, written by compute) and with the main depth
     * sampleable by fragment shaders: draws this frame's moved entities into motion and leaves it readable by compute (FSR's dispatch).
     * viewProj and prevViewProj are the unjittered camera-relative ones of this frame and the last, cameraShift the last camera
     * position minus this one, jitter this frame's NDC jitter, projection this frame's unjittered projection (0..1 depth). Returns the
     * corners drawn (0: nothing recorded at all).
     */
    int record(VkCommandBuffer cmd, long serial, VkImage2D motion, long mainDepthView, Matrix4fc viewProj, Matrix4fc prevViewProj,
               float[] cameraShift, float[] jitter, Matrix4fc projection) {
        int most = FsrMotionCapture.vertexCount(serial);
        if (most <= 0) return 0;
        VkGpuBuffer buffer = this.buffer((long) most * STRIDE);
        FloatBuffer out = MemoryUtil.memFloatBuffer(MemoryUtil.memAddress(buffer.mapped()), most * (STRIDE / 4));
        int corners = FsrMotionCapture.pair(serial, viewProj, prevViewProj, cameraShift, out);
        if (corners <= 0) return 0;
        this.ensureFramebuffer(motion);
        motion.transition(cmd, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_ACCESS_SHADER_WRITE_BIT,
                VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT, VK_ACCESS_COLOR_ATTACHMENT_READ_BIT | VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT);
        int width = motion.width, height = motion.height;
        //2026-12-02 (review): back to the compute-read layout whatever happens in the pass (a pipeline built lazily may throw), as FSR's
        // dispatch reads the image this frame
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkRenderPassBeginInfo info = VkRenderPassBeginInfo.calloc(stack).sType$Default().renderPass(this.renderPass).framebuffer(this.framebuffer);
            info.renderArea().offset().set(0, 0);
            info.renderArea().extent().set(width, height);
            vkCmdBeginRenderPass(cmd, info, VK_SUBPASS_CONTENTS_INLINE);
            try {
                //Reforged's flipped viewport (Renderer.setViewport), as vanilla drew the entities with
                vkCmdSetViewport(cmd, 0, VkViewport.calloc(1, stack).x(0).y(height).width(width).height(-height).minDepth(0).maxDepth(1));
                VkRect2D.Buffer scissor = VkRect2D.calloc(1, stack);
                scissor.get(0).offset().set(0, 0);
                scissor.get(0).extent().set(width, height);
                vkCmdSetScissor(cmd, 0, scissor);
                this.loose.putVec4(PARAMS, jitter[0], jitter[1], projection.m22(), projection.m32());
                this.program.bind(cmd, this.renderPass, new VkBindings().sampledView(MAIN_DEPTH, mainDepthView, this.nearest), this.loose);
                vkCmdBindVertexBuffers(cmd, 0, stack.longs(buffer.handle()), stack.longs(0));
                vkCmdDraw(cmd, corners, 1, 0, 0);
            } finally {
                vkCmdEndRenderPass(cmd);
            }
        } finally {
            motion.assumeLayout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
            motion.transition(cmd, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL, VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT,
                    VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_ACCESS_SHADER_READ_BIT);
        }
        return corners;
    }

    /**
     * This frame slot's vertex buffer holding at least bytes. One per frame in flight; a buffer too small (or a count that changed
     * with the frame queue size) is replaced, the old one freed once the frames that may read it have completed.
     */
    private VkGpuBuffer buffer(long bytes) {
        int frames = Math.max(1, VkContext.framesInFlight());
        if (this.vertices.length != frames) {
            VkGpuBuffer[] old = this.vertices;
            this.vertices = new VkGpuBuffer[frames];
            this.retire(old);
        }
        int slot = Math.floorMod(VkFrames.recordingSlot(), frames);
        VkGpuBuffer b = this.vertices[slot];
        if (b == null || b.size() < bytes) {
            if (b != null) this.retire(new VkGpuBuffer[]{b});
            long size = Long.highestOneBit(Math.max(bytes, 64L * 1024L) - 1) << 1;
            b = VkGpuBuffer.host(size, VK_BUFFER_USAGE_VERTEX_BUFFER_BIT);
            this.vertices[slot] = b;
        }
        return b;
    }

    private void retire(VkGpuBuffer[] buffers) {
        this.deferred.retire(() -> {
            for (VkGpuBuffer b : buffers) if (b != null) b.free();
        }, VkFrames.serial());
    }

    /** A framebuffer over motion's view; remade when FsrInputs replaced the image (the render size changed). */
    private void ensureFramebuffer(VkImage2D motion) {
        if (this.framebufferImage == motion && this.framebuffer != 0) return;
        this.retireFramebuffer();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkFramebufferCreateInfo info = VkFramebufferCreateInfo.calloc(stack).sType$Default().renderPass(this.renderPass)
                    .pAttachments(stack.longs(motion.view())).width(motion.width).height(motion.height).layers(1);
            LongBuffer p = stack.mallocLong(1);
            int result = vkCreateFramebuffer(VkContext.device(), info, null, p);
            if (result != VK_SUCCESS) throw new FsrException("vkCreateFramebuffer (entity motion) failed: " + result);
            this.framebuffer = p.get(0);
            this.framebufferImage = motion;
        }
    }

    private void retireFramebuffer() {
        long fb = this.framebuffer;
        this.framebuffer = 0;
        this.framebufferImage = null;
        if (fb != 0) this.deferred.retire(() -> vkDestroyFramebuffer(VkContext.device(), fb, null), VkFrames.serial());
    }

    /** One colour attachment (the motion image), loaded and stored, in COLOR_ATTACHMENT_OPTIMAL throughout. */
    private static long createRenderPass(int format) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkAttachmentDescription.Buffer attachments = VkAttachmentDescription.calloc(1, stack);
            attachments.get(0).format(format).samples(VK_SAMPLE_COUNT_1_BIT).loadOp(VK_ATTACHMENT_LOAD_OP_LOAD).storeOp(VK_ATTACHMENT_STORE_OP_STORE)
                    .stencilLoadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE).stencilStoreOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    .initialLayout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL).finalLayout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
            VkAttachmentReference.Buffer colourRef = VkAttachmentReference.calloc(1, stack);
            colourRef.get(0).attachment(0).layout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
            VkSubpassDescription.Buffer subpass = VkSubpassDescription.calloc(1, stack).pipelineBindPoint(VK_PIPELINE_BIND_POINT_GRAPHICS)
                    .colorAttachmentCount(1).pColorAttachments(colourRef);
            //FsrInputs' compute writes (also made visible by the barrier before the pass) come first
            VkSubpassDependency.Buffer dependency = VkSubpassDependency.calloc(1, stack).srcSubpass(VK_SUBPASS_EXTERNAL).dstSubpass(0)
                    .srcStageMask(VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT | VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT)
                    .srcAccessMask(VK_ACCESS_SHADER_WRITE_BIT | VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT)
                    .dstStageMask(VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT)
                    .dstAccessMask(VK_ACCESS_COLOR_ATTACHMENT_READ_BIT | VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT);
            VkRenderPassCreateInfo info = VkRenderPassCreateInfo.calloc(stack).sType$Default()
                    .pAttachments(attachments).pSubpasses(subpass).pDependencies(dependency);
            LongBuffer p = stack.mallocLong(1);
            int result = vkCreateRenderPass(VkContext.device(), info, null, p);
            if (result != VK_SUCCESS) throw new FsrException("vkCreateRenderPass (entity motion) failed: " + result);
            return p.get(0);
        }
    }

    /** Frees everything once the frames that may still use it have completed. */
    void free() {
        this.retireFramebuffer();
        VkGpuBuffer[] buffers = this.vertices;
        this.vertices = new VkGpuBuffer[0];
        VkGraphicsProgram p = this.program;
        long pass = this.renderPass, sampler = this.nearest;
        this.deferred.retire(() -> {
            for (VkGpuBuffer b : buffers) if (b != null) b.free();
            p.free();
            VkSamplers.free(sampler);
            vkDestroyRenderPass(VkContext.device(), pass, null);
        }, VkFrames.serial());
    }
}
