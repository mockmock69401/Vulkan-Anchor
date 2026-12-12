package net.vulkanmod.visuals.render;

import net.vulkanmod.visuals.lod.LodClamp;
import net.vulkanmod.visuals.vk.LooseUniformWriter;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

/**
 * W4: the atmosphere's per-frame state. {@link #block} turns the frame into the seven vec4 of atmosphere.glsl's struct Atmosphere
 * (see its header for every component); {@link Values#write} puts them into the composite's slots, with the fixed slots 0, 1, 2
 * and 8; {@link Values#writeShafts} gives the clean shafts.comp the sun's screen position.
 *
 * <p>Composite (scene_copy.comp) slots owned here: 3 sun, 4 sunLight, 5 moonLight, 6 depth, 7 ambient, 9 glow, 25 fog (the struct
 * Atmosphere in field order); 26 vanilla's sky colour, 27 vanilla's fog colour (scene units) and 28 the star gate, for keeping vanilla's
 * stars (atmosphere.glsl vanillaStars); 29 (final fix R1, R2, boundary 3.2) x the look weight every exposure the composite adds is
 * blended toward 1 by (the sun-shading setting / 100, 0 with the post-processing off), y 1 when the camera is inside water (the frame's
 * camera fluid), z the overcast share and w the mode as if the atmosphere were drawn (the lighting's weather, night and no-sky
 * exposures follow them also when nothing is drawn); 30..34 reserved, written as 0. The reflection takes the same block through
 * {@link #writeBlock} and {@link #block}.
 *
 * <p>Final fix R1: with every setting that draws something (fog strength, sun glow, sunset light, light shafts, moonlight, far clouds)
 * at 0 the composite's block is ATMOSPHERE_NONE (vanilla's sky and no haze: B20); the reflection's own block ({@link #block}) stays
 * the drawn sky, which reflected rays need.
 *
 * <p>Every tuning value below is one constant. Settings: fog strength scales both hazes' density, fog height is the ground fog's
 * scale height, sun glow scales the glow, sunset light is the saturation of the low sun's colours (0 = neutral), moonlight scales
 * the moon's light in the sky, light shafts gates the screen-space shafts (the final pass applies its strength).
 */
public final class AtmosphereUniforms {
    // ---- composite slots ----
    public static final int INV_VANILLA_PROJ = 0, INV_LOD_PROJ = 1, INV_VIEW = 2, DEPTH_PARAMS = 8;
    /** The struct Atmosphere's ten vec4 in the composite, in field order (2026-11-10, session 8: 48..50 the colour tints). */
    public static final int[] COPY_SLOTS = {3, 4, 5, 6, 7, 9, 25, 48, 49, 50};
    /** rgb vanilla's sky colour and vanilla's fog colour at the camera, scene units, w 1 when known (for keeping vanilla's stars). */
    public static final int VANILLA_SKY = 26, VANILLA_FOG = 27;
    /** x the star weight (night() x (1 - rain)), y the strength of vanilla's sunrise/sunset fan (its sunrise colour's alpha, 0 without), zw 0. */
    public static final int STAR_GATE = 28;
    /** Final fix R1, R2: x the look weight, y 1 with the camera in water, z the overcast share, w the mode the exposures follow. */
    public static final int LOOK = 29;
    /** 2026-10-21: the border fog with no LODs drawn: x its start, y its end (horizontal blocks), z 1 when on, w 0. */
    public static final int BORDER = 30;
    /**
     * 2026-12-12 (the user, Prominence II: the terrain turned white well before the render distance): the border fog is vanilla's
     * terrain fog band, the last tenth of the render distance kept between BORDER_MIN and BORDER_MAX blocks (FogRenderer.setupFog),
     * full at its end. It started at three quarters of the render distance (64 blocks of a 256-block view going into the horizon's
     * fog colour).
     */
    public static final float BORDER_SHARE = 0.1f, BORDER_MIN = 4f, BORDER_MAX = 64f;
    /** Reserved composite slots, written as 0 (2026-10-28: 31 and 32 are LightingUniforms' block and moon light now). */
    public static final int RESERVED_FIRST = 34, RESERVED_LAST = 34;
    public static final int BLOCK_FLOATS = AtmosphereMath.Atmosphere.VEC4S * 4;

