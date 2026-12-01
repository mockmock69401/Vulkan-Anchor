package net.vulkanmod.visuals.fsr;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** FSR upscaling (2026-12-01 prototype): the quality modes, render size and jitter sequence, against the SDK's helpers' results. */
class FsrUpscaleMathTest {
    private static final float EPS = 1e-6f;

    @Test void modesFollowTheSettingAndClamp() {
        assertEquals(FsrUpscaleMath.Mode.OFF, FsrUpscaleMath.mode(0));
        assertEquals(FsrUpscaleMath.Mode.NATIVE_AA, FsrUpscaleMath.mode(1));
        assertEquals(FsrUpscaleMath.Mode.PERFORMANCE, FsrUpscaleMath.mode(FsrUpscaleMath.MODE_MAX));
        assertEquals(FsrUpscaleMath.Mode.PERFORMANCE, FsrUpscaleMath.mode(99));
        assertEquals(FsrUpscaleMath.Mode.OFF, FsrUpscaleMath.mode(-3));
    }

    /** As ffxFsr3UpscalerGetRenderResolutionFromQualityMode: display / ratio, truncated. */
    @Test void renderSizeDividesByTheRatioRoundingDown() {
        assertArrayEquals(new int[]{2560, 1440}, FsrUpscaleMath.renderSize(2560, 1440, FsrUpscaleMath.Mode.NATIVE_AA));
        assertArrayEquals(new int[]{1706, 960}, FsrUpscaleMath.renderSize(2560, 1440, FsrUpscaleMath.Mode.QUALITY));
        assertArrayEquals(new int[]{1505, 847}, FsrUpscaleMath.renderSize(2560, 1440, FsrUpscaleMath.Mode.BALANCED));
        assertArrayEquals(new int[]{960, 540}, FsrUpscaleMath.renderSize(1920, 1080, FsrUpscaleMath.Mode.PERFORMANCE));
        assertArrayEquals(new int[]{1, 1}, FsrUpscaleMath.renderSize(1, 1, FsrUpscaleMath.Mode.PERFORMANCE));
        assertThrows(IllegalArgumentException.class, () -> FsrUpscaleMath.renderSize(1920, 1080, FsrUpscaleMath.Mode.OFF));
    }

    /** As ffxFsr3UpscalerGetJitterPhaseCount: 8 x ratio^2, truncated. */
    @Test void phaseCountGrowsWithTheAreaRatio() {
        assertEquals(8, FsrUpscaleMath.jitterPhaseCount(2560, 2560));
        assertEquals(18, FsrUpscaleMath.jitterPhaseCount(1706, 2560));
        assertEquals(23, FsrUpscaleMath.jitterPhaseCount(1505, 2560));
        assertEquals(32, FsrUpscaleMath.jitterPhaseCount(960, 1920));
    }

    @Test void offsetsAreHaltonTwoThreeCentredOnThePixel() {
        assertArrayEquals(new float[]{0f, 1f / 3f - 0.5f}, FsrUpscaleMath.jitterOffset(0, 8), EPS);
        assertArrayEquals(new float[]{0.25f - 0.5f, 2f / 3f - 0.5f}, FsrUpscaleMath.jitterOffset(1, 8), EPS);
        //the sequence repeats every phase count, negative indices included
        assertArrayEquals(FsrUpscaleMath.jitterOffset(3, 8), FsrUpscaleMath.jitterOffset(11, 8), EPS);
        assertArrayEquals(FsrUpscaleMath.jitterOffset(7, 8), FsrUpscaleMath.jitterOffset(-1, 8), EPS);
        for (int i = 0; i < 32; i++) {
            float[] o = FsrUpscaleMath.jitterOffset(i, 32);
            assertTrue(o[0] >= -0.5f && o[0] < 0.5f && o[1] >= -0.5f && o[1] < 0.5f, "phase " + i);
        }
    }

    /** The sample's projection: x right, y flipped (NDC up, pixels down); FSR's jitterOffset is the pixel offset back. */
    @Test void ndcAndPixelsRoundTrip() {
        float[] ndc = FsrUpscaleMath.jitterNdc(0.25f, 0.4f, 1280, 720);
        assertEquals(2f * 0.25f / 1280, ndc[0], EPS);
        assertEquals(-2f * 0.4f / 720, ndc[1], EPS);
        assertArrayEquals(new float[]{0.25f, 0.4f}, FsrUpscaleMath.jitterPixels(ndc[0], ndc[1], 1280, 720), EPS);
        assertArrayEquals(new float[]{0f, 0f}, FsrUpscaleMath.jitterPixels(0f, 0f, 1280, 720), EPS);
    }

    @Test void sharpnessIsTheClampedPercentage() {
        assertEquals(0f, FsrUpscaleMath.sharpness(0));
        assertEquals(0.5f, FsrUpscaleMath.sharpness(50));
        assertEquals(1f, FsrUpscaleMath.sharpness(140));
        assertEquals(0f, FsrUpscaleMath.sharpness(-5));
    }

    /** Textures pick the display's mip level: log2(render / display), none at Native AA or for a bad size. */
    @Test void mipBiasIsLog2OfTheRenderShare() {
        assertEquals(-1f, FsrUpscaleMath.mipBias(1280, 2560), EPS);
        int[] quality = FsrUpscaleMath.renderSize(2560, 1440, FsrUpscaleMath.Mode.QUALITY);
        assertEquals(-0.585f, FsrUpscaleMath.mipBias(quality[0], 2560), 0.01f);
        assertEquals(0f, FsrUpscaleMath.mipBias(2560, 2560));
        assertEquals(0f, FsrUpscaleMath.mipBias(0, 2560));
        assertEquals(0f, FsrUpscaleMath.mipBias(3000, 2560));
    }

    /** The world's float colour and the older UNORM ones are the formats FSR is handed; another is refused. */
    @Test void colourFormatsMapToFfx() {
        assertEquals(FfxStructs.FORMAT_R16G16B16A16_FLOAT, FsrUpscale.ffxColourFormat(FsrUpscale.WORLD_COLOUR_FORMAT));
        assertEquals(FfxStructs.FORMAT_R8G8B8A8_UNORM, FsrUpscale.ffxColourFormat(org.lwjgl.vulkan.VK10.VK_FORMAT_R8G8B8A8_UNORM));
        assertEquals(FfxStructs.FORMAT_B8G8R8A8_UNORM, FsrUpscale.ffxColourFormat(org.lwjgl.vulkan.VK10.VK_FORMAT_B8G8R8A8_UNORM));
        assertThrows(FsrException.class, () -> FsrUpscale.ffxColourFormat(org.lwjgl.vulkan.VK10.VK_FORMAT_R32_SFLOAT));
    }
}
