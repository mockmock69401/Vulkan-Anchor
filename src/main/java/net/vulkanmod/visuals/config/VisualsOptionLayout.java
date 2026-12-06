package net.vulkanmod.visuals.config;

import net.vulkanmod.visuals.fsr.FsrSettings;
import net.vulkanmod.visuals.particle.VanillaParticles;
import net.vulkanmod.visuals.render.BiomeSkyMath;
import net.vulkanmod.visuals.render.CausticMath;
import net.vulkanmod.visuals.render.StormMath;
import net.vulkanmod.visuals.render.FootprintMath;
import net.vulkanmod.visuals.render.CelestialUniforms;
import net.vulkanmod.visuals.render.WetGroundMath;
import net.vulkanmod.visuals.render.CloudMath;
import net.vulkanmod.visuals.render.DimensionUniforms;
import net.vulkanmod.visuals.render.PbrMath;
import net.vulkanmod.visuals.render.ShaderColours.Colour;
import net.vulkanmod.visuals.render.ShadowMath;
import net.vulkanmod.visuals.render.SoftShadowMath;
import net.vulkanmod.visuals.render.StarMath;

import java.util.List;

import static net.vulkanmod.visuals.render.PostProcessSettings.*;

/**
 * The visuals settings grouped into pages and blocks for the video settings screen (VisualsSettingsPage), with each setting's
 * range, performance cost and the switch it depends on, and the VisualsConfig field behind it. Plain data (no screen class), so
 * it is tested without the game. Keys are PostProcessSettings.KEY_PREFIX + key; pages and blocks have KEY_PREFIX + "page." /
 * "block." + key. W10: the ambient occlusion's strength (aoStrength) is the item ao_strength in the lighting page's shading block.
 */
public final class VisualsOptionLayout {
    /** 2026-11-10 (session 8): COLOUR, a 0xRRGGBB shader colour (ShaderColours) picked with the colour picker. */
    public enum Kind {SWITCH, PERCENT, BLOCKS, CHUNKS, CHOICE, COLOUR}

    public enum Impact {NONE, LOW, MEDIUM, HIGH}

    /** requires: the key of a switch that must be on for this item to be editable (null: only the post-process switch). */
    public record Item(String key, Kind kind, int min, int max, Impact impact, String requires) {
    }

    /**
     * groups: 2026-11-29 (the user: "하위 항목들을 적절히 묶어봐줘 (해, 달, 오로라, 별)") the block's groups, each over a run of its items;
     * empty for a block without them. 2026-12-06 (the user: "각 셰이더 하위메뉴들을 아코디언 형태로 묶어봐줘"): each group is an accordion on
     * the screen. items is every item in order either way.
     */
    public record Block(String key, List<Item> items, List<Group> groups) {
        public Block(String key, List<Item> items) {
            this(key, items, List.of());
        }

        /** The key of the group whose run starts at item, or null. */
        public String groupStartingAt(Item item) {
            for (Group g : this.groups) if (g.first().equals(item.key())) return g.key();
            return null;
        }

        /** The group whose run holds item, or null. */
        public Group groupOf(Item item) {
            int at = this.items.indexOf(item);
            for (Group g : this.groups) {
                int first = this.indexOf(g.first());
                if (at >= first && at < first + g.size()) return g;
            }
            return null;
        }

        int indexOf(String key) {
            for (int i = 0; i < this.items.size(); i++) if (this.items.get(i).key().equals(key)) return i;
            return -1;
        }

        /** A whole block in one accordion headed by its own title (the group's key is the block's). */
        public boolean foldedWhole() {
            return this.groups.size() == 1 && this.groups.get(0).key().equals(this.key) && !this.groups.get(0).led();
        }
    }

    /**
     * A group in a block: size items from first on. led: 2026-12-06, its first item heads it (the accordion's header is that setting's
     * row, the others fold under it); else its header is KEY_PREFIX + "group." + key (or the block's title for a whole block).
     */
    public record Group(String key, String first, int size, boolean led) {
    }

    /** A run of items in a block: its own (key null) or a group's. */
    private record Part(String key, boolean led, List<Item> items) {
    }

    /** An accordion headed by its title (KEY_PREFIX + "group." + key) over items. */
    private static Part fold(String key, Item... items) {
        return new Part(key, false, List.of(items));
    }

    /** An accordion headed by lead's row over rest (the settings that need it). */
    private static Part led(String key, Item lead, Item... rest) {
        List<Item> items = new java.util.ArrayList<>();
        items.add(lead);
        items.addAll(List.of(rest));
        return new Part(key, true, List.copyOf(items));
    }

    /** A block of parts: an Item (shown as it is), a List of Items, or a Part (fold, led). */
    private static Block block(String key, Object... parts) {
        List<Item> items = new java.util.ArrayList<>();
        List<Group> groups = new java.util.ArrayList<>();
        List<Object> flat = new java.util.ArrayList<>();
        for (Object part : parts) {
            if (part instanceof List<?> list && list.stream().anyMatch(o -> o instanceof Part)) flat.addAll(list);
            else flat.add(part);
        }
        for (Object part : flat) {
            if (part instanceof Item item) items.add(item);
            else if (part instanceof Part p) {
                groups.add(new Group(p.key(), p.items().get(0).key(), p.items().size(), p.led()));
                items.addAll(p.items());
            } else if (part instanceof List<?> list) {
                for (Object o : list) items.add((Item) o);
            } else throw new IllegalArgumentException(String.valueOf(part));
        }
        return new Block(key, List.copyOf(items), List.copyOf(groups));
    }

