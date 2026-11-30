package net.vulkanmod.mixin.render;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.systems.TimerQuery;
import net.minecraft.Util;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.GraphicsStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.main.GameConfig;
import net.minecraft.client.renderer.GameRenderer;
import net.vulkanmod.compat.ExternalClientFaultBoundary;
import net.vulkanmod.Initializer;
import net.vulkanmod.compat.opengl.GlCapabilitiesFallback;
import net.vulkanmod.config.GraphicsModeCompatibility;
import net.vulkanmod.diagnostics.benchmark.MinecraftBenchmarkController;
import net.vulkanmod.render.texture.SpriteUtil;
import net.vulkanmod.vulkan.Renderer;
import net.vulkanmod.vulkan.Vulkan;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.callback.LocalCapture;

import java.util.Optional;

@Mixin(Minecraft.class)
public class MinecraftMixin {

    @Shadow public boolean noRender;
    @Shadow @Final public Options options;

    @Inject(method = "<init>", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/systems/RenderSystem;initRenderer(IZ)V", shift = At.Shift.AFTER))
    private void installGlCapabilitiesFallback(GameConfig gameConfig, CallbackInfo ci) {
        GlCapabilitiesFallback.install();
    }

    @Inject(method = "<init>", at = @At(value = "RETURN"))
    private void forceGraphicsMode(GameConfig gameConfig, CallbackInfo ci) {
        clampUnsupportedGraphicsMode();
    }

    @Unique
    private void clampUnsupportedGraphicsMode() {
        var graphicsModeOption = this.options.graphicsMode();
        GraphicsStatus requested = graphicsModeOption.get();
        GraphicsStatus supported = GraphicsModeCompatibility.coerce(requested);

        if(requested != supported) {
            Initializer.LOGGER.error("{} graphics mode not supported, forcing {}", requested, supported);
            graphicsModeOption.set(supported);
        }
    }

    @Inject(method = "runTick", at = @At(value = "HEAD"))
    private void resetBuffers(boolean bl, CallbackInfo ci) {
        MinecraftBenchmarkController.onClientTick((Minecraft) (Object) this);
        clampUnsupportedGraphicsMode();
        Renderer.getInstance().preInitFrame();
        //2026-11-10 (shader roadmap session 9): the LabPBR atlases built, rebuilt or freed outside the frame's recording
        net.vulkanmod.visuals.render.PbrAtlas.update();
        //2026-11-11 (session 12): vanilla's star buffer rebuilt when the star count or size setting changed, outside the recording too
        net.vulkanmod.visuals.render.StarSky.update();
    }

    @Redirect(method = "runTick", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/systems/RenderSystem;clear(IZ)V"))
    private void beginRender(int i, boolean bl) {
        RenderSystem.clear(i, bl);
        MinecraftBenchmarkController.onFrameStart();
        Renderer.getInstance().beginFrame();
    }

    @WrapOperation(method = "runTick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/GameRenderer;render(Lnet/minecraft/client/DeltaTracker;Z)V"), require = 1)
    private void vulkanMod$renderAcquiredFrame(GameRenderer gameRenderer, DeltaTracker deltaTracker, boolean renderLevel,
                                              Operation<Void> original) {
        if (Renderer.isRecording() && !Renderer.skipRendering) {
            original.call(gameRenderer, deltaTracker, renderLevel);
        }
    }

    @Inject(method = "runTick", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/platform/Window;updateDisplay()V", shift = At.Shift.BEFORE))
    private void submitRender(boolean tick, CallbackInfo ci) {
        if (Renderer.getInstance().endFrame()) {
            MinecraftBenchmarkController.onFrameEnd((Minecraft) (Object) this);
        }
        //a screenshot deferred while paced runs here, after the frame that drew its hand and GUI into the world (final review I4)
        net.vulkanmod.visuals.framegen.FrameGen.afterEndFrame();
        //a screenshot kept while FSR's swapchain is live runs here, with the copy this frame made before the hand-over (FsrScreenshot)
        net.vulkanmod.visuals.fsr.FsrScreenshot.afterEndFrame();
    }

    @Redirect(method = "runTick", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/pipeline/RenderTarget;bindWrite(Z)V"))
    private void redirectMainTarget1(RenderTarget instance, boolean bl) {
        Renderer.getInstance().getMainPass().mainTargetBindWrite();
    }

    @Redirect(method = "runTick", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/pipeline/RenderTarget;unbindWrite()V"))
    private void redirectMainTarget2(RenderTarget instance) {
        Renderer.getInstance().getMainPass().mainTargetUnbindWrite();
    }

    @Redirect(method = "runTick", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/pipeline/RenderTarget;blitToScreen(II)V"))
    private void removeBlit(RenderTarget instance, int i, int j) {
    }

    @Redirect(method = "runTick", at = @At(value = "INVOKE", target = "Ljava/lang/Thread;yield()V"))
    private void removeThreadYield() {
    }

    @Inject(method = "getFramerateLimit", at = @At("HEAD"), cancellable = true)
    private void limitWhenMinimized(CallbackInfoReturnable<Integer> cir) {
        if(this.noRender) cir.setReturnValue(10);
    }

    //2026-11-02 (the user): while a frame generator runs, at most half the monitor's refresh rate
    @Inject(method = "getFramerateLimit", at = @At("RETURN"), cancellable = true)
    private void capWhileGenerating(CallbackInfoReturnable<Integer> cir) {
        cir.setReturnValue(net.vulkanmod.visuals.framegen.GeneratorFrameCap.apply(cir.getReturnValueI()));
    }

    @Redirect(method = "runTick", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/systems/TimerQuery;getInstance()Ljava/util/Optional;"))
    private Optional<TimerQuery> removeTimer() {
        return Optional.empty();
    }

    @Inject(method = "runTick", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;tick()V"),
    locals = LocalCapture.CAPTURE_FAILHARD)
    private void redirectResourceTick(boolean bl, CallbackInfo ci, Runnable runnable, int i, int j) {
        int n = Math.min(10, i) - 1;
        SpriteUtil.setDoUpload(j == n);
    }

    /**
     * 2026-11-30 (audit): a failing external listener of the client tick events (ExternalClientFaultBoundary's list) is contained at the
     * event, so vanilla's tick body (the GUI, the game mode and its connection, the level and its entities) still runs. Caught only
     * around the whole tick (guardClientTick, kept for failures from elsewhere), a throw from the start event cut every tick short.
     */
    @Redirect(method = "tick", at = @At(value = "INVOKE", target = "Lnet/neoforged/neoforge/client/ClientHooks;fireClientTickPre()V", remap = false),
            require = 0)
    private void vulkanmod$guardPreClientTick() {
        ExternalClientFaultBoundary.runGuarded(net.neoforged.neoforge.client.ClientHooks::fireClientTickPre, "client tick start event");
    }

    @Redirect(method = "tick", at = @At(value = "INVOKE", target = "Lnet/neoforged/neoforge/client/ClientHooks;fireClientTickPost()V", remap = false),
            require = 0)
    private void vulkanmod$guardPostClientTick() {
        ExternalClientFaultBoundary.runGuarded(net.neoforged.neoforge.client.ClientHooks::fireClientTickPost, "client tick end event");
    }

    @Redirect(method = "runTick", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;tick()V"))
    private void guardClientTick(Minecraft instance) {
        long tickStart = net.vulkanmod.visuals.dev.FrameRecorder.ON ? System.nanoTime() : 0;
        ExternalClientFaultBoundary.runClientTick(instance);
        if (net.vulkanmod.visuals.dev.FrameRecorder.ON) {
            net.vulkanmod.visuals.dev.FrameRecorder.time(net.vulkanmod.visuals.dev.FrameRecorder.TICK, tickStart);
            net.vulkanmod.visuals.dev.FrameRecorder.add(net.vulkanmod.visuals.dev.FrameRecorder.TICKS, 1);
        }
    }

    @Inject(method = "close", at = @At(value = "HEAD"))
    public void close(CallbackInfo ci) {
        //FG design 3.1: the frame pacer presents on its own thread; it stops before the device goes
        net.vulkanmod.visuals.framegen.FrameGen.shutdown();
        //FSR design 4.4: FSR's present threads stop and its contexts go before the device does
        net.vulkanmod.visuals.fsr.FsrSwapchain.shutdown();
        Vulkan.waitIdle();
    }

    @Inject(method = "close", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/VirtualScreen;close()V"))
    public void close2(CallbackInfo ci) {
        Vulkan.cleanUp();
        Util.shutdownExecutors();
    }

    @Redirect(method = "run", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;emergencySave()V"))
    private void skipEmergencySave(Minecraft instance) {

    }

    @Inject(method = "resizeDisplay", at = @At("HEAD"))
    public void onResolutionChanged(CallbackInfo ci) {
        Renderer renderer = Renderer.getInstance();
        if (renderer == null || !renderer.consumeInternalResizeDisplayNotification()) {
            Renderer.scheduleSwapChainUpdate();
        }
    }

    //2026-11-15 (session 23): loading goes on while the window is minimized (MinimizedLoading)
    @Inject(method = "runTick", at = @At(value = "FIELD", target = "Lnet/minecraft/client/Minecraft;noRender:Z", opcode = Opcodes.GETFIELD, ordinal = 0))
    private void vulkanmod$loadWhileMinimized(boolean tick, CallbackInfo ci) {
        net.vulkanmod.vulkan.MinimizedLoading.advance((Minecraft) (Object) this);
    }

    @Redirect(method = "setScreen", at = @At(value = "FIELD", target = "Lnet/minecraft/client/Minecraft;noRender:Z", opcode = Opcodes.PUTFIELD))
    private void keepVar(Minecraft instance, boolean value) { }

    @Redirect(method = "setOverlay", at = @At(value = "INVOKE", target = "Lnet/neoforged/fml/loading/ImmediateWindowHandler;loadingOverlay(Ljava/util/function/Supplier;Ljava/util/function/Supplier;Ljava/util/function/Consumer;Z)Ljava/util/function/Supplier;", remap = false), require = 0)
    private java.util.function.Supplier redirectLoadingOverlay(java.util.function.Supplier mc, java.util.function.Supplier rm, java.util.function.Consumer listener, boolean bl) {
        if (net.vulkanmod.compat.EarlyWindowCompat.isHandoffComplete()) {
            net.vulkanmod.Initializer.LOGGER.info("VulkanMod: Handoff is active, forcing vanilla LoadingOverlay instead of FML overlay.");
            return mc;
        }
        return net.neoforged.fml.loading.ImmediateWindowHandler.loadingOverlay(mc, rm, listener, bl);
    }

}