    // ---- the air (Java only; each is one tuning knob) ----
    /** Wavelengths (micrometres) standing for the red, green and blue primaries in the sky (as in Nishita et al. 1993 and Bruneton and Neyret 2008). */
    public static final double[] SKY_WAVELENGTHS = {0.68, 0.55, 0.44};
    /** Rayleigh optical depth of one air mass, times Hansen and Travis 1974's sea-level value. */
    public static final float RAYLEIGH_SCALE = 1.0f;
    /** Ozone's Chappuis band (vertical optical depth at about 300 Dobson units), absorbing red and green: the purple of twilight. */
    public static final float[] OZONE_DEPTH = {0.0098f, 0.0282f, 0.0013f};
    /**
     * The ozone absorption on the low sun's light is OZONE_SCALE times the real one. Tuning round 1 took 2 (more green taken: the
     * references' pink); 2026-10-24 (CTE2: "the sunset is only red", the user's pick v3) 1: with the green kept, the sky toward a setting
     * sun turns orange and gold instead of red and magenta.
     */
    public static final float OZONE_SCALE = 1.0f;
    /** Haze (aerosol) optical depth of one air mass in clear weather; full rain multiplies it by 1 + RAIN_HAZE. */
    public static final float HAZE_DEPTH = 0.03f, RAIN_HAZE = 3.0f;
    /** The sunlight scattered in the sky, scene units: sets the whole sky's brightness (noon zenith about 0.2, horizon about 0.65). */
    public static final float SKY_SUN = 0.85f;
    /**
     * Tuning round 2: the daytime sky's light is 1 + DAY_SKY_BOOST times brighter once the sun is above DAY_BOOST_HIGH, fading in
     * from DAY_BOOST_LOW (the sunset below it, which matches the references, keeps its brightness).
     */
    public static final float DAY_SKY_BOOST = 0.1f, DAY_BOOST_LOW = 0.25f, DAY_BOOST_HIGH = 0.5f;
    /** The sky's sunlight is reddened by SKY_REDDENING of the extinction along the sun's air mass, its dome light by AMBIENT_REDDENING. */
    public static final float SKY_REDDENING = AtmosphereMath.SKY_REDDENING, AMBIENT_REDDENING = 0.6f;
    /**
     * The isotropic sky dome (after Hillaire 2020's isotropic multiple-scattering idea), relative to the sky's sunlight: SKY_MULTI of
     * it in the blue of the Rayleigh depth raised to AMBIENT_BLUE (the multiply-scattered sky light), plus the twilight dome while the sun
     * is low: TWILIGHT_SKY times SKY_SUN, fading out by TWILIGHT_HEIGHT sun height, in the colour of twilightHue.
     * 2026-11-09 (session 1a, "the sunset is only red" / "the sunrise is grey"): the twilight dome was 1.2 of the sky's sunlight, uncoloured
     * (the column's warm white): it was 90% of the zenith at the SS2 sunset and the same cream in every direction, so the sky read grey-white;
     * with the sun on the horizon it took the ground's red, so the whole sky read maroon. It is now the upper air's own colour (the hue of
     * the light high in the column, scattered by Rayleigh's TWILIGHT_BLUE and filtered by the ozone it crossed: the blue of twilight, Hulburt
     * 1953, "Explanation of the brightness and color of the sky, particularly the twilight sky", JOSA 43), at a fixed brightness that lasts
     * until TWILIGHT_FADE_LOW sun height (civil twilight) instead of following the ground's dimming light.
     */
    public static final float SKY_MULTI = 0.2f, AMBIENT_BLUE = 0.5f, TWILIGHT_SKY = 0.15f, TWILIGHT_HEIGHT = 0.45f;
    public static final float TWILIGHT_BLUE = 1.3f, TWILIGHT_OZONE = 0.7f, TWILIGHT_FADE_LOW = -0.15f;
    /**
     * 2026-11-09 (session 1a): the low sun's reddening air mass is capped here (the Kasten and Young air mass is about 38 on the horizon): at
     * 38 the sky's sunlight was a pure red, and the references (Luxium, Complementary Reimagined, Fantasy) keep the sky of a sun on the
     * horizon burnt orange, about the colour of a sun 2.5 degrees up.
     */
    public static final float SUN_MAX_AIR_MASS = 20.0f;
    /**
     * 2026-11-09 (session 1a, the roadmap: "the sunrise cooler and brighter than the sunset"): the morning sky (the sun in the east) takes
     * MORNING_SATURATION of the low sun's reddening and MORNING_TWILIGHT times the twilight dome. The references draw both alike.
     */
    public static final float MORNING_SATURATION = 0.8f, MORNING_TWILIGHT = 1.15f;
    /** The moon's light relative to the sun's at the moonlight setting's 100. */
    public static final float MOON_SKY = 0.035f;
    /** Night-sky light (airglow, starlight): the dome's brightness on a moonless night, scene units. */
    public static final float[] NIGHT_SKY = {0.0015f, 0.0018f, 0.0027f};
    /** The sun's (moon's) light in the air fades in over this height (sine of elevation) range: twilight lasts until 0.1 below the horizon. */
    public static final float SUN_FADE_LOW = -0.1f, SUN_FADE_HIGH = 0.05f;
    /** The sun-side glow at the sun glow setting's 100, relative to the sky's sunlight (times the HG lobe, 45 at the sun). */
    public static final float GLOW_AMOUNT = 0.02f;
    /**
     * Tuning round 1: the low sun's colours (sky light, dome, glow, cloud tint) keep sunset light x SUNSET_SATURATION of their hue: the
     * player's 50 is the computed colour, the default 100 twice as saturated (the references' warm peach and pink).
     */
    public static final float SUNSET_SATURATION = 2.0f;
    /** Full rain keeps 1 - GLOW_RAIN_CUT of the glow. */
    public static final float GLOW_RAIN_CUT = 0.8f;
    /** Full rain: RAIN_GREY of the overcast grey, the light dimmed by RAIN_DARK; a thunderstorm dims by THUNDER_DARK more. */
    public static final float RAIN_GREY = 0.8f, RAIN_DARK = 0.52f, THUNDER_DARK = 0.35f;
    /** Full rain turns RAIN_DIFFUSE of the sky's sunlight into isotropic light (an overcast sky has no bright side toward the sun). */
    public static final float RAIN_DIFFUSE = 0.7f;
    /** Vanilla's sky colour tints the sky's hue by SKY_TINT of its ratio to vanilla's temperate sky (SKY_TINT_REFERENCE, display values). */
    public static final float SKY_TINT = 0.5f, SKY_TINT_MIN = 0.5f, SKY_TINT_MAX = 2.0f, SKY_TINT_FADE = 0.02f;
    public static final float[] SKY_TINT_REFERENCE = {121 / 255f, 167 / 255f, 1};

    // ---- haze ----
    /**
     * Blocks of view distance per air mass far away at fog strength and distance haze 100 (Atmosphere.ambient.w); near the camera
     * atmosphere.glsl's hazeMass adds the aerial veil on top (about 1.3 air masses at 200 blocks, 4.5 at 3000).
     */
    public static final float AIR_MASS_BLOCKS = 3000;
    /** Ground fog density per block at sea level at fog strength 100; full rain multiplies it by 1 + RAIN_FOG. */
    public static final float FOG_DENSITY = 0.001f, RAIN_FOG = 1.5f;
    /**
     * 2026-11-09 (session 1b, the roadmap: "morning valley fog"): in the morning (the sun in the east) the ground fog is MORNING_MIST times
     * thicker on top of its clear density, from dawn (sun height MIST_DAWN) until MIST_SUN_LOW, gone by MIST_SUN_HIGH. The low sun lights it
     * through fogColour (warm toward the sun, the sky's blue away from it). Vanilla's sun is already 20 degrees up (height 0.34) at time 500,
     * where Luxium and Complementary Reimagined fill the F3 river valley with a warm mist (SEUS keeps it clear); it is gone by about time 2300.
     */
    public static final float MORNING_MIST = 2.0f, MIST_DAWN = -0.2f, MIST_SUN_LOW = 0.35f, MIST_SUN_HIGH = 0.7f;
    /**
     * 2026-10-28 (the user: fog by the weather, as Oculus + Complementary Reimagined, whose rain hides a street's far end at any height):
     * the weather fog, a Gaussian distance fog on surfaces only (scene_copy.comp, BORDER .w), 1 / range in full rain at the weather fog
     * setting's 100% (exp(-(d/range)^2): 74% of a surface left at 50 blocks, 30% at 100), a thunderstorm 1 + WEATHER_FOG_THUNDER times
     * that. Not the
     * ground fog: that hugs the sea level, and raised it also filled the sky, which Complementary keeps a little darker in rain.
     */
    public static final float WEATHER_FOG_RAIN = 0.011f, WEATHER_FOG_THUNDER = 0.5f;
    /** Uniform haze density per block in vanilla's environmental fog (vanilla already fogs; only far LODs need it) and without sky light. */
    public static final float ENV_FOG_DENSITY = 0.005f, NO_SKY_FOG_DENSITY = 0.0007f;

