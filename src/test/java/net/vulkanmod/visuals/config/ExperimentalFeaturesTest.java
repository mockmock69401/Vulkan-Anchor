package net.vulkanmod.visuals.config;

import net.vulkanmod.visuals.render.CloudLevelMath;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.vulkanmod.visuals.render.PostProcessSettings;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 2026-11-16 (session 25 follow-up): the Experimental page (ExperimentalFeatures): its blocks and settings, their fields, and what they
 * change (the storm's particles: StormMath.Tuning through WeatherUniforms; the footprints' depth and duration: FootprintMath).
 */
class ExperimentalFeaturesTest {
    private static final float EPS = 1e-5f;

    private static VisualsOptionLayout.Page page(String key) {
        return VisualsOptionLayout.PAGES.stream().filter(p -> p.key().equals(key)).findFirst().orElseThrow();
    }

    private static List<String> keys(VisualsOptionLayout.Block block) {
        return block.items().stream().map(VisualsOptionLayout.Item::key).toList();
    }

    @Test
    void thePageIsLastWithItsInteractionAndCompatBlocksAndTheRestIsOnItsTabs() {
        VisualsOptionLayout.Page page = VisualsOptionLayout.PAGES.get(VisualsOptionLayout.PAGES.size() - 1);
        assertEquals(ExperimentalFeatures.PAGE, page.key());
        //2026-12-06 (the user: "실험적 기능의 날씨 항목을 날씨 탭으로 옮기고, 하늘 항목과 구름 항목도 똑같이 해당 탭으로 옮겨줘")
        assertEquals(List.of(ExperimentalFeatures.INTERACTION, ExperimentalFeatures.COMPAT), page.blocks().stream().map(VisualsOptionLayout.Block::key).toList());
        assertEquals(List.of("footprint_depth", "footprint_duration", "water_wakes", "water_wake_strength", "lens_water", "lens_water_strength"), keys(page.blocks().get(0)));
        //the storms' particles end the weather tab's weather block
        List<String> weather = keys(page("weather").blocks().get(0));
        assertEquals(List.of("sandstorm_grain_size", "sandstorm_grain_amount", "blizzard_flake_size", "blizzard_flake_amount"),
                weather.subList(weather.size() - 4, weather.size()));
        //2026-11-21: the night sky's events, after the stars in the sky tab's sky block
        List<String> sky = keys(page("sky").blocks().get(0));
        int at = sky.indexOf("star_twinkle");
        assertEquals(sky.indexOf("star_brightness") + 1, at);
        assertEquals(List.of("star_twinkle", "star_twinkle_strength", "meteors", "meteor_amount", "meteor_brightness", "meteor_curve",
                        "meteor_duration", "meteor_ease_x1", "meteor_ease_y1", "meteor_ease_x2", "meteor_ease_y2"), sky.subList(at, at + 11));
        //2026-11-22: the clouds' heights, last in the clouds' accordion, greyed out with the far clouds
        int levels = sky.indexOf("cloud_level_low");
        assertEquals(sky.indexOf("half_res_effects") + 1, levels);
        assertEquals(List.of("cloud_level_low", "cloud_level_high", "cloud_level_spread"), sky.subList(levels, levels + 3));
        assertEquals("far_clouds", VisualsOptionLayout.item("cloud_level_low").requires());
        assertEquals(VisualsOptionLayout.Kind.BLOCKS, VisualsOptionLayout.item("cloud_level_high").kind());
        //each greys out with the effect it tunes
        assertEquals("storm_weather", VisualsOptionLayout.item("sandstorm_grain_size").requires());
        assertEquals("footprints", VisualsOptionLayout.item("footprint_duration").requires());
        //every entry sits in a known block, once
        for (ExperimentalFeatures.Entry e : ExperimentalFeatures.ENTRIES) {
            assertTrue(ExperimentalFeatures.BLOCKS.contains(e.block()), e.item().key());
            assertEquals(1, ExperimentalFeatures.ENTRIES.stream().filter(o -> o.item().key().equals(e.item().key())).count());
        }
        //not in the performance presets (the levels leave them alone), but for the four extras Potato and Low turn off (2026-11-29)
        java.util.Set<String> preset = java.util.Set.of("water_wakes", "lens_water", "star_twinkle", "meteors");
        for (ExperimentalFeatures.Entry e : ExperimentalFeatures.ENTRIES) {
            assertEquals(preset.contains(e.item().key()), VisualsPresets.VALUES.containsKey(e.item().key()), e.item().key());
        }
    }

