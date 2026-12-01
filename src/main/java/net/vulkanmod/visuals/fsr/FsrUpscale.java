package net.vulkanmod.visuals.fsr;

import net.minecraft.client.Minecraft;
import net.vulkanmod.visuals.Visuals;
import net.vulkanmod.visuals.VisualsLog;
import net.vulkanmod.visuals.config.VisualsConfig;
import net.vulkanmod.visuals.dev.VisualsPilot;
import net.vulkanmod.visuals.render.ReforgedProjection;
import net.vulkanmod.visuals.render.TaaJitter;
import net.vulkanmod.visuals.render.TaaMath;
import net.vulkanmod.visuals.vk.DeferredFree;
import net.vulkanmod.visuals.vk.ImageViewCache;
import net.vulkanmod.visuals.vk.VkBarriers;
import net.vulkanmod.visuals.vk.VkContext;
import net.vulkanmod.visuals.vk.VkFrames;
import net.vulkanmod.visuals.vk.VkGpuTimer;
import net.vulkanmod.visuals.vk.VkImage2D;
import net.vulkanmod.vulkan.Renderer;
import net.vulkanmod.vulkan.Vulkan;
import net.vulkanmod.vulkan.framebuffer.SwapChain;
import net.vulkanmod.vulkan.texture.VulkanImage;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkDevice;

import java.util.List;

import static org.lwjgl.system.MemoryUtil.*;
import static org.lwjgl.system.Pointer.POINTER_SIZE;
import static org.lwjgl.vulkan.VK10.*;

/**
 * FSR upscaling (2026-12-01 prototype): AMD FSR 3.1's upscaler, the bundled DLL's ffxProvider_FSR3Upscale (the DLL frame generation
 * already loads).
 *
 * <p>The frame: DefaultMainPass draws the world into its offscreen framebuffer at {@link #renderSize} (the mode's size, in place of the
 * Render Scale slider). Before the hand (GameRendererFrameGenMixin, where FSR frame generation's capture runs too) {@link #beforeHand}
 * records FSR's depth and camera motion vectors at the render size (FsrInputs, as that capture does), dispatches the upscaler from the
 * world's colour into a display-size image, and has the main pass draw that image into the swapchain and go on there
 * (MainPass.presentUpscaled), so the hand and the GUI are drawn at the display size and never pass through the upscaler. The level
 * projection is jittered with FSR's sequence (TaaJitter.setUpscalePhases); VisualsRenderer keeps TAA and SMAA off meanwhile.
 *
 * <p>Not used in menus, with a screen open, or while either frame generation runs ({@link #active}). A failure turns it off for the
 * session (FsrSupport.markUpscalingFailed): that frame finishes as with the render scale (the world blitted up, the HUD at the render
 * size) and the next ones draw at the display size again. Render thread only.
 *
 * <p>Known limits of the prototype: the motion vectors are the camera's only (moving mobs, swaying leaves, water and particles have none
 * of their own, so they can trail), there is no reactive mask, and the post-process' dither and vignette are applied before FSR.
 */
public final class FsrUpscale {
    /** The output: RGBA8 UNORM like the world's colour (Framebuffer.DEFAULT_FORMAT), a storage format every device supports. */
    static final int OUTPUT_FORMAT = VK_FORMAT_R8G8B8A8_UNORM;
    /** Written by FSR (storage), sampled by the blit into the swapchain, copied by screenshots. */
    static final int OUTPUT_USAGE = VK_IMAGE_USAGE_STORAGE_BIT | VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT;
    /** As frame generation's prepare (FsrFrame) and the SDK sample: with inverted infinite depth, near = FLT_MAX and far = the near plane. */
    private static final float INFINITE_NEAR = Float.MAX_VALUE;
    /** A longer frame (a hitch, the game paused) is passed as this many milliseconds. */
    private static final float MAX_FRAME_MS = 100f;
    /** Dispatch flags: the world's colour is display-referred sRGB in an UNORM image (no HDR). */
    private static final int DISPATCH_FLAGS = FfxStructs.UPSCALE_FLAG_NON_LINEAR_COLOR_SRGB;

    //This frame's camera (onCamera), and the last upscaled frame's camera and camera state
    private static TaaMath.Camera camera, previousCamera;
    private static long cameraSerial = -1;
    private static FsrCapture.CameraState previousState;