    // ---- screen-space light shafts ----
    /** Shaft colour (luminance per unit of the shaft image) at noon and with the sun low, (1 - height)^2 in between. */
    public static final float SHAFT_NOON = 0.03f, SHAFT_LOW = 0.07f;
    /** The shafts fade in over this sun height above the horizon, and out over SHAFT_MARGIN screens beyond the edge. */
    public static final float SHAFT_HORIZON_FADE = 0.05f, SHAFT_MARGIN = 0.25f;
    /** Full rain keeps 1 - SHAFT_RAIN_CUT of the shafts, a thunderstorm a further 1 - SHAFT_THUNDER_CUT. */
    public static final float SHAFT_RAIN_CUT = 0.8f, SHAFT_THUNDER_CUT = 0.5f;

    // ---- 2026-11-22: moonbeams (the user: "moonlight light shafts too, like the first picture") ----
    // With the sun below the horizon the same screen-space shafts walk toward the moon: rays fanning out from the moon through whatever
    // stands in front of it. Tried first: the volumetric pass through the moon's cascades, which at night only laid an even grey veil
    // over the scene (2026-11-22 run mb-after1).
    /** Moonbeam colour (luminance per unit of the shaft image) at full moon with the moonlight setting at its default; ColourMath.MOON_LIGHT's hue. */
    public static final float MOON_SHAFT_AMOUNT = 2.5f;
    /**
     * 2026-11-23 (the user: the moonbeams twisted the night's colours, grey and washed out): their hue, luminance 1. ColourMath.MOON_LIGHT
     * (8000 K) is nearly white, and added over a navy night it greyed it; this is the blue of the moonlit night air, so the beams stay in
     * the night's hue. Linear RGB before normalising.
     */
    public static final float[] MOON_SHAFT_TINT = ColourMath.normalised(new float[]{0.55f, 0.85f, 1.9f});
    /**
     * The moonbeams' mask keeps sky luminance above AtmosphereMath.MOON_SHAFT_THRESHOLD (the moon's disc, WaterMath.MOON_DISC_LUMINANCE, and
     * the bright glow around it; not the night sky) within MOON_SHAFT_WINDOW screen heights of the moon (stars and aurora farther out cast none).
     */
    public static final float MOON_SHAFT_WINDOW = 0.4f;

    /**
     * One frame's atmosphere. block holds the struct Atmosphere (BLOCK_FLOATS floats); shafts and the sun's screen position (row 0 at
     * the top, 0..1 across the screen) are the screen-space shafts'; shaftColour is their colour with shafts applied.
     */
    public record Values(boolean lodValid, Matrix4f invVanillaProjection, Matrix4f invLodProjection, Matrix4f invView, float[] block,
                         float shafts, float[] shaftColour, float sunX, float sunY, float[] vanilla, float[] look, float[] border, boolean moonShafts,
                         float moonRadius) {
        /**
         * 0 by day .. 1 at night: the sun's light fading out from SUN_FADE_HIGH to SUN_FADE_LOW sun height. Also by the sun's height under
         * an environmental fog in a dimension with sky light (ATMOSPHERE_FOG); always 0 without sky light (ATMOSPHERE_NO_SKY) and without a
         * frame (ATMOSPHERE_NONE).
         */
        public float night() {
            return this.block[11];
        }

        /** The light-shaft colour at full strength (before the light-shafts setting), scene units per unit of the shaft image; (0, 0, 0) whenever shafts() is 0. */
        public float[] shaftLight() {
            return this.shafts > 0 ? this.shaftColour.clone() : new float[3];
        }

        /**
         * > 0 when the screen-space shafts run: the sun above the horizon and on or near the screen, the setting above 0; 2026-11-22: or at
         * night the moon (moonShafts; sunX, sunY are then the moon's screen position).
         */
        @Override
        public float shafts() {
            return this.shafts;
        }

        @Override
        public float[] block() {
            return this.block.clone();
        }

        @Override
        public float[] shaftColour() {
            return this.shaftColour.clone();
        }

        /** VANILLA_SKY, VANILLA_FOG, then STAR_GATE (three vec4). */
        @Override
        public float[] vanilla() {
            return this.vanilla.clone();
        }

        /** Slot LOOK: the look weight, the camera in water, the overcast share, the mode the exposures follow. */
        @Override
        public float[] look() {
            return this.look.clone();
        }

        /** 2026-11-10 (session 8): a picked colour's tint in the block is not 1 (VkPostProcess then runs postSceneCopy.TINTED). */
        public boolean tinted() {
            if (this.block[3] == AtmosphereMath.ATMOSPHERE_NONE) return false;
            for (int v = 0; v < 3; v++) {
                for (int i = 0; i < 3; i++) if (this.block[TINTS + v * 4 + i] != 1) return true;
            }
            return false;
        }

        /** The mode (AtmosphereMath.ATMOSPHERE_*). */
        public float mode() {
            return this.block[3];
        }

        /** The block as the shader's struct, for the Java mirror. */
        public AtmosphereMath.Atmosphere atmosphere() {
            return AtmosphereMath.Atmosphere.of(this.block);
        }

        /** The composite's slots 0, 1, 2, 8 (fixed meanings), the struct Atmosphere (COPY_SLOTS), VANILLA_SKY, VANILLA_FOG, STAR_GATE and the reserved slots as 0. */
        public void write(LooseUniformWriter w) {
            if (w.has(INV_VANILLA_PROJ)) w.putMat4(INV_VANILLA_PROJ, this.invVanillaProjection);
            if (w.has(INV_LOD_PROJ)) w.putMat4(INV_LOD_PROJ, this.invLodProjection);
            if (w.has(INV_VIEW)) w.putMat4(INV_VIEW, this.invView);
            if (w.has(DEPTH_PARAMS)) w.putVec4(DEPTH_PARAMS, LodClamp.CLAMP_THRESHOLD, this.lodValid ? 1 : 0, 0, 0);
            writeBlock(w, this.block, COPY_SLOTS);
            if (w.has(VANILLA_SKY)) w.putVec4(VANILLA_SKY, this.vanilla[0], this.vanilla[1], this.vanilla[2], this.vanilla[3]);
            if (w.has(VANILLA_FOG)) w.putVec4(VANILLA_FOG, this.vanilla[4], this.vanilla[5], this.vanilla[6], this.vanilla[7]);
            if (w.has(STAR_GATE)) w.putVec4(STAR_GATE, this.vanilla[8], this.vanilla[9], this.vanilla[10], this.vanilla[11]);
            if (w.has(LOOK)) w.putVec4(LOOK, this.look[0], this.look[1], this.look[2], this.look[3]);
            if (w.has(BORDER)) w.putVec4(BORDER, this.border[0], this.border[1], this.border[2], this.border.length > 3 ? this.border[3] : 0);
            for (int s = RESERVED_FIRST; s <= RESERVED_LAST; s++) if (w.has(s)) w.putVec4(s, 0, 0, 0, 0);
        }

        /**
         * shafts.comp's location 0: xy the light's screen position (row 0 at the top); for the moon z the mask's threshold and w its window
         * radius in screen heights (0, 0: the sun's AtmosphereMath.SHAFT_THRESHOLD, no window).
         */
        public void writeShafts(LooseUniformWriter w) {
            if (this.moonShafts) w.putVec4(0, this.sunX, this.sunY, this.moonRadius, MOON_SHAFT_WINDOW);
            else w.putVec4(0, this.sunX, this.sunY, 0, 0);
        }
    }

