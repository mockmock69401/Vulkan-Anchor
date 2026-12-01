package net.vulkanmod.vulkan.texture;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** FSR upscaling's extra LOD bias (2026-12-01): kept in steps, never above 0, and within the device's limit. */
class SamplerLodBiasTest {
    @AfterEach
    void reset() {
        SamplerManager.setLodBias(0);
    }

    @Test
    void levelsAreRoundedToSteps() {
        assertEquals(-16, SamplerManager.biasStep(-1f));
        assertEquals(-9, SamplerManager.biasStep(-0.585f));
        assertEquals(0, SamplerManager.biasStep(-0.01f));
    }

    @Test
    void neverAboveZeroNorPastTheFloor() {
        assertEquals(0, SamplerManager.biasStep(0.7f));
        assertEquals(0, SamplerManager.biasStep(Float.NaN));
        assertEquals(-64, SamplerManager.biasStep(-9f));
    }

    @Test
    void theSetBiasIsWhatImagesCompareWith() {
        SamplerManager.setLodBias(-1.5f);
        assertEquals(-24, SamplerManager.lodBiasStep());
        SamplerManager.setLodBias(0);
        assertEquals(0, SamplerManager.lodBiasStep());
    }

    @Test
    void theSamplerBiasAddsReforgedsAndStaysWithinTheLimit() {
        assertEquals(SamplerManager.MIP_BIAS, SamplerManager.mipLodBias(0, 2f), 1e-6f);
        assertEquals(SamplerManager.MIP_BIAS - 1f, SamplerManager.mipLodBias(-16, 15f), 1e-6f);
        //Vulkan's guaranteed limit is 2: -0.5 - 4 is clamped there
        assertEquals(-2f, SamplerManager.mipLodBias(-64, 2f), 1e-6f);
    }
}
