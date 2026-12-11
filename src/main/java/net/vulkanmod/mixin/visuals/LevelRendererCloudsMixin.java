package net.vulkanmod.mixin.visuals;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.LevelRenderer;
import net.vulkanmod.visuals.render.BiomeSky;
import net.vulkanmod.visuals.render.FarClouds;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * P7h design 3.5: while the visuals draw the far clouds (the post-process ran last frame with the setting on and a ready map),
 * vanilla's 768-block cloud mesh is not drawn; otherwise vanilla's clouds stay.
 * <p>2026-11-15 (session 25): in a desert vanilla's clouds fade by the desert's clearing too (BiomeSky.cloudClear: the shader colour's
 * alpha while they draw, put back after), and are not drawn once it is all but complete.
 * <p>2026-12-06: a running shader pack whose shaders.properties says clouds=off, or whose gbuffers_clouds discards every fragment
 * (BSL), draws its own clouds; vanilla's are not drawn.
 */
@Mixin(LevelRenderer.class)
public abstract class LevelRendererCloudsMixin {
    @Unique
    private boolean visuals$faded;

    @Inject(method = "renderClouds", at = @At("HEAD"), cancellable = true)
    private void visuals$farClouds(PoseStack poseStack, Matrix4f projection, float partialTick, double camX, double camY, double camZ, CallbackInfo ci) {
        this.visuals$faded = false;
        if (net.vulkanmod.loader.ClientLoader.levelDrawsOwnClouds()) return;
        if (FarClouds.replacesVanilla() || net.vulkanmod.visuals.shaderpack.PackRuntime.hidesVanillaClouds()) {
            ci.cancel();
            return;
        }
        float clear = BiomeSky.cloudClear();
        if (clear >= 0.995f) {
            ci.cancel();
        } else if (clear > 0) {
            RenderSystem.setShaderColor(1, 1, 1, 1 - clear);
            this.visuals$faded = true;
        }
    }

    /** 2026-12-09: a running shader pack's gbuffers_clouds draws vanilla's clouds (PackClouds keeps the mesh as it is built). */
    @Redirect(method = "renderClouds", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/vertex/VertexBuffer;upload(Lcom/mojang/blaze3d/vertex/BufferBuilder$RenderedBuffer;)V"), require = 0)
    private void visuals$keepClouds(com.mojang.blaze3d.vertex.VertexBuffer buffer, com.mojang.blaze3d.vertex.BufferBuilder.RenderedBuffer rendered) {
        net.vulkanmod.visuals.shaderpack.PackClouds.keep(rendered);
        buffer.upload(rendered);
    }

    @Redirect(method = "renderClouds", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/vertex/VertexBuffer;drawWithShader(Lorg/joml/Matrix4f;Lorg/joml/Matrix4f;Lnet/minecraft/client/renderer/ShaderInstance;)V"),
            require = 0)
    private void visuals$packClouds(com.mojang.blaze3d.vertex.VertexBuffer buffer, Matrix4f modelView, Matrix4f projection,
                                    net.minecraft.client.renderer.ShaderInstance shader) {
        if (net.vulkanmod.visuals.shaderpack.PackClouds.draw(modelView)) return;
        buffer.drawWithShader(modelView, projection, shader);
    }

    @Inject(method = "renderClouds", at = @At("RETURN"))
    private void visuals$cloudsDone(PoseStack poseStack, Matrix4f projection, float partialTick, double camX, double camY, double camZ, CallbackInfo ci) {
        if (this.visuals$faded) {
            RenderSystem.setShaderColor(1, 1, 1, 1);
            this.visuals$faded = false;
        }
    }
}