    /**
     * 2026-12-06: an ExperimentalFeatures block's entries with its accordions (GROUPS), as parts of another block: each accordion a Part,
     * an entry in none an Item.
     */
    private static List<Object> experimental(String experimentalBlock) {
        List<Item> items = ExperimentalFeatures.items(experimentalBlock);
        List<Group> groups = ExperimentalFeatures.groups(experimentalBlock);
        List<Object> parts = new java.util.ArrayList<>();
        for (int i = 0; i < items.size(); ) {
            Group g = null;
            for (Group c : groups) if (c.first().equals(items.get(i).key())) g = c;
            if (g == null) {
                parts.add(items.get(i++));
            } else {
                parts.add(new Part(g.key(), g.led(), items.subList(i, i + g.size())));
                i += g.size();
            }
        }
        return parts;
    }

    /** A block in one accordion headed by its title. */
    static Block foldedBlock(String key, List<Item> items) {
        return new Block(key, items, List.of(new Group(key, items.get(0).key(), items.size(), false)));
    }

    public record Page(String key, List<Block> blocks) {
    }

    public static final String ENABLED = "enabled";
    /** The page's first block: the reset to defaults. */
    public static final String GENERAL = "general", RESET = "reset_defaults";
    /** FG design 7: frame generation does not depend on the post-process, so its switch is not greyed out with it. */
    public static final String FRAME_GENERATION = "frame_generation";
    /** FSR design 7: AMD FSR 3.1 frame generation; independent of the post-process like the above. */
    public static final String FSR_FRAME_GENERATION = "fsr_frame_generation";

    /** 2026-12-01 (FSR upscaling prototype): AMD FSR 3.1 upscaling's mode and sharpening; independent of the post-process. */
    public static final String FSR_UPSCALING = "fsr_upscaling", FSR_SHARPNESS = "fsr_sharpness";
    /** The FSR upscaling block. */
    public static final String UPSCALING_BLOCK = "upscaling";

    /** Whether item follows the post-process master switch (every item but the switch itself, frame generation and upscaling). */
    public static boolean followsMasterSwitch(Item item) {
        return !item.key().equals(ENABLED) && !item.key().equals(FRAME_GENERATION) && !item.key().equals(FSR_FRAME_GENERATION)
                && !item.key().equals(FSR_UPSCALING) && !item.key().equals(FSR_SHARPNESS)
                && !item.key().equals(ExperimentalFeatures.FTB_CHUNKS_TASK_BUDGET);
    }

    /** 2026-12-06: the optimisation page (anti-aliasing, upscaling, frame generation). */
    public static final String OPTIMISATION_PAGE = "optimisation";
    /** The Distant Horizons block: shown only when DH draws through the fork (VisualsSettingsPage.shownBlocks). */
    public static final String DH_BLOCK = "dh";
    /** Optical Flow and FSR frame generation, with a warning under them. */
    public static final String FRAME_GENERATION_BLOCK = "frame_generation";

    private static Item percent(String key, int min, int max, Impact impact) {
        return new Item(key, Kind.PERCENT, min, max, impact, null);
    }

    private static Item percent(String key, int max) {
        return percent(key, 0, max, Impact.NONE);
    }

    private static Item toggle(String key, Impact impact, String requires) {
        return new Item(key, Kind.SWITCH, 0, 1, impact, requires);
    }

    /** 2026-11-11: the atmosphere page's weather block: the shader weather switch, then each effect's type, size and amount. */
    public static final String WEATHER_BLOCK = "weather";

    private static List<Item> weatherItems() {
        List<Item> items = new java.util.ArrayList<>();
        items.add(toggle("shader_weather", Impact.LOW, null));
        //2026-11-15 (session 25): a thunderstorm's sandstorm over deserts and blizzard over snow (0: off; the blowing sand and snow need
        // the shader weather, the dusty or white air does not)
        items.add(percent("storm_weather", 0, StormMath.STRENGTH_MAX, Impact.LOW));
        //2026-11-15 (session 25): the players' footprints in snow and sand, fading after a while (0: off)
        items.add(percent("footprints", 0, FootprintMath.STRENGTH_MAX, Impact.LOW));
        return List.copyOf(items);
    }

    /** 2026-12-06: the weather block: the switches, then the snow's and the rain's look, each in an accordion. */
    private static Block weatherBlock() {
        return block(WEATHER_BLOCK, weatherItems(),
                fold("snow", ParticleEffect.SNOW.items(Impact.LOW).toArray(Item[]::new)),
                fold("rain", ParticleEffect.RAIN.items(Impact.LOW).toArray(Item[]::new)),
                //2026-11-16: the sandstorm's and the blizzard's particles (once Experimental)
                experimental(ExperimentalFeatures.WEATHER));
    }

    /** 2026-11-10 (session 4): the performance preset (VisualsPresets), first on the first page, above the reset. */
    public static final String PRESET = "preset";
    /** 2026-11-10 (session 9): the lighting page's LabPBR block, with a note under it (block.materials.note: it needs a LabPBR resource pack). */
    public static final String MATERIALS_BLOCK = "materials";

    /**
     * 2026-11-10 (session 8): the colours page's first block, and the button on it that puts every colour back (as the first page's reset
     * does for everything).
     */
    public static final String COLOURS_FIRST = "colours_sky", RESET_COLOURS = "reset_colours";
    /** 2026-11-10 (session 8): the colour palette (ColourPresets), first on the colours page, above its reset. */
    public static final String COLOUR_PRESET = "colour_preset";

