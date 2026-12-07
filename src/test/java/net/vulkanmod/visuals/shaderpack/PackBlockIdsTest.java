package net.vulkanmod.visuals.shaderpack;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** block.properties as the terrain programs' mc_Entity reads it: its rules, and the IDs numbered for the vertex. */
class PackBlockIdsTest {
    private static final String TEXT = """
            # a comment
            block.10005=grass minecraft:fern sunflower:half=lower \\
                tall_grass:half=lower
            block.10021=sunflower:half=upper
            block.10009=oak_leaves:waterlogged=false:persistent=true,false
            block.10024=create:zinc_ore 56 1:2
            #if MC_VERSION >= 11300
            block.32000=water
            #else
            block.31000=water
            #endif
            block.abc=stone
            block.5000=
            """;

    @Test
    void rulesKeepNamespacesStatesAndOrder() throws Exception {
        List<PackBlockIds.Rule> rules = PackBlockIds.parse(TEXT, Map.of("MC_VERSION", "12001"));
        assertEquals(List.of("grass", "fern", "sunflower", "tall_grass", "sunflower", "oak_leaves", "zinc_ore", "water"),
                rules.stream().map(PackBlockIds.Rule::name).toList());
        assertEquals("minecraft", rules.get(1).namespace());
        assertEquals("create", rules.get(6).namespace());
        assertEquals(10005, rules.get(3).id(), "a continued line keeps its ID");
        assertEquals(Map.of("half", Set.of("lower")), rules.get(2).states());
        assertEquals(Map.of("waterlogged", Set.of("false"), "persistent", Set.of("true", "false")), rules.get(5).states());
        assertEquals(32000, rules.get(7).id(), "#if picks the branch");
    }

    @Test
    void aStateMatchesWhenEveryListedPropertyHasOneOfItsValues() throws Exception {
        PackBlockIds.Rule leaves = PackBlockIds.parse("block.1=oak_leaves:waterlogged=false:distance=1,2", Map.of()).get(0);
        assertTrue(leaves.matches(Map.of("waterlogged", "false", "distance", "2")::get));
        assertFalse(leaves.matches(Map.of("waterlogged", "true", "distance", "2")::get));
        assertFalse(leaves.matches(Map.of("waterlogged", "false", "distance", "3")::get));
        // A property the block does not have is passed over, as Iris does
        assertTrue(leaves.matches(Map.of("distance", "1")::get));
        assertTrue(PackBlockIds.parse("block.2=stone", Map.of()).get(0).matches(p -> null));
    }

    @Test
    void idsAreNumberedFromOneAsTheyFirstAppear() throws Exception {
        List<PackBlockIds.Rule> rules = PackBlockIds.parse(TEXT, Map.of("MC_VERSION", "12001"));
        List<String> notes = new ArrayList<>();
        Map<Integer, Integer> numbers = PackBlockIds.numbering(rules, notes);
        assertEquals(Map.of(10005, 1, 10021, 2, 10009, 3, 10024, 4, 32000, 5), numbers);
        assertArrayEquals(new int[]{-1, 10005, 10021, 10009, 10024, 32000}, PackBlockIds.table(numbers));
        assertTrue(notes.isEmpty());
    }

    @Test
    void idsPastTheVertexRoomAreLeftOutWithANote() throws Exception {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < PackBlockIds.MAX_IDS + 5; i++) text.append("block.").append(20000 + i).append("=b").append(i).append('\n');
        List<String> notes = new ArrayList<>();
        Map<Integer, Integer> numbers = PackBlockIds.numbering(PackBlockIds.parse(text.toString(), Map.of()), notes);
        assertEquals(PackBlockIds.MAX_IDS, numbers.get(20000 + PackBlockIds.MAX_IDS - 1));
        assertEquals(0, numbers.get(20000 + PackBlockIds.MAX_IDS));
        assertEquals(PackBlockIds.MAX_IDS + 1, PackBlockIds.table(numbers).length);
        assertEquals(1, notes.size());
    }
}
