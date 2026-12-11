package net.vulkanmod.visuals.fsr;

/**
 * FSR upscaling (2026-12-01 prototype): the quality modes, the render size they give, the jitter sequence and its conversions to the
 * level projection and to FSR's dispatch. The size, phase count and offsets mirror the SDK's helpers (ffx_fsr3upscaler.cpp:
 * GetRenderResolutionFromQualityMode, GetJitterPhaseCount, GetJitterOffset), so FSR gets the sequence it is tuned for. Pure: no Vulkan.
 *
 * <p>Jitter convention, as the SDK sample: the offset (jx, jy) is in render pixels with y pointing down the image, the projection is
 * translated by (2 jx / width, -2 jy / height) in NDC (y up: VulkanMod keeps GL's convention through a flipped viewport, the same one
 * FsrInputMath works in), and FSR's jitterOffset is (jx, jy).
 */
public final class FsrUpscaleMath {
    /** The settings' modes (VisualsConfig.fsrUpscaling is the ordinal), with FSR's per-dimension upscale ratio (ffx_upscale.h). */
    public enum Mode {
        OFF(0f), NATIVE_AA(1.0f), QUALITY(1.5f), BALANCED(1.7f), PERFORMANCE(2.0f);

        public final float ratio;

        Mode(float ratio) {
            this.ratio = ratio;
        }
    }

    /** The highest setting value (Performance). */
    public static final int MODE_MAX = Mode.PERFORMANCE.ordinal();
    //Mode.values() copies its array on every call, and mode() is asked several times a frame (2026-12-11)
    private static final Mode[] MODES = Mode.values();
    /** ffxFsr3UpscalerGetJitterPhaseCount's base: 8 phases at 1x, times the area ratio. */
    static final float BASE_PHASE_COUNT = 8f;

    private FsrUpscaleMath() {
    }

    /** The mode of a setting value; out of range values clamp. */
    public static Mode mode(int setting) {
        return MODES[Math.max(0, Math.min(MODE_MAX, setting))];
    }

    /** The render size for a display of width x height: each dimension divided by the mode's ratio, rounded down, at least 1. */
    public static int[] renderSize(int displayWidth, int displayHeight, Mode mode) {
        if (mode == Mode.OFF) throw new IllegalArgumentException("no render size with FSR off");
        return new int[]{Math.max(1, (int) (displayWidth / mode.ratio)), Math.max(1, (int) (displayHeight / mode.ratio))};
    }

    /** The jitter sequence's length for a render width upscaled to a display width: 8 x (display / render)^2, at least 1. */
    public static int jitterPhaseCount(int renderWidth, int displayWidth) {
        if (renderWidth <= 0 || displayWidth <= 0) throw new IllegalArgumentException("widths " + renderWidth + ", " + displayWidth);
        float ratio = (float) displayWidth / renderWidth;
        return Math.max(1, (int) (BASE_PHASE_COUNT * ratio * ratio));
    }

    /** Phase index's offset in render pixels, each in [-0.5, 0.5): Halton bases 2 and 3 at (index mod phases) + 1, minus one half. */
    public static float[] jitterOffset(int index, int phases) {
        if (phases <= 0) throw new IllegalArgumentException("phase count " + phases);
        int i = Math.floorMod(index, phases) + 1;
        return new float[]{(float) halton(i, 2) - 0.5f, (float) halton(i, 3) - 0.5f};
    }

    /** The radical inverse of index in base (the Halton sequence), in [0, 1). */
    static double halton(int index, int base) {
        double f = 1, r = 0;
        while (index > 0) {
            f /= base;
            r += f * (index % base);
            index /= base;
        }
        return r;
    }

    /** The NDC translation of the projection for a jitter of (jx, jy) render pixels in an image of width x height. */
    public static float[] jitterNdc(float jx, float jy, int width, int height) {
        return new float[]{2f * jx / width, -2f * jy / height};
    }

    /** FSR's jitterOffset (render pixels) of a projection translated by (ndcX, ndcY): the inverse of {@link #jitterNdc}. */
    public static float[] jitterPixels(float ndcX, float ndcY, int width, int height) {
        return new float[]{ndcX * width / 2f, -ndcY * height / 2f};
    }

    /** FSR's sharpness (0..1) of the setting's percentage; 0 turns the sharpening pass off. */
    public static float sharpness(int percent) {
        return Math.max(0, Math.min(100, percent)) / 100f;
    }

    /**
     * The extra texture LOD bias (levels, 0 or below) for a world drawn renderWidth wide and shown displayWidth wide: log2 of their
     * ratio, so a texture picks the mip level it would at the display's size (AMD's FSR guide; its further -1 is left out, as
     * Reforged's samplers already have -0.5 and Minecraft's 16-pixel textures shimmer sooner than photographic ones).
     */
    public static float mipBias(int renderWidth, int displayWidth) {
        if (renderWidth <= 0 || displayWidth <= 0 || renderWidth >= displayWidth) return 0f;
        return (float) (Math.log((double) renderWidth / displayWidth) / Math.log(2));
    }
}