    private AtmosphereUniforms() {
    }

    /** The border fog's slot (BORDER): on in the sky mode with no LODs drawn and a known render distance (blocks). */
    public static float[] border(boolean lodValid, float mode, float renderDistance) {
        return border(lodValid, mode, renderDistance, 0);
    }

    /** The BORDER slot: the border fog, and in .w the weather fog's density (weatherFog). */
    public static float[] border(boolean lodValid, float mode, float renderDistance, float weatherFog) {
        boolean on = !lodValid && mode == AtmosphereMath.ATMOSPHERE_SKY && renderDistance > 0 && Float.isFinite(renderDistance);
        if (!on) return new float[]{0, 0, 0, weatherFog};
        float band = Math.max(BORDER_MIN, Math.min(BORDER_MAX, renderDistance * BORDER_SHARE));
        return new float[]{Math.max(0, renderDistance - band), renderDistance, 1, weatherFog};
    }

    public static boolean active(AtmosphereFrame frame, long serial, boolean hasSky) {
        return frame != null && frame.serial() == serial && hasSky;
    }

    public static Values compute(PostProcessSettings settings, AtmosphereFrame frame, long serial, boolean hasSky, boolean lodSizeMatches) {
        return compute(settings, frame, serial, hasSky, lodSizeMatches, 0);
    }

    /**
     * 2026-11-22: moonStrength is MoonShadowMath.strength (the moonlight setting and the moon's phase; 0: no moonbeams). With the sun
     * below the horizon and the moon on or near the screen the screen-space shafts walk toward the moon instead.
     */
    public static Values compute(PostProcessSettings settings, AtmosphereFrame frame, long serial, boolean hasSky, boolean lodSizeMatches,
                                 float moonStrength) {
        if (frame == null || frame.serial() != serial) {
            return new Values(false, new Matrix4f(), new Matrix4f(), new Matrix4f(), new float[BLOCK_FLOATS], 0, new float[3], 0.5f, 0.5f, new float[12],
                    new float[4], new float[3], false, 0);
        }
        float[] block = block(settings, frame, hasSky);
        float[] look = look(settings, frame, block);
        if (drawsNothing(settings)) block = none(block);
        float[] screen = sunScreen(frame);
        float shafts = shafts(settings, frame, block, screen);
        float[] colour = new float[3];
        boolean moon = false;
        float moonRadius = 0;
        if (shafts > 0) {
            float h = sunDirection(frame).y;
            float[] tint = ColourMath.sunLight(h);
            float low = (1 - clamp01(h)) * (1 - clamp01(h));
            float amount = (SHAFT_NOON + (SHAFT_LOW - SHAFT_NOON) * low) * shafts;
            for (int i = 0; i < 3; i++) colour[i] = Math.max(0, tint[i] * amount);
        } else if (moonStrength > 0 && Float.isFinite(moonStrength)) {
            float[] moonScreen = lightScreen(frame, new Vector3f(sunDirection(frame)).negate());
            float m = moonShafts(settings, frame, block, moonScreen);
            float amount = MOON_SHAFT_AMOUNT * Math.min(moonStrength, 1) / MoonShadowMath.MOON_SHADOW * m;
            if (amount > 0) {
                shafts = m;
                screen = moonScreen;
                moon = true;
                moonRadius = moonScreenRadius(settings, frame.invVanillaProjection());
                for (int i = 0; i < 3; i++) colour[i] = Math.max(0, MOON_SHAFT_TINT[i] * amount);
            }
        }
        boolean lodValid = lodSizeMatches && frame.lodDrawn();
        return new Values(lodValid, frame.invVanillaProjection(), frame.invLodProjection(), frame.invModelView(), block,
                shafts, colour, screen[0], screen[1], vanillaColours(frame, block), look, border(lodValid, block[3], frame.skyFogEnd(),
                block[3] == AtmosphereMath.ATMOSPHERE_SKY ? weatherFog(frame.rain(), frame.thunder(), settings.weatherFog()) : 0), moon, moonRadius);
    }

    /** 2026-10-28: the weather fog's 1 / range per block (BORDER .w): WEATHER_FOG_RAIN x rain x the setting, thunder adding its share. */
    public static float weatherFog(float rain, float thunder, float setting) {
        return WEATHER_FOG_RAIN * clamp01(rain) * Math.max(0, finite(setting)) * (1 + WEATHER_FOG_THUNDER * clamp01(thunder));
    }