    //A shader colour (ShaderColours.Colour): the picker over 0x000000..0xFFFFFF; requires as for the settings it colours
    private static Item colour(Colour c, String requires) {
        return new Item(c.key(), Kind.COLOUR, 0, 0xFFFFFF, Impact.NONE, requires);
    }

    /**
     * Session 8 follow-up: the look settings a colour palette sets (ColourPresets.LOOK_KEYS). Each is on its own page and again in the colours
     * page's look block under the palette: the same setting, two widgets kept equal (VisualsSettingsPage.pages); item(key) finds the first.
     */
    public static final String COLOURS_LOOK = "colours_look";
    private static final Item SATURATION = percent("saturation", SATURATION_MIN, SATURATION_MAX, Impact.NONE);
    private static final Item BLOOM = percent("bloom_strength", 0, STRENGTH_MAX, Impact.LOW);
    private static final Item FOG = percent("fog_strength", 0, FOG_STRENGTH_MAX, Impact.NONE);
    private static final Item MOONLIGHT = percent("moonlight", STRENGTH_MAX);
    //2026-11-13: the image page's tone block, which the palettes set too
    private static final Item EXPOSURE = percent("exposure", EXPOSURE_MIN, EXPOSURE_MAX, Impact.NONE);
    private static final Item TONE = percent("tone_strength", STRENGTH_MAX);
    private static final Item CONTRAST = percent("contrast", CONTRAST_MIN, CONTRAST_MAX, Impact.NONE);
    private static final Item GRADE = percent("grade_strength", STRENGTH_MAX);
    //2026-11-24: block light's reach (VisualsConfig.lightReach), on the lighting page and in the palettes' look block
    public static final int LIGHT_REACH_MIN = 25, LIGHT_REACH_MAX = 150;
    private static final Item LIGHT_REACH = percent("light_reach", LIGHT_REACH_MIN, LIGHT_REACH_MAX, Impact.NONE);
    //2026-11-24 (the user: "정오에 물속 일렁임도 없애줘"): the caustics, on the water page and in the palettes' look block (Horror: none)
    private static final Item CAUSTICS = percent("caustics", 0, CausticMath.STRENGTH_MAX, Impact.NONE);
    //2026-11-24 (the user: "물속 투명도도 더 불투명하게", "해의 눈부심"): the water's depth colour and the sun's glow, in the palettes' look block too
    private static final Item SUN_GLOW = percent("sun_glow", net.vulkanmod.visuals.render.PostProcessSettings.SUN_GLOW_MAX);
    private static final Item WATER_DEPTH = percent("water_depth", net.vulkanmod.visuals.render.PostProcessSettings.WATER_DEPTH_MAX);
    /** The colour palette (the colour theme on the screen), on the image page and first on the colours page. */
    private static final Item COLOUR_THEME = new Item(COLOUR_PRESET, Kind.CHOICE, ColourPresets.DEFAULT, ColourPresets.CUSTOM, Impact.NONE, null);

