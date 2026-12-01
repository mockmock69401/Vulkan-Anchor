package net.vulkanmod.vulkan.texture;

import it.unimi.dsi.fastutil.ints.Int2LongMap;
import it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap;
import net.vulkanmod.vulkan.device.DeviceManager;
import org.apache.commons.lang3.Validate;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkSamplerCreateInfo;
import org.lwjgl.vulkan.VkSamplerReductionModeCreateInfo;

import java.nio.LongBuffer;
import java.util.HashMap;
import java.util.Map;

import static net.vulkanmod.vulkan.Vulkan.getVkDevice;
import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.vulkan.VK10.*;
import static org.lwjgl.vulkan.VK12.VK_SAMPLER_REDUCTION_MODE_MAX;
import static org.lwjgl.vulkan.VK12.VK_SAMPLER_REDUCTION_MODE_MIN;

public abstract class SamplerManager {
    static final float MIP_BIAS = -0.5f;
    /** The extra LOD bias is kept in steps of 1 / BIAS_STEPS level, at most MAX_EXTRA_BIAS levels down. */
    public static final int BIAS_STEPS = 16;
    static final float MAX_EXTRA_BIAS = 4.0f;

    static final Int2LongMap SAMPLERS = new Int2LongOpenHashMap();
    private static final Map<SamplerKey, Long> GL_SAMPLERS = new HashMap<>();

    public record SamplerKey(int minFilter, int magFilter,
                             int wrapS, int wrapT, int wrapR,
                             float minLod, float maxLod, float lodBias,
                             int compareMode, int compareFunc) {
    }

    /**
     * 2026-12-01 (FSR upscaling): the LOD bias added to every mipmapped sampler's MIP_BIAS, in BIAS_STEPS-ths of a level (0 or
     * below). FsrUpscale sets it for the frame: the world drawn at a lower resolution picks the mip levels of the display's. The GL
     * sampler objects (getTextureSampler(SamplerKey), a mod's glBindSampler) keep the bias they were given.
     */
    private static int lodBiasStep;

    /** The extra LOD bias now, in BIAS_STEPS-ths of a level; VulkanImage takes a new sampler when it changes. */
    public static int lodBiasStep() {
        return lodBiasStep;
    }

    /** The extra LOD bias (levels, 0 or below) of the mipmapped samplers handed out from now on. */
    public static void setLodBias(float levels) {
        lodBiasStep = biasStep(levels);
    }

    /** levels as steps: rounded to 1 / BIAS_STEPS, never above 0 or below -MAX_EXTRA_BIAS (0 for NaN). */
    static int biasStep(float levels) {
        if (!(levels < 0)) return 0;
        return Math.round(Math.max(levels, -MAX_EXTRA_BIAS) * BIAS_STEPS);
    }

    public static long getTextureSampler(byte maxLod, byte flags) {
        //only the mipmapped samplers take the extra bias (it changes nothing without mip levels)
        int bias = (flags & USE_MIPMAPS_BIT) != 0 ? lodBiasStep : 0;
        int key = (flags & 0xFF) | (maxLod & 0xFF) << 8 | (bias & 0xFFFF) << 16;
        long sampler = SAMPLERS.getOrDefault(key, 0L);

        if (sampler == 0L) {
            sampler = createTextureSampler(maxLod, flags, bias);
            SAMPLERS.put(key, sampler);
        }

        return sampler;
    }

    /** MIP_BIAS plus the extra steps, within the device's limit (|mipLodBias| <= maxSamplerLodBias, VUID-VkSamplerCreateInfo-mipLodBias-01069). */
    static float mipLodBias(int biasSteps, float deviceLimit) {
        float bias = MIP_BIAS + biasSteps / (float) BIAS_STEPS;
        return Math.max(-deviceLimit, Math.min(deviceLimit, bias));
    }

    public static long getTextureSampler(SamplerKey key) {
        return GL_SAMPLERS.computeIfAbsent(key, SamplerManager::createTextureSampler);
    }