    /** Final fix R1: true when every setting that makes the atmosphere draw something is 0 (the composite then keeps vanilla's sky). */
    public static boolean drawsNothing(PostProcessSettings s) {
        return s != null && !(s.fogStrength() > 0) && !(s.sunGlow() > 0) && !(s.sunsetLight() > 0) && !(s.lightShafts() > 0)
                && !(s.moonlight() > 0) && !s.farClouds();
    }

    /** ATMOSPHERE_NONE, keeping the sun's direction and night() (block() of the drawn atmosphere in). */
    static float[] none(float[] drawn) {
        float[] b = new float[BLOCK_FLOATS];
        b[0] = drawn[0];
        b[1] = drawn[1];
        b[2] = drawn[2];
        b[3] = AtmosphereMath.ATMOSPHERE_NONE;
        b[11] = drawn[11];
        noTints(b);
        return b;
    }

    /**
     * Slot LOOK for a frame: the look weight (sun shading, 0 with the post-processing off), the camera in water, and the drawn block's
     * overcast share (ATMOSPHERE_SKY only) and mode, which the composite's exposures follow whether or not the atmosphere is drawn.
     */
    static float[] look(PostProcessSettings s, AtmosphereFrame f, float[] drawn) {
        float weight = s != null && s.enabled() ? clamp01(s.sunShading()) : 0;
        float overcast = drawn[3] == AtmosphereMath.ATMOSPHERE_SKY ? drawn[7] : 0;
        return new float[]{weight, f.cameraInWater() ? 1 : 0, overcast, drawn[3]};
    }

    /**
     * VANILLA_SKY, VANILLA_FOG and STAR_GATE for a frame: vanilla's sky colour (w 1 when known) and fog colour (w 1) in scene units, the
     * star weight (night() x (1 - rain), only in ATMOSPHERE_SKY) and the fan's strength (vanilla's sunrise colour alpha).
     */
    static float[] vanillaColours(AtmosphereFrame f, float[] block) {
        float[] v = new float[12];
        if (block[3] == AtmosphereMath.ATMOSPHERE_SKY) {
            v[8] = clamp01(block[11] * (1 - clamp01(f.rain())));
            //2026-11-15 (session 25): a desert's stars are brighter (BiomeSky; atmosphere.glsl caps the weight at STAR_GATE_MAX)
            v[8] *= BiomeSky.starBoost();
            float[] sunrise = f.sunrise();
            v[9] = sunrise != null && sunrise.length >= 4 ? clamp01(sunrise[3]) : 0;
            //2026-11-17: a desert's Milky Way over the Vanilla and Round star types, and how far it turns lavender (BiomeSky; 0 elsewhere)
            v[10] = BiomeSky.band();
            v[11] = BiomeSky.lavender();
        }
        float[] sky = f.skyColour();
        if (sky != null && sky.length >= 3) {
            for (int i = 0; i < 3; i++) v[i] = vanillaToScene(sky[i]);
            v[3] = 1;
        }
        v[4] = vanillaToScene(f.fogRed());
        v[5] = vanillaToScene(f.fogGreen());
        v[6] = vanillaToScene(f.fogBlue());
        v[7] = 1;
        return v;
    }

    /** The block's seven vec4 into the given slots (one per vec4, in field order); slots the shader does not declare are skipped. W6 calls it for the reflection. */
    public static void writeBlock(LooseUniformWriter w, float[] block, int... slots) {
        for (int i = 0; i < Math.min(slots.length, AtmosphereMath.Atmosphere.VEC4S); i++) {
            if (w.has(slots[i])) w.putVec4(slots[i], block[i * 4], block[i * 4 + 1], block[i * 4 + 2], block[i * 4 + 3]);
        }
    }

