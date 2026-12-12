package net.vulkanmod.mixin.render.target;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import net.vulkanmod.gl.GlFramebuffer;
import net.vulkanmod.gl.GlTexture;
import net.vulkanmod.interfaces.ExtendedRenderTarget;
import net.vulkanmod.vulkan.Renderer;
import net.vulkanmod.vulkan.framebuffer.Framebuffer;
import net.vulkanmod.vulkan.framebuffer.RenderPass;
import net.vulkanmod.vulkan.texture.VTextureSelector;
import net.vulkanmod.vulkan.util.DrawUtil;
import org.lwjgl.opengl.GL30;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@SuppressWarnings("target")
@Mixin(value = RenderTarget.class, priority = 900)
public abstract class RenderTargetMixin implements ExtendedRenderTarget {

    @Shadow public int viewWidth;
    @Shadow public int viewHeight;
    @Shadow public int width;
    @Shadow public int height;

    @Shadow protected int depthBufferId;
    @Shadow protected int colorTextureId;
    @Shadow public int frameBufferId;

    @Shadow @Final private float[] clearChannels;
    @Shadow @Final public boolean useDepth;

    boolean needClear = false;
    boolean bound = false;

    @Inject(method = "clear", at = @At("HEAD"), cancellable = true)
    public void clear(boolean getError, CallbackInfo ci) {
        ci.cancel();
        RenderSystem.assertOnRenderThreadOrInit();

        if(!Renderer.isRecording())
            return;

        GlFramebuffer glFramebuffer = GlFramebuffer.getFramebuffer(this.frameBufferId);
        if(!bound || GlFramebuffer.getBoundFramebuffer() != glFramebuffer) {
            needClear = true;
            return;
        }

        GlStateManager._clearColor(this.clearChannels[0], this.clearChannels[1], this.clearChannels[2], this.clearChannels[3]);
        int i = 16384;
        if (this.useDepth) {
            GlStateManager._clearDepth(1.0);
            i |= 256;
        }

        GlStateManager._clear(i, getError);
        needClear = false;
    }

    @Inject(method = "bindRead", at = @At("HEAD"), cancellable = true)
    public void bindRead(CallbackInfo ci) {
        RenderSystem.assertOnRenderThread();

        applyClear();

        GlTexture.bindTexture(this.colorTextureId);

        GlTexture.transitionReadOnly();
        ci.cancel();
    }

    @Inject(method = "unbindRead", at = @At("HEAD"), cancellable = true)
    public void unbindRead(CallbackInfo ci) {
        RenderSystem.assertOnRenderThreadOrInit();
        GlTexture.bindTexture(0);
        ci.cancel();
    }

    @Inject(method = "_bindWrite", at = @At("HEAD"), cancellable = true)
    private void _bindWrite(boolean bl, CallbackInfo ci) {
        RenderSystem.assertOnRenderThreadOrInit();

        GlFramebuffer.bindFramebuffer(GL30.GL_FRAMEBUFFER, this.frameBufferId);
        if (bl) {
            GlStateManager._viewport(0, 0, this.viewWidth, this.viewHeight);
        }

        this.bound = true;
        if (needClear)
            this.clear(false);
        ci.cancel();
    }

    @Inject(method = "unbindWrite", at = @At("HEAD"), cancellable = true)
    public void unbindWrite(CallbackInfo ci) {
        if (!RenderSystem.isOnRenderThread()) {
            RenderSystem.recordRenderCall(() -> {
                GlStateManager._glBindFramebuffer(36160, 0);
                this.bound = false;
            });
        } else {
            GlStateManager._glBindFramebuffer(36160, 0);
            this.bound = false;
        }
        ci.cancel();
    }

    @Shadow public abstract void clear(boolean getError);

    @Shadow protected abstract void _bindWrite(boolean bl);

    /**
     * 2026-12-12 (the user: under water the shaders were not drawn, Prominence II on Fabric): the blit draws as vanilla's does, with
     * no alpha write, no depth test and no depth write (and the blend off when asked), which cancelling the method had dropped: it
     * took whatever the last draw left. Lavender (in Things) blits its transparent structure-overlay target over the world at
     * WorldRenderEvents.LAST every frame; when vanilla's clouds were drawn just before (under water, where the far clouds stand
     * aside), they left the depth test and depth writes on, and its full-screen triangle wrote the near plane's depth over the whole
     * picture. Nothing showed, but the post-process then read every pixel as about a block away and drew no water. The state is put
     * back as it was after the blit, not as vanilla leaves it (the depth test off): the entities of the next frame were then drawn
     * without depth (black under the post-process' lighting).
     */
    @Inject(method = "_blitToScreen", at = @At("HEAD"), cancellable = true)
    private void _blitToScreen(int width, int height, boolean disableBlend, CallbackInfo ci) {
        boolean depthTest = net.vulkanmod.vulkan.VRenderSystem.depthTest;
        boolean depthMask = net.vulkanmod.vulkan.VRenderSystem.depthMask;
        int colorMask = net.vulkanmod.vulkan.VRenderSystem.colorMask;
        boolean blend = net.vulkanmod.vulkan.shader.PipelineState.blendInfo.enabled;
        GlStateManager._colorMask(true, true, true, false);
        GlStateManager._disableDepthTest();
        GlStateManager._depthMask(false);
        if (disableBlend) {
            GlStateManager._disableBlend();
        }

        if (!this.needClear) {
            Framebuffer framebuffer = GlFramebuffer.getFramebuffer(this.frameBufferId).getFramebuffer();
            VTextureSelector.bindTexture(0, framebuffer.getColorAttachment());

            DrawUtil.blitToScreen();
        }

        if (depthTest) GlStateManager._enableDepthTest();
        GlStateManager._depthMask(depthMask);
        net.vulkanmod.vulkan.VRenderSystem.colorMask = colorMask;
        if (blend) GlStateManager._enableBlend(); else GlStateManager._disableBlend();
        ci.cancel();
    }

    @Inject(method = "getColorTextureId", at = @At("HEAD"))
    private void injClear(CallbackInfoReturnable<Integer> cir) {
        prepareColorTextureForSampling();
    }

    @Override
    public boolean isBound() {
        return bound;
    }

    @Override
    public RenderPass getRenderPass() {
        return GlFramebuffer.getFramebuffer(this.frameBufferId).getRenderPass();
    }

    @Unique
    private void applyClear() {
        if (this.needClear) {
            GlFramebuffer currentFramebuffer = GlFramebuffer.getBoundFramebuffer();

            this._bindWrite(false);

            if (currentFramebuffer != null) {
                GlFramebuffer.beginRendering(currentFramebuffer);
            }
        }
    }

    @Unique
    private void prepareColorTextureForSampling() {
        applyClear();

        GlFramebuffer glFramebuffer = GlFramebuffer.getFramebuffer(this.frameBufferId);
        if (this.bound && glFramebuffer != null && GlFramebuffer.getBoundFramebuffer() == glFramebuffer) {
            return;
        }

        GlTexture.transitionReadOnly(this.colorTextureId);
    }
}

