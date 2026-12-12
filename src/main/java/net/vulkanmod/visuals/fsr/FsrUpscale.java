package net.vulkanmod.visuals.fsr;

import net.minecraft.client.Minecraft;
import net.vulkanmod.visuals.Visuals;
import net.vulkanmod.visuals.VisualsLog;
import net.vulkanmod.visuals.config.VisualsConfig;
import net.vulkanmod.visuals.dev.VisualsPilot;
import net.vulkanmod.visuals.render.PostMath;
import net.vulkanmod.visuals.render.ReforgedProjection;
import net.vulkanmod.visuals.render.TaaJitter;
import net.vulkanmod.visuals.render.TaaMath;
import net.vulkanmod.visuals.vk.DeferredFree;
import net.vulkanmod.visuals.vk.ImageViewCache;
import net.vulkanmod.visuals.vk.LooseUniformWriter;
import net.vulkanmod.visuals.vk.VkBarriers;
import net.vulkanmod.visuals.vk.VkBindings;
import net.vulkanmod.visuals.vk.VkContext;
import net.vulkanmod.visuals.vk.VkFrames;
import net.vulkanmod.visuals.vk.VkGpuTimer;
import net.vulkanmod.visuals.vk.VkGraphicsProgram;
import net.vulkanmod.visuals.vk.VkImage2D;
import net.vulkanmod.visuals.vk.VkSamplers;
import net.vulkanmod.vulkan.Renderer;
import net.vulkanmod.vulkan.Vulkan;
import net.vulkanmod.vulkan.framebuffer.SwapChain;
import net.vulkanmod.vulkan.texture.SamplerManager;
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
 * Render Scale slider), whose colour is {@link #WORLD_COLOUR_FORMAT} float. Before the hand (GameRendererFrameGenMixin, where FSR frame
 * generation's capture runs too) {@link #beforeHand} records FSR's depth and camera motion vectors at the render size (FsrInputs, as that
 * capture does), dispatches the upscaler from the world's colour into a display-size float image, and has the main pass go on in the
 * swapchain after a blit of that image (MainPass.presentUpscaled), so the hand and the GUI are drawn at the display size and never pass
 * through the upscaler. The level projection is jittered with FSR's sequence (TaaJitter.setUpscalePhases); VisualsRenderer keeps TAA
 * and SMAA off meanwhile.
 *
 * <p>2026-12-01 (phase 1): the colour stays float from the world to the blit, which rounds it to the swapchain's 8 bits with the
 * Output Dither setting's mode (the post-process does not dither meanwhile: PostUniforms.ditherMode), so neither 8-bit steps nor
 * dither noise reach FSR. Textures take a LOD bias of log2(render / display) meanwhile (SamplerManager.setLodBias), as AMD's guide asks.
 *
 * <p>Not used in menus or with Optical Flow's frame generation ({@link #active}); FSR's own frame generation takes the upscaled picture
 * and FSR's inputs (FsrCapture, 2026-12-02 phase 5). A screen open over the world (chat, the inventory,
 * the pause menu) keeps it, so opening one neither changes the render size nor restarts FSR's history. A failure turns it off for the
 * session (FsrSupport.markUpscalingFailed): that frame finishes as with the render scale (the world blitted up, the HUD at the render
 * size) and the next ones draw at the display size again. Render thread only.
 *
 * <p>2026-12-02 (phase 2): with the visuals' post-process, FSR also takes a reactive and a transparency-and-composition mask (FsrMasks,
 * recorded by the post-process through {@link #recordMasks}): particles, the shader rain and snow, and water and glass keep less history.
 *
 * <p>2026-12-02 (phase 4): moved entities get their own motion vectors over the camera's (FsrMotionCapture pairs their triangles with
 * the last frame's, FsrEntityMotion draws them into the motion image).
 *
 * <p>Known limits: swaying leaves and water waves have no motion of their own (they can trail), what is drawn after the post-process
 * has no mask, and the post-process' vignette is applied before FSR.
 */
public final class FsrUpscale {
    /**
     * The world's colour while FSR upscales (DefaultMainPass's offscreen framebuffer): float, so the post-process' final colour reaches
     * FSR without 8-bit steps; every device can draw and blend into it and sample it.
     */
    public static final int WORLD_COLOUR_FORMAT = VK_FORMAT_R16G16B16A16_SFLOAT;
    /** The output: float as the world's colour, a storage format every device supports; the blit rounds it into the swapchain. */
    static final int OUTPUT_FORMAT = VK_FORMAT_R16G16B16A16_SFLOAT;
    /** Written by FSR (storage), sampled by the blit into the swapchain. */
    static final int OUTPUT_USAGE = VK_IMAGE_USAGE_STORAGE_BIT | VK_IMAGE_USAGE_SAMPLED_BIT;
    /** The blit over the whole swapchain image: no depth, no blending (as the post-process' final draw). */
    private static final VkGraphicsProgram.State BLIT_STATE = new VkGraphicsProgram.State(false, false, VK_COMPARE_OP_ALWAYS,
            VkGraphicsProgram.RGBA, false, VK_PRIMITIVE_TOPOLOGY_TRIANGLE_STRIP);
    /** As frame generation's prepare (FsrFrame) and the SDK sample: with inverted infinite depth, near = FLT_MAX and far = the near plane. */
    private static final float INFINITE_NEAR = Float.MAX_VALUE;
    /** A longer frame (a hitch, the game paused) is passed as this many milliseconds. */
    private static final float MAX_FRAME_MS = 100f;
    /** Dispatch flags: the world's colour is display-referred sRGB values (no HDR), in float or UNORM. */
    private static final int DISPATCH_FLAGS = FfxStructs.UPSCALE_FLAG_NON_LINEAR_COLOR_SRGB;

    //This frame's camera (onCamera), and the last upscaled frame's camera and camera state
    private static TaaMath.Camera camera, previousCamera;
    private static long cameraSerial = -1;
    private static FsrCapture.CameraState previousState;

    private static long handledSerial = -1, upscaledSerial = -1;
    private static long lastUpscaleNanos;
    private static int lastRenderWidth, lastRenderHeight;
    private static long upscaled, resets, masked, entityMoved;
    //The serial of the last frame whose final colour the visuals' post-process drew (the blit then dithers as its setting asks)
    private static long finalColourSerial = -1;

    //Resources, made on first use; the context and the output follow the display size
    private static FfxApi api;
    private static DeferredFree deferred;
    private static ImageViewCache mainDepthViews;
    private static FsrInputs inputs;
    private static VkImage2D output;
    private static FsrMasks masks;
    private static boolean masksFailed;
    private static FsrEntityMotion entityMotion;
    private static boolean entityMotionFailed;
    private static VkGraphicsProgram blit;
    private static LooseUniformWriter blitUniforms;
    private static long blitSampler;
    /** The ffxContext slot (a void* the DLL fills) of the live context, 0 without one. */
    private static long context;
    private static int contextWidth, contextHeight;
    private static long debugMessages;

    private FsrUpscale() {
    }

    // ---- what the frame asks ----

    /** The mode FSR upscales this frame with, OFF when it does not run (saved off, unsupported, failed, frame generation, menus). */
    static FsrUpscaleMath.Mode mode() {
        FsrUpscaleMath.Mode mode = savedMode();
        if (mode == FsrUpscaleMath.Mode.OFF) return mode;
        //2026-12-01 (phase 1): a screen over the world keeps it (the GUI is drawn after the upscale, at the display size)
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || coversWorld(mc.screen)) return FsrUpscaleMath.Mode.OFF;
        return mode;
    }

    /**
     * 2026-12-02 (review of the 1.21.1 port): a loading or saving screen. Minecraft draws it from runTick(false) while the level is
     * still set (joining, leaving: "Saving world"), which never renders the level, so neither the upscale nor the GUI's move to the
     * swapchain runs and the screen would be drawn into the render-size target and stretched up.
     */
    static boolean coversWorld(net.minecraft.client.gui.screens.Screen screen) {
        return screen instanceof net.minecraft.client.gui.screens.GenericDirtMessageScreen
                || screen instanceof net.minecraft.client.gui.screens.ProgressScreen
                || screen instanceof net.minecraft.client.gui.screens.ReceivingLevelScreen
                || screen instanceof net.minecraft.client.gui.screens.LevelLoadingScreen;
    }

    /** The saved mode when FSR can upscale (supported, not failed, Optical Flow's frame generation not active), else OFF; no world needed. */
    private static FsrUpscaleMath.Mode savedMode() {
        VisualsConfig c = VisualsConfig.get();
        FsrUpscaleMath.Mode mode = FsrUpscaleMath.mode(c.fsrUpscaling);
        if (mode == FsrUpscaleMath.Mode.OFF || FsrSupport.currentForUpscaling() != FsrSupport.Reason.OK) return FsrUpscaleMath.Mode.OFF;
        //2026-12-02 (phase 5): Optical Flow's frame generation draws the world offscreen for its pacer (no swapchain to move the frame
        // to), so FSR upscaling stays off with it; FSR's own frame generation takes the upscaled picture (FsrCapture)
        if (FsrSettings.active(c.frameGeneration, c.fsrFrameGeneration, FsrSupport.current()) == FsrSettings.Active.OPTICAL_FLOW) {
            return FsrUpscaleMath.Mode.OFF;
        }
        return mode;
    }

    /** VulkanMod's Render Scale option: inactive while FSR upscaling decides the world's size in its place. */
    public static boolean replacesRenderScale() {
        try {
            return savedMode() != FsrUpscaleMath.Mode.OFF;
        } catch (RuntimeException | LinkageError e) {
            return false;
        }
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
        if (mode == FsrUpscaleMath.Mode.OFF || displayWidth <= 0 || displayHeight <= 0) {
            SamplerManager.setLodBias(0);
            return null;
        }
        int[] size = FsrUpscaleMath.renderSize(displayWidth, displayHeight, mode);
        //the world's textures pick the mip levels they would at the display's size (the hand and the GUI, magnified, are unaffected)
        SamplerManager.setLodBias(FsrUpscaleMath.mipBias(size[0], displayWidth) + VisualsConfig.fsrMipBiasExtra);
        return size;
    }

    /**
     * VisualsRenderer, right after the post-process' compute passes while FSR upscales this frame (outside a render pass, the inputs
     * readable by compute): records FSR's masks from them (FsrMasks.record has the inputs). A failure only turns the masks off.
     */
    public static void recordMasks(VkCommandBuffer cmd, long mainColour, long colourAfter, long depthBefore, long depthAfter, VkImage2D weather,
                                   boolean weatherDrawn, int width, int height) {
        if (masksFailed || weather == null || width <= 0 || height <= 0) return;
        try {
            if (deferred == null) deferred = new DeferredFree();
            if (masks == null) masks = new FsrMasks(deferred);
            masks.record(cmd, mainColour, colourAfter, depthBefore, depthAfter, weather, weatherDrawn, width, height,
                    new float[]{VisualsConfig.fsrReactiveOverdrawn, VisualsConfig.fsrReactiveWeather, VisualsConfig.fsrReactiveTranslucent,
                            VisualsConfig.fsrCompositionTranslucent});
        } catch (RuntimeException | LinkageError e) {
            masksFailed = true;
            VisualsLog.error("Visuals FSR upscaling: its masks failed, FSR goes on without them this session: ", e);
        }
    }

    /** 2026-12-02 (phase 5), FsrCapture after {@link #beforeHand}: this frame's upscaled picture, or null when FSR did not upscale this frame. */
    static VkImage2D pictureThisFrame() {
        return upscaledSerial == VkFrames.serial() ? output : null;
    }

    /** VisualsRenderer, right after the post-process drew its final colour into the world's colour this frame. */
    public static void finalColourDrawn() {
        finalColourSerial = VkFrames.serial();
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
            //2026-12-02 (phase 4): the moved entities' own motion over the camera's (not on a reset: FSR drops its history then)
            if (!reset && VisualsConfig.fsrEntityMotion) drawEntityMotion(cmd, serial, mainDepth, now, past, jitter);
            //rewritten whole: discard (the last frame's blit into the swapchain read it in a fragment shader, earlier on this queue)
            output.tick();
            //2026-12-02 (review): and FSR frame generation's capture read it in a compute shader
            output.transitionFromUndefined(cmd, VK_IMAGE_LAYOUT_GENERAL, VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT | VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                    VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_SHADER_WRITE_BIT);

            int renderW = main.width(), renderH = main.height();
            VkImage2D depth = inputs.depthImage(), motion = inputs.motionImage();
            long colourRes = FfxStructs.resource(stack, VkContext.mainColourImage(main), FfxStructs.RESOURCE_TYPE_TEXTURE2D, colourFormat,
                    renderW, renderH, 1, 1, 0, FfxStructs.RESOURCE_USAGE_READ_ONLY, FfxStructs.RESOURCE_STATE_PIXEL_COMPUTE_READ);
            long depthRes = FfxStructs.resource(stack, depth.handle(), FfxStructs.RESOURCE_TYPE_TEXTURE2D, FfxStructs.FORMAT_R32_FLOAT,
                    renderW, renderH, 1, 1, 0, FfxStructs.RESOURCE_USAGE_READ_ONLY, FfxStructs.RESOURCE_STATE_PIXEL_COMPUTE_READ);
            long motionRes = FfxStructs.resource(stack, motion.handle(), FfxStructs.RESOURCE_TYPE_TEXTURE2D, FfxStructs.FORMAT_R16G16_FLOAT,
                    renderW, renderH, 1, 1, 0, FfxStructs.RESOURCE_USAGE_READ_ONLY, FfxStructs.RESOURCE_STATE_PIXEL_COMPUTE_READ);
            long outputRes = FfxStructs.resource(stack, output.handle(), FfxStructs.RESOURCE_TYPE_TEXTURE2D, FfxStructs.FORMAT_R16G16B16A16_FLOAT,
                    displayWidth, displayHeight, 1, 1, 0, FfxStructs.RESOURCE_USAGE_UAV, FfxStructs.RESOURCE_STATE_UNORDERED_ACCESS);
            //2026-12-02: this frame's masks when the post-process recorded them at this size (readable by compute since)
            boolean withMasks = masks != null && masks.madeIn(serial, renderW, renderH);
            long reactiveRes = withMasks ? FfxStructs.resource(stack, masks.reactive().handle(), FfxStructs.RESOURCE_TYPE_TEXTURE2D,
                    FfxStructs.FORMAT_R32_FLOAT, renderW, renderH, 1, 1, 0, FfxStructs.RESOURCE_USAGE_READ_ONLY, FfxStructs.RESOURCE_STATE_PIXEL_COMPUTE_READ) : 0;
            long compositionRes = withMasks ? FfxStructs.resource(stack, masks.composition().handle(), FfxStructs.RESOURCE_TYPE_TEXTURE2D,
                    FfxStructs.FORMAT_R32_FLOAT, renderW, renderH, 1, 1, 0, FfxStructs.RESOURCE_USAGE_READ_ONLY, FfxStructs.RESOURCE_STATE_PIXEL_COMPUTE_READ) : 0;
            if (withMasks) masked++;
            //motion vectors are previous UV minus current UV (FsrInputs): the scale is the render size
            long desc = FfxStructs.dispatchUpscale(stack, new FfxStructs.UpscaleDispatch(cmd.address(), colourRes, depthRes, motionRes, outputRes,
                    reactiveRes, compositionRes,
                    jitterPixels[0], jitterPixels[1], renderW, renderH, renderW, renderH, displayWidth, displayHeight, sharpness > 0, sharpness,
                    frameMs, reset, INFINITE_NEAR, near, FsrFrame.fovY(now.projection()), 1f,
                    DISPATCH_FLAGS | (VisualsConfig.fsrDebugView ? FfxStructs.UPSCALE_FLAG_DRAW_DEBUG_VIEW : 0)));
            FfxApi.check(api.dispatch(context, desc), "ffxDispatch (upscale)");

            output.transition(cmd, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_ACCESS_SHADER_WRITE_BIT,
                    VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT | VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_ACCESS_SHADER_READ_BIT);
            //the transitions back to attachments (next frame's begin of the main pass) wait for fragment shaders only
            VkBarriers.mainColourAfterCompute(cmd);
            VkBarriers.mainDepthAfterCompute(cmd);
            //FSR bound its own pipelines and descriptors: Reforged binds its own again after the blit
            VkContext.invalidatePipelineCache();
            //the Output Dither setting's mode when the post-process drew the final colour (it did not dither it); vanilla's colour as it is
            float dither = finalColourSerial == serial ? PostMath.ditherMode(c.outputDither) : PostMath.DITHER_OFF;
            //2026-12-02 (phase 5): FSR frame generation's capture takes the picture now, outside a render pass, dithered as the blit will
            FsrCapture.fromUpscale(cmd, output, inputs, jitterPixels, dither);
            presented = Renderer.getInstance().getMainPass().presentUpscaled(displayWidth, displayHeight, blitCmd -> drawOutput(blitCmd, dither));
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
        //the next frame's projection walks FSR's sequence for this ratio; not under a shader pack (packJitters)
        TaaJitter.setUpscalePhases(packJitters() ? FsrUpscaleMath.jitterPhaseCount(main.width(), displayWidth) : 0);
    }

    /** After FsrInputs.record: FsrEntityMotion's pass; a failure turns it off for the session and FSR goes on with the camera's motion. */
    private static void drawEntityMotion(VkCommandBuffer cmd, long serial, long mainDepth, TaaMath.Camera now, TaaMath.Camera past, float[] jitter) {
        if (entityMotionFailed) return;
        try {
            if (entityMotion == null) entityMotion = new FsrEntityMotion(deferred);
            Matrix4f viewProj = new Matrix4f(now.projection()).mul(now.modelView());
            Matrix4f prevViewProj = new Matrix4f(past.projection()).mul(past.modelView());
            float[] shift = {(float) (past.x() - now.x()), (float) (past.y() - now.y()), (float) (past.z() - now.z())};
            VkGpuTimer.mark(cmd, "fsr.entityMotion");
            if (entityMotion.record(cmd, serial, inputs.motionImage(), mainDepth, viewProj, prevViewProj, shift, jitter, now.projection()) > 0) {
                entityMoved++;
            }
        } catch (RuntimeException | LinkageError e) {
            entityMotionFailed = true;
            VisualsLog.error("Visuals FSR upscaling: the entities' motion vectors failed, FSR goes on with the camera's this session: ", e);
        }
    }

    /** Inside the swapchain's present pass (MainPass.presentUpscaled): the output over the whole image, rounded to 8 bits by dither. */
    private static void drawOutput(VkCommandBuffer cmd, float dither) {
        blitUniforms.putVec4(0, dither, 0, 0, 0);
        blit.bind(cmd, VkContext.boundRenderPassHandle(), VkContext.boundRenderPassKey(), new VkBindings().sampled(0, output, blitSampler), blitUniforms);
        vkCmdDraw(cmd, 4, 1, 0, 0);
    }

    /** The FFX format of the world's colour; FSR reads it as it is (RGBA16 float, or RGBA8 or BGRA8 UNORM). */
    static int ffxColourFormat(int vkFormat) {
        return switch (vkFormat) {
            case VK_FORMAT_R16G16B16A16_SFLOAT -> FfxStructs.FORMAT_R16G16B16A16_FLOAT;
            case VK_FORMAT_R8G8B8A8_UNORM -> FfxStructs.FORMAT_R8G8B8A8_UNORM;
            case VK_FORMAT_B8G8R8A8_UNORM -> FfxStructs.FORMAT_B8G8R8A8_UNORM;
            default -> throw new FsrException("the world's colour has VkFormat " + vkFormat + ", which FSR upscaling does not take");
        };
    }

    /**
     * 2026-12-12 (the user: Complementary with FSR's Quality looked smeared): whether FSR jitters the projection this frame. A shader
     * pack resolves its own anti-aliasing (Complementary's TAA blends its history with no knowledge of FSR's jitter, and the jitter
     * also reached its gbuffer matrices, so its reprojection resampled the history by the jitter every frame): with one drawing, the
     * frames are not jittered and FSR is told so (TaaJitter.appliedNdc is 0), and it upscales the pack's resolved picture.
     * -Dvulkanmod.fsrPackJitter=true jitters anyway.
     */
    private static boolean packJitters() {
        return !net.vulkanmod.visuals.shaderpack.PackRuntime.active() || Boolean.getBoolean("vulkanmod.fsrPackJitter");
    }

    /** FSR does not upscale this frame: the jitter goes back to TAA and the next upscaled frame resets; release frees the GPU memory too. */
    private static void stop(boolean release) {
        TaaJitter.setUpscalePhases(0);
        SamplerManager.setLodBias(0);
        previousCamera = null;
        previousState = null;
        if (release) release();
    }

    // ---- resources ----

    private static void createResources() {
        if (inputs != null) return;
        FsrNative dll = FsrNative.instance().orElseThrow(() -> new FsrException("the FSR DLL is not loaded"));
        //kept across a release: it may still hold what release retired
        DeferredFree d = deferred != null ? deferred : new DeferredFree();
        VkGraphicsProgram program = VkGraphicsProgram.of("fsrBlit", BLIT_STATE);
        LooseUniformWriter uniforms = program.looseUniforms();
        if (uniforms.inUniformBuffer()) {
            program.free();
            throw new FsrException("fsrBlit: loose uniforms too large for push constants");
        }
        inputs = new FsrInputs(d);
        api = new FfxApi(dll);
        deferred = d;
        mainDepthViews = new ImageViewCache(VkContext::createMainDepthView, VkImage2D::destroyView);
        blit = program;
        blitUniforms = uniforms;
        blitSampler = VkSamplers.nearestClamp();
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
        retireOutput();
        output = VkImage2D.create(OUTPUT_FORMAT, width, height, 1, OUTPUT_USAGE);
    }

    /** The output is freed once every frame that wrote or read it has completed. */
    private static void retireOutput() {
        VkImage2D old = output;
        output = null;
        if (old != null) deferred.retire(old::free, VkFrames.serial());
    }

    /** Frees the context, the output and the inputs (the setting turned off, or a failure); made again on the next upscaled frame. */
    private static void release() {
        //the masks may exist without the rest (recorded before an upscale that never got that far)
        if (masks != null) masks.free();
        masks = null;
        if (entityMotion != null) entityMotion.free();
        entityMotion = null;
        if (inputs == null) return;
        retireContext();
        retireOutput();
        inputs.free();
        inputs = null;
        VkGraphicsProgram program = blit;
        long sampler = blitSampler;
        deferred.retire(() -> {
            program.free();
            VkSamplers.free(sampler);
        }, VkFrames.serial());
        blit = null;
        blitUniforms = null;
        blitSampler = 0;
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
                + " -> " + contextWidth + "x" + contextHeight + ", " + upscaled + " frames, " + resets + " resets, " + masked + " masked, " + entityMoved + " with entity motion (" + FsrMotionCapture.lastEntities() + " entities)");
    }
}