    /**
     * The struct Atmosphere for a frame (BLOCK_FLOATS floats, finite): ATMOSPHERE_NONE without settings or frame, ATMOSPHERE_FOG when
     * vanilla's environmental fog covers everything, ATMOSPHERE_NO_SKY without sky light, else ATMOSPHERE_SKY. Public for the reflection
     * (W6), which receives the frame and settings but not this class's Values.
     */
    public static float[] block(PostProcessSettings s, AtmosphereFrame f, boolean hasSky) {
        float[] b = new float[BLOCK_FLOATS];
        noTints(b);
        if (s == null || f == null) return b;
        Vector3f sun = sunDirection(f);
        b[0] = sun.x;
        b[1] = sun.y;
        b[2] = sun.z;
        float fogStrength = Math.max(0, finite(s.fogStrength()));
        float dayFade = AtmosphereMath.smoothstep(SUN_FADE_LOW, SUN_FADE_HIGH, sun.y);
        if (f.fogCoversAllRendering() || !hasSky) {
            boolean env = f.fogCoversAllRendering();
            b[3] = env ? AtmosphereMath.ATMOSPHERE_FOG : AtmosphereMath.ATMOSPHERE_NO_SKY;
            b[4] = vanillaToScene(f.fogRed());
            b[5] = vanillaToScene(f.fogGreen());
            b[6] = vanillaToScene(f.fogBlue());
            b[11] = hasSky ? 1 - dayFade : 0;
            b[24] = (env ? ENV_FOG_DENSITY : NO_SKY_FOG_DENSITY) * fogStrength;
            return b;
        }
        b[3] = AtmosphereMath.ATMOSPHERE_SKY;
        float rain = clamp01(f.rain()), thunder = clamp01(f.thunder());
        //2026-11-09: 0 with the sun in the west (evening) .. 1 in the east (morning)
        float morning = morning(sun.x);
        float sunset = clamp01(s.sunsetLight()) * SUNSET_SATURATION * (1 + (MORNING_SATURATION - 1) * morning), moonlight = clamp01(s.moonlight()), glow = Math.max(0, finite(s.sunGlow()));
        float[] tauR = rayleighDepths();
        float tauM = HAZE_DEPTH * (1 + RAIN_HAZE * rain);
        float ms = Math.min(AtmosphereMath.airMass(Math.max(sun.y, 0)), SUN_MAX_AIR_MASS), mm = Math.min(AtmosphereMath.airMass(Math.max(-sun.y, 0)), SUN_MAX_AIR_MASS);
        //The moon's light fades in as the sun's fades out (none in the sky while the sun is up)
        float moonFade = 1 - dayFade;
        float[] ts = transmittance(tauR, tauM, SKY_REDDENING, ms, sunset), ta = transmittance(tauR, tauM, AMBIENT_REDDENING, ms, sunset);
        float[] th = twilightHue(tauR, tauM, ms, sunset);
        float[] tm = transmittance(tauR, tauM, SKY_REDDENING, mm, sunset), tam = transmittance(tauR, tauM, AMBIENT_REDDENING, mm, sunset);
        float[] tint = skyTint(f.skyColour());
        float dim = (1 - RAIN_DARK * rain) * (1 - THUNDER_DARK * thunder);
        float sunAmount = SKY_SUN * dayFade * (1 + DAY_SKY_BOOST * AtmosphereMath.smoothstep(DAY_BOOST_LOW, DAY_BOOST_HIGH, sun.y)), moonAmount = SKY_SUN * MOON_SKY * moonlight * moonFade;
        float twilightAmount = SKY_SUN * AtmosphereMath.smoothstep(TWILIGHT_FADE_LOW, 0, sun.y) * (1 + (MORNING_TWILIGHT - 1) * morning);
        float glowWeather = (1 - GLOW_RAIN_CUT * rain) * (1 - THUNDER_DARK * thunder);
        float diffuse = RAIN_DIFFUSE * rain;
        float twilight = TWILIGHT_SKY * (1 - AtmosphereMath.smoothstep(0, TWILIGHT_HEIGHT, sun.y));
        float[] blue = ambientBlue(tauR);
        //2026-11-10 (session 8): the picked colours' tints (ShaderColours; exactly 1 at the defaults, so every product below is unchanged)
        ShaderColours colours = s.colours();
        float[] sunTint = sunTint(colours, sun.y, morning), lowTint = lowTint(colours, morning);
        float[] nightTint = colours.tint(ShaderColours.Colour.NIGHT_SKY), glowTint = colours.tint(ShaderColours.Colour.SUN_GLOW);
        //Session 25: this frame's sandstorm and blizzard (BiomeSky x the thunder; 0 without one)
        float sand = BiomeSky.sand(thunder), blizzard = BiomeSky.blizzard(thunder);
        //2026-11-15 (session 25): in a desert the night sky is darker and deeper (BiomeSky; exactly 1 elsewhere)
        //2026-11-17: in the desert night's own colour (BiomeSkyMath.nightTint), at the palette's night brightness
        float[] desertNight = BiomeSky.nightTint(new float[]{NIGHT_SKY[0] * nightTint[0], NIGHT_SKY[1] * nightTint[1], NIGHT_SKY[2] * nightTint[2]});
        nightTint = new float[]{nightTint[0] * desertNight[0], nightTint[1] * desertNight[1], nightTint[2] * desertNight[2]};
        for (int i = 0; i < 3; i++) {
            float sunLight = sunAmount * ts[i] * tint[i] * dim * sunTint[i], moonLight = moonAmount * tm[i] * tint[i] * dim * nightTint[i];
            b[4 + i] = sunLight * (1 - diffuse);
            b[8 + i] = moonLight * (1 - diffuse);
            b[12 + i] = tauR[i];
            float dome = sunAmount * ta[i] * SKY_MULTI * blue[i] * sunTint[i] + twilightAmount * th[i] * twilight * lowTint[i]
                    + moonAmount * tam[i] * SKY_MULTI * blue[i] * nightTint[i];
            b[16 + i] = (dome * tint[i] + NIGHT_SKY[i] * nightTint[i]) * dim + (sunLight + moonLight) * diffuse;
            b[20 + i] = sunAmount * GLOW_AMOUNT * glow * ts[i] * glowWeather * sunTint[i] * glowTint[i] * (1 - StormMath.cover(sand, blizzard));
        }
        float[] fogTint = colours.tint(ShaderColours.Colour.FOG), overcastTint = colours.tint(ShaderColours.Colour.OVERCAST);
        //2026-11-15 (session 25): a thunderstorm over a desert is a sandstorm, over snow a blizzard (BiomeSky, StormMath: exactly 1 and no
        // extra fog without one): dustier or whiter, denser air
        float[] stormTint = StormMath.tint(sand, blizzard);
        float[] moonTint = colours.tint(ShaderColours.Colour.MOON);
        for (int i = 0; i < 3; i++) {
            b[TINTS + i] = fogTint[i] * stormTint[i];
            b[TINTS + 4 + i] = overcastTint[i] * stormTint[i];
            b[TINTS + 8 + i] = moonTint[i];
        }
        //Session 25: a sandstorm or a blizzard hides the sun: the overcast share rises to its cover (no discs, no glints; the reflections
        // show the storm's overcast)
        float cover = StormMath.cover(sand, blizzard);
        b[7] = clamp01(Math.max(RAIN_GREY * Math.max(rain, thunder), cover));
        b[11] = 1 - dayFade;
        b[15] = tauM;
        //2026-11-09 (session 1b): the distance haze setting scales the aerial haze only (its near veil and the far fade), not the ground fog
        b[19] = fogStrength * Math.max(0, finite(s.distanceHaze())) / AIR_MASS_BLOCKS * StormMath.haze(sand, blizzard);
        //2026-11-17: a desert night's moon glows softer and wider (BiomeSky: exactly 1 elsewhere)
        b[23] = GLOW_AMOUNT * glow * (1 - GLOW_RAIN_CUT * rain) * (1 - cover) * BiomeSky.moonGlow();
        float fogHeight = Math.max(PostProcessSettings.FOG_HEIGHT_MIN, finite(s.fogHeight()));
        float mist = morning * AtmosphereMath.smoothstep(MIST_DAWN, 0, sun.y) * (1 - AtmosphereMath.smoothstep(MIST_SUN_LOW, MIST_SUN_HIGH, sun.y));
        b[24] = FOG_DENSITY * fogStrength * (1 + RAIN_FOG * rain + MORNING_MIST * mist) * StormMath.fog(sand, blizzard);
        b[25] = 1 / fogHeight;
        b[26] = Math.max(0, finite(f.cameraY()) - finite(f.seaLevel()));
        //The sun's reddening air mass (the sunset light setting scales it, as transmittance does): atmosphere.glsl's airlight lifts it for
        // light scattered high in the air (2026-11-09: at every sun height; it was only below sun height 0.18, so the SS2 zenith took the
        // ground's reddened light) and deepens it in its low haze band (LOW_REDDENING)
        b[27] = sunset * ms;
        return b;
    }

