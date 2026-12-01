package net.vulkanmod.visuals.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import net.vulkanmod.visuals.render.CelestialUniforms;
import net.vulkanmod.visuals.render.CloudMath;
import net.vulkanmod.visuals.render.DimensionUniforms;
import net.vulkanmod.visuals.render.ShaderColours;
import net.vulkanmod.visuals.render.ShaderColours.Colour;
import net.vulkanmod.visuals.render.StarMath;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** The shader settings, saved as config/vulkanmod_visuals.json. */
public class VisualsConfig {
    private static volatile VisualsConfig instance = new VisualsConfig();
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting()
            .excludeFieldsWithModifiers(Modifier.PRIVATE, Modifier.TRANSIENT, Modifier.STATIC).create();
    /**
     * 6 (2026-11-10, session 4): the preset field; an older file has none and loads as Custom. 7 (2026-11-10, session 8): the shader
     * colours (colour* fields); an older file has none and keeps every colour's default (the picture it had). 8 (2026-11-10, session 9):
     * the LabPBR settings (pbr*); an older file has none: a saved preset level takes that level's PBR values (it stays the level), any
     * other file the defaults. 9 (2026-11-10, session 8 follow-up): the sunlight and shade light colours (colourSunlight, colourShadeLight;
     * an older file has neither: their defaults, the picture it had), and the palettes also set bloom, saturation and fog strength: an older
     * file keeps its values, and shows its palette only while they are the palette's too (else Custom; ColourPresets.validated).
     * 10 (2026-11-10, session 11): the anime cloud style (cloudStyle 2), which the Anime palette now includes: an older file saved on the
     * Anime palette (its colours and looks still Anime's) takes the anime clouds and stays on it; any other file keeps its style.
     * 11 (2026-11-11): the Realistic, Anime and Horror palettes' look values changed (ColourPresets.LOOK); a file of revision 9 or 10 still
     * exactly on a palette's old values takes the new ones and stays on it (ColourPresets.moveOldLook); any other file keeps its values.
     * 12 (2026-11-11, session 10 follow-up): the round sun's and moon's size (sunSize, moonSize); an older file has neither: 100, the new
     * default sizes (a smaller round sun and a bigger round moon than before, as the user asked).
     * 13 (2026-11-11): the snow's and rain's own type, size and amount (ParticleEffect: snowType, snowSize, snowAmount, rainType, rainSize,
     * rainAmount) in place of the one weatherDensity, and their brightness (snowBrightness, rainBrightness); an older file's density becomes
     * both amounts (the picture it had), the rest default.
     * 14 (2026-11-11, session 12): the star settings (starCount, starSize, starBrightness; neither the palettes nor the presets set them)
     * and the star colour (colourStars, which every palette sets); an older file has none: vanilla's stars. A file on a palette (every
     * other colour the palette's) takes that palette's star colour and stays on it (ColourPresets.moveOldStars); any other file keeps
     * white stars, the picture it had.
     * 15 (2026-11-11, session 13): the vanilla particle groups' look (ParticleEffect.PARTICLE_*: particle<Group>Type, Size, Amount,
     * Brightness) and colours (colourParticle<Group>, which every palette sets), and the star type (starType); an older file has none:
     * vanilla's particles and stars. A file on a palette (every other colour the palette's) takes that palette's particle colours and stays
     * on it (ColourPresets.moveOldColours, with the star colour for a file older than 14); any other file keeps the default colours.
     * 16 (2026-11-12): the palettes also set the moonlight (ColourPresets.LOOK_KEYS); a file on a palette with the moonlight at its old
     * default takes the palette's and stays on it (ColourPresets.moveOldMoonlight); any other file keeps its moonlight.
     * 17 (2026-11-12, session 14 follow-up): Half-resolution Weather & Sky (halfResEffects), which the presets set (on at Potato, Low and
     * Medium); a file on a level takes that level's value and stays on it, any other file keeps it off (as before).
     * 18 (2026-11-13): the palettes also set the tone block (exposure, tone mapping, contrast, warm sun / cool shade; ColourPresets.LOOK_KEYS);
     * a file on a palette with those still at their old defaults takes the palette's and stays on it (ColourPresets.moveNewLooks, with the
     * moonlight for a file older than 16); any other file keeps its values.
     * 19 (2026-11-13, session 20): Soft Shadows (softShadows), which the presets set; a file on a level takes that level's value and stays
     * on it, any other file the default.
     * 20 (2026-11-14, session 20): Wet Ground (wetGround), which the presets set; likewise.
     * 21 (2026-11-14): the palettes' bloom, saturation and fog changed (ColourPresets.LOOK; Default's with VisualsConfig's defaults), and
     * Horror turns the auroras off; a file still on a palette's old row takes the new one and stays on it (ColourPresets.moveOldRows), a
     * file on Horror turns the auroras off and stays on it; any other file keeps its values.
     * 22 (2026-11-15, session 25): Sandstorms &amp; Blizzards (stormWeather), which the presets set; a file on a level takes that level's
     * value and stays on it, any other file the default.
     * 23 (2026-11-15, session 25): Footprints (footprints), which the presets set; likewise.
     * 24 (2026-11-16): the Realistic and Cinematic palettes pick the realistic clouds (ColourPresets.clouds); a file on one of them takes
     * the realistic clouds and stays on it; any other file keeps its cloud style.
     * 25 (2026-11-17, session 12 follow-up): the Anime palette picks the anime stars (ColourPresets.stars); a file on it takes the anime
     * stars and stays on it; any other file keeps its star type.
     * 26 (2026-11-17, session 18): the Anime palette's night sky is a deeper blue (ColourPresets.ANIME_NIGHT_BEFORE_26 before); a file on
     * Anime with the old night sky takes the new one and stays on the palette; any other file keeps its night sky.
     * 27 (2026-11-23, the user: "높음 이상인 경우 오로라 밤과 엔드로, 해와 달은 둥글게"; "애니메이션 색상 프리셋에서 현실적 구름 사용
     * (애니메이션 구름은 차후 개선 예정), 달빛은 57%로 낮추기"): the presets set the sun's and moon's shape (round from High up, so the
     * default is round); a file on a level takes that level's shape and stays on it (any other file keeps its shape). The Anime palette picks the realistic clouds and its moonlight is 57 (was 70); a file on Anime with the old row and
     * the anime clouds takes both and stays on the palette; any other file keeps its values.
     * 28 (2026-11-24, the user: "기존 기본과 애니메이션, 공포 프리셋만 남기고 나머지 두 개의 프리셋은 지워줘"): the Realistic and Cinematic
     * palettes are gone and the rest renumbered (Default 0, Anime 1, Horror 2, Custom 3); a file takes the new number, and one still on
     * Realistic or Cinematic takes Default (ColourPresets.moveRetired); one changed by hand keeps its colours and shows Custom.
     * 29 (2026-11-24, the user: "모두 커밋, 애니는 수채화"): the Anime palette picks the anime clouds again, now watercolour
     * (ColourPresets.clouds); a file saved at 27 or 28 on Anime with the realistic clouds it picked then takes the anime clouds and stays on
     * the palette; one whose clouds or other settings were changed by hand keeps them.
     * 30 (2026-11-24, the user's seven Horror references): the Horror palette retuned, with the cave light colour (colourCave) and the
     * light reach (lightReach), which every other palette leaves at their defaults; a file saved on the old Horror palette (its colours
     * and look values still the palette's) takes the new one and stays on Horror (ColourPresets.moveOldHorror); one changed by hand keeps
     * its values and shows Custom.
     * 31 (2026-11-25, the user: "엔드 차원의 공포 프리셋도 작업해줘"): the Horror palette picks its own End sky (END_SKY_HORROR); a file saved
     * on Horror (its other settings still the palette's) takes it and stays on Horror.
     */
    private static final int REVISION = 31;
    /** 2026-11-25: the first revision whose Horror palette picks its own End sky. */
    static final int HORROR_END_REVISION = 31;
    /**
     * 2026-11-24 (the user: "공포 프리셋의 레퍼런스 사진을 추가로 줄게. 이 사진과 비슷하게 프리셋을 조정해줘"): the first revision with the
     * retuned Horror palette, the cave light colour and the light reach.
     */
    static final int HORROR_RETUNE_REVISION = 30;
    /** 2026-11-24: the first revision whose Anime palette picks the anime (watercolour) clouds again. */
    static final int ANIME_WATERCOLOUR_REVISION = 29;
    /** 2026-11-24: the first revision with three palettes and their new numbers. */
    static final int THREE_PALETTES_REVISION = 28;
    /** 2026-11-23: the first revision whose presets set the sun's and moon's shape and whose Anime palette picks the realistic clouds (until 29). */
    static final int ROUND_SKY_REVISION = 27;
    /** 2026-11-17: the first revision with the Anime palette's blue night sky. */
    static final int PALETTE_NIGHT_REVISION = 26;
    /** 2026-11-17: the first revision whose Anime palette includes the anime stars. */
    static final int PALETTE_STARS_REVISION = 25;
    /** 2026-11-16: the first revision whose Realistic and Cinematic palettes include the realistic clouds. */
    static final int PALETTE_CLOUDS_REVISION = 24;
    /** Session 25: the first revision with Footprints. */
    static final int FOOTPRINTS_REVISION = 23;
    /** Session 25: the first revision with Sandstorms & Blizzards. */
    static final int STORM_WEATHER_REVISION = 22;
    /** 2026-11-14: the first revision with the trimmed palette rows and Horror's auroras off. */
    static final int PALETTE_TRIM_REVISION = 21;
    /** Session 20: the first revision with Soft Shadows. */
    static final int SOFT_SHADOWS_REVISION = 19;
    /** Session 20: the first revision with Wet Ground. */
    static final int WET_GROUND_REVISION = 20;
    /** 2026-11-13: the first revision whose palettes set the tone block. */
    static final int TONE_LOOK_REVISION = 18;
    /** Session 14 follow-up: the first revision with Half-resolution Weather & Sky. */
    static final int HALF_RES_REVISION = 17;
    /** 2026-11-12: the first revision whose palettes set the moonlight. */
    static final int MOONLIGHT_REVISION = 16;
    /** Session 13: the first revision with the particle groups' colours. */
    static final int PARTICLE_LOOK_REVISION = 15;
    /** The first revision with the snow's and rain's own amounts (an older file's weatherDensity is both). */
    static final int PARTICLE_EFFECTS_REVISION = 13;
    /** The field the particle effect amounts replaced (read from older files only). */
    static final String OLD_WEATHER_DENSITY = "weatherDensity";
    /** 2026-11-11: the first revision with the changed palette look values; 9 the first with palette look values at all. */
    static final int PALETTE_LOOK_REVISION = 11, FIRST_LOOK_REVISION = 9;
    /** Session 12: the first revision with the star settings and the star colour. */
    static final int STARS_REVISION = 14;
    /** Session 11: the first revision whose Anime palette includes the anime clouds. */
    static final int ANIME_CLOUDS_REVISION = 10;
    /** The first revision with the PBR settings. */
    static final int PBR_REVISION = 8;
    /** Session 9: the PBR settings the presets set (VisualsPresets.VALUES). */
    static final String[] PBR_PRESET_KEYS = {"pbr", "pbr_reflections", "pbr_parallax"};
    /** The first revision with the preset field. */
    static final int PRESET_REVISION = 6;
    private static final Logger LOGGER = LogManager.getLogger("VulkanMod Visuals");

