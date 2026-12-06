package net.vulkanmod.visuals.config;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 2026-11-29: the atmosphere page's sky block in subtitled groups (clouds, sun, moon, aurora, stars, the desert's sky). 2026-12-06 (the
 * user: "각 셰이더 하위메뉴들을 아코디언 형태로 묶어봐줘"): every block's groups are accordions, each over a run of the block's items.
 */
class AccordionGroupsTest {
    private static VisualsOptionLayout.Block block(String key) {
        for (VisualsOptionLayout.Page page : VisualsOptionLayout.PAGES) {
            for (VisualsOptionLayout.Block block : page.blocks()) {
                if (block.key().equals(key)) return block;
            }
        }
        throw new AssertionError("no block " + key);
    }

    @Test
    void skyIsGroupedInOrder() {
        List<String> keys = block("sky").groups().stream().map(VisualsOptionLayout.Group::key).toList();
        assertEquals(List.of("clouds", "sun", "moon", "aurora", "stars", "star_twinkle", "meteors", "desert_sky", "end"), keys);
    }

    @Test
    void eachGroupIsARunInsideItsBlockAndTheRunsDoNotOverlap() {
        for (VisualsOptionLayout.Page page : VisualsOptionLayout.PAGES) {
            for (VisualsOptionLayout.Block block : page.blocks()) {
                int end = 0;
                for (VisualsOptionLayout.Group g : block.groups()) {
                    int at = block.indexOf(g.first());
                    assertTrue(at >= end, block.key() + "." + g.key() + " starts after the group before it");
                    assertTrue(g.size() >= 2, block.key() + "." + g.key() + " folds at least two settings");
                    assertTrue(at + g.size() <= block.items().size(), block.key() + "." + g.key() + " ends inside its block");
                    assertEquals(g.key(), block.groupStartingAt(block.items().get(at)));
                    end = at + g.size();
                }
            }
        }
    }

    @Test
    void theGroupsHoldTheirOptions() {
        VisualsOptionLayout.Block sky = block("sky");
        assertEquals("clouds", groupOf(sky, "cloud_quality"));
        assertEquals("clouds", groupOf(sky, "half_res_effects"));
        assertEquals("sun", groupOf(sky, "sun_size"));
        assertEquals("sun", groupOf(sky, "light_shafts"));
        assertEquals("moon", groupOf(sky, "moon_size"));
        assertEquals("moon", groupOf(sky, "moonlight"));
        assertEquals("aurora", groupOf(sky, "aurora_strength"));
        assertEquals("stars", groupOf(sky, "star_brightness"));
        assertEquals("desert_sky", groupOf(sky, "desert_clouds"));
        //the user's example: every meteor setting in one accordion headed by the meteors' switch
        assertEquals("clouds", groupOf(sky, "cloud_level_spread"));
        assertEquals("end", groupOf(sky, "end_sky"));
        VisualsOptionLayout.Block experimentalSky = sky;
        for (String key : List.of("meteors", "meteor_amount", "meteor_brightness", "meteor_curve", "meteor_duration",
                "meteor_ease_x1", "meteor_ease_y1", "meteor_ease_x2", "meteor_ease_y2")) {
            assertEquals("meteors", groupOf(experimentalSky, key), key);
        }
        assertEquals(null, groupOf(block("water"), "water_depth"), "a setting outside every accordion");
        assertEquals("ripples", groupOf(block("water"), "water_ripple_density"));
    }

    @Test
    void aLedGroupsSettingsNeedItsHeader() {
        //a led accordion's header is the switch the settings under it need (directly, or through one another)
        for (VisualsOptionLayout.Page page : VisualsOptionLayout.PAGES) {
            for (VisualsOptionLayout.Block block : page.blocks()) {
                for (VisualsOptionLayout.Group g : block.groups()) {
                    if (!g.led()) continue;
                    int at = block.indexOf(g.first());
                    Set<String> inGroup = new HashSet<>();
                    for (int i = at; i < at + g.size(); i++) inGroup.add(block.items().get(i).key());
                    for (int i = at + 1; i < at + g.size(); i++) {
                        VisualsOptionLayout.Item item = block.items().get(i);
                        assertTrue(item.requires() != null && inGroup.contains(item.requires()),
                                item.key() + " needs a setting of its accordion " + g.key());
                    }
                }
            }
        }
    }

    @Test
    void theAccordionKeysAreUniqueOnTheScreen() {
        Set<String> seen = new HashSet<>();
        for (VisualsOptionLayout.Page page : VisualsOptionLayout.PAGES) {
            for (VisualsOptionLayout.Block block : page.blocks()) {
                for (VisualsOptionLayout.Group g : block.groups()) {
                    assertTrue(seen.add(page.key() + "." + block.key() + "." + g.key()), g.key());
                }
            }
        }
    }

    @Test
    void everyTitledAccordionHasEnglishAndKoreanText() throws IOException {
        for (String lang : new String[]{"en_us", "ko_kr"}) {
            String json = read("/assets/vulkanmod/lang/" + lang + ".json");
            for (VisualsOptionLayout.Page page : VisualsOptionLayout.PAGES) {
                for (VisualsOptionLayout.Block block : page.blocks()) {
                    for (VisualsOptionLayout.Group g : block.groups()) {
                        if (g.led()) continue;
                        String key = block.foldedWhole() ? "vulkanmod.visuals.block." + block.key() : "vulkanmod.visuals.group." + g.key();
                        assertTrue(json.contains("\"" + key + "\""), lang + " has " + key);
                    }
                }
            }
        }
    }

    /** 2026-12-06: a short name (a row's name under a heading that already names it, Fog > Height) is in both languages, for a setting. */
    @Test
    void shortNamesAreInBothLanguagesForRealSettings() throws IOException {
        java.util.regex.Pattern shortKey = java.util.regex.Pattern.compile("\"vulkanmod\\.visuals\\.([a-z0-9_]+)\\.short\"");
        Set<String> ko = new HashSet<>(), en = new HashSet<>();
        shortKey.matcher(read("/assets/vulkanmod/lang/ko_kr.json")).results().forEach(m -> ko.add(m.group(1)));
        shortKey.matcher(read("/assets/vulkanmod/lang/en_us.json")).results().forEach(m -> en.add(m.group(1)));
        assertTrue(ko.contains("fog_height"), "the fog's height has a short name");
        assertEquals(ko, en);
        for (String key : ko) assertNotNull(VisualsOptionLayout.item(key), key + " is a setting");
    }

    private static String groupOf(VisualsOptionLayout.Block block, String key) {
        for (VisualsOptionLayout.Item item : block.items()) {
            if (item.key().equals(key)) {
                VisualsOptionLayout.Group g = block.groupOf(item);
                return g == null ? null : g.key();
            }
        }
        throw new AssertionError("no " + key);
    }

    private static String read(String path) throws IOException {
        try (InputStream in = AccordionGroupsTest.class.getResourceAsStream(path)) {
            assertNotNull(in, path);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