    /** 2026-11-10 (session 8): the first float of the tints in the block (the struct's fogTint, overcastTint, moonTint). */
    public static final int TINTS = AtmosphereMath.Atmosphere.TINTS * 4;

    /** The three tints at their default (1, 1, 1, 0): the modes without a sky, and no frame, never read them, but they stay defined. */
    static void noTints(float[] b) {
        for (int v = 0; v < 3; v++) {
            for (int i = 0; i < 3; i++) b[TINTS + v * 4 + i] = 1;
        }
    }

    /**
     * 2026-11-10 (session 8): the picked sky colours' tint on the sky's sunlight at sun height sunHeight: the day sky's while the sun is high,
     * the low sun's (lowTint) while it is low, over the low haze band's range (AtmosphereMath.LOW_SUN_LOW .. LOW_SUN_HIGH). Exactly 1 with
     * both at their defaults. Also the far clouds' (vanilla shape) sunlit tint.
     */
    public static float[] sunTint(ShaderColours colours, float sunHeight, float morning) {
        float low = 1 - AtmosphereMath.smoothstep(AtmosphereMath.LOW_SUN_LOW, AtmosphereMath.LOW_SUN_HIGH, sunHeight);
        return ShaderColours.mix(colours.tint(ShaderColours.Colour.DAY_SKY), lowTint(colours, morning), low);
    }

    /** 2026-11-10 (session 8): the low sun's tint: the sunset's with the sun in the west, the sunrise's in the east (morning 0..1). */
    public static float[] lowTint(ShaderColours colours, float morning) {
        return ShaderColours.mix(colours.tint(ShaderColours.Colour.SUNSET), colours.tint(ShaderColours.Colour.SUNRISE), morning);
    }

    /** 0 with the sun in the west (evening) .. 1 in the east (morning), as block() takes it. */
    public static float morning(float sunX) {
        return AtmosphereMath.smoothstep(-0.1f, 0.1f, sunX);
    }

    /** The dome's blue: the Rayleigh depth raised to AMBIENT_BLUE, luminance 1. */
    static float[] ambientBlue(float[] tauR) {
        float[] c = new float[3];
        for (int i = 0; i < 3; i++) c[i] = (float) Math.pow(tauR[i], AMBIENT_BLUE);
        return ColourMath.normalised(c);
    }

    /** Rayleigh optical depth of one air mass at SKY_WAVELENGTHS (Hansen and Travis 1974, PostMath.rayleighDepth) times RAYLEIGH_SCALE. */
    static float[] rayleighDepths() {
        float[] t = new float[3];
        for (int i = 0; i < 3; i++) t[i] = RAYLEIGH_SCALE * PostMath.rayleighDepth(SKY_WAVELENGTHS[i]);
        return t;
    }

    /**
     * Light through `fraction` of the extinction (Rayleigh plus haze) and the ozone absorption along `mass` air masses, its hue saturated by
     * `saturation` times its air's optical depths (the sunset light setting: 0 neutral, 1 the computed colour), the ozone's by up to 1.
     * 2026-10-24: scaling the depths, not the hue's distance from grey, keeps every channel above 0 and lets atmosphere.glsl undo the
     * reddening by the same scaled depth (Atmosphere.fog.w). 2026-11-09 (session 1a): its brightness is the computed colour's averaged over
     * the air column (colMean), not at the ground: atmosphere.glsl's airlight lifts the reddening for the light scattered high in the air,
     * and a deeper reddening kept at the ground's brightness came back that many times too bright up there.
     */
    static float[] transmittance(float[] tauR, float tauM, float fraction, float mass, float saturation) {
        float[] s = new float[3], d = new float[3], e = new float[3];
        float ozoneShare = Math.min(saturation, 1);
        for (int i = 0; i < 3; i++) {
            float air = fraction * (tauR[i] + tauM) * mass, ozone = OZONE_SCALE * OZONE_DEPTH[i] * mass;
            float filtered = (float) Math.exp(-ozoneShare * ozone);
            s[i] = (float) Math.exp(-saturation * air) * filtered;
            d[i] = colMean(air) * (float) Math.exp(-ozone);
            e[i] = colMean(saturation * air) * filtered;
        }
        float ld = PostMath.luminance(d[0], d[1], d[2]), le = PostMath.luminance(e[0], e[1], e[2]);
        float k = le > 0 ? ld / le : 0;
        for (int i = 0; i < 3; i++) s[i] *= k;
        return s;
    }

    /** The mean of exp(-depth h) over h in 0..1, (1 - exp(-depth)) / depth: the density-weighted light of an exponential air column. */
    static float colMean(float d) {
        return d > 0.0001f ? (1 - (float) Math.exp(-d)) / d : 1 - 0.5f * d;
    }

    /**
     * 2026-11-09 (session 1a): the twilight dome's colour: the sunlight averaged over the air column (colMean of the dome's reddening),
     * scattered with Rayleigh's depth raised to TWILIGHT_BLUE, at luminance 1, then dimmed by TWILIGHT_OZONE of the ozone along `mass`
     * (ozone absorbs: it takes red and green out, it does not move them into blue).
     */
    static float[] twilightHue(float[] tauR, float tauM, float mass, float saturation) {
        float[] c = new float[3];
        for (int i = 0; i < 3; i++) c[i] = colMean(saturation * AMBIENT_REDDENING * (tauR[i] + tauM) * mass) * (float) Math.pow(tauR[i], TWILIGHT_BLUE);
        c = ColourMath.normalised(c);
        for (int i = 0; i < 3; i++) c[i] *= (float) Math.exp(-TWILIGHT_OZONE * OZONE_DEPTH[i] * mass);
        return c;
    }

    /** The sky's sunlight colour at a sun height, luminance 1, its colour kept by the sunset light setting (the far clouds' lit tint). */
    static float[] sunTint(float sunHeight, float sunsetLight) {
        float[] tauR = rayleighDepths();
        return ColourMath.normalised(transmittance(tauR, HAZE_DEPTH, SKY_REDDENING, AtmosphereMath.airMass(Math.max(sunHeight, 0)), clamp01(sunsetLight) * SUNSET_SATURATION));
    }