    /**
     * 2026-12-06 (the user: "대기 탭을 안개, 하늘, 날씨 세 탭으로 쪼개줘. 물 탭을 물, 바람 탭으로 쪼개줘. 조명 탭은 조명, 그림자로 쪼개줘", "프레임
     * 생성과 업스케일링은 최적화 메뉴를 만들어서 따로 넣어줘", "안티에일리어싱, TAA를 최적화에", "엔드 은하수 하늘, 엔드 하늘을 하늘 항목에", "네더 열기
     * 아지랑이는 안개 항목에 넣고, 포탈 빛은 조명>음영 항목에"): the pages in the sidebar's order.
     */
    public static final List<Page> PAGES = List.of(
            new Page("image", List.of(
                    //2026-12-06 (the user: "색 팔레트를 색상 테마로 바꾸고 화면 탭에서도 조정할 수 있게 추가해줘"): the colour theme under the
                    // performance preset too (the same setting as the colours page's, two widgets kept equal: VisualsSettingsPage)
                    new Block(GENERAL, List.of(new Item(PRESET, Kind.CHOICE, VisualsPresets.POTATO, VisualsPresets.CUSTOM, Impact.NONE, null), COLOUR_THEME)),
                    //the post-process switch: the shader window shows it in its sidebar (VisualsSettingsPage), not in this page's list
                    new Block("post", List.of(toggle(ENABLED, Impact.MEDIUM, null))),
                    new Block("tone", List.of(
                            EXPOSURE,
                            TONE,
                            CONTRAST,
                            SATURATION,
                            GRADE)),
                    new Block("effects", List.of(
                            BLOOM,
                            percent("vignette_strength", STRENGTH_MAX),
                            //2026-11-26: the dither into the 8-bit screen (PostMath.DITHER_*)
                            new Item("output_dither", Kind.CHOICE, 0, net.vulkanmod.visuals.render.PostMath.DITHER_STRONG, Impact.NONE, null))))),
            new Page("fog", List.of(
                    new Block("fog", List.of(
                            FOG,
                            new Item("fog_height", Kind.BLOCKS, FOG_HEIGHT_MIN, FOG_HEIGHT_MAX, Impact.NONE, null),
                            percent("weather_fog", 0, FOG_STRENGTH_MAX, Impact.NONE),
                            percent("distance_haze", 0, FOG_STRENGTH_MAX, Impact.NONE),
                            SUN_GLOW,
                            //2026-11-13 (session 19): the Nether's heat haze
                            percent("nether_heat_haze", 0, DimensionUniforms.STRENGTH_MAX, Impact.LOW))))),
            new Page("sky", List.of(
                    //2026-11-29: in subtitled groups (clouds, sun, moon, aurora, stars, the desert's night sky); 2026-12-06: accordions, with the
                    // clouds' heights, the stars' twinkle, the meteors (once Experimental) and the End's sky
                    block("sky",
                            fold("clouds", clouds()),
                            //2026-11-09 (session 5): round sun and moon (its shape leads the sun's group, the moon's size follows it)
                            fold("sun",
                                    new Item("celestial_shape", Kind.CHOICE, 0, CelestialUniforms.SHAPE_MAX, Impact.NONE, null),
                                    //2026-11-11 (session 10 follow-up): the round sun's and moon's size (greyed out with the square shape)
                                    new Item("sun_size", Kind.PERCENT, CelestialUniforms.SIZE_MIN, CelestialUniforms.SIZE_MAX, Impact.NONE, "celestial_shape"),
                                    percent("sunset_light", STRENGTH_MAX),
                                    percent("light_shafts", 0, STRENGTH_MAX, Impact.MEDIUM)),
                            fold("moon",
                                    new Item("moon_size", Kind.PERCENT, CelestialUniforms.SIZE_MIN, CelestialUniforms.SIZE_MAX, Impact.NONE, "celestial_shape"),
                                    MOONLIGHT),
                            //auroras (the strength greyed out with them off): the mode heads its accordion
                            led("aurora",
                                    new Item("aurora", Kind.CHOICE, 0, CelestialUniforms.AURORA_MAX, Impact.LOW, null),
                                    new Item("aurora_strength", Kind.PERCENT, 0, CelestialUniforms.AURORA_STRENGTH_MAX, Impact.NONE, "aurora")),
                            //2026-11-11 (session 12): vanilla's stars: how many, how big, how bright (100 = vanilla's)
                            //2026-11-11 (session 13): their shape (vanilla's squares or round soft points)
                            fold("stars",
                                    new Item("star_type", Kind.CHOICE, 0, StarMath.TYPE_MAX, Impact.NONE, null),
                                    new Item("star_count", Kind.PERCENT, 0, StarMath.COUNT_MAX, Impact.NONE, null),
                                    new Item("star_size", Kind.PERCENT, StarMath.SIZE_MIN, StarMath.SIZE_MAX, Impact.NONE, null),
                                    new Item("star_brightness", Kind.PERCENT, 0, StarMath.BRIGHTNESS_MAX, Impact.NONE, null)),
                            //2026-11-21: the stars' twinkle and the meteors, each headed by its switch
                            experimental(ExperimentalFeatures.SKY),
                            //2026-11-15 (session 25): a desert's darker, deeper night sky and brighter stars; its cloudless sky
                            fold("desert_sky",
                                    percent("desert_night", 0, BiomeSkyMath.NIGHT_MAX, Impact.NONE),
                                    //2026-11-17: the desert night's colour (greyed out with the desert night sky off)
                                    new Item("desert_night_colour", Kind.CHOICE, 0, BiomeSkyMath.COLOUR_MAX, Impact.NONE, "desert_night"),
                                    percent("desert_clouds", 0, BiomeSkyMath.CLEAR_MAX, Impact.NONE)),
                            //2026-11-13 (session 19): the End's galaxy sky; 2026-11-23: the End's sky (Vanilla, Space, Anime; the palettes pick it)
                            fold("end",
                                    percent("end_galaxy", 0, DimensionUniforms.STRENGTH_MAX, Impact.LOW),
                                    new Item("end_sky", Kind.CHOICE, 0, DimensionUniforms.END_SKY_MAX, Impact.NONE, null))))),
            //2026-11-09 (session 6): shader-drawn rain and snow (off: vanilla's columns); 2026-11-11: the snow's and the rain's type, size and
            // amount (ParticleEffect's rows; the amount costs as many drops: about 75% of the pass at 50, 110% at 200); 2026-12-06: with the
            // sandstorm's and the blizzard's particles (once Experimental)
            new Page("weather", List.of(weatherBlock())),
            new Page("lighting", List.of(
                    //2026-12-06: the block light's settings in an accordion; nether portals' glow (2026-11-13, session 19)
                    block("shading",
                            percent("sun_shading", STRENGTH_MAX),
                            percent("ao_strength", 0, STRENGTH_MAX, Impact.MEDIUM),
                            percent("light_colour", STRENGTH_MAX),
                            percent("sun_warmth", SUN_WARMTH_MAX),
                            fold("block_light",
                                    percent("block_light_colour", STRENGTH_MAX),
                                    percent("block_glow", GLOW_MAX),
                                    percent("ore_glow", GLOW_MAX),
                                    LIGHT_REACH),
                            percent("portal_glow", 0, DimensionUniforms.STRENGTH_MAX, Impact.LOW),
                            toggle("edge_cover", Impact.NONE, null)),
                    block("light", led("per_pixel_light",
                            toggle("per_pixel_light", Impact.LOW, null),
                            new Item("sky_light_ambient", Kind.PERCENT, 0, SKY_LIGHT_AMBIENT_MAX, Impact.NONE, "per_pixel_light"),
                            toggle("held_light", Impact.LOW, "per_pixel_light"))),
                    //2026-11-10 (shader roadmap session 9): LabPBR materials from the resource packs (PbrAtlas): the switch, the normal maps'
                    // strength, the reflections of smooth materials and the parallax (each greyed out with PBR off)
                    block(MATERIALS_BLOCK, led("pbr",
                            toggle("pbr", Impact.MEDIUM, "per_pixel_light"),
                            new Item("pbr_normal_strength", Kind.PERCENT, 0, PbrMath.NORMAL_STRENGTH_MAX, Impact.NONE, "pbr"),
                            toggle("pbr_reflections", Impact.MEDIUM, "pbr"),
                            toggle("pbr_parallax", Impact.LOW, "pbr"))),
                    new Block(DH_BLOCK, List.of(
                            toggle("dh_lods", Impact.HIGH, null),
                            toggle("dh_shadows", Impact.MEDIUM, "dh_lods"))),
                    new Block("debug", List.of(new Item("light_debug", Kind.CHOICE, 0, LIGHT_DEBUG_MAX, Impact.NONE, null))))),
            new Page("shadows", List.of(
                    //2026-12-06: the sun's shadows head the settings that need them
                    block("shadows", led("sun_shadows",
                            toggle("sun_shadows", Impact.HIGH, null),
                            toggle("vanilla_shadows", Impact.MEDIUM, "sun_shadows"),
                            new Item("shadow_distance", Kind.CHUNKS, ShadowMath.SHADOW_DISTANCE_MIN, ShadowMath.SHADOW_DISTANCE_MAX, Impact.HIGH, "vanilla_shadows"),
                            toggle("entity_shadows", Impact.MEDIUM, "sun_shadows"),
                            //2026-11-13 (session 20): the penumbra widens with the caster's height (0: sharp, as before)
                            new Item("soft_shadows", Kind.PERCENT, 0, SoftShadowMath.STRENGTH_MAX, Impact.MEDIUM, "sun_shadows"))))),
            new Page("water", List.of(
                    //2026-12-06: the reflections and the ripples, each in an accordion
                    block("water",
                            WATER_DEPTH,
                            fold("reflections",
                                    percent("water_reflections", 0, STRENGTH_MAX, Impact.MEDIUM),
                                    new Item("block_reflections", Kind.CHOICE, 0, BLOCK_REFLECTIONS_MAX, Impact.MEDIUM, null),
                                    //2026-11-13 (session 20): rain-wet ground and its puddles' reflections (0: off)
                                    percent("wet_ground", 0, WetGroundMath.STRENGTH_MAX, Impact.MEDIUM)),
                            fold("ripples",
                                    percent("water_ripples", STRENGTH_MAX),
                                    percent("water_ripple_speed", RIPPLE_SPEED_MAX),
                                    percent("water_ripple_density", RIPPLE_DENSITY_MIN, RIPPLE_DENSITY_MAX, Impact.NONE)),
                            percent("underwater_visibility", UNDERWATER_VISIBILITY_MIN, UNDERWATER_VISIBILITY_MAX, Impact.NONE),
                            //2026-11-13 (session 20): the sunlight the ripples focus on the floor under water (0: off)
                            CAUSTICS))),
            new Page("wind", List.of(
                    new Block("wind", List.of(
                            percent("foliage_wind", STRENGTH_MAX),
                            //2026-11-13 (session 20): hanging lanterns, chains and hanging plants swing (0: still)
                            percent("hanging_sway", STRENGTH_MAX))))),
            //2026-11-11 (shader roadmap session 13, the user: "every vanilla effect that looks pixel-shaped ... type, size, amount and colour"):
            // a block per particle group (VanillaParticles.Group): type (vanilla / realistic), size and amount; the colours are on the colours page
            new Page("particles", particleBlocks()),
            //2026-11-10 (session 8, the user: "the parts with set colours, such as the sunset and the sky's colour, as colour pickers"):
            // ShaderColours' colours by what they colour; the defaults are the look before the pickers, and the presets leave them alone
            new Page("colours", List.of(
                    new Block(COLOURS_FIRST, List.of(
                            COLOUR_THEME,
                            colour(Colour.DAY_SKY, null),
                            colour(Colour.SUNSET, null),
                            colour(Colour.SUNRISE, null),
                            colour(Colour.SUN_GLOW, null),
                            colour(Colour.NIGHT_SKY, null),
                            //2026-11-11 (session 12): the stars
                            colour(Colour.STARS, null))),
                    //Session 8 follow-up: what a palette sets besides the colours (also on the image and atmosphere pages)
                    //2026-12-06: folded (the same settings are on their own pages)
                    foldedBlock(COLOURS_LOOK, List.of(BLOOM, SATURATION, FOG, MOONLIGHT, EXPOSURE, TONE, CONTRAST, GRADE, LIGHT_REACH, CAUSTICS, SUN_GLOW, WATER_DEPTH)),
                    new Block("colours_air", List.of(
                            colour(Colour.FOG, null),
                            colour(Colour.OVERCAST, null),
                            colour(Colour.CLOUDS, "far_clouds"),
                            colour(Colour.RAIN, "shader_weather"),
                            colour(Colour.SNOW, "shader_weather"))),
                    new Block("colours_light", List.of(
                            colour(Colour.SUNLIGHT, null),
                            colour(Colour.SHADE_LIGHT, null),
                            colour(Colour.MOON, null),
                            colour(Colour.BLOCK_LIGHT, null),
                            colour(Colour.CAVE, null))),
                    new Block("colours_aurora", List.of(
                            colour(Colour.AURORA_MAIN, "aurora"),
                            colour(Colour.AURORA_UPPER, "aurora"),
                            colour(Colour.AURORA_LOWER, "aurora"),
                            colour(Colour.AURORA_END, "aurora"))),
                    new Block("colours_water", List.of(
                            colour(Colour.WATER, null),
                            colour(Colour.UNDERWATER, null))),
                    //Session 13: the particle groups' colours
                    foldedBlock("colours_particles", List.of(
                            colour(Colour.PARTICLE_SMOKE, null),
                            colour(Colour.PARTICLE_FLAMES, null),
                            colour(Colour.PARTICLE_EMBERS, null),
                            colour(Colour.PARTICLE_DRIPS, null),
                            colour(Colour.PARTICLE_MAGIC, null),
                            colour(Colour.PARTICLE_AMBIENT, null),
                            colour(Colour.PARTICLE_COMBAT, null))))),
            //2026-12-06: what trades the picture for frames: the edges' smoothing, the frame generators, the upscaling
            new Page(OPTIMISATION_PAGE, List.of(
                    new Block("anti_aliasing", List.of(
                            new Item("anti_aliasing", Kind.CHOICE, 0, ANTI_ALIASING_MAX, Impact.MEDIUM, null),
                            toggle("taa", Impact.LOW, null))),
                    //2026-12-01 (FSR upscaling prototype): the mode, and the sharpening while it is on
                    new Block(UPSCALING_BLOCK, List.of(
                            new Item(FSR_UPSCALING, Kind.CHOICE, 0, net.vulkanmod.visuals.fsr.FsrUpscaleMath.MODE_MAX, Impact.NONE, null),
                            new Item(FSR_SHARPNESS, Kind.PERCENT, 0, 100, Impact.NONE, FSR_UPSCALING))),
                    //2026-10-25: the two generators in their own block, with the cost warning under them (block.frame_generation.note)
                    new Block(FRAME_GENERATION_BLOCK, List.of(
                            toggle(FRAME_GENERATION, Impact.LOW, null),
                            toggle(FSR_FRAME_GENERATION, Impact.LOW, null))))),
            //2026-11-16 (session 25 follow-up, the user: "셰이더에 실험적 기능 메뉴를 추가"): the Experimental page, its interaction and
            // compatibility blocks (ExperimentalFeatures: add a setting there)
            new Page(ExperimentalFeatures.PAGE, ExperimentalFeatures.blocks()));

