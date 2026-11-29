package net.vulkanmod.visuals.config;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 2026-11-29 (the user): Potato and Low keep only the kinds of effect a common shader pack has at its low profiles; this fork's own
 * extras (and the costly sky and weather extras) are off there, and back at their defaults from Medium up.
 */
class LowPresetsTest {
    private static final List<String> EXTRAS = List.of("water_wakes", "lens_water", "footprints", "storm_weather", "shader_weather",
            "aurora", "block_reflections", "desert_night", "desert_clouds", "nether_heat_haze", "portal_glow", "end_galaxy", "star_twinkle",
            "meteors", "wet_ground", "light_shafts", "pbr");

    @Test
    void potatoAndLowTurnEveryExtraOff() {
        for (String key : EXTRAS) {
            assertTrue(VisualsPresets.VALUES.containsKey(key), key + " is a preset setting");
            VisualsOptionLayout.Item item = VisualsOptionLayout.item(key);
            assertEquals(item.min(), VisualsPresets.value(key, VisualsPresets.POTATO), key + " at Potato");
            assertEquals(item.min(), VisualsPresets.value(key, VisualsPresets.LOW), key + " at Low");
        }
    }

    @Test
    void applyingLowTurnsThemOffInTheConfigAndHighBringsThemBack() {
        VisualsConfig c = new VisualsConfig();
        VisualsPresets.apply(c, VisualsPresets.LOW);
        assertEquals(false, c.waterWakes);
        assertEquals(false, c.lensWater);
        assertEquals(false, c.meteors);
        assertEquals(0, c.netherHeatHaze);
        assertEquals(0, c.blockReflections);
        assertEquals(VisualsPresets.LOW, VisualsPresets.detect(c));
        VisualsPresets.apply(c, VisualsPresets.HIGH);
        VisualsConfig fresh = new VisualsConfig();
        assertEquals(fresh.waterWakes, c.waterWakes);
        assertEquals(fresh.lensWater, c.lensWater);
        assertEquals(fresh.meteors, c.meteors);
        assertEquals(fresh.netherHeatHaze, c.netherHeatHaze);
        assertEquals(fresh.blockReflections, c.blockReflections);
        assertEquals(VisualsPresets.HIGH, VisualsPresets.detect(c));
    }
}
