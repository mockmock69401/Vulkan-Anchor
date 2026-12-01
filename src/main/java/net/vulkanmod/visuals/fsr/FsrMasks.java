package net.vulkanmod.visuals.fsr;

import net.vulkanmod.visuals.vk.DeferredFree;
import net.vulkanmod.visuals.vk.LooseUniformWriter;
import net.vulkanmod.visuals.vk.VkBindings;
import net.vulkanmod.visuals.vk.VkComputeProgram;
import net.vulkanmod.visuals.vk.VkFrames;
import net.vulkanmod.visuals.vk.VkImage2D;
import net.vulkanmod.visuals.vk.VkSamplers;
import org.lwjgl.vulkan.VkCommandBuffer;

import static org.lwjgl.vulkan.VK10.*;

/**
 * FSR upscaling (2026-12-02, phase 2): FSR's reactive and transparency-and-composition masks at the render size (fsr_masks.comp),
 * recorded by the visuals' post-process right after its compute passes, where vanilla's colour, its copy after the translucent terrain,
 * the depths before and after the translucent terrain and the shader weather overlay are all readable; FsrUpscale hands them to FSR's
 * dispatch in the same frame. Without the post-process there are none and FSR runs without masks. Render thread only.
 *
 * <p>Not covered: what is drawn after the post-process (DeferredWeather's vanilla rain and world border, DeferredParticles' realistic
 * particles, Forge's AFTER_LEVEL), and moving entities and swaying leaves (their motion vectors are the camera's).
 */
final class FsrMasks {
    /** r32f: a storage format every device has (r8 needs shaderStorageImageExtendedFormats); FSR reads only the red channel. */
    static final int FORMAT = VK_FORMAT_R32_SFLOAT;
    private static final int USAGE = VK_IMAGE_USAGE_STORAGE_BIT | VK_IMAGE_USAGE_SAMPLED_BIT;
    private static final int REACTIVE = 0, COMPOSITION = 1, MAIN_COLOUR = 2, COLOUR_AFTER = 3, DEPTH_BEFORE = 4, DEPTH_AFTER = 5,
            WEATHER = 6;
    private static final int PARAMS = 0, FLAGS = 1;

    private final DeferredFree deferred;
    private final VkComputeProgram program;
    private final LooseUniformWriter uniforms;
    private final long nearest;
    private VkImage2D reactive, composition;
    private long serial = Long.MIN_VALUE;

    FsrMasks(DeferredFree deferred) {
        VkComputeProgram p = VkComputeProgram.of("fsrMasks");
        LooseUniformWriter w = new LooseUniformWriter(p.meta());
        if (w.inUniformBuffer()) {
            p.free();
            throw new FsrException("fsrMasks: loose uniforms too large for push constants");
        }
        this.deferred = deferred;
        this.program = p;
        this.uniforms = w;
        this.nearest = VkSamplers.nearestClamp();
    }

    /**
     * Outside a render pass, the inputs readable by compute (SHADER_READ_ONLY_OPTIMAL): writes both masks at width x height and
     * leaves them readable by compute. colourAfter is 0 when no copy was taken this frame (the main colour stands in: nothing is
     * then found drawn over the translucent terrain); depthBefore and depthAfter are the same view when no depth copies were.
     */
    void record(VkCommandBuffer cmd, long mainColour, long colourAfter, long depthBefore, long depthAfter, VkImage2D weather, boolean weatherDrawn,
                int width, int height, float[] params) {
        this.ensure(width, height);
        this.reactive.tick();
        this.composition.tick();
        //rewritten whole: the last frame's FSR dispatch read them in a compute shader, earlier on this queue
        this.reactive.transitionFromUndefined(cmd, VK_IMAGE_LAYOUT_GENERAL, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                VK_ACCESS_SHADER_WRITE_BIT);
        this.composition.transitionFromUndefined(cmd, VK_IMAGE_LAYOUT_GENERAL, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                VK_ACCESS_SHADER_WRITE_BIT);
        this.uniforms.putVec4(PARAMS, params[0], params[1], params[2], params[3]).putVec4(FLAGS, weatherDrawn ? 1 : 0, 0, 0, 0);
        VkBindings bindings = new VkBindings().storageImage(REACTIVE, this.reactive.view()).storageImage(COMPOSITION, this.composition.view())
                .sampledView(MAIN_COLOUR, mainColour, this.nearest).sampledView(COLOUR_AFTER, colourAfter != 0 ? colourAfter : mainColour, this.nearest)
                .sampledView(DEPTH_BEFORE, depthBefore, this.nearest).sampledView(DEPTH_AFTER, depthAfter, this.nearest)
                .sampled(WEATHER, weather, this.nearest);
        this.program.dispatchWithPush(cmd, bindings, this.uniforms.buffer(), groups(width), groups(height), 1);
        for (VkImage2D image : new VkImage2D[]{this.reactive, this.composition}) {
            image.transition(cmd, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_ACCESS_SHADER_WRITE_BIT,
                    VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_ACCESS_SHADER_READ_BIT);
        }
        this.serial = VkFrames.serial();
    }

    /** Whether this frame's masks were written at width x height (FSR's dispatch takes them only then). */
    boolean madeIn(long serial, int width, int height) {
        return this.serial == serial && this.reactive != null && this.reactive.width == width && this.reactive.height == height;
    }

    VkImage2D reactive() {
        return this.reactive;
    }

    VkImage2D composition() {
        return this.composition;
    }

    private void ensure(int width, int height) {
        if (this.reactive != null && this.reactive.width == width && this.reactive.height == height) return;
        this.retireImages();
        VkImage2D r = VkImage2D.create(FORMAT, width, height, 1, USAGE);
        try {
            this.composition = VkImage2D.create(FORMAT, width, height, 1, USAGE);
        } catch (RuntimeException e) {
            r.free();//never used
            throw e;
        }
        this.reactive = r;
    }

    private void retireImages() {
        VkImage2D r = this.reactive, c = this.composition;
        this.reactive = null;
        this.composition = null;
        if (r != null || c != null) {
            this.deferred.retire(() -> {
                if (r != null) r.free();
                if (c != null) c.free();
            }, VkFrames.serial());
        }
        this.serial = Long.MIN_VALUE;
    }

    /** Frees everything once the frames that may still use it have completed. */
    void free() {
        this.retireImages();
        VkComputeProgram p = this.program;
        long sampler = this.nearest;
        this.deferred.retire(() -> {
            p.free();
            VkSamplers.free(sampler);
        }, VkFrames.serial());
    }

    private static int groups(int pixels) {
        return (pixels + 7) / 8;
    }
}