    /** The clouds' accordion: the far clouds and their look, then their heights (2026-11-22, once Experimental). */
    private static Item[] clouds() {
        List<Item> items = new java.util.ArrayList<>(List.of(
                toggle("far_clouds", Impact.MEDIUM, null),
                //2026-11-09 (session 3): the realistic clouds and their settings (greyed out with the vanilla shape)
                new Item("cloud_style", Kind.CHOICE, 0, CloudMath.STYLE_MAX, Impact.HIGH, "far_clouds"),
                //2026-11-29: the anime style painted on the sky (VisualsConfig.fakeClouds)
                toggle("fake_clouds", Impact.NONE, "cloud_style"),
                new Item("cloud_coverage", Kind.PERCENT, 0, CLOUD_COVERAGE_MAX, Impact.NONE, "cloud_style"),
                //2026-11-09 (after session 3b): each cloud's size (a bigger cloud is also taller: a little more cost) and how many
                new Item("cloud_size", Kind.PERCENT, CLOUD_SIZE_MIN, CLOUD_SIZE_MAX, Impact.LOW, "cloud_style"),
                new Item("cloud_count", Kind.PERCENT, 0, CLOUD_COUNT_MAX, Impact.NONE, "cloud_style"),
                new Item("cloud_quality", Kind.CHOICE, 0, CloudMath.QUALITY_MAX, Impact.HIGH, "cloud_style"),
                //2026-11-12 (session 14 follow-up): the far clouds and the shader weather at half resolution (much cheaper, a little
                // softer); on in the Potato, Low and Medium presets
                toggle("half_res_effects", Impact.NONE, null)));
        items.addAll(ExperimentalFeatures.items(ExperimentalFeatures.CLOUDS));
        return items.toArray(Item[]::new);
    }

