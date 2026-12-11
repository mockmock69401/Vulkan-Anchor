package net.vulkanmod.mixin.texture;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.platform.TextureUtil;
import com.mojang.blaze3d.systems.RenderSystem;
import net.vulkanmod.gl.GlTexture;
import net.vulkanmod.vulkan.texture.VTextureSelector;
import net.vulkanmod.vulkan.texture.VulkanImage;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;

/**
 * 2026-12-11 (Prominence II on Fabric: lavender's TextureUtilMixin injects at prepareImage's call to TextureUtil.bind, and Mixin refused
 * to inject into a method an equal-priority mixin had merged, which stopped the game): priority 900, so this applies first and an
 * injector at the default priority may go into the replaced prepareImage, which binds through TextureUtil.bind as vanilla's does
 * (the same GlTexture.bindTexture, through GlStateManagerM's _bindTexture).
 */
@Mixin(value = TextureUtil.class, priority = 900)
public class MTextureUtil {

    @Shadow(remap = false)
    private static void bind(int id) {
    }

    @Overwrite(remap = false)
    public static int generateTextureId() {
        RenderSystem.assertOnRenderThreadOrInit();
        return GlTexture.genTextureId();
    }

    @Overwrite(remap = false)
    public static void prepareImage(NativeImage.InternalGlFormat internalGlFormat, int id, int mipLevels, int width, int height) {
        RenderSystem.assertOnRenderThreadOrInit();
        bind(id);
        GlTexture glTexture = GlTexture.getBoundTexture();
        VulkanImage image = glTexture.getVulkanImage();

        if (mipLevels > 0) {
            GlStateManager._texParameter(GL11.GL_TEXTURE_2D, GL30.GL_TEXTURE_MAX_LEVEL, mipLevels);
            GlStateManager._texParameter(GL11.GL_TEXTURE_2D, GL30.GL_TEXTURE_MIN_LOD, 0);
            GlStateManager._texParameter(GL11.GL_TEXTURE_2D, GL30.GL_TEXTURE_MAX_LOD, mipLevels);
            GlStateManager._texParameter(GL11.GL_TEXTURE_2D, GL30.GL_TEXTURE_LOD_BIAS, 0.0F);
        }

        if (image == null || image.mipLevels != mipLevels || image.width != width || image.height != height) {
            if (image != null)
                image.free();

            image = new VulkanImage.Builder(width, height)
                    .setMipLevels(mipLevels + 1)
                    .setFormat(internalGlFormat)
                    .setLinearFiltering(false)
                    .setClamp(false)
                    .createVulkanImage();

            glTexture.setVulkanImage(image);
            VTextureSelector.bindTexture(image);
        }
    }
}