    private static long createTextureSampler(SamplerKey key) {
        try (MemoryStack stack = stackPush()) {
            VkSamplerCreateInfo samplerInfo = VkSamplerCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO)
                    .minFilter(toVkFilter(key.minFilter()))
                    .magFilter(toVkFilter(key.magFilter()))
                    .mipmapMode(toVkMipmapMode(key.minFilter()))
                    .addressModeU(toVkAddressMode(key.wrapS()))
                    .addressModeV(toVkAddressMode(key.wrapT()))
                    .addressModeW(toVkAddressMode(key.wrapR()))
                    .mipLodBias(key.lodBias())
                    .minLod(key.minLod())
                    .maxLod(usesMipmaps(key.minFilter()) ? key.maxLod() : 0.0f)
                    .anisotropyEnable(false)
                    .compareEnable(key.compareMode() == 0x884E)
                    .compareOp(toVkCompareOp(key.compareFunc()))
                    .borderColor(VK_BORDER_COLOR_FLOAT_TRANSPARENT_BLACK)
                    .unnormalizedCoordinates(false);

            LongBuffer sampler = stack.mallocLong(1);
            if (vkCreateSampler(getVkDevice(), samplerInfo, null, sampler) != VK_SUCCESS) {
                throw new RuntimeException("Failed to create OpenGL-compatible Vulkan sampler");
            }
            return sampler.get(0);
        }
    }

    static boolean usesMipmaps(int minFilter) {
        return minFilter != GL_NEAREST && minFilter != GL_LINEAR;
    }

    static int toVkFilter(int filter) {
        return switch (filter) {
            case GL_LINEAR, GL_LINEAR_MIPMAP_NEAREST, GL_LINEAR_MIPMAP_LINEAR -> VK_FILTER_LINEAR;
            default -> VK_FILTER_NEAREST;
        };
    }

    static int toVkMipmapMode(int minFilter) {
        return switch (minFilter) {
            case GL_NEAREST_MIPMAP_LINEAR, GL_LINEAR_MIPMAP_LINEAR -> VK_SAMPLER_MIPMAP_MODE_LINEAR;
            default -> VK_SAMPLER_MIPMAP_MODE_NEAREST;
        };
    }

    static int toVkAddressMode(int wrap) {
        return switch (wrap) {
            case GL_CLAMP, 0x812F -> VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
            case 0x812D -> VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_BORDER;
            case 0x8370 -> VK_SAMPLER_ADDRESS_MODE_MIRRORED_REPEAT;
            case 0x8743 -> VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
            default -> VK_SAMPLER_ADDRESS_MODE_REPEAT;
        };
    }

    static int toVkCompareOp(int compareFunc) {
        return switch (compareFunc) {
            case GL_NEVER -> VK_COMPARE_OP_NEVER;
            case GL_LESS -> VK_COMPARE_OP_LESS;
            case GL_EQUAL -> VK_COMPARE_OP_EQUAL;
            case GL_LEQUAL -> VK_COMPARE_OP_LESS_OR_EQUAL;
            case GL_GREATER -> VK_COMPARE_OP_GREATER;
            case GL_NOTEQUAL -> VK_COMPARE_OP_NOT_EQUAL;
            case GL_GEQUAL -> VK_COMPARE_OP_GREATER_OR_EQUAL;
            default -> VK_COMPARE_OP_ALWAYS;
        };
    }

    private static long createTextureSampler(byte maxLod, byte flags, int biasSteps) {
        Validate.isTrue(
                (flags & (REDUCTION_MIN_BIT | REDUCTION_MAX_BIT)) != (REDUCTION_MIN_BIT | REDUCTION_MAX_BIT)
        );

        try (MemoryStack stack = stackPush()) {

            VkSamplerCreateInfo samplerInfo = VkSamplerCreateInfo.calloc(stack);
            samplerInfo.sType(VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO);

            if ((flags & LINEAR_FILTERING_BIT) != 0) {
                samplerInfo.magFilter(VK_FILTER_LINEAR);
                samplerInfo.minFilter(VK_FILTER_LINEAR);
            } else {
                samplerInfo.magFilter(VK_FILTER_NEAREST);
                samplerInfo.minFilter(VK_FILTER_NEAREST);
            }

            if ((flags & CLAMP_BIT) != 0) {
                samplerInfo.addressModeU(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE);
                samplerInfo.addressModeV(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE);
                samplerInfo.addressModeW(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE);
            } else {
                samplerInfo.addressModeU(VK_SAMPLER_ADDRESS_MODE_REPEAT);
                samplerInfo.addressModeV(VK_SAMPLER_ADDRESS_MODE_REPEAT);
                samplerInfo.addressModeW(VK_SAMPLER_ADDRESS_MODE_REPEAT);
            }

            samplerInfo.anisotropyEnable(false);

            samplerInfo.borderColor(VK_BORDER_COLOR_INT_OPAQUE_WHITE);
            samplerInfo.unnormalizedCoordinates(false);
            samplerInfo.compareEnable(false);
            samplerInfo.compareOp(VK_COMPARE_OP_ALWAYS);

            if ((flags & USE_MIPMAPS_BIT) == 0) {
                samplerInfo.mipmapMode(VK_SAMPLER_MIPMAP_MODE_NEAREST);
                samplerInfo.maxLod(0.0F);
                samplerInfo.minLod(0.0F);
            } else {
                if ((flags & MIPMAP_LINEAR_FILTERING_BIT) != 0) {
                    samplerInfo.mipmapMode(VK_SAMPLER_MIPMAP_MODE_LINEAR);
                } else {
                    samplerInfo.mipmapMode(VK_SAMPLER_MIPMAP_MODE_NEAREST);
                }
                samplerInfo.maxLod(maxLod);
                samplerInfo.minLod(0.0F);
                float limit = DeviceManager.deviceProperties != null ? DeviceManager.deviceProperties.limits().maxSamplerLodBias() : 2.0f;
                samplerInfo.mipLodBias(mipLodBias(biasSteps, limit));
            }


            if ((flags & (REDUCTION_MAX_BIT | REDUCTION_MIN_BIT)) != 0) {
                VkSamplerReductionModeCreateInfo reductionModeInfo = VkSamplerReductionModeCreateInfo.calloc(stack);
                reductionModeInfo.sType$Default();
                reductionModeInfo.reductionMode((flags & REDUCTION_MAX_BIT) != 0 ? VK_SAMPLER_REDUCTION_MODE_MAX : VK_SAMPLER_REDUCTION_MODE_MIN);
                samplerInfo.pNext(reductionModeInfo.address());
            }

            LongBuffer pTextureSampler = stack.mallocLong(1);

            if (vkCreateSampler(getVkDevice(), samplerInfo, null, pTextureSampler) != VK_SUCCESS) {
                throw new RuntimeException("Failed to create texture sampler");
            }

            return pTextureSampler.get(0);
        }
    }

    /** 2026-10-30: the LOD bias of the anti-aliased font sampler (tuned against the sign captures). */
    public static final float FONT_LOD_BIAS = 0.0f;
    private static long fontSampler;

    /**
     * 2026-10-30: the font pages' sampler. Off: today's (nearest, level 0 only). On: linear, trilinear over the page's
     * FontMipmaps.LEVELS levels, anisotropic up to 16x where the device enabled samplerAnisotropy, clamped to the edge.
     */
    public static long getFontSampler(boolean antialias) {
        if (!antialias) {
            return getTextureSampler((byte) 1, (byte) 0);
        }
        if (fontSampler == 0L) {
            fontSampler = createFontSampler();
        }
        return fontSampler;
    }

    private static long createFontSampler() {
        try (MemoryStack stack = stackPush()) {
            VkSamplerCreateInfo info = VkSamplerCreateInfo.calloc(stack);
            info.sType(VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO);
            info.magFilter(VK_FILTER_LINEAR);
            info.minFilter(VK_FILTER_LINEAR);
            info.mipmapMode(VK_SAMPLER_MIPMAP_MODE_LINEAR);
            info.addressModeU(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE);
            info.addressModeV(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE);
            info.addressModeW(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE);
            boolean aniso = DeviceManager.device != null && DeviceManager.device.availableFeatures.features().samplerAnisotropy()
                    && DeviceManager.deviceProperties != null;
            info.anisotropyEnable(aniso);
            info.maxAnisotropy(aniso ? Math.min(16.0f, DeviceManager.deviceProperties.limits().maxSamplerAnisotropy()) : 1.0f);
            info.borderColor(VK_BORDER_COLOR_INT_OPAQUE_WHITE);
            info.compareOp(VK_COMPARE_OP_ALWAYS);
            info.minLod(0.0f);
            info.maxLod(net.vulkanmod.render.text.FontMipmaps.LEVELS - 1);
            info.mipLodBias(FONT_LOD_BIAS);
            LongBuffer p = stack.mallocLong(1);
            if (vkCreateSampler(getVkDevice(), info, null, p) != VK_SUCCESS) {
                throw new RuntimeException("Failed to create the font sampler");
            }
            return p.get(0);
        }
    }

    public static void cleanUp() {
        if (fontSampler != 0L) {
            vkDestroySampler(DeviceManager.vkDevice, fontSampler, null);
            fontSampler = 0L;
        }
        for (long id : SAMPLERS.values()) {
            vkDestroySampler(DeviceManager.vkDevice, id, null);
        }
        for (long id : GL_SAMPLERS.values()) {
            vkDestroySampler(DeviceManager.vkDevice, id, null);
        }
        SAMPLERS.clear();
        GL_SAMPLERS.clear();
    }

    public static final byte LINEAR_FILTERING_BIT = 0b1;
    public static final byte CLAMP_BIT = 0b10;
    public static final byte USE_MIPMAPS_BIT = 0b100;
    public static final byte MIPMAP_LINEAR_FILTERING_BIT = 0b1000;
    public static final byte REDUCTION_MIN_BIT = 0b10000;
    public static final byte REDUCTION_MAX_BIT = 0b100000;
}