    private VisualsOptionLayout() {
    }

    private static List<Block> particleBlocks() {
        java.util.ArrayList<Block> blocks = new java.util.ArrayList<>();
        //2026-12-06: each group folded under its title (seven blocks of four settings)
        for (VanillaParticles.Group g : VanillaParticles.Group.values()) blocks.add(foldedBlock("particles_" + g.key(), g.effect().items(Impact.LOW)));
        return List.copyOf(blocks);
    }

    /** The item behind key (IllegalArgumentException when there is none). */
    public static Item item(String key) {
        for (Page page : PAGES) {
            for (Block block : page.blocks()) {
                for (Item item : block.items()) if (item.key().equals(key)) return item;
            }
        }
        throw new IllegalArgumentException(key);
    }

    /** The value a fresh VisualsConfig has (the reset). */
    public static int defaultValue(Item item) {
        return get(new VisualsConfig(), item);
    }

    /** The setting's value in the screen's units (percent, blocks, a choice's index, a switch as 1 or 0), kept in its range. */
    public static int get(VisualsConfig c, Item item) {
        int v = switch (item.key()) {
            case PRESET -> c.preset;
            case COLOUR_PRESET -> c.colourPreset;
            case ENABLED -> c.enabled ? 1 : 0;
            case "exposure" -> c.exposure;
            case "tone_strength" -> c.toneStrength;
            case "contrast" -> c.contrast;
            case "saturation" -> c.saturation;
            case "grade_strength" -> c.gradeStrength;
            case "bloom_strength" -> c.bloomStrength;
            case "vignette_strength" -> c.vignetteStrength;
            case "anti_aliasing" -> c.antiAliasing;
            case "taa" -> c.taa ? 1 : 0;
            case "output_dither" -> c.outputDither;
            case FRAME_GENERATION -> c.frameGeneration ? 1 : 0;
            case FSR_FRAME_GENERATION -> c.fsrFrameGeneration ? 1 : 0;
            case FSR_UPSCALING -> c.fsrUpscaling;
            case FSR_SHARPNESS -> c.fsrSharpness;
            case "fog_strength" -> c.fogStrength;
            case "fog_height" -> c.fogHeight;
            case "weather_fog" -> c.weatherFog;
            case "distance_haze" -> c.distanceHaze;
            case "sun_glow" -> c.sunGlow;
            case "sunset_light" -> c.sunsetLight;
            case "light_shafts" -> c.lightShafts;
            case "moonlight" -> c.moonlight;
            case "far_clouds" -> c.farClouds ? 1 : 0;
            case "cloud_style" -> c.cloudStyle;
            case "fake_clouds" -> c.fakeClouds ? 1 : 0;
            case "cloud_coverage" -> c.cloudCoverage;
            case "cloud_size" -> c.cloudSize;
            case "cloud_count" -> c.cloudCount;
            case "celestial_shape" -> c.celestialShape;
            case "sun_size" -> c.sunSize;
            case "moon_size" -> c.moonSize;
            case "aurora" -> c.aurora;
            case "aurora_strength" -> c.auroraStrength;
            case "star_type" -> c.starType;
            case "star_count" -> c.starCount;
            case "star_size" -> c.starSize;
            case "star_brightness" -> c.starBrightness;
            case "desert_night" -> c.desertNight;
            case "desert_night_colour" -> c.desertNightColour;
            case "desert_clouds" -> c.desertClouds;
            case "storm_weather" -> c.stormWeather;
            case "footprints" -> c.footprints;
            case "shader_weather" -> c.shaderWeather ? 1 : 0;
            case "half_res_effects" -> c.halfResEffects ? 1 : 0;
            case "nether_heat_haze" -> c.netherHeatHaze;
            case "portal_glow" -> c.portalGlow;
            case "end_galaxy" -> c.endGalaxy;
            case "end_sky" -> c.endSky;
            case "cloud_quality" -> c.cloudQuality;
            case "sun_shading" -> c.sunShading;
            case "ao_strength" -> c.aoStrength;
            case "light_colour" -> c.lightColour;
            case "sun_warmth" -> c.sunWarmth;
            case "block_light_colour" -> c.blockLightColour;
            case "block_glow" -> c.blockGlow;
            case "light_reach" -> c.lightReach;
            case "ore_glow" -> c.oreGlow;
            case "edge_cover" -> c.edgeCover ? 1 : 0;
            case "sun_shadows" -> c.sunShadows ? 1 : 0;
            case "vanilla_shadows" -> c.vanillaShadows ? 1 : 0;
            case "shadow_distance" -> c.shadowDistance;
            case "entity_shadows" -> c.entityShadows ? 1 : 0;
            case "soft_shadows" -> c.softShadows;
            case "per_pixel_light" -> c.perPixelLight ? 1 : 0;
            case "sky_light_ambient" -> c.skyLightAmbient;
            case "held_light" -> c.heldLight ? 1 : 0;
            case "pbr" -> c.pbr ? 1 : 0;
            case "pbr_normal_strength" -> c.pbrNormalStrength;
            case "pbr_reflections" -> c.pbrReflections ? 1 : 0;
            case "pbr_parallax" -> c.pbrParallax ? 1 : 0;
            case "dh_lods" -> c.dhLods ? 1 : 0;
            case "dh_shadows" -> c.dhShadows ? 1 : 0;
            case "light_debug" -> c.lightDebug;
            case "water_depth" -> c.waterDepth;
            case "water_reflections" -> c.waterReflections;
            case "block_reflections" -> c.blockReflections;
            case "water_ripples" -> c.waterRipples;
            case "water_ripple_speed" -> c.waterRippleSpeed;
            case "water_ripple_density" -> c.waterRippleDensity;
            case "underwater_visibility" -> c.underwaterVisibility;
            case "caustics" -> c.caustics;
            case "wet_ground" -> c.wetGround;
            case "foliage_wind" -> c.foliageWind;
            case "hanging_sway" -> c.hangingSway;
            default -> {
                ExperimentalFeatures.Entry experimental = ExperimentalFeatures.byKey(item.key());
                if (experimental != null) yield experimental.get().applyAsInt(c);
                ParticleEffect.Target effect = ParticleEffect.byItemKey(item.key());
                if (effect != null) yield effect.effect().get(c, effect.part());
                Colour colour = Colour.byKey(item.key());
                if (colour == null) throw new IllegalArgumentException(item.key());
                yield c.colour(colour);
            }
        };
        return Math.max(item.min(), Math.min(item.max(), v));
    }

