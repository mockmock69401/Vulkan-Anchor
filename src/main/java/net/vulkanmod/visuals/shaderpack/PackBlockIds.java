package net.vulkanmod.visuals.shaderpack;

import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * The block IDs a pack's block.properties gives (OptiFine's {@code block.<id>=<blocks>}, spec 7.1), which its terrain programs read
 * as mc_Entity.x. A block is {@code [namespace:]name} with any number of {@code :property=value[,value...]} after it; a state the
 * properties do not name takes every value, a property the block does not have is passed over (Iris), a name no block has (another
 * version's or a mod's) and a legacy number are left out, and a state named under two IDs keeps the first.
 * <p>
 * The section vertex has room for an index, not the ID: the IDs of the blocks this game has are numbered 1.. in the order they first
 * appear (0 is no ID, mc_Entity.x -1; Complementary with Euphoria Patches lists 550 IDs, many of them for later versions' blocks), and the terrain programs read the ID from {@link #idTable()} (PackTerrainGlsl). The chunk builder reads the
 * running pack's table ({@link #current()}) when a section's build begins; a change of the table rebuilds every section.
 */
public final class PackBlockIds {
    /** The most IDs the vertex's 9 bits can number. */
    public static final int MAX_IDS = 511;

    /** One block of a {@code block.<id>} line: its states whose properties take one of the values listed. */
    record Rule(int id, String namespace, String name, Map<String, Set<String>> states) {
        /** Whether a state of the block matches; valueOf gives the state's value of a property, null when the block has none. */
        boolean matches(Function<String, String> valueOf) {
            for (Map.Entry<String, Set<String>> e : this.states.entrySet()) {
                String value = valueOf.apply(e.getKey());
                if (value != null && !e.getValue().contains(value)) return false;
            }
            return true;
        }
    }

    private static volatile PackBlockIds current;
    private static boolean rebuildPending;

    private final int[] table;
    private final Reference2IntOpenHashMap<BlockState> indices;

    private PackBlockIds(int[] table, Reference2IntOpenHashMap<BlockState> indices) {
        this.table = table;
        this.indices = indices;
    }

    /** The table of the pack whose terrain programs draw the sections, or null: what TerrainBufferBuilder writes for. */
    public static PackBlockIds current() {
        return current;
    }

    /** The vertex index of a block state's ID, 0 for none. */
    public int index(BlockState state) {
        return this.indices.getInt(state);
    }

    /** The IDs by vertex index: -1 at 0, then the pack's. */
    /** Whether other gives every block state the same index and every index the same ID (sections built for one fit the other). */
    boolean sameAs(PackBlockIds other) {
        return java.util.Arrays.equals(this.table, other.table) && this.indices.equals(other.indices);
    }

    int[] idTable() {
        return this.table;
    }

    /**
     * PackRuntime: the table the sections are built for from now on (null: none, Vulkan Anchor's own terrain). Every section is
     * built again when it changes, on the main thread's next task run (not inside the frame being recorded).
     */
    static void use(PackBlockIds ids) {
        if (ids == current) return;
        //2026-12-08: a pack loaded again with other option values mostly keeps its IDs; its sections stay as built (a rebuild of
        //every section cost the swap's frame 24-37 ms)
        if (ids != null && current != null && ids.sameAs(current)) {
            current = ids;
            return;
        }
        current = ids;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || rebuildPending) return;
        rebuildPending = true;
        mc.execute(() -> {
            rebuildPending = false;
            if (mc.level != null) rebuildEverySection(mc);
        });
    }

    /**
     * 2026-12-10 (the user: in Nightfall's halls grey squares hung in the air for a while after a pack was turned on or off): every
     * section is built again in place, its old build drawn until the new one replaces it. allChanged dropped every build at once,
     * so the view had holes until VulkanMod had built it all again, which took half a minute and more in Nightfall's sanctum, and
     * the edge cover (VkEdgeCover) stood stone in each hole: under a leaf ceiling the surface is the floor, so its columns came out
     * as squares a block or two high. For those seconds a section shows its old build: the pack's bits read by Vulkan Anchor's
     * terrain shader as wind marks, or the pack's terrain without its block IDs. allChanged when there is no grid yet.
     */
    static void rebuildEverySection(Minecraft mc) {
        net.vulkanmod.render.chunk.WorldRenderer world = net.vulkanmod.render.chunk.WorldRenderer.getInstance();
        net.vulkanmod.render.chunk.SectionGrid grid = world == null ? null : world.getSectionGrid();
        if (grid == null || grid.sections == null) {
            mc.levelRenderer.allChanged();
            return;
        }
        for (net.vulkanmod.render.chunk.RenderSection s : grid.sections) if (s != null) s.setDirty(false);
    }

    /** The table of a pack's block.properties under these macros; an empty one when it has none. */
    static PackBlockIds load(ShaderPack pack, Map<String, String> macros, List<String> notes) throws PackPreprocessor.PackException {
        return resolve(parse(pack.read("block.properties").orElse(""), macros), notes);
    }

    /** The rules of a block.properties text, in the order of their lines. */
    static List<Rule> parse(String text, Map<String, String> macros) throws PackPreprocessor.PackException {
        List<Rule> rules = new ArrayList<>();
        for (Map.Entry<String, String> e : PackProperties.parse(text, macros).entries().entrySet()) {
            if (!e.getKey().startsWith("block.")) continue;
            int id;
            try {
                id = Integer.parseInt(e.getKey().substring("block.".length()).strip());
            } catch (NumberFormatException notAnId) {
                continue;
            }
            if (id < 0) continue;
            for (String entry : e.getValue().strip().split("\\s+")) {
                Rule rule = rule(id, entry);
                if (rule != null) rules.add(rule);
            }
        }
        return rules;
    }

    private static Rule rule(int id, String entry) {
        if (entry.isEmpty()) return null;
        String[] parts = entry.split(":");
        int first = 1;
        String namespace = "minecraft", name = parts[0];
        if (parts.length > 1 && !parts[1].contains("=")) {
            namespace = parts[0];
            name = parts[1];
            first = 2;
        }
        if (name.isEmpty() || name.contains("=") || name.chars().allMatch(Character::isDigit)) return null;
        Map<String, Set<String>> states = new LinkedHashMap<>();
        for (int i = first; i < parts.length; i++) {
            int eq = parts[i].indexOf('=');
            if (eq <= 0) return null;
            states.put(parts[i].substring(0, eq), Set.of(java.util.Arrays.stream(parts[i].substring(eq + 1).split(","))
                    .filter(v -> !v.isEmpty()).distinct().toArray(String[]::new)));
        }
        return new Rule(id, namespace, name, states);
    }

    /** The vertex index of each ID, numbered from 1 as the IDs first appear; those past MAX_IDS get none (a note says so). */
    static Map<Integer, Integer> numbering(List<Rule> rules, List<String> notes) {
        Map<Integer, Integer> numbers = new LinkedHashMap<>();
        int dropped = 0;
        for (Rule r : rules) {
            if (numbers.containsKey(r.id())) continue;
            if (numbers.size() >= MAX_IDS) {
                dropped++;
                numbers.put(r.id(), 0);
                continue;
            }
            numbers.put(r.id(), numbers.size() + 1);
        }
        if (dropped > 0) notes.add("block.properties: " + dropped + " block IDs past the first " + MAX_IDS + " are left out");
        return numbers;
    }

    /** The IDs by vertex index of a numbering: -1 at 0. */
    static int[] table(Map<Integer, Integer> numbers) {
        int[] table = new int[1 + (int) numbers.values().stream().filter(n -> n > 0).count()];
        table[0] = -1;
        numbers.forEach((id, n) -> {
            if (n > 0) table[n] = id;
        });
        return table;
    }

    /** The table of rules over the game's blocks. */
    static PackBlockIds resolve(List<Rule> rules, List<String> notes) {
        List<Rule> present = new ArrayList<>();
        List<Block> blocks = new ArrayList<>();
        for (Rule r : rules) {
            ResourceLocation key = ResourceLocation.tryBuild(r.namespace(), r.name());
            if (key == null || !BuiltInRegistries.BLOCK.containsKey(key)) continue;
            present.add(r);
            blocks.add(BuiltInRegistries.BLOCK.get(key));
        }
        Map<Integer, Integer> numbers = numbering(present, notes);
        int[] table = table(numbers);
        Reference2IntOpenHashMap<BlockState> indices = new Reference2IntOpenHashMap<>();
        indices.defaultReturnValue(0);
        for (int i = 0; i < present.size(); i++) {
            Rule r = present.get(i);
            int n = numbers.get(r.id());
            if (n == 0) continue;
            Block block = blocks.get(i);
            for (BlockState state : block.getStateDefinition().getPossibleStates()) {
                if (indices.containsKey(state)) continue;
                if (r.matches(p -> value(state, p))) indices.put(state, n);
            }
        }
        return new PackBlockIds(table, indices);
    }

    private static String value(BlockState state, String property) {
        Property<?> p = state.getBlock().getStateDefinition().getProperty(property);
        return p == null ? null : name(state, p);
    }

    private static <T extends Comparable<T>> String name(BlockState state, Property<T> p) {
        return p.getName(state.getValue(p));
    }
}
