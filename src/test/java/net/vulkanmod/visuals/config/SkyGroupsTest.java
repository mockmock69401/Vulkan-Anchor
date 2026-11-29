package net.vulkanmod.visuals.config;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 2026-11-29: the atmosphere page's sky block in subtitled groups (clouds, sun, moon, aurora, stars, the desert's sky). */
class SkyGroupsTest {
    private static VisualsOptionLayout.Block sky() {
        for (VisualsOptionLayout.Page page : VisualsOptionLayout.PAGES) {
            for (VisualsOptionLayout.Block block : page.blocks()) {
                if (block.key().equals("sky")) return block;
            }
        }
        throw new AssertionError("no sky block");
    }

    @Test
    void skyIsGroupedInOrder() {
        List<String> keys = sky().groups().stream().map(VisualsOptionLayout.Group::key).toList();
        assertEquals(List.of("clouds", "sun", "moon", "aurora", "stars", "desert_sky"), keys);
    }

    @Test
    void eachGroupStartsAtOneOfTheBlocksItemsAndTheFirstGroupAtTheFirstItem() {
        VisualsOptionLayout.Block sky = sky();
        assertEquals(sky.items().get(0).key(), sky.groups().get(0).first(), "no option above the first subtitle");
        int last = -1;
        for (VisualsOptionLayout.Group g : sky.groups()) {
            int at = -1;
            for (int i = 0; i < sky.items().size(); i++) if (sky.items().get(i).key().equals(g.first())) at = i;
            assertTrue(at > last, g.key() + " starts after the group before it");
            assertEquals(g.key(), sky.groupStartingAt(sky.items().get(at)));
            last = at;
        }
    }

    @Test
    void theGroupsHoldTheirOptions() {
        VisualsOptionLayout.Block sky = sky();
        assertEquals("clouds", groupOf(sky, "cloud_quality"));
        assertEquals("clouds", groupOf(sky, "half_res_effects"));
        assertEquals("sun", groupOf(sky, "sun_size"));
        assertEquals("sun", groupOf(sky, "light_shafts"));
        assertEquals("moon", groupOf(sky, "moon_size"));
        assertEquals("moon", groupOf(sky, "moonlight"));
        assertEquals("aurora", groupOf(sky, "aurora_strength"));
        assertEquals("stars", groupOf(sky, "star_brightness"));
        assertEquals("desert_sky", groupOf(sky, "desert_clouds"));
    }

    @Test
    void ungroupedBlocksHaveNoSubtitles() {
        for (VisualsOptionLayout.Page page : VisualsOptionLayout.PAGES) {
            for (VisualsOptionLayout.Block block : page.blocks()) {
                if (!block.key().equals("sky")) assertTrue(block.groups().isEmpty(), block.key());
            }
        }
    }

    @Test
    void everySubtitleHasEnglishAndKoreanText() throws IOException {
        for (String lang : new String[]{"en_us", "ko_kr"}) {
            String json = read("/assets/vulkanmod/lang/" + lang + ".json");
            for (VisualsOptionLayout.Group g : sky().groups()) {
                assertTrue(json.contains("\"vulkanmod.visuals.group." + g.key() + "\""), lang + " has " + g.key());
            }
        }
    }

    private static String groupOf(VisualsOptionLayout.Block block, String key) {
        String group = null;
        for (VisualsOptionLayout.Item item : block.items()) {
            String starts = block.groupStartingAt(item);
            if (starts != null) group = starts;
            if (item.key().equals(key)) return group;
        }
        throw new AssertionError("no " + key);
    }

    private static String read(String path) throws IOException {
        try (InputStream in = SkyGroupsTest.class.getResourceAsStream(path)) {
            assertNotNull(in, path);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