    /** Vanilla's sky colour (display values) as a hue tint of luminance 1 relative to its temperate sky; white when there is none or it is dark. */
    static float[] skyTint(float[] vanillaSky) {
        if (vanillaSky == null || vanillaSky.length < 3) return new float[]{1, 1, 1};
        float[] lin = new float[3], ref = new float[3];
        for (int i = 0; i < 3; i++) {
            lin[i] = vanillaToScene(vanillaSky[i]);
            ref[i] = vanillaToScene(SKY_TINT_REFERENCE[i]);
        }
        float l = PostMath.luminance(lin[0], lin[1], lin[2]), lr = PostMath.luminance(ref[0], ref[1], ref[2]);
        float weight = SKY_TINT * AtmosphereMath.smoothstep(0, SKY_TINT_FADE, l);
        if (!(weight > 0)) return new float[]{1, 1, 1};
        float[] t = new float[3];
        for (int i = 0; i < 3; i++) {
            float ratio = AtmosphereMath.clamp((lin[i] / l) / (ref[i] / lr), SKY_TINT_MIN, SKY_TINT_MAX);
            t[i] = 1 + (ratio - 1) * weight;
        }
        return ColourMath.normalised(t);
    }

    static Vector3f sunDirection(AtmosphereFrame f) {
        Vector3f sun = SunMath.sunDirection(finite(f.timeOfDay()));
        return sun.lengthSquared() > 0 ? sun.normalize() : new Vector3f(0, 1, 0);
    }

    /** The sun's screen position (x right, y down from the top, 0..1 across the screen); far off screen (-10) when it is behind the camera. */
    static float[] sunScreen(AtmosphereFrame f) {
        return lightScreen(f, sunDirection(f));
    }

    /** A direction's screen position (x right, y down from the top, 0..1 across the screen); far off screen (-10) when it is behind the camera. */
    static float[] lightScreen(AtmosphereFrame f, Vector3f sun) {
        if (f.viewProjection() == null) return new float[]{-10, -10};
        Vector4f clip = f.viewProjection().transform(new Vector4f(sun.x, sun.y, sun.z, 0));
        if (!(clip.w > 1e-6f) || !Float.isFinite(clip.x) || !Float.isFinite(clip.y)) return new float[]{-10, -10};
        float x = 0.5f + 0.5f * clip.x / clip.w, y = 0.5f - 0.5f * clip.y / clip.w;
        return new float[]{AtmosphereMath.clamp(x, -10, 10), AtmosphereMath.clamp(y, -10, 10)};
    }

    /** How strongly the screen-space shafts run (0 = not at all): sun above the horizon, on or within SHAFT_MARGIN of the screen, setting above 0, sky mode. */
    static float shafts(PostProcessSettings s, AtmosphereFrame f, float[] block, float[] screen) {
        if (s == null || !s.enabled() || !(s.lightShafts() > 0) || block[3] != AtmosphereMath.ATMOSPHERE_SKY) return 0;
        float h = sunDirection(f).y;
        float height = AtmosphereMath.smoothstep(0, SHAFT_HORIZON_FADE, h);
        if (!(h > 0) || !(height > 0)) return 0;
        float out = Math.max(Math.max(-screen[0], screen[0] - 1), Math.max(-screen[1], screen[1] - 1));
        float edge = 1 - AtmosphereMath.smoothstep(0, SHAFT_MARGIN, Math.max(out, 0));
        float weather = (1 - SHAFT_RAIN_CUT * clamp01(f.rain())) * (1 - SHAFT_THUNDER_CUT * clamp01(f.thunder()));
        float v = height * edge * weather;
        return v > 0 && Float.isFinite(v) ? v : 0;
    }

    /**
     * 2026-11-22: how strongly the moonbeams run (0 = not at all): the sun below the horizon, the moon above it (faded in over
     * SHAFT_HORIZON_FADE) and on or within SHAFT_MARGIN of the screen (screen: its position), the setting above 0, sky mode; thinner in
     * rain as the sun's. The moon's phase and the moonlight setting scale the colour (compute), not this.
     */
    /**
     * 2026-11-24: the moon's radius on screen in screen heights (shafts.comp clears the moonbeams over it): the round moon's radius at its
     * size (WaterMath.MOON_ROUND_RADIUS) or the square's half diagonal, tangents of the angle, scaled by the projection's focal length.
     */
    static float moonScreenRadius(PostProcessSettings s, Matrix4f invProjection) {
        boolean round = s != null && s.celestialShape() == CelestialUniforms.SHAPE_ROUND;
        float size = s != null && s.moonSize() > 0 ? s.moonSize() : 1;
        float extent = round ? WaterMath.MOON_ROUND_RADIUS * size : WaterMath.MOON_HALF_SIZE * (float) Math.sqrt(2);
        float focal = invProjection == null ? 0 : new Matrix4f(invProjection).invert().m11();
        float r = extent * Math.abs(focal) / 2;
        return Float.isFinite(r) && r > 0 ? r : 0.02f;
    }

    static float moonShafts(PostProcessSettings s, AtmosphereFrame f, float[] block, float[] screen) {
        if (s == null || !s.enabled() || !(s.lightShafts() > 0) || block[3] != AtmosphereMath.ATMOSPHERE_SKY) return 0;
        float h = -sunDirection(f).y;
        float height = AtmosphereMath.smoothstep(0, SHAFT_HORIZON_FADE, h);
        if (!(h > 0) || !(height > 0)) return 0;
        float out = Math.max(Math.max(-screen[0], screen[0] - 1), Math.max(-screen[1], screen[1] - 1));
        float edge = 1 - AtmosphereMath.smoothstep(0, SHAFT_MARGIN, Math.max(out, 0));
        float weather = (1 - SHAFT_RAIN_CUT * clamp01(f.rain())) * (1 - SHAFT_THUNDER_CUT * clamp01(f.thunder()));
        float v = height * edge * weather;
        return v > 0 && Float.isFinite(v) ? v : 0;
    }

    /** A vanilla colour component (display 0..1) in scene units (W2's vanillaToScene). */
    static float vanillaToScene(float display) {
        return PostMath.displayToLinear(clamp01(display));
    }

    private static float finite(float v) {
        return Float.isFinite(v) ? v : 0;
    }

    private static float clamp01(float v) {
        return AtmosphereMath.clamp01(v);
    }
}