    private static long handledSerial = -1, upscaledSerial = -1;
    private static long lastUpscaleNanos;
    private static int lastRenderWidth, lastRenderHeight;
    private static long upscaled, resets;

    //Resources, made on first use; the context and the output follow the display size
    private static FfxApi api;
    private static DeferredFree deferred;
    private static ImageViewCache mainDepthViews;
    private static FsrInputs inputs;
    private static VulkanImage output;
    /** The ffxContext slot (a void* the DLL fills) of the live context, 0 without one. */
    private static long context;
    private static int contextWidth, contextHeight;
    private static long debugMessages;

    private FsrUpscale() {
    }

    // ---- what the frame asks ----

    /** The mode FSR upscales this frame with, OFF when it does not run (saved off, unsupported, failed, frame generation, menus, screens). */
    static FsrUpscaleMath.Mode mode() {
        VisualsConfig c = VisualsConfig.get();
        FsrUpscaleMath.Mode mode = FsrUpscaleMath.mode(c.fsrUpscaling);
        if (mode == FsrUpscaleMath.Mode.OFF || FsrSupport.currentForUpscaling() != FsrSupport.Reason.OK) return FsrUpscaleMath.Mode.OFF;
        //the prototype leaves both frame generations alone: either one saved on keeps FSR upscaling off
        if (c.frameGeneration || c.fsrFrameGeneration) return FsrUpscaleMath.Mode.OFF;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.screen != null) return FsrUpscaleMath.Mode.OFF;
        return mode;
    }

    /** Whether FSR upscales this frame: VisualsRenderer keeps TAA and SMAA off then (FSR resolves the jitter itself). */
    public static boolean active() {
        return mode() != FsrUpscaleMath.Mode.OFF;
    }

    /**
     * DefaultMainPass, when it picks the frame's main framebuffer: the size to draw the world at for a display of width x height, or
     * null when FSR does not upscale this frame (the Render Scale slider then decides as before).
     */
    public static int[] renderSize(int displayWidth, int displayHeight) {
        FsrUpscaleMath.Mode mode = mode();
        if (mode == FsrUpscaleMath.Mode.OFF || displayWidth <= 0 || displayHeight <= 0) return null;
        return FsrUpscaleMath.renderSize(displayWidth, displayHeight, mode);
    }

    // ---- frame ----

    /**
     * WorldRenderer, next to FsrCapture.onCamera (after the cutout terrain): this frame's camera with the projection unjittered and in
     * Reforged's 0..1 depth, as frame generation keeps it. The first call of a frame counts.
     */
    public static void onCamera(Matrix4fc projection, Matrix4fc modelView, double camX, double camY, double camZ) {
        if (cameraSerial == VkFrames.serial() || !active()) return;
        float[] jitter = TaaJitter.appliedNdc();
        camera = new TaaMath.Camera(TaaMath.unjitter(ReforgedProjection.vulkanDepth(projection), jitter[0], jitter[1]), new Matrix4f(modelView),
                camX, camY, camZ);
        cameraSerial = VkFrames.serial();
    }

    /**
     * GameRenderer.renderLevel, before the hand's depth clear (or at its end when no hand is drawn), next to FsrCapture.beforeHand; once
     * per frame. Upscales the world into the swapchain and moves the frame there, or does nothing when FSR does not upscale this frame.
     */
    public static void beforeHand() {
        long serial = VkFrames.serial();
        if (handledSerial == serial) return;
        handledSerial = serial;
        if (deferred != null) deferred.tick(VkFrames.completedSerial());
        FsrUpscaleMath.Mode mode = mode();
        if (mode == FsrUpscaleMath.Mode.OFF || !Renderer.getInstance().getMainPass().worldOffscreen()) {
            stop(FsrUpscaleMath.mode(VisualsConfig.get().fsrUpscaling) == FsrUpscaleMath.Mode.OFF);
            return;
        }
        TaaMath.Camera now = cameraSerial == serial ? camera : null;
        if (!VkContext.recordingFrame() || now == null) return;
        try {
            upscale(Minecraft.getInstance(), now, serial);
        } catch (RuntimeException | LinkageError e) {
            //FsrSupport's verdict for upscaling is FAILED from now on: the next frames draw at the display size
            FsrSupport.markUpscalingFailed("the upscale failed", e);
            stop(true);
        }
    }

    private static void upscale(Minecraft mc, TaaMath.Camera now, long serial) {
        //binds the main target when a mod left another framebuffer bound (as the post-process does)
        VkContext.resumeMainPass();
        VkContext.MainTarget main = VkContext.captureMainTarget();
        SwapChain sc = Vulkan.getSwapChain();
        int displayWidth = sc.getWidth(), displayHeight = sc.getHeight();
        if (main == null || main.width() <= 0 || main.height() <= 0 || displayWidth <= 0 || displayHeight <= 0) return;
        //the frame joining the world may have no perspective yet (FsrCapture's 2026-10-28 note): skip it
        float near = FsrCapture.nearPlane(now.projection());
        if (!FsrCapture.usableNear(near)) return;
        int colourFormat = ffxColourFormat(VkContext.mainColourFormat(main));
        createResources();
        ensureContext(displayWidth, displayHeight);
        ensureOutput(displayWidth, displayHeight);
        inputs.ensure(main.width(), main.height());

        FsrCapture.CameraState state = new FsrCapture.CameraState(now.x(), now.y(), now.z(), mc.level.dimension(), mc.options.getCameraType());
        //FSR's history holds the last upscaled frame: start over after a gap (a screen, a skipped frame), a new render size or a camera cut
        boolean reset = upscaledSerial != serial - 1 || main.width() != lastRenderWidth || main.height() != lastRenderHeight
                || FsrCapture.resetOn(previousState, state);
        TaaMath.Camera past = reset || previousCamera == null ? now : previousCamera;
        Matrix4f invModelView = new Matrix4f(now.modelView()).invert();
        Matrix4f prevFromView = TaaMath.targetFromView(past, invModelView, now.x(), now.y(), now.z());
        Matrix4f invProj = new Matrix4f(now.projection()).invert();
        Visuals.FrameGenLod lod = Visuals.frameGenLod();
        float[] jitter = TaaJitter.appliedNdc();
        Matrix4f invLodProj = lod != null ? TaaMath.unjitterInverse(lod.invProjection(), jitter[0], jitter[1]) : invProj;
        float[] jitterPixels = FsrUpscaleMath.jitterPixels(jitter[0], jitter[1], main.width(), main.height());
        long nanos = System.nanoTime();
        float frameMs = lastUpscaleNanos == 0 ? 16.7f : Math.min(MAX_FRAME_MS, (nanos - lastUpscaleNanos) / 1e6f);
        VisualsConfig c = VisualsConfig.get();
        float sharpness = FsrUpscaleMath.sharpness(c.fsrSharpness);

        VkCommandBuffer cmd = VkContext.frameCommands();
        VkContext.endMainPass();
        boolean presented = false;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkContext.mainColourToShaderRead(cmd, main);
            VkContext.mainDepthToShaderRead(cmd, main);
            VkBarriers.mainColourForCompute(cmd);
            //global: also covers the LOD depth, last made readable for fragment shaders
            VkBarriers.mainDepthForCompute(cmd);
            long colourView = VkContext.mainColourView(main);
            long mainDepth = mainDepthViews.get(main.identity(), deferred, serial);
            VkGpuTimer.mark(cmd, "fsr.upscale");
            inputs.record(cmd, colourView, mainDepth, lod != null ? lod.depthView() : 0, lod != null, prevFromView, invProj, invLodProj, near);
            //rewritten whole: discard (the last frame's blit into the swapchain read it in a fragment shader, earlier on this queue)
            VulkanImage.transitionLayout(stack, cmd, output, VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_GENERAL,
                    VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT, 0, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_SHADER_WRITE_BIT);

            int renderW = main.width(), renderH = main.height();
            VkImage2D depth = inputs.depthImage(), motion = inputs.motionImage();
            long colourRes = FfxStructs.resource(stack, VkContext.mainColourImage(main), FfxStructs.RESOURCE_TYPE_TEXTURE2D, colourFormat,
                    renderW, renderH, 1, 1, 0, FfxStructs.RESOURCE_USAGE_READ_ONLY, FfxStructs.RESOURCE_STATE_PIXEL_COMPUTE_READ);
            long depthRes = FfxStructs.resource(stack, depth.handle(), FfxStructs.RESOURCE_TYPE_TEXTURE2D, FfxStructs.FORMAT_R32_FLOAT,
                    renderW, renderH, 1, 1, 0, FfxStructs.RESOURCE_USAGE_READ_ONLY, FfxStructs.RESOURCE_STATE_PIXEL_COMPUTE_READ);
            long motionRes = FfxStructs.resource(stack, motion.handle(), FfxStructs.RESOURCE_TYPE_TEXTURE2D, FfxStructs.FORMAT_R16G16_FLOAT,
                    renderW, renderH, 1, 1, 0, FfxStructs.RESOURCE_USAGE_READ_ONLY, FfxStructs.RESOURCE_STATE_PIXEL_COMPUTE_READ);
            long outputRes = FfxStructs.resource(stack, output.getId(), FfxStructs.RESOURCE_TYPE_TEXTURE2D, FfxStructs.FORMAT_R8G8B8A8_UNORM,
                    displayWidth, displayHeight, 1, 1, 0, FfxStructs.RESOURCE_USAGE_UAV, FfxStructs.RESOURCE_STATE_UNORDERED_ACCESS);
            //motion vectors are previous UV minus current UV (FsrInputs): the scale is the render size
            long desc = FfxStructs.dispatchUpscale(stack, new FfxStructs.UpscaleDispatch(cmd.address(), colourRes, depthRes, motionRes, outputRes,
                    jitterPixels[0], jitterPixels[1], renderW, renderH, renderW, renderH, displayWidth, displayHeight, sharpness > 0, sharpness,
                    frameMs, reset, INFINITE_NEAR, near, FsrFrame.fovY(now.projection()), 1f, DISPATCH_FLAGS));
            FfxApi.check(api.dispatch(context, desc), "ffxDispatch (upscale)");

            VulkanImage.transitionLayout(stack, cmd, output, VK_IMAGE_LAYOUT_GENERAL, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
                    VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_ACCESS_SHADER_WRITE_BIT, VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT, VK_ACCESS_SHADER_READ_BIT);
            //the transitions back to attachments (next frame's begin of the main pass) wait for fragment shaders only
            VkBarriers.mainColourAfterCompute(cmd);
            VkBarriers.mainDepthAfterCompute(cmd);
            //FSR bound its own pipelines and descriptors: Reforged binds its own again before the blit
            VkContext.invalidatePipelineCache();
            presented = Renderer.getInstance().getMainPass().presentUpscaled(output);
            if (!presented) throw new FsrException("the main pass did not take the upscaled image");
        } finally {
            if (!presented) {
                //the frame goes on in the render-size framebuffer, which end() blits up as with the render scale
                VkBarriers.mainColourAfterCompute(cmd);
                VkBarriers.mainDepthAfterCompute(cmd);
                VkContext.mainColourToAttachment(cmd, main);
                VkContext.resumeMainPass();
            }
            VkContext.invalidatePipelineCache();
        }

        previousCamera = now;
        previousState = state;
        upscaledSerial = serial;
        lastUpscaleNanos = nanos;
        lastRenderWidth = main.width();
        lastRenderHeight = main.height();
        upscaled++;
        if (reset) resets++;
        //the next frame's projection walks FSR's sequence for this ratio
        TaaJitter.setUpscalePhases(FsrUpscaleMath.jitterPhaseCount(main.width(), displayWidth));
    }

    /** The FFX format of the world's colour; FSR reads it as it is (RGBA8 or BGRA8 UNORM). */
    static int ffxColourFormat(int vkFormat) {
        return switch (vkFormat) {
            case VK_FORMAT_R8G8B8A8_UNORM -> FfxStructs.FORMAT_R8G8B8A8_UNORM;
            case VK_FORMAT_B8G8R8A8_UNORM -> FfxStructs.FORMAT_B8G8R8A8_UNORM;
            default -> throw new FsrException("the world's colour has VkFormat " + vkFormat + ", which FSR upscaling does not take");
        };
    }

    /** FSR does not upscale this frame: the jitter goes back to TAA and the next upscaled frame resets; release frees the GPU memory too. */
    private static void stop(boolean release) {
        TaaJitter.setUpscalePhases(0);
        previousCamera = null;
        previousState = null;
        if (release) release();
    }

    // ---- resources ----

    private static void createResources() {
        if (inputs != null) return;
        FsrNative dll = FsrNative.instance().orElseThrow(() -> new FsrException("the FSR DLL is not loaded"));
        DeferredFree d = new DeferredFree();
        inputs = new FsrInputs(d);
        api = new FfxApi(dll);
        deferred = d;
        mainDepthViews = new ImageViewCache(VkContext::createMainDepthView, VkImage2D::destroyView);
    }

    /** The upscale context for a display of width x height (also the largest render size: Native AA); remade when the display size changes. */
    private static void ensureContext(int width, int height) {
        if (context != 0 && contextWidth == width && contextHeight == height) return;
        retireContext();
        int flags = FfxStructs.UPSCALE_DEPTH_INVERTED | FfxStructs.UPSCALE_DEPTH_INFINITE | FfxStructs.UPSCALE_NON_LINEAR_COLORSPACE;
        long messages = 0;
        if (System.getProperty(VisualsPilot.PROPERTY) != null && VisualsConfig.fsrUpscaleChecks) {
            //the pilot's runs check the API use; FSR reports what it finds through ffxApiMessage
            flags |= FfxStructs.UPSCALE_DEBUG_CHECKING;
            messages = debugMessages();
        }
        long slot = nmemCallocChecked(1, POINTER_SIZE);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkDevice device = Vulkan.getVkDevice();
            long backend = FfxStructs.backendVk(stack, device, device.getPhysicalDevice());
            long desc = FfxStructs.createUpscale(stack, backend, flags, width, height, width, height, messages);
            FfxApi.check(api.createContext(slot, desc), "ffxCreateContext (upscale)");
        } catch (RuntimeException e) {
            nmemFree(slot);
            throw e;
        }
        context = slot;
        contextWidth = width;
        contextHeight = height;
        VisualsLog.info("Visuals FSR upscaling: context made for " + width + "x" + height);
    }

    private static long debugMessages() {
        if (debugMessages == 0) {
            //each message once: FSR repeats its findings every dispatch, and a line per frame slows the frame it is about
            java.util.Set<String> seen = java.util.concurrent.ConcurrentHashMap.newKeySet();
            debugMessages = FfxCalls.messageCallback((type, text) -> {
                if (!seen.add(type + " " + text)) return;
                if (type == FfxStructs.MESSAGE_TYPE_ERROR) VisualsLog.warn("Visuals FSR upscaling (FFX error, logged once): " + text);
                else VisualsLog.info("Visuals FSR upscaling (FFX, logged once): " + text);
            });
        }
        return debugMessages;
    }

    /** The live context is destroyed once every frame that recorded into it has completed. */
    private static void retireContext() {
        long slot = context;
        context = 0;
        if (slot == 0) return;
        FfxApi a = api;
        deferred.retire(() -> {
            int code = a.destroyContext(slot);
            if (code != FfxApi.RETURN_OK) VisualsLog.warn("Visuals FSR upscaling: ffxDestroyContext returned " + code);
            nmemFree(slot);
        }, VkFrames.serial());
    }

    private static void ensureOutput(int width, int height) {
        if (output != null && output.width == width && output.height == height) return;
        //Reforged's MemoryManager frees the old one after the frames in flight
        if (output != null) output.free();
        output = null;
        output = VulkanImage.builder(width, height).setFormat(OUTPUT_FORMAT).setUsage(OUTPUT_USAGE).setLinearFiltering(false).setClamp(true)
                .createVulkanImage();
    }

    /** Frees the context, the output and the inputs (the setting turned off, or a failure); made again on the next upscaled frame. */
    private static void release() {
        if (inputs == null) return;
        retireContext();
        if (output != null) output.free();
        output = null;
        inputs.free();
        inputs = null;
        //the views may still be read by the frames in flight
        ImageViewCache views = mainDepthViews;
        deferred.retire(views::free, VkFrames.serial());
        mainDepthViews = null;
        //deferred stays: it still holds what was just retired, and beforeHand keeps ticking it
        upscaledSerial = -1;
        lastUpscaleNanos = 0;
    }

    /** F3: the mode and sizes while FSR upscales, nothing otherwise. */
    public static void addDebugInfo(List<String> lines) {
        if (!active() || upscaledSerial != VkFrames.serial() - 1 && upscaledSerial != VkFrames.serial()) return;
        lines.add("FSR upscale: " + FsrUpscaleMath.mode(VisualsConfig.get().fsrUpscaling) + " " + lastRenderWidth + "x" + lastRenderHeight
                + " -> " + contextWidth + "x" + contextHeight + ", " + upscaled + " frames, " + resets + " resets");
    }
}
