package net.vulkanmod.visuals.render;

import net.vulkanmod.visuals.config.VisualsConfig;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** P7l design 3.3-3.6: the copy's and the reflection's light volume block. */
class LightVolumeUniformsTest {
    private static final LightVolumeMath.Layout L = LightVolumeMath.layout(12, -4, 24);

    @Test
    void offWithoutTheSettingOrAVolume() {
        VisualsConfig c = new VisualsConfig();
        assertFalse(LightVolumeUniforms.compute(PostProcessSettings.from(c), null, 0, 0, 0, null, 1, true, true).on());
        c.perPixelLight = false;
        assertFalse(LightVolumeUniforms.compute(PostProcessSettings.from(c), L, 0, 0, 0, null, 1, true, true).on());
    }

    /** The camera's block exactly (also below 0), the fraction inside it. */
    @Test
    void theCameraSplitsIntoItsBlockAndTheFraction() {
        LightVolumeUniforms.Values v = LightVolumeUniforms.compute(PostProcessSettings.from(new VisualsConfig()), L, -5.25, 70.5, 1000000.75, null, 1, true, true);
        assertTrue(v.on());
        assertArrayEquals(new float[]{-6, 70, 1000000}, v.camera(), 0f);
        assertArrayEquals(new float[]{0.75f, 0.5f, 0.75f}, v.fraction(), 1e-6f);
        assertEquals(L, v.layout());
    }

    /** No lift without this frame's frame (no day factor), without the sun's visibility, or without sky light. */
    @Test
    void theLiftNeedsTheSunAndTheSky() {
        PostProcessSettings s = PostProcessSettings.from(new VisualsConfig());
        assertEquals(0f, LightVolumeUniforms.compute(s, L, 0, 0, 0, null, 1, true, true).lift());
        LightVolumeUniforms.Values nether = LightVolumeUniforms.compute(s, L, 0, 0, 0, null, 1, false, true);
        assertFalse(nether.sky() || nether.sun());
        assertFalse(LightVolumeUniforms.compute(s, L, 0, 0, 0, null, 1, true, false).sun());
    }

    /** A frame at this time of day (serial 1), as SceneCompositeTest builds them. */
    private static AtmosphereFrame frame(float timeOfDay) {
        Matrix4f proj = new Matrix4f().perspective((float) Math.toRadians(70), 16f / 9f, 0.05f, 1000f);
        return new AtmosphereFrame(1, proj.invert(new Matrix4f()), proj.invert(new Matrix4f()), new Matrix4f(), new Matrix4f(proj), 120, 63,
                0.75f, 0.4f, 0.3f, false, false, timeOfDay, 0, 0, null, new float[]{121 / 255f, 167 / 255f, 1}, 256, null,
                new CloudFrame(192, 100, 200, new float[]{1, 1, 1}));
    }

    /**
     * 2026-12-06 (per-pixel light audit): the lift follows the shadow maps' light, the moon's at night (MoonShadowMath.liftWeight);
     * it followed the sun's day factor alone, so nothing was lifted under the moon's shadow maps.
     */
    @Test
    void theLiftFollowsTheMoonAtNight() {
        PostProcessSettings s = PostProcessSettings.from(new VisualsConfig());
        float fullMoon = MoonShadowMath.strength(MoonShadowMath.MOONLIGHT_DEFAULT, 0);
        assertEquals(s.skyLightAmbient(), LightVolumeUniforms.compute(s, L, 0, 0, 0, frame(0), 1, true, true, fullMoon).lift(), 1e-6f);
        assertEquals(s.skyLightAmbient(), LightVolumeUniforms.compute(s, L, 0, 0, 0, frame(0.5f), 1, true, true, fullMoon).lift(), 1e-6f);
        assertEquals(0f, LightVolumeUniforms.compute(s, L, 0, 0, 0, frame(0.5f), 1, true, true).lift(), 0f);
        assertEquals(0f, LightVolumeUniforms.compute(s, L, 0, 0, 0, frame(0.5f), 1, true, false, fullMoon).lift(), 0f);
        assertEquals(0f, LightVolumeUniforms.compute(s, L, 0, 0, 0, frame(0.5f), 1, false, true, fullMoon).lift(), 0f);
        assertEquals(0f, LightVolumeUniforms.compute(s, L, 0, 0, 0, frame(0.5f), 2, true, true, fullMoon).lift(), 0f);
    }

    @Test
    void theDebugViewPassesThrough() {
        VisualsConfig c = new VisualsConfig();
        c.lightDebug = 2;
        assertEquals(2, LightVolumeUniforms.compute(PostProcessSettings.from(c), L, 0, 0, 0, null, 1, true, true).debug());
        assertEquals(0, LightVolumeUniforms.off().debug());
        c.lightDebug = PostProcessSettings.REFLECTIVE_DEBUG;
        assertEquals(0, LightVolumeUniforms.compute(PostProcessSettings.from(c), L, 0, 0, 0, null, 1, true, true).debug(),
                "the reflective view is the reflection pass's: the copy draws the scene as usual");
    }

    /** 2026-10-30 (audit): far from the origin the camera block a float carries is exact (even past 2^24), with the rest in the fraction. */
    @Test
    void theCameraBlockStaysExactFarOut() {
        assertEquals(100.0, LightVolumeUniforms.exactBlock(100.7));
        assertEquals(-101.0, LightVolumeUniforms.exactBlock(-100.2));
        double far = 20_000_001.5;
        double b = LightVolumeUniforms.exactBlock(far);
        assertEquals(20_000_000.0, b);
        assertEquals(b, (double) (float) b, "a float holds it");
        assertTrue(far - b >= 0 && far - b < 2);
        assertEquals(-20_000_002.0, LightVolumeUniforms.exactBlock(-20_000_001.5));
    }
}