    /** Writes the setting from the screen's units (a switch: anything but 0 is on). A preset level also sets its settings (VisualsPresets.apply). */
    public static void set(VisualsConfig c, Item item, int value) {
        int v = Math.max(item.min(), Math.min(item.max(), value));
        switch (item.key()) {
            case PRESET -> VisualsPresets.apply(c, v);
            case COLOUR_PRESET -> ColourPresets.apply(c, v);
            case ENABLED -> c.enabled = v != 0;
            case "exposure" -> c.exposure = v;
            case "tone_strength" -> c.toneStrength = v;
            case "contrast" -> c.contrast = v;
            case "saturation" -> c.saturation = v;
            case "grade_strength" -> c.gradeStrength = v;
            case "bloom_strength" -> c.bloomStrength = v;
            case "vignette_strength" -> c.vignetteStrength = v;
            case "anti_aliasing" -> c.antiAliasing = v;
            case "taa" -> c.taa = v != 0;
            case "output_dither" -> c.outputDither = v;
            case FRAME_GENERATION, FSR_FRAME_GENERATION -> FsrSettings.onToggle(c, item.key(), v != 0);
            case FSR_UPSCALING -> c.fsrUpscaling = v;
            case FSR_SHARPNESS -> c.fsrSharpness = v;
            case "fog_strength" -> c.fogStrength = v;
            case "fog_height" -> c.fogHeight = v;
            case "weather_fog" -> c.weatherFog = v;
            case "distance_haze" -> c.distanceHaze = v;
            case "sun_glow" -> c.sunGlow = v;
            case "sunset_light" -> c.sunsetLight = v;
            case "light_shafts" -> c.lightShafts = v;
            case "moonlight" -> c.moonlight = v;
            case "far_clouds" -> c.farClouds = v != 0;
            case "cloud_style" -> c.cloudStyle = v;
            case "fake_clouds" -> c.fakeClouds = v != 0;
            case "cloud_coverage" -> c.cloudCoverage = v;
            case "cloud_size" -> c.cloudSize = v;
            case "cloud_count" -> c.cloudCount = v;
            case "celestial_shape" -> c.celestialShape = v;
            case "sun_size" -> c.sunSize = v;
            case "moon_size" -> c.moonSize = v;
            case "aurora" -> c.aurora = v;
            case "aurora_strength" -> c.auroraStrength = v;
            case "star_type" -> c.starType = v;
            case "star_count" -> c.starCount = v;
            case "star_size" -> c.starSize = v;
            case "star_brightness" -> c.starBrightness = v;
            case "desert_night" -> c.desertNight = v;
            case "desert_night_colour" -> c.desertNightColour = v;
            case "desert_clouds" -> c.desertClouds = v;
            case "storm_weather" -> c.stormWeather = v;
            case "footprints" -> c.footprints = v;
            case "shader_weather" -> c.shaderWeather = v != 0;
            case "half_res_effects" -> c.halfResEffects = v != 0;
            case "nether_heat_haze" -> c.netherHeatHaze = v;
            case "portal_glow" -> c.portalGlow = v;
            case "end_galaxy" -> c.endGalaxy = v;
            case "end_sky" -> c.endSky = v;
            case "cloud_quality" -> c.cloudQuality = v;
            case "sun_shading" -> c.sunShading = v;
            case "ao_strength" -> c.aoStrength = v;
            case "light_colour" -> c.lightColour = v;
            case "sun_warmth" -> c.sunWarmth = v;
            case "block_light_colour" -> c.blockLightColour = v;
            case "block_glow" -> c.blockGlow = v;
            case "light_reach" -> c.lightReach = v;
            case "ore_glow" -> c.oreGlow = v;
            case "edge_cover" -> c.edgeCover = v != 0;
            case "sun_shadows" -> c.sunShadows = v != 0;
            case "vanilla_shadows" -> c.vanillaShadows = v != 0;
            case "shadow_distance" -> c.shadowDistance = v;
            case "entity_shadows" -> c.entityShadows = v != 0;
            case "soft_shadows" -> c.softShadows = v;
            case "per_pixel_light" -> c.perPixelLight = v != 0;
            case "sky_light_ambient" -> c.skyLightAmbient = v;
            case "held_light" -> c.heldLight = v != 0;
            case "pbr" -> c.pbr = v != 0;
            case "pbr_normal_strength" -> c.pbrNormalStrength = v;
            case "pbr_reflections" -> c.pbrReflections = v != 0;
            case "pbr_parallax" -> c.pbrParallax = v != 0;
            case "dh_lods" -> c.dhLods = v != 0;
            case "dh_shadows" -> c.dhShadows = v != 0;
            case "light_debug" -> c.lightDebug = v;
            case "water_depth" -> c.waterDepth = v;
            case "water_reflections" -> c.waterReflections = v;
            case "block_reflections" -> c.blockReflections = v;
            case "water_ripples" -> c.waterRipples = v;
            case "water_ripple_speed" -> c.waterRippleSpeed = v;
            case "water_ripple_density" -> c.waterRippleDensity = v;
            case "underwater_visibility" -> c.underwaterVisibility = v;
            case "caustics" -> c.caustics = v;
            case "wet_ground" -> c.wetGround = v;
            case "foliage_wind" -> c.foliageWind = v;
            case "hanging_sway" -> c.hangingSway = v;
            default -> {
                ExperimentalFeatures.Entry experimental = ExperimentalFeatures.byKey(item.key());
                if (experimental != null) {
                    experimental.set().accept(c, v);
                    return;
                }
                ParticleEffect.Target effect = ParticleEffect.byItemKey(item.key());
                if (effect != null) {
                    effect.effect().set(c, effect.part(), v);
                    return;
                }
                Colour colour = Colour.byKey(item.key());
                if (colour == null) throw new IllegalArgumentException(item.key());
                c.setColour(colour, v);
            }
        }
    }
}