    @Test
    void eachSettingReadsAndWritesItsFieldAndDefaultsTo100() {
        for (ExperimentalFeatures.Entry e : ExperimentalFeatures.ENTRIES) {
            VisualsOptionLayout.Item item = VisualsOptionLayout.item(e.item().key());
            //session 26: the switches (wakes, lens water) default to on
            //2026-11-22: the meteors' speed curve is a cubic bezier's control points (0..100), not a percent of a default: ease-out
            int expected = switch (item.key()) {
                case "meteor_ease_x1", "meteor_ease_y1" -> 0;
                case "meteor_ease_x2" -> 58;
                //2026-11-22: the clouds' heights in blocks (CloudLevelMath's defaults)
                case "cloud_level_low" -> CloudLevelMath.LOW_DEFAULT;
                case "cloud_level_high" -> CloudLevelMath.HIGH_DEFAULT;
                default -> item.kind() == VisualsOptionLayout.Kind.SWITCH ? 1 : 100;
            };
            assertEquals(expected, VisualsOptionLayout.defaultValue(item), item.key());
            VisualsConfig c = new VisualsConfig();
            int v = Math.max(item.min(), Math.min(item.max(), 137));
            VisualsOptionLayout.set(c, item, v);
            assertEquals(v, e.get().applyAsInt(c), item.key());
            assertEquals(v, VisualsOptionLayout.get(c, item), item.key());
            //kept in range
            VisualsOptionLayout.set(c, item, 100000);
            assertEquals(item.max(), VisualsOptionLayout.get(c, item), item.key());
        }
        VisualsConfig c = new VisualsConfig();
        VisualsOptionLayout.set(c, VisualsOptionLayout.item("sandstorm_grain_amount"), 40);
        assertEquals(40, c.sandstormGrainAmount);
        VisualsOptionLayout.set(c, VisualsOptionLayout.item("footprint_duration"), 300);
        assertEquals(300, c.footprintDuration);
    }

    @Test
    void theSettingsSurviveASaveAndLoad(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws java.io.IOException {
        VisualsConfig c = new VisualsConfig();
        c.sandstormGrainSize = 50;
        c.blizzardFlakeAmount = 0;
        c.footprintDepth = 250;
        java.nio.file.Path file = dir.resolve("visuals.json");
        c.write(file);
        VisualsConfig back = VisualsConfig.read(file);
        assertEquals(50, back.sandstormGrainSize);
        assertEquals(0, back.blizzardFlakeAmount);
        assertEquals(250, back.footprintDepth);
        //a file from before the page: the defaults
        java.nio.file.Files.writeString(file, "{\"revision\": " + VisualsConfig.currentRevision() + "}");
        VisualsConfig old = VisualsConfig.read(file);
        assertEquals(100, old.sandstormGrainSize);
        assertEquals(100, old.footprintDuration);
    }

    @Test
    void thePageAndBlocksHaveNamesInBothLanguages() {
        for (String lang : List.of("en_us", "ko_kr")) {
            JsonObject json;
            try (var in = ExperimentalFeaturesTest.class.getResourceAsStream("/assets/vulkanmod/lang/" + lang + ".json")) {
                assertNotNull(in, lang);
                json = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            } catch (java.io.IOException e) {
                throw new AssertionError(e);
            }
            assertTrue(json.has(PostProcessSettings.KEY_PREFIX + "page." + ExperimentalFeatures.PAGE), lang);
            for (String b : ExperimentalFeatures.PAGE_BLOCKS) assertTrue(json.has(PostProcessSettings.KEY_PREFIX + "block." + b), lang + " " + b);
            assertTrue(json.has(PostProcessSettings.KEY_PREFIX + "page." + ExperimentalFeatures.PAGE + ".note"), lang + " the page's note");
        }
    }
}