    public static Path path() {
        return Path.of("config", "vulkanmod_visuals.json");
    }

    public static VisualsConfig get() {
        return instance;
    }

    public static VisualsConfig load() {
        instance = read(path());
        return instance;
    }

    /**
     * Reads the settings file. A missing file gives the defaults; a file that is not a JSON object gives the defaults (with a
     * warning); a field that is missing keeps its default, and a field of the wrong type keeps its default (with a warning)
     * without costing the other fields. Values are not clamped here (PostProcessSettings and the option layout do that). A file
     * older than currentRevision() is brought to it: no revision so far changed a field's meaning, so every value is kept.
     * Revision 6 (session 4) added the preset: a file older than that (or without a preset) loads as Custom with every value as
     * saved, and a saved level whose settings no longer all have its values is Custom too (VisualsPresets.validated).
     */
    public static VisualsConfig read(Path file) {
        VisualsConfig c = new VisualsConfig();
        if (!Files.isRegularFile(file)) return c;
        JsonObject json;
        try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            JsonElement root = JsonParser.parseReader(r);
            if (root == null || !root.isJsonObject()) {
                LOGGER.warn("Visuals settings {} is not a JSON object, using the defaults", file);
                return c;
            }
            json = root.getAsJsonObject();
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Visuals settings {} cannot be read, using the defaults: {}", file, e.toString());
            return c;
        }
        for (Field f : VisualsConfig.class.getFields()) {
            int mod = f.getModifiers();
            if (Modifier.isStatic(mod) || Modifier.isTransient(mod) || !json.has(f.getName())) continue;
            try {
                JsonPrimitive p = json.get(f.getName()).getAsJsonPrimitive();
                if (f.getType() == boolean.class) {
                    if (!p.isBoolean()) throw new IllegalArgumentException("not a boolean");
                    f.setBoolean(c, p.getAsBoolean());
                } else {
                    if (!p.isNumber()) throw new IllegalArgumentException("not a number");
                    f.setInt(c, p.getAsBigDecimal().intValue());
                }
            } catch (ReflectiveOperationException | RuntimeException e) {
                LOGGER.warn("Visuals setting {} in {} is invalid ({}), using its default", f.getName(), file, e.getMessage());
            }
        }
        int fileRevision = json.has("revision") ? c.revision : 0;
        //2026-11-11: the one precipitation density became the snow's and the rain's amounts
        if (fileRevision < PARTICLE_EFFECTS_REVISION && json.has(OLD_WEATHER_DENSITY)) {
            try {
                int density = json.get(OLD_WEATHER_DENSITY).getAsJsonPrimitive().getAsBigDecimal().intValue();
                c.snowAmount = density;
                c.rainAmount = density;
            } catch (RuntimeException e) {
                LOGGER.warn("Visuals setting {} in {} is invalid ({}), using the default amounts", OLD_WEATHER_DENSITY, file, e.getMessage());
            }
        }
        if (fileRevision < PRESET_REVISION || !json.has("preset")) c.preset = VisualsPresets.CUSTOM;
        //Session 9: a level saved before the PBR settings existed keeps its level
        if (fileRevision < PBR_REVISION && VisualsPresets.isLevel(c.preset)) {
            for (String key : PBR_PRESET_KEYS) VisualsOptionLayout.set(c, VisualsOptionLayout.item(key), VisualsPresets.value(key, c.preset));
        }
        //Session 14 follow-up: likewise a level saved before Half-resolution Weather & Sky existed (Potato, Low, Medium turn it on)
        if (fileRevision < HALF_RES_REVISION && VisualsPresets.isLevel(c.preset)) {
            VisualsOptionLayout.set(c, VisualsOptionLayout.item("half_res_effects"), VisualsPresets.value("half_res_effects", c.preset));
        }
        //Session 20: likewise a level saved before Soft Shadows existed
        if (fileRevision < SOFT_SHADOWS_REVISION && VisualsPresets.isLevel(c.preset)) {
            VisualsOptionLayout.set(c, VisualsOptionLayout.item("soft_shadows"), VisualsPresets.value("soft_shadows", c.preset));
        }
        if (fileRevision < WET_GROUND_REVISION && VisualsPresets.isLevel(c.preset)) {
            VisualsOptionLayout.set(c, VisualsOptionLayout.item("wet_ground"), VisualsPresets.value("wet_ground", c.preset));
        }
        //Session 25: likewise a level saved before Sandstorms & Blizzards existed
        if (fileRevision < STORM_WEATHER_REVISION && VisualsPresets.isLevel(c.preset)) {
            VisualsOptionLayout.set(c, VisualsOptionLayout.item("storm_weather"), VisualsPresets.value("storm_weather", c.preset));
        }
        if (fileRevision < FOOTPRINTS_REVISION && VisualsPresets.isLevel(c.preset)) {
            VisualsOptionLayout.set(c, VisualsOptionLayout.item("footprints"), VisualsPresets.value("footprints", c.preset));
        }
        //2026-11-23: likewise a level saved before the presets set the sun's and moon's shape
        if (fileRevision < ROUND_SKY_REVISION && VisualsPresets.isLevel(c.preset)) {
            VisualsOptionLayout.set(c, VisualsOptionLayout.item("celestial_shape"), VisualsPresets.value("celestial_shape", c.preset));
        }
        java.util.EnumSet<Colour> missing = java.util.EnumSet.noneOf(Colour.class);
        if (fileRevision < PARTICLE_LOOK_REVISION) {
            if (fileRevision < STARS_REVISION && !json.has("colourStars")) missing.add(Colour.STARS);
            for (ParticleEffect e : ParticleEffect.values()) {
                if (e.colour().key().startsWith("colour_particle_") && !json.has(colourField(e.colour()))) missing.add(e.colour());
            }
        }
        //2026-11-24: the palettes' new numbers, and a file on Realistic or Cinematic (gone) takes Default; first, since every palette
        // check below (and the performance preset's, which keeps a palette's clouds and Horror's auroras off) reads the new numbers
        if (fileRevision < THREE_PALETTES_REVISION) ColourPresets.moveRetired(c, missing);
        //2026-11-24 (revision 30): a file on the old Horror palette takes the retuned one (and stays on it); next, since the palette checks
        // below compare today's Horror row
        if (fileRevision < HORROR_RETUNE_REVISION) {
            java.util.EnumSet<Colour> absent = java.util.EnumSet.noneOf(Colour.class);
            absent.addAll(missing);
            if (!json.has(colourField(Colour.CAVE))) absent.add(Colour.CAVE);
            ColourPresets.moveOldHorror(c, absent);
        }
        //2026-11-23: a file saved before the End sky setting takes its palette's (the default, Space, on Horror and Custom); after the
        // palettes' new numbers, and before every palette check below, so they find it on its palette's
        if (!json.has("endSky")) c.endSky = ColourPresets.endSky(c.colourPreset, DimensionUniforms.END_SKY_SPACE);
        //2026-11-25 (revision 31): a file on Horror, which left the End sky as it was, takes Horror's own and stays on it
        if (fileRevision < HORROR_END_REVISION && c.colourPreset == ColourPresets.HORROR
                && ColourPresets.detect(c::colour, key -> key.equals(ColourPresets.END_SKY_KEY) ? ColourPresets.endSkies(ColourPresets.HORROR)
                : VisualsOptionLayout.get(c, VisualsOptionLayout.item(key))) == ColourPresets.HORROR) {
            c.endSky = DimensionUniforms.END_SKY_HORROR;
        }
        //2026-11-24: a file on Anime saved at 27 or 28 with the realistic clouds the palette picked then takes the anime (watercolour)
        // clouds it picks again, and stays on it; before the performance preset's check, which counts the palette's clouds as the level's
        if (fileRevision >= ROUND_SKY_REVISION && fileRevision < ANIME_WATERCOLOUR_REVISION && c.colourPreset == ColourPresets.ANIME
                && c.cloudStyle == CloudMath.STYLE_REALISTIC
                && ColourPresets.detect(c::colour, key -> key.equals(ColourPresets.CLOUD_KEY) ? ColourPresets.clouds(ColourPresets.ANIME)
                : VisualsOptionLayout.get(c, VisualsOptionLayout.item(key))) == ColourPresets.ANIME) {
            c.cloudStyle = ColourPresets.clouds(ColourPresets.ANIME);
        }
        c.preset = VisualsPresets.validated(c);
        //Session 8: the colour palette is the one the colours are on (an older file has neither: the defaults, DEFAULT); since revision 9
        // also its bloom, saturation and fog strength (a file saved before keeps them, so a palette with other values there shows Custom)
        //2026-11-11: a file still exactly on a palette's old look values takes the new ones (first: the Anime check below reads the new row)
        //Session 12: a file on a palette before the star colour existed takes the palette's (first: the checks below compare every colour)
        //Session 13: likewise the particle groups' colours (and the star colour for a file older than both)
        //2026-11-17 (session 18): a file on Anime with its old night sky takes the new one; first, so every check below compares the new row
        if (fileRevision < PALETTE_NIGHT_REVISION) ColourPresets.moveOldAnimeNight(c, missing);
        if (fileRevision < PARTICLE_LOOK_REVISION) ColourPresets.moveOldColours(c, missing);
        if (fileRevision >= FIRST_LOOK_REVISION && fileRevision < PALETTE_LOOK_REVISION) ColourPresets.moveOldLook(c);
        //2026-11-12: a file on a palette before the palettes set the moonlight takes the palette's (first: the Anime check reads it)
        //2026-11-13: likewise the tone block (exposure, tone mapping, contrast, warm sun / cool shade); one move for a file older than both
        //2026-11-14: a file still on a palette's old row (with the moonlight and tone block at their old defaults, for a file older than
        // the palettes setting them) takes the new row; first, so the moves below see it
        if (fileRevision < PALETTE_TRIM_REVISION) {
            java.util.Map<String, Integer> also = new java.util.HashMap<>();
            if (fileRevision < TONE_LOOK_REVISION) also.putAll(ColourPresets.TONE_BEFORE_18);
            if (fileRevision < MOONLIGHT_REVISION) also.put("moonlight", ColourPresets.MOONLIGHT_BEFORE_16);
            ColourPresets.moveOldRows(c, ColourPresets.LOOK_BEFORE_21, also);
        }
        if (fileRevision < TONE_LOOK_REVISION) {
            java.util.Map<String, Integer> before = new java.util.HashMap<>(ColourPresets.TONE_BEFORE_18);
            if (fileRevision < MOONLIGHT_REVISION) before.put("moonlight", ColourPresets.MOONLIGHT_BEFORE_16);
            ColourPresets.moveNewLooks(c, before);
        }
        //2026-11-23: a file still on Anime's old row (moonlight 70) takes the new one; first, so the Anime checks below see it
        if (fileRevision < ROUND_SKY_REVISION) ColourPresets.moveOldRows(c, ColourPresets.LOOK_BEFORE_27, java.util.Map.of());
        //The cloud style an Anime file saved before 27 had under the old palette counts as the palette's (the anime clouds, assumed for a
        // file older than 10, which the old palette gave them on load); the block after the stars' gives it the palette's clouds (the
        // anime ones again since 29)
        int savedClouds = c.cloudStyle;
        boolean oldAnimeClouds = fileRevision < ROUND_SKY_REVISION && c.colourPreset == ColourPresets.ANIME
                && (fileRevision < ANIME_CLOUDS_REVISION || savedClouds == CloudMath.STYLE_ANIME);
        //2026-11-17: a file saved on the Anime palette before it included the anime stars takes them (and stays on the palette); first,
        // so the anime clouds' check below finds them (for a file older than both, the clouds it takes there are assumed here too)
        if (fileRevision < PALETTE_STARS_REVISION && c.colourPreset == ColourPresets.ANIME
                && ColourPresets.detect(c::colour, key -> key.equals(ColourPresets.STAR_KEY) ? StarMath.TYPE_ANIME
                : key.equals(ColourPresets.CLOUD_KEY) && oldAnimeClouds ? ColourPresets.clouds(ColourPresets.ANIME)
                : VisualsOptionLayout.get(c, VisualsOptionLayout.item(key))) == ColourPresets.ANIME) {
            c.starType = StarMath.TYPE_ANIME;
        }
        //Session 11 (a file before 10 took the anime clouds here), 2026-11-23: a file on Anime with the old palette's clouds takes the
        // clouds it picks now (and stays on the palette)
        if (oldAnimeClouds && ColourPresets.detect(c::colour, key -> key.equals(ColourPresets.CLOUD_KEY) ? ColourPresets.clouds(ColourPresets.ANIME)
                : VisualsOptionLayout.get(c, VisualsOptionLayout.item(key))) == ColourPresets.ANIME) {
            c.cloudStyle = ColourPresets.clouds(ColourPresets.ANIME);
        }
        //2026-11-16: likewise a file on Realistic or Cinematic before they picked the realistic clouds
        if (fileRevision < PALETTE_CLOUDS_REVISION && ColourPresets.clouds(c.colourPreset) == CloudMath.STYLE_REALISTIC
                && ColourPresets.detect(c::colour, key -> key.equals(ColourPresets.CLOUD_KEY) ? CloudMath.STYLE_REALISTIC
                : VisualsOptionLayout.get(c, VisualsOptionLayout.item(key))) == c.colourPreset) {
            c.cloudStyle = CloudMath.STYLE_REALISTIC;
        }
        //2026-11-14: a file on Horror before it turned the auroras off turns them off (and stays on the palette)
        if (fileRevision < PALETTE_TRIM_REVISION && c.colourPreset == ColourPresets.HORROR
                && ColourPresets.detect(c::colour, key -> key.equals(ColourPresets.AURORA_KEY) ? CelestialUniforms.AURORA_OFF
                : VisualsOptionLayout.get(c, VisualsOptionLayout.item(key))) == ColourPresets.HORROR) {
            c.aurora = CelestialUniforms.AURORA_OFF;
        }
        c.colourPreset = ColourPresets.validated(c);
        if (c.revision < REVISION) c.revision = REVISION;
        return c;
    }

    public static int currentRevision() {
        return REVISION;
    }

    /** 2026-11-10 (session 8): the colour field behind c (0xRRGGBB). */
    public int colour(Colour c) {
        return switch (c) {
            case DAY_SKY -> this.colourDaySky;
            case SUNSET -> this.colourSunset;
            case SUNRISE -> this.colourSunrise;
            case SUN_GLOW -> this.colourSunGlow;
            case NIGHT_SKY -> this.colourNightSky;
            case STARS -> this.colourStars;
            case FOG -> this.colourFog;
            case OVERCAST -> this.colourOvercast;
            case CLOUDS -> this.colourClouds;
            case RAIN -> this.colourRain;
            case SNOW -> this.colourSnow;
            case SUNLIGHT -> this.colourSunlight;
            case SHADE_LIGHT -> this.colourShadeLight;
            case MOON -> this.colourMoon;
            case BLOCK_LIGHT -> this.colourBlockLight;
            case AURORA_MAIN -> this.colourAuroraMain;
            case AURORA_UPPER -> this.colourAuroraUpper;
            case AURORA_LOWER -> this.colourAuroraLower;
            case AURORA_END -> this.colourAuroraEnd;
            case WATER -> this.colourWater;
            case UNDERWATER -> this.colourUnderwater;
            case PARTICLE_SMOKE -> this.colourParticleSmoke;
            case PARTICLE_FLAMES -> this.colourParticleFlames;
            case PARTICLE_EMBERS -> this.colourParticleEmbers;
            case PARTICLE_DRIPS -> this.colourParticleDrips;
            case PARTICLE_MAGIC -> this.colourParticleMagic;
            case PARTICLE_AMBIENT -> this.colourParticleAmbient;
            case PARTICLE_COMBAT -> this.colourParticleCombat;
            case CAVE -> this.colourCave;
        } & 0xFFFFFF;
    }

    /** 2026-11-10 (session 8): sets the colour field behind c (the low 24 bits of rgb). */
    public void setColour(Colour c, int rgb) {
        int v = rgb & 0xFFFFFF;
        switch (c) {
            case DAY_SKY -> this.colourDaySky = v;
            case SUNSET -> this.colourSunset = v;
            case SUNRISE -> this.colourSunrise = v;
            case SUN_GLOW -> this.colourSunGlow = v;
            case NIGHT_SKY -> this.colourNightSky = v;
            case STARS -> this.colourStars = v;
            case FOG -> this.colourFog = v;
            case OVERCAST -> this.colourOvercast = v;
            case CLOUDS -> this.colourClouds = v;
            case RAIN -> this.colourRain = v;
            case SNOW -> this.colourSnow = v;
            case SUNLIGHT -> this.colourSunlight = v;
            case SHADE_LIGHT -> this.colourShadeLight = v;
            case MOON -> this.colourMoon = v;
            case BLOCK_LIGHT -> this.colourBlockLight = v;
            case AURORA_MAIN -> this.colourAuroraMain = v;
            case AURORA_UPPER -> this.colourAuroraUpper = v;
            case AURORA_LOWER -> this.colourAuroraLower = v;
            case AURORA_END -> this.colourAuroraEnd = v;
            case WATER -> this.colourWater = v;
            case UNDERWATER -> this.colourUnderwater = v;
            case PARTICLE_SMOKE -> this.colourParticleSmoke = v;
            case PARTICLE_FLAMES -> this.colourParticleFlames = v;
            case PARTICLE_EMBERS -> this.colourParticleEmbers = v;
            case PARTICLE_DRIPS -> this.colourParticleDrips = v;
            case PARTICLE_MAGIC -> this.colourParticleMagic = v;
            case PARTICLE_AMBIENT -> this.colourParticleAmbient = v;
            case PARTICLE_COMBAT -> this.colourParticleCombat = v;
            case CAVE -> this.colourCave = v;
        }
    }

    /** Session 13: the field a colour is saved in ("colour_particle_smoke" -> "colourParticleSmoke"). */
    static String colourField(Colour c) {
        StringBuilder b = new StringBuilder();
        boolean up = false;
        for (char ch : c.key().toCharArray()) {
            if (ch == '_') {
                up = true;
            } else {
                b.append(up ? Character.toUpperCase(ch) : ch);
                up = false;
            }
        }
        return b.toString();
    }

    /** 2026-11-25 (DimensionSkies): a copy with every setting (every public instance field) the same. */
    public VisualsConfig copy() {
        VisualsConfig c = new VisualsConfig();
        for (Field f : VisualsConfig.class.getFields()) {
            if (Modifier.isStatic(f.getModifiers())) continue;
            try {
                f.set(c, f.get(this));
            } catch (IllegalAccessException e) {
                throw new IllegalStateException(e);
            }
        }
        return c;
    }

    /** 2026-11-10 (session 8): every colour in ShaderColours.Colour order. */
    public int[] colours() {
        int[] v = new int[ShaderColours.COUNT];
        for (Colour c : Colour.values()) v[c.ordinal()] = this.colour(c);
        return v;
    }

    public void save() {
        this.write(path());
    }

    /** 2026-10-30 (audit): through a temporary file moved over the old one, so a crash while saving cannot leave half a file (all defaults on the next load). */
    public void write(Path file) {
        try {
            if (file.getParent() != null) Files.createDirectories(file.getParent());
            Path temp = file.resolveSibling(file.getFileName() + ".tmp");
            try (Writer w = Files.newBufferedWriter(temp, StandardCharsets.UTF_8)) {
                GSON.toJson(this, w);
            }
            try {
                Files.move(temp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                Files.move(temp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            LOGGER.warn("Visuals settings cannot be saved to {}: {}", file, e.toString());
        }
    }

    //Defaults (final fix R3): the settings the screen checks were tuned with. A percentage's 100 is still the package's full strength;
    // the look ships at these values
    /** 2026-11-10 (session 4): VisualsPresets' level (POTATO..ULTRA) or CUSTOM. The defaults below are the High level's values. */
    public int preset = VisualsPresets.DEFAULT;
    /**
     * 2026-11-21 (the user: "저사양 컴퓨터에서 돌아가는 걸 고려해서 postprocessing 기본 옵션을 끔 으로 설정해줘"): a new install (no settings
     * file, or Reset to defaults) starts with the post-process off; a saved file keeps its value.
     */
    public boolean enabled = false;
    public int exposure = 100;
    public int toneStrength = 100;
    public int contrast = 100;
    public int saturation = 94;//2026-10-23: the user's default (was 107); saved settings keep their value
    public int gradeStrength = 0;
    public int bloomStrength = 35;//2026-11-14: with the Default palette's row (was 45; 60, 40, 12 before); saved settings keep their value
    public int vignetteStrength = 100;
    public int fogStrength = 35;//2026-11-14: with the Default palette's row (was 100)
    /** Blocks of height fog scale: the fog hugs valleys and water. */
    public int fogHeight = 40;
    /** 2026-10-28: how thick the fog of rain and thunderstorms is (AtmosphereUniforms.weatherFog); 0 is the clear-weather fog. */
    public int weatherFog = 100;
    /** 2026-11-09 (session 1b): how thick the aerial haze over the distance is (its near veil and the far fade into the sky), percent. */
    public int distanceHaze = 100;
    public int sunGlow = 50;
    public int sunsetLight = 50;
    public int lightShafts = 50;
    public int moonlight = 50;
    public int aoStrength = 100;
    public int sunShading = 100;
    public int waterDepth = 100;
    public int waterReflections = 100;
    /** 2026-10-29: polished and metal blocks: 0 off, 1 the sun's and moon's highlights, 2 also their reflections (BlockReflectionMath). */
    public int blockReflections = 2;
    public int waterRipples = 100;
    public int waterRippleSpeed = 100;
    /** 2026-11-09 (session 2a): how close together the ripples are, percent (100 = the four octaves of water.glsl; 200 halves every wavelength). */
    public int waterRippleDensity = 100;
    /** 2026-11-09 (session 2b): how far one sees under water, percent (100 = underwater.glsl's extinction; 200 halves it). */
    public int underwaterVisibility = 100;
    /**
     * 2026-11-13 (session 20, the user after AstraLex: "수중에서의 빛 굴절"): sunlight focused by the rippled surface onto what lies under water,
     * seen from under the water or through it (caustics.glsl, CausticMath): percent, 0 = off.
     */
    public int caustics = 100;
    /**
     * 2026-11-13 (session 20, the user after AstraLex: "SSR ... 비 온 뒤 젖은 지면의 반사"): rain-wet ground without a PBR pack, darker with a
     * film of water and puddles that mirror the scene (wetground.glsl, WetGroundMath): percent, 0 = off.
     */
    public int wetGround = 100;
    /** 2026-10-21: how far plants and leaves sway in the wind (FoliageWind). */
    public int foliageWind = 100;
    /**
     * 2026-11-13 (session 20, the user after AstraLex: "바람에 흔들리는 식물(잔디, 꽃, 랜턴 등)"): hanging lanterns, chains and hanging plants
     * swing in the wind about what they hang from (FoliageMarker.HANGING, terrain.vsh hangOffset): percent, 0 = still.
     */
    public int hangingSway = 100;
    public boolean farClouds = true;
    /** 2026-11-09 (session 3): the far clouds' style (CloudMath.STYLE_VANILLA: vanilla's cell shape, STYLE_REALISTIC: cumulus and cirrus; session 11: STYLE_ANIME, cel-shaded pillows), the realistic clouds' coverage (percent, 100 = default) and quality (0..2 low, medium, high). */
    public int cloudStyle = 0;
    public int cloudCoverage = 100;
    public int cloudQuality = 1;
    /**
     * 2026-11-29 (the user: "fake cloud 토글 옵션을 넣어서 구현해줘. 기존 애니메이션 구름도 없애면 안돼"): the anime
     * style painted on the sky as a backdrop (PaintedClouds) instead of the marched anime clouds; off by default.
     */
    public boolean fakeClouds = false;
    /** 2026-11-09 (after session 3b): the realistic clouds' size (percent, 100 = default; scales each cloud and the gaps between them) and count (percent, 100 = default, half the clumps the weather would grow; 200 keeps them all, as in 3b). */
    public int cloudSize = 100;
    public int cloudCount = 100;
    /**
     * 2026-11-09 (session 5): the sun's and moon's shape (CelestialUniforms.SHAPE_SQUARE vanilla's squares, SHAPE_ROUND), where auroras
     * appear (AURORA_OFF, AURORA_END_ONLY, AURORA_NIGHT_AND_END: clear nights in the Overworld, strongest in cold biomes, and always in the
     * End) and their strength (percent, 100 = default).
     */
    public int celestialShape = 1;
    /**
     * 2026-11-11 (session 10 follow-up): the round sun's and moon's size (percent, 100 = default: WaterMath.SUN_ROUND_RADIUS and
     * MOON_ROUND_RADIUS; CelestialUniforms.SIZE_MIN..SIZE_MAX). The square shape keeps vanilla's sizes.
     */
    public int sunSize = 100;
    public int moonSize = 100;
    public int aurora = 2;
    public int auroraStrength = 100;
    /**
     * 2026-11-13 (shader roadmap session 19, after AstraLex's Nether and End): the Nether's heat haze (screen-space shimmer over lava and
     * through its hot air), the glow nether portals cast on what is around them, and the End's galaxy sky (a Milky Way band, nebulae and
     * stars); percent, 100 = default, 0 = off (DimensionUniforms).
     */
    public int netherHeatHaze = 100;
    public int portalGlow = 100;
    public int endGalaxy = 100;
    /**
     * 2026-11-23 (the user: the End's background like outer space, the Anime palette after two screenshots, the others after two more):
     * the End's sky (DimensionUniforms.END_SKY_*, endsky.glsl): Space (a near-black navy with a faint blue haze low down; the default),
     * Anime (a painted indigo-to-pink sky with a planet and a bright star) or vanilla's box. The palettes pick it (ColourPresets.endSkies);
     * a file saved before it takes its palette's (read), so no revision is needed.
     */
    public int endSky = DimensionUniforms.END_SKY_SPACE;
    /**
     * 2026-11-11 (session 12): the night sky's stars (vanilla's, StarMath): how many (percent of vanilla's 1500 tries), their size and
     * their brightness (percent, 100 = vanilla's exactly).
     */
    public int starCount = 100;
    public int starSize = 100;
    public int starBrightness = 100;
    /**
     * 2026-11-15 (session 25, the user: "사막에서는 밤하늘이 조금 더 어둡고 채도가 높았으면"): in a desert the night sky is darker and deeper
     * indigo-violet and the stars brighter (BiomeSkyMath): percent, 0 = off.
     */
    public int desertNight = 100;
    /**
     * 2026-11-17 (the user: "사막에서 하늘 색도 선택할 수 있게 빼고 비슷하게 교정시켜줘"): the desert night sky's colour (BiomeSkyMath: 0 Starlit
     * Violet, 1 Deep Indigo, 2 Moonlit Blue, 3 the palette's own).
     */
    public int desertNightColour = 0;
    /** 2026-11-15 (session 25, the user: "사막에서는 구름이 없게"): how much of the far clouds a desert clears (BiomeSkyMath): percent, 0 = off. */
    public int desertClouds = 100;
    /**
     * 2026-11-15 (session 25, the user: "천둥 날씨에서 사막에서는 모래폭풍, 눈 바이옴에서는 훨씬 강한 눈보라"): a thunderstorm over a desert is a
     * sandstorm (blowing sand, dusty air), over snow a blizzard (wind-driven snow, white-out) (StormMath): percent, 0 = off.
     */
    public int stormWeather = 100;
    /**
     * 2026-11-15 (session 25, the user: "눈과 모래 위를 걸으면 발자국이 남았다가 서서히 사라지게"): footprints in snow and sand that fade after a
     * while (Footprints, FootprintMath): percent of the default depth, 0 = off.
     */
    public int footprints = 100;
    /**
     * 2026-11-16 (session 25 follow-up, the user: "모래폭풍과 눈폭풍의 입자 굵기와 빈도를 조절할 수 있는 설정 ... 발자국 깊이와 유지 시간"): the
     * Experimental page (ExperimentalFeatures), each percent of its default: the sandstorm's grains' size and amount, the blizzard's flakes'
     * size and extra amount (StormMath.Tuning), the footprints' depth and how long they stay (FootprintMath).
     */
    public int sandstormGrainSize = 100;
    public int sandstormGrainAmount = 100;
    public int blizzardFlakeSize = 100;
    public int blizzardFlakeAmount = 100;
    public int footprintDepth = 100;
    public int footprintDuration = 100;
    /**
     * 2026-11-11 (session 13): the stars' shape: 0 vanilla's squares, 1 round soft points (StarMath.TYPE_ROUND); 2026-11-16 (session 12
     * follow-up): 2 the anime night, the composite's stars and Milky Way (StarMath.TYPE_ANIME, AnimeStarMath).
     */
    public int starType = 0;
    /**
     * 2026-11-09 (session 6): rain and snow drawn by the shader (thin streaks and small flakes in depth layers, none under roofs) in place
     * of vanilla's weather columns; off draws vanilla's exactly as before.
     */
    public boolean shaderWeather = true;
    /**
     * 2026-11-12 (session 14 follow-up, the user: "날씨와 구름에 오로라까지 하고 오로라는 물결무늬 줄여줘"): the shader weather and the far
     * clouds drawn at half resolution and brought up (VkPostProcess): much cheaper (an AMD iGPU at 1280x720: rain 10.5 -> 2.9 ms, realistic
     * clouds 17.3 -> 7.9), a little softer (thin rain streaks, pixel-type rain's edges). The aurora stays at full size: at half size its
     * banding could not be brought down (VkPostProcess.HALF_AURORA). Off by default; the Potato, Low and Medium presets turn it on.
     */
    public boolean halfResEffects = false;
    /**
     * 2026-11-11: the shader snow's and rain's look (ParticleEffect.SNOW, RAIN): the type (0 round, 1 pixel, 2 both), the size, the
     * amount and the brightness (percent, 100 = default; the amount replaced session 6's one density; the brightness multiplies the colour).
     */
    /**
     * 2026-11-16 (shader roadmap session 26, the user: "이동할 때 물결치는 효과" and "물에 들어갔다 나올 때 물이 흘러내리는 효과", Experimental >
     * Interaction): wakes behind and rings around what moves through the water (Wakes, WakeMath; drawn by the water reflections), and water
     * running down the lens after the camera comes out of the water (LensWater); each on / off and its strength (percent of the default).
     */
    public boolean waterWakes = true;
    public int waterWakeStrength = 100;
    public boolean lensWater = true;
    public int lensWaterStrength = 100;
    /**
     * 2026-11-23 (the user's Sunlit 1% lows, Experimental > Mod Compatibility): FTB Chunks' map tasks run under a time budget a tick
     * (net.vulkanmod.compat.FtbChunksTaskBudget) instead of up to 100 at once. Only with FTB Chunks; independent of the post-process.
     */
    public boolean ftbChunksTaskBudget = true;
    /**
     * 2026-11-21 (the user: "유성(별똥별) 옵션과 별빛이 불규칙하게 더 빛나는 (star scintillation) 옵션도 추가해줘. 실험적 기능에 넣어놔", Experimental >
     * Sky): the stars' twinkle (SkyEventMath, skyevents.glsl starTwinkle) and meteors (meteors), each on / off with its strength, and the
     * meteors' amount and brightness (percent of the default; an amount of 100 %: SkyEventMath.METEORS_A_MINUTE a minute).
     */
    public boolean starTwinkle = true;
    public int starTwinkleStrength = 100;
    public boolean meteors = true;
    public int meteorAmount = 100;
    public int meteorBrightness = 100;
    /**
     * 2026-11-22 (the user: "떨어지는 유성 궤적을 하늘에 맞게 약간 둥근 궤적을 그리게 하고, 베지어 곡선으로 속도 조절 가능하게 만들어줘. 지속시간도
     * 추가하고, 실험적 기능에 넣어줘", Experimental > Sky): how much a meteor's path bends toward the ground (percent; 0: straight), how long
     * it lasts (percent of its own life), and its speed's cubic bezier, x1 y1 x2 y2 in percent as CSS cubic-bezier (default ease-out).
     */
    public int meteorCurve = 100;
    public int meteorDuration = 100;
    public int meteorEaseX1 = 0;
    public int meteorEaseY1 = 0;
    public int meteorEaseX2 = 58;
    public int meteorEaseY2 = 100;
    /**
     * 2026-11-22 (the user: "구름을 더 아래까지 퍼트리고 다양한 높낮이로", Experimental > Clouds): the realistic and anime clouds' levels
     * (CloudLevelMath): the lowest clouds this many blocks below the layer's usual base, the highest this many above, and the share of that
     * range the levels use (percent; 0: every cloud on the usual base, as before).
     */
    public int cloudLevelLow = net.vulkanmod.visuals.render.CloudLevelMath.LOW_DEFAULT;
    public int cloudLevelHigh = net.vulkanmod.visuals.render.CloudLevelMath.HIGH_DEFAULT;
    public int cloudLevelSpread = net.vulkanmod.visuals.render.CloudLevelMath.SPREAD_DEFAULT;
    public int snowType = 0;
    public int snowSize = 100;
    public int snowAmount = 100;
    public int snowBrightness = 100;
    public int rainType = 0;
    public int rainSize = 100;
    public int rainAmount = 100;
    public int rainBrightness = 100;
    public boolean sunShadows = true;
    public boolean vanillaShadows = true;
    /** 2026-10-29: chunks around the camera the vanilla terrain casts sharp sun shadows in (ShadowMath.nearReach); 4 is the old 64 blocks. */
    public int shadowDistance = 4;
    /** 2026-10-29: mobs, players and items cast sun shadows (VkEntityShadows). */
    public boolean entityShadows = true;
    /**
     * 2026-11-13 (session 20, the user after AstraLex: "나뭇잎 등 오브젝트의 그림자가 부드럽게 퍼져"): shadows soften with the caster's height
     * above the ground (percentage-closer soft shadows in lighting.comp, SoftShadowMath): percent of the default spread, 0 = the sharp
     * shadows as before.
     */
    public int softShadows = 100;
    public int skyLightAmbient = 100;
    public boolean perPixelLight = true;
    public int lightColour = 70;
    /** 2026-10-28: the direct sunlight's colour temperature (ColourMath.sunLight): 100 is 4500 K, 0 the physical sky's white. */
    public int sunWarmth = 100;
    /** 2026-10-28: torch light's warm colour and its faster falloff (slot 31); 0 is vanilla's lightmap colour. */
    public int blockLightColour = 70;
    /** 2026-10-28: how much light sources' bright texels glow (lava, magma, glowstone...; slot 33 .x); 0 is vanilla's brightness. */
    public int blockGlow = 100;
    /** 2026-10-28: how much ores' specks glow (slot 33 .y); 2026-10-29 nether quartz ore only. 0 leaves it as any block. */
    public int oreGlow = 100;
    /**
     * 2026-11-24 (the user: "광원 가까이서만 빛이 과장되게 밝게 보이도록 만들어줘 ... 동적 조명 포함 모든 광원의 범위도 조정해줘"): how far block
     * light reaches (torches, lamps, the held light), percent: 100 is vanilla's; less falls off sooner and burns brighter right at the
     * source (palettelight.glsl). A palette setting (ColourPresets.LOOK_KEYS).
     */
    public int lightReach = 100;
    public boolean heldLight = true;
    /**
     * 2026-11-10 (shader roadmap session 9): LabPBR materials from the resource packs (PbrAtlas: their _n normal and _s specular maps;
     * without such a pack nothing changes): the normal maps' strength (percent, 100 = as the pack made them), smooth materials'
     * reflections, and the parallax (off: the textures stay flat).
     */
    public boolean pbr = true;
    public int pbrNormalStrength = 100;
    public boolean pbrReflections = true;
    public boolean pbrParallax = false;
    /** 0 off, 1..4 increasing quality: 2 is affordable on a mid-range GPU. */
    public int antiAliasing = 2;
    public boolean edgeCover = true;
    public boolean taa = true;
    /**
     * 2026-11-26 (the user: "디더 조정 옵션을 추가하고 더 강하게"): the random rounding into the 8-bit screen against banding in smooth
     * gradients (PostMath.DITHER_*): 0 off, 1 fine (half a step either way, as before), 2 strong (one step, triangular: no contour
     * left even in the flattest gradient, at the cost of a faint grain).
     */
    public int outputDither = net.vulkanmod.visuals.render.PostMath.DITHER_FINE;
    public boolean dhLods = true;
    public boolean dhShadows = true;
    /** FG design 7: frame generation (camera reprojection), off by default; applied through a swapchain update (FrameGen.beginFrame). */
    public boolean frameGeneration = false;
    /** FSR design 7: AMD FSR 3.1 frame generation, off by default; exclusive with frameGeneration (FsrSettings). */
    public boolean fsrFrameGeneration = false;
    /**
     * 2026-12-01 (FSR upscaling prototype): AMD FSR 3.1 upscaling, FsrUpscaleMath.Mode's ordinal (0 off, 1 Native AA, 2 Quality,
     * 3 Balanced, 4 Performance); off by default. It sets the world's render size itself (the Render Scale slider is not used while it
     * runs) and does not depend on the post-process. Not used while either frame generation runs.
     */
    public int fsrUpscaling = 0;
    /** FSR upscaling's sharpening (RCAS) in percent; 0 turns the sharpening pass off. */
    public int fsrSharpness = 50;
    /** Presented frames per real frame; 2 in phases 1 and 2 (not on the page yet). */
    public int frameGenerationFactor = 2;
    /**
     * 2026-11-10 (session 8): the shader colours (ShaderColours.Colour, 0xRRGGBB display colours, saved as numbers); each default is the
     * colour drawn before the pickers, so a file without them looks as it did. Not performance settings: the presets leave them alone.
     */
    /** 2026-11-10 (session 8): the colour palette the colours are on (ColourPresets.DEFAULT..HORROR) or ColourPresets.CUSTOM. */
    public int colourPreset = ColourPresets.DEFAULT;
    public int colourDaySky = Colour.DAY_SKY.defaultRgb();
    public int colourSunset = Colour.SUNSET.defaultRgb();
    public int colourSunrise = Colour.SUNRISE.defaultRgb();
    public int colourSunGlow = Colour.SUN_GLOW.defaultRgb();
    public int colourNightSky = Colour.NIGHT_SKY.defaultRgb();
    /** 2026-11-11 (session 12): the stars' colour. */
    public int colourStars = Colour.STARS.defaultRgb();
    public int colourFog = Colour.FOG.defaultRgb();
    public int colourOvercast = Colour.OVERCAST.defaultRgb();
    public int colourClouds = Colour.CLOUDS.defaultRgb();
    public int colourRain = Colour.RAIN.defaultRgb();
    public int colourSnow = Colour.SNOW.defaultRgb();
    /** Session 8 follow-up: direct sunlight and the shade's sky light on terrain. */
    public int colourSunlight = Colour.SUNLIGHT.defaultRgb();
    public int colourShadeLight = Colour.SHADE_LIGHT.defaultRgb();
    public int colourMoon = Colour.MOON.defaultRgb();
    public int colourBlockLight = Colour.BLOCK_LIGHT.defaultRgb();
    public int colourAuroraMain = Colour.AURORA_MAIN.defaultRgb();
    public int colourAuroraUpper = Colour.AURORA_UPPER.defaultRgb();
    public int colourAuroraLower = Colour.AURORA_LOWER.defaultRgb();
    public int colourAuroraEnd = Colour.AURORA_END.defaultRgb();
    public int colourWater = Colour.WATER.defaultRgb();
    public int colourUnderwater = Colour.UNDERWATER.defaultRgb();
    //2026-11-11 (shader roadmap session 13): the particle look groups (VanillaParticles.Group, ParticleLook): type (0 vanilla, 1 realistic),
    // size, amount and brightness in percent (100 = vanilla), and each group's colour (ParticleEffect.PARTICLE_*)
    public int particleSmokeType = 0;
    public int particleSmokeSize = 100;
    public int particleSmokeAmount = 100;
    public int particleSmokeBrightness = 100;
    public int particleFlamesType = 0;
    public int particleFlamesSize = 100;
    public int particleFlamesAmount = 100;
    public int particleFlamesBrightness = 100;
    public int particleEmbersType = 0;
    public int particleEmbersSize = 100;
    public int particleEmbersAmount = 100;
    public int particleEmbersBrightness = 100;
    public int particleDripsType = 0;
    public int particleDripsSize = 100;
    public int particleDripsAmount = 100;
    public int particleDripsBrightness = 100;
    public int particleMagicType = 0;
    public int particleMagicSize = 100;
    public int particleMagicAmount = 100;
    public int particleMagicBrightness = 100;
    public int particleAmbientType = 0;
    public int particleAmbientSize = 100;
    public int particleAmbientAmount = 100;
    public int particleAmbientBrightness = 100;
    public int particleCombatType = 0;
    public int particleCombatSize = 100;
    public int particleCombatAmount = 100;
    public int particleCombatBrightness = 100;
    public int colourParticleSmoke = Colour.PARTICLE_SMOKE.defaultRgb();
    public int colourParticleFlames = Colour.PARTICLE_FLAMES.defaultRgb();
    public int colourParticleEmbers = Colour.PARTICLE_EMBERS.defaultRgb();
    public int colourParticleDrips = Colour.PARTICLE_DRIPS.defaultRgb();
    public int colourParticleMagic = Colour.PARTICLE_MAGIC.defaultRgb();
    public int colourParticleAmbient = Colour.PARTICLE_AMBIENT.defaultRgb();
    public int colourParticleCombat = Colour.PARTICLE_COMBAT.defaultRgb();
    /** 2026-11-24: caves' and interiors' light (Colour.CAVE). */
    public int colourCave = Colour.CAVE.defaultRgb();
    public int revision = REVISION;
    public transient int lightDebug = 0;
    /** 2026-10-23 prototype (TerrainLightTarget): the terrain light for vanilla pixels; static, so it is neither saved nor an option (the pilot's set reaches it). */
    public static boolean terrainLight = true;
    /** FG design 7, pilot only: 0 normal, 1 warp check, 2 generated frames only, 3 holes and edges coloured. Static like terrainLight. */
    public static volatile int fgView = 0;
    /** Gate G1.2, pilot only: real frames go through the UI layer composite and nothing is generated (PauseRules "forced"). */
    public static boolean fgForcePause = false;
    /**
     * 2026-12-01 (FSR upscaling prototype), pilot only: FSR checks the upscaler's API use when its context is made under the pilot;
     * a measurement turns it off (set fsrUpscaleChecks false) to time what players run. Static like terrainLight.
     */
    public static boolean fsrUpscaleChecks = true;
    /**
     * 2026-12-01 (FSR upscaling), pilot only: levels added to FSR's texture LOD bias (FsrUpscaleMath.mipBias), to compare AMD's further
     * -1 or -0.5 against none in one run. Static like terrainLight.
     */
    public static float fsrMipBiasExtra = 0f;
    /**
     * 2026-12-02 (FSR upscaling, phase 2), pilot only: FSR's masks (FsrMasks, fsr_masks.comp): the reactive of what was drawn over the
     * translucent terrain (particles), of the shader weather overlay and of a translucent surface, and the composition of a translucent
     * surface. All 0 runs FSR as without masks. Static like terrainLight. Water's reactive 0.3: with the composition alone a
     * screen-aligned lattice stayed over the water at Performance (verify-runs fsr-masks-1), at 0.3 it faded.
     */
    public static float fsrReactiveOverdrawn = 0.8f, fsrReactiveWeather = 0.9f, fsrReactiveTranslucent = 0.3f, fsrCompositionTranslucent = 1f;
    /** 2026-12-02 (FSR upscaling), pilot only: FSR draws its debug view (its inputs and masks in panels) in place of the picture. */
    public static boolean fsrDebugView = false;
    /** 2026-12-02 (FSR upscaling, phase 4), pilot only: the moved entities' own motion vectors (FsrMotionCapture, FsrEntityMotion). */
    public static boolean fsrEntityMotion = true;
}
