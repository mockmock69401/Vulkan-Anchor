package net.vulkanmod.visuals.render;

import net.vulkanmod.visuals.config.ParticleEffect;
import net.vulkanmod.visuals.config.VisualsConfig;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 2026-12-11 (Prominence II stutter): PostProcessSettings.from runs several times a frame; its colours and particle styles are matched
 * against the config in place, and an unchanged config gives back the same objects instead of new arrays every call.
 */
class SettingsReuseTest {
    @Test
    void unchangedColoursAreTheSameObject() {
        VisualsConfig c = new VisualsConfig();
        assertSame(ShaderColours.DEFAULT, ShaderColours.of(c));
        c.setColour(ShaderColours.Colour.SUNSET, 0x123456);
        ShaderColours picked = ShaderColours.of(c);
        assertEquals(0x123456, picked.rgb(ShaderColours.Colour.SUNSET));
        assertSame(picked, ShaderColours.of(c), "the same colours again: the last instance");
        assertEquals(ShaderColours.of(c.colours()).describe(), picked.describe(), "as the array form gives");
        c.setColour(ShaderColours.Colour.SUNSET, 0x654321);
        assertEquals(0x654321, ShaderColours.of(c).rgb(ShaderColours.Colour.SUNSET), "a change is seen");
    }

    @Test
    void unchangedParticleStylesAreTheSameObject() {
        VisualsConfig c = new VisualsConfig();
        c.rainSize = 150;
        ParticleStyles s = ParticleStyles.of(c);
        assertSame(s, ParticleStyles.of(c));
        c.rainSize = 120;
        ParticleStyles changed = ParticleStyles.of(c);
        assertNotSame(s, changed);
        assertEquals(1.2f, changed.size(ParticleEffect.RAIN), 1e-6f);
        c.rainSize = 100;
        assertSame(ParticleStyles.DEFAULT, ParticleStyles.of(c), "back at the defaults: the default object");
    }
}
