package net.vulkanmod.visuals.render;

import net.vulkanmod.visuals.render.AtmosphereMath.Atmosphere;
import net.vulkanmod.visuals.render.AtmosphereMath.CloudLight;

/**
 * W7: the Java mirror of the scene composite (post/scene_copy.comp). Every shader const is a field of the same name here
 * (SceneCompositeTest compares them both ways), and {@link #composite} is the shader's per-pixel combination, line for line, given what the
 * shader fetches (the pixel's position, W5's lightingAt, the light levels, the held light, the far clouds' march). It calls the other
 * packages' mirrors (AtmosphereMath, LightingMath, WaterMath, PostMath, RelightMath) where the shader calls their GLSL.
 */
public final class SceneCompositeMath {
    // ---- the shader's consts (one tuning knob each) ----
    public static final float FACE_SHADE_DOWN = 0.5f, FACE_SHADE_UP = 1.0f, FACE_SHADE_NORTH_SOUTH = 0.8f, FACE_SHADE_WEST_EAST = 0.6f;
    /** The share of vanilla's face shade divided out of the sky-lit light at full sun weight. */
    public static final float FACE_UNSHADE = 1.0f;
    /** The share of vanilla's face shade baked into Distant Horizons' LOD colours. */
    public static final float LOD_FACE_SHADE_SHARE = 1.0f;
    /**
     * B14: sky-lit surfaces by day with the camera underground; block light by day. 2026-11-08 (the user: with the sun up the light of
     * torches, furnaces and campfires got darker instead): 1, block light as bright by day as by night (tuning round 1 had 0.6).
     */
    public static final float UNDERGROUND_SKY_EXPOSURE = 0.7f, DAY_BLOCK_EXPOSURE = 1.0f;
    /** Tuning round 1: dimensions without sky light. */
    public static final float NO_SKY_EXPOSURE = 1.7f;
    /**
     * Tuning round 2: the view with the camera under water (final fix R2: the camera's fluid, slot 29 .y). 2026-11-09 (session 2b): 2 -> 1.3,
     * on what the view shows only; the composite's water and Snell's window take none (kelp and the floor stand out of the water again).
     */
    public static final float UNDERWATER_EXPOSURE = 1.3f;
    /** B3: vanilla's cloud layer widened by this many blocks plus a share of the distance. */
    public static final float VANILLA_CLOUD_MARGIN = 0.5f, VANILLA_CLOUD_MARGIN_SHARE = 0.01f;
    /** B3: the sky light a cell must hold to count as cloud air. */
    public static final int VANILLA_CLOUD_SKY = 15;
    public static final int HELD_GRID_SIDE = 31;
    public static final float HELD_MAX_GAIN = 256f;
    /**
     * 2026-10-31 (the user: a held torch as bright as a placed one): the held light loses HELD_FALLOFF levels per block of its way, as
     * a placed torch's does (tuning round 1 had 1.7, to light only the surfaces near the hand). HELD_DIST_STEPS and HELD_UNREACHED are
     * HeldLight's DIST_STEPS and UNREACHED.
     */
    public static final float HELD_FALLOFF = 1.0f;
    public static final int HELD_DIST_STEPS = HeldLight.DIST_STEPS, HELD_UNREACHED = HeldLight.UNREACHED;
    /** The share of the grid's way counted: its 26-neighbour steps overestimate a straight way by up to about an eighth. */
    public static final float HELD_WAY_SHARE = 0.88f;
    /**
     * 2026-10-30: how far in front of a face the held light reads its cell layer (scene_copy's heldLevelAt). Under half a block, so a
     * face half a block into its cell (a slab's) stays on its own cell instead of a cell boundary where depth noise flipped it; 11/32
     * keeps faces on the 1/16 model grid off the boundary too.
     */
    public static final float HELD_FRONT_STEP = 0.34375f;
    /** Tuning round 3: the sky-lit light under an overcast day sky and at night. */
    public static final float OVERCAST_EXPOSURE = 1.8f, NIGHT_SKY_EXPOSURE = 0.85f;
    /** Tuning round 3: the far clouds start this far out with the camera inside vanilla's cloud layer (within the margin). */
    public static final float FAR_CLOUD_NEAR = 16.0f, CLOUD_CAMERA_MARGIN = 1.0f;
    /**
     * 2026-11-12 (session 14 follow-up, Half-resolution Weather & Sky): how sharply a half-size texel's weight falls with its view distance's
     * gap from the pixel's (halfSkyAt), the farthest distance the rgba16f images hold (the sky's), the aurora's samples at half size.
     */
    public static final float HALF_SKY_DEPTH_SHARPNESS = 16.0f, HALF_SKY_FAR = 60000.0f;
    public static final int HALF_SKY_AURORA_STEPS = AuroraMath.AURORA_STEPS;
    /** 2026-11-25: the share of the last frame's half-size clouds a texel keeps, and how far beyond its distance that cloud may lie (scene_copy .SKY_HALF). */
    public static final float HALF_SKY_KEEP = 0.9f, HALF_SKY_BEYOND = 1.05f;

    /**
     * 2026-11-25: cloudPrevClip, a world direction (w 0) to the last frame's clip space: the last frame's projection times its view's
     * rotation, from their inverses (AtmosphereUniforms.Values.invVanillaProjection, invView).
     */
    public static org.joml.Matrix4f prevClip(org.joml.Matrix4fc lastInvProjection, org.joml.Matrix4fc lastInvView) {
        org.joml.Matrix4f view = new org.joml.Matrix4f(lastInvView).invert().setTranslation(0, 0, 0);
        return new org.joml.Matrix4f(lastInvProjection).invert().mul(view);
    }

    /** halfSkyAt's weight of a half-size texel: its bilinear share, divided by 1 + sharpness times the relative distance gap. */
    public static float halfSkyWeight(float bilinear, float texelDist, float pixelDist) {
        float d = Math.min(pixelDist, HALF_SKY_FAR);
        return bilinear / (1 + HALF_SKY_DEPTH_SHARPNESS * Math.abs(Math.min(texelDist, HALF_SKY_FAR) - d) / Math.max(d, 1));
    }
    /** 2026-10-28: the block-lit light's steeper falloff at full block light colour strength, and the most a channel is lifted. */
    public static final float BLOCK_LIGHT_FALLOFF = 1.0f, BLOCK_LIGHT_KNEE = 0.62f, BLOCK_LIGHT_GAIN_MAX = 16.0f;
    /** 2026-10-28: scene_copy.comp's glow constants (lightGlow, oreSpeck, oreGlow). */
    public static final float LIGHT_GLOW_GAIN = 3.0f, LIGHT_GLOW_LOW = 0.3f, LIGHT_GLOW_HIGH = 0.8f, FLUID_GLOW_SCALE = 2.0f;
    /**
     * 2026-11-08 (the user: a lit furnace's or a campfire's whole block shone, not only its fire): a light source's texel is light by the
     * brightest channel of its own colour (face shade divided out) from LIGHT_SOURCE_LOW (none) to LIGHT_SOURCE_HIGH (all); the rest is
     * lit as any block (lightSourceShare). Vanilla's furnace stone and campfire bark reach 0.77, their fire 0.76..1.
     */
    public static final float LIGHT_SOURCE_LOW = 0.78f, LIGHT_SOURCE_HIGH = 0.92f;
    public static final float ORE_GLOW_LEVEL = 0.8f, ORE_CONTRAST_LOW = 2.0f, ORE_CONTRAST_HIGH = 3.0f, ORE_SAT_LOW = 0.15f, ORE_SAT_HIGH = 0.3f,
            ORE_HOST_SAT_LOW = 0.2f, ORE_HOST_SAT_HIGH = 0.4f,
            ORE_HOST_MIN = 0.02f, ORE_VALUE_MIN = 0.03f, ORE_SHADE_MIN = 0.2f;
    /** The shader's oreHostStep: the ore's pixels this share of a block around are read, at most ORE_HOST_STEP_MAX pixels (shader only). */
    public static final float ORE_HOST_BLOCKS = 0.3f, ORE_HOST_STEP_MAX = 16.0f;
    public static final float ORE_LIGHTMAP_MIN = 0.15f;
    public static final float LIGHT_SPLIT_MIN = 0.00001f;
    /** 2026-12-06: skyLitShare takes a channel's own split from LOW (linear light above the floor) and fully from HIGH; below, the luminance split. */
    public static final float SHARE_CHANNEL_LOW = 0.01f, SHARE_CHANNEL_HIGH = 0.06f;
    public static final int DEBUG_SKY_VIEW = 1, DEBUG_BLOCK_VIEW = 2, DEBUG_SHARE_VIEW = 3;
    /** 2026-10-23: where each pixel's light came from. */
    public static final int DEBUG_SOURCE_VIEW = 5;
    /** 2026-10-23: an albedo times vanilla's lightmap at the stored levels must give vanilla's pixel within ABS + REL x it (albedoMatches). */
    public static final float TERRAIN_ALBEDO_MATCH_ABS = 0.03f, TERRAIN_ALBEDO_MATCH_REL = 0.12f;
    public static final float DEBUG_UNKNOWN_RED = 0.25f, DEBUG_UNKNOWN_GREEN = 0.0f, DEBUG_UNKNOWN_BLUE = 0.25f;
    /**
     * 2026-11-11 (the user: see-through snowflakes): a translucent particle's cover is told only where its colour and the one behind it
     * differ by this squared distance (display values); at least PARTICLE_COVER_OPAQUE it is drawn as before; the tile pixels behind it
     * weigh exp(-d²/PARTICLE_BEHIND_MATCH²) by their colours' distance before the particles, and the shader's guess of it
     * (particleBehindGuess, shader only) PARTICLE_GUESS_WEIGHT among them.
     */
    public static final float PARTICLE_COVER_SPREAD_MIN = 0.0004f, PARTICLE_COVER_OPAQUE = 0.98f, PARTICLE_BEHIND_MATCH = 0.05f,
            PARTICLE_GUESS_WEIGHT = 0.5f;
    /** A pixel the blend of the particle over what was behind does not explain within this squared distance is drawn as before (overlaps). */
    public static final float PARTICLE_BLEND_RESIDUAL_MAX = 0.0025f;

    // ---- the composite's slots (boundary 3.2) ----
    public static final int SLOTS = 61;
    /** 2026-11-09 (session 5): CelestialUniforms' discs' shape (46) and aurora (47). */
    public static final int CELESTIAL = CelestialUniforms.COPY_CELESTIAL, AURORA = CelestialUniforms.COPY_AURORA;
    /** 2026-11-10 (session 8): the aurora's three colour tints (54..56) and the water's body colour tint (57). */
    public static final int AURORA_TINTS = CelestialUniforms.COPY_AURORA_TINTS, WATER_TINT = CelestialUniforms.COPY_WATER_TINT;
    /** Session 8 follow-up: the light sources' glow tint (59; 58 is the PBR builds' pbrParams, PbrMath's). */
    public static final int GLOW_TINT = CelestialUniforms.COPY_GLOW_TINT;
    /** 2026-11-11 (session 12): the stars' colour tint (60). */
    public static final int STAR_TINT = CelestialUniforms.COPY_STAR_TINT;
    /** 2026-11-09 (session 2b): UnderwaterUniforms' slots 35..38 and the air's struct Atmosphere at 39..45. */
    public static final int UNDERWATER_PARAMS = UnderwaterUniforms.PARAMS, UNDERWATER_RIPPLE_A = UnderwaterUniforms.RIPPLE_A,
            UNDERWATER_RIPPLE_B = UnderwaterUniforms.RIPPLE_B, UNDERWATER_LIGHT = UnderwaterUniforms.LIGHT, AIR_FIRST = UnderwaterUniforms.AIR_FIRST;
    public static final int LIGHTING = 10, WATER = 11, CLOUD_SHAPE = 12, CLOUD_LIT = 14, CLOUD_AMBIENT = 15, CLOUD_LIGHT_DIR = 16, LIGHT_CAMERA = 18,
            LIGHT_FRAC = 19, LIGHT_MODE = 21, LIGHT_SUN = 22, LIGHT_SHADE = 23, HELD_ORIGIN = 24, HELD_EYE = 34, VANILLA_SKY = 26, VANILLA_FOG = 27, STAR_GATE = 28,
            LOOK = 29, BORDER_FOG = 30, BLOCK_LIGHT = 31, MOON_LIGHT = 32, GLOW = 33;
    /** 2026-10-21: scene_copy.comp's flattenWaterTexture (far water's texture streaks; a neighbourhood filter, shader only). */
    public static final float WATER_FLATTEN = 0.4f, WATER_SAME_SURFACE = 0.03f, WATER_FLATTEN_NEAR = 24.0f, WATER_FLATTEN_FAR = 64.0f;
    public static final int WATER_FLATTEN_RADIUS = 1;

    private SceneCompositeMath() {
    }

    /** Vanilla's lightmap in scene units at levels (block, sky), 0..15 (the shader samples the 16x16 texture, linear filtered). */
    public interface Lightmap {
        float[] linear(float block, float sky);
    }

    static float[] lightmapLinear(Lightmap lm, float block, float sky) {
        return lm.linear(Math.max(0, Math.min(15, block)), Math.max(0, Math.min(15, sky)));
    }

    /** The baked face shade (linear) of a world normal (faceShadeDisplay). */
    public static float bakedShade(float[] n) {
        return PostMath.displayToLinear(faceShadeDisplay(n));
    }

    public static float faceUnshade(float shade, float sunWeight) {
        return mix(1, 1 / Math.max(shade, 0.01f), clamp01(sunWeight) * FACE_UNSHADE);
    }

    /**
     * The sky-lit share per channel from the lightmap's sky-only and combined colours above its dark floor (0 where both are dark): block
     * light only takes what it adds to the sky's (2026-10-22: a torch in full daylight no longer darkens the sunlit ground). 2026-12-06: a
     * channel only a few 8-bit lightmap steps above the floor takes the luminance split (SHARE_CHANNEL_LOW/HIGH), not its rounding's.
     */
    public static float[] skyLitShare(float[] skyOnly, float[] lightAll, float[] dark) {
        float[] s = new float[3], total = new float[3], out = new float[3];
        for (int i = 0; i < 3; i++) {
            s[i] = Math.max(skyOnly[i] - dark[i], 0);
            total[i] = Math.max(lightAll[i] - dark[i], s[i]);
        }
        float lumTotal = PostMath.luminance(total[0], total[1], total[2]);
        float grey = lumTotal > LIGHT_SPLIT_MIN ? PostMath.luminance(s[0], s[1], s[2]) / lumTotal : 0;
        for (int i = 0; i < 3; i++) {
            float own = total[i] > LIGHT_SPLIT_MIN ? s[i] / Math.max(total[i], LIGHT_SPLIT_MIN) : 0;
            out[i] = mix(grey, own, AtmosphereMath.smoothstep(SHARE_CHANNEL_LOW, SHARE_CHANNEL_HIGH, total[i]));
        }
        return out;
    }

    /** B15: the sky-lit light's colour (luminance 1 when both colours are): shade colour to sun colour by W5's sunShare, strength = setting x sun weight. */
    public static float[] lightTint(float share, float strength, float[] sunColour, float[] shadeColour) {
        float s = clamp01(share), k = clamp01(strength);
        float[] out = new float[3];
        for (int i = 0; i < 3; i++) out[i] = mix(1, mix(shadeColour[i], sunColour[i], s), k);
        return out;
    }

    /** 2026-10-28: the moonlight's colour on the sky-lit light (slot 32), white at strength 0. */
    public static float[] moonTint(float[] moon) {
        float k = clamp01(moon[3]);
        return new float[]{mix(1, moon[0], k), mix(1, moon[1], k), mix(1, moon[2], k)};
    }

    /**
     * 2026-10-28: the factor per channel on the block-lit light (lightAll x its block-lit share): its colour moved toward warm at its
     * luminance and its falloff steepened by (level luminance / full level's / BLOCK_LIGHT_KNEE)^(BLOCK_LIGHT_FALLOFF x strength), which
     * lifts the light right at the source; 1 at strength 0.
     */
    public static float[] blockLightFactor(float[] blockLit, float[] blockFloor, float[] blockOnly, float[] full, float[] dark, float[] warm,
                                           float strength) {
        float s = clamp01(strength);
        float[] above = new float[3];
        for (int i = 0; i < 3; i++) above[i] = Math.max(blockLit[i] - blockFloor[i], 0);
        float l = PostMath.luminance(above[0], above[1], above[2]);
        if (s <= 0 || l <= LIGHT_SPLIT_MIN) return new float[]{1, 1, 1};
        float level = clamp01(PostMath.luminance(Math.max(blockOnly[0] - dark[0], 0), Math.max(blockOnly[1] - dark[1], 0), Math.max(blockOnly[2] - dark[2], 0))
                / Math.max(PostMath.luminance(full[0] - dark[0], full[1] - dark[1], full[2] - dark[2]), LIGHT_SPLIT_MIN));
        float falloff = (float) Math.pow(level / BLOCK_LIGHT_KNEE, BLOCK_LIGHT_FALLOFF * s);
        float[] out = new float[3];
        for (int i = 0; i < 3; i++) {
            float target = blockLit[i] - above[i] + mix(above[i], l * warm[i], s) * falloff;
            out[i] = Math.min(target / Math.max(blockLit[i], LIGHT_SPLIT_MIN), BLOCK_LIGHT_GAIN_MAX);
        }
        return out;
    }

    /** 2026-10-28: a light source's gain on its texel colour (display values) at the block glow strength (slot 33 .x). */
    public static float lightGlow(float[] colour, float strength) {
        float m = Math.max(colour[0], Math.max(colour[1], colour[2]));
        return 1 + LIGHT_GLOW_GAIN * Math.max(strength, 0) * AtmosphereMath.smoothstep(LIGHT_GLOW_LOW, LIGHT_GLOW_HIGH, m);
    }

    /**
     * 2026-11-08: scene_copy.comp faceShadeDisplay: vanilla's face shade (display values) of a world normal. 2026-11-19: each axis's shade
     * weighted by the normal's squared component along it, so it is continuous as a face turns off its axis; 1 for no normal (0, 0, 0).
     */
    public static float faceShadeDisplay(float[] n) {
        float y = n[1] > 0 ? FACE_SHADE_UP : FACE_SHADE_DOWN;
        return 1 + n[0] * n[0] * (FACE_SHADE_WEST_EAST - 1) + n[2] * n[2] * (FACE_SHADE_NORTH_SOUTH - 1) + n[1] * n[1] * (y - 1);
    }

    /**
     * 2026-11-08: scene_copy.comp lightSourceShare: the share of a light source's texel that is light (0 lit as any block, 1 its glow
     * alone). base: its colour before the lightmap (display, face shade in it); n: its face's world normal.
     */
    public static float lightSourceShare(float[] base, float[] n) {
        float m = Math.max(base[0], Math.max(base[1], base[2])) / faceShadeDisplay(n);
        return AtmosphereMath.smoothstep(LIGHT_SOURCE_LOW, LIGHT_SOURCE_HIGH, m);
    }

    /** 2026-10-28: a colour's saturation (display values), 0 grey .. 1 a pure hue; the face shade and the light's brightness leave it. */
    public static float saturation(float[] c) {
        float m = Math.max(c[0], Math.max(c[1], c[2]));
        return m > 0 ? (m - Math.min(c[0], Math.min(c[1], c[2]))) / m : 0;
    }

    /** 2026-10-28: the lower median of values (the shader's lowerMedian). */
    static float lowerMedian(float[] values) {
        float[] s = values.clone();
        java.util.Arrays.sort(s);
        return s[(s.length - 1) / 2];
    }

    /**
     * 2026-10-28: how much an ore pixel with vanilla colour own (display) is a speck, against the ore's own pixels around it (the
     * shader's oreSpeckAt reads eight about ORE_HOST_BLOCKS of a block away; none: no speck). Against their medians: ORE_CONTRAST_LOW..HIGH
     * times as bright, or ORE_SAT_LOW..HIGH more saturated.
     */
    public static float oreSpeck(float[] own, float[][] neighbours) {
        if (Math.max(own[0], Math.max(own[1], own[2])) < ORE_VALUE_MIN || neighbours.length == 0) return 0;
        float[] lums = new float[neighbours.length], sats = new float[neighbours.length];
        for (int i = 0; i < neighbours.length; i++) {
            lums[i] = PostMath.luminance(neighbours[i][0], neighbours[i][1], neighbours[i][2]);
            sats[i] = saturation(neighbours[i]);
        }
        float contrast = PostMath.luminance(own[0], own[1], own[2]) / Math.max(lowerMedian(lums), ORE_HOST_MIN);
        float hostSat = lowerMedian(sats), satDiff = saturation(own) - hostSat;
        //the brightness rule only in a coloured host (netherrack): in grey stone a speck is told by its colour (iron's grey rims stay)
        return Math.max(AtmosphereMath.smoothstep(ORE_CONTRAST_LOW, ORE_CONTRAST_HIGH, contrast) * AtmosphereMath.smoothstep(ORE_HOST_SAT_LOW, ORE_HOST_SAT_HIGH, hostSat),
                AtmosphereMath.smoothstep(ORE_SAT_LOW, ORE_SAT_HIGH, satDiff));
    }

    /**
     * 2026-10-28: the light an ore texel adds (scene units) at the ore glow strength (slot 33 .y), whatever light reaches it: its colour
     * base (display) with the face's vanilla shade (bakedShade, linear) divided out, never above white, x speck.
     */
    public static float[] oreGlow(float[] base, float speck, float shade, float strength) {
        float k = ORE_GLOW_LEVEL * speck * Math.max(strength, 0), s = Math.max(shade, ORE_SHADE_MIN);
        float[] out = new float[3];
        for (int i = 0; i < 3; i++) out[i] = Math.min(PostMath.displayToLinear(base[i]) * PostMath.SCENE_WHITE / s, PostMath.SCENE_WHITE) * k;
        return out;
    }

    /** Final fix R1: an exposure as the composite applies it, mix(1, e, look) (look: slot 29 .x, the sun-shading setting). */
    public static float looked(float e, float look) {
        return mix(1, e, clamp01(look));
    }

    /** Tuning round 3: the sky-lit light's weather and night exposure (overcast: slot 29 .z, W4's overcast share). */
    public static float skyWeatherExposure(float overcast, float sunUp, float sunUpExposed, float look) {
        float o = clamp01(overcast) * clamp01(sunUpExposed);
        return mix(1, looked(OVERCAST_EXPOSURE, look), o) * mix(1, looked(NIGHT_SKY_EXPOSURE, look), 1 - clamp01(sunUp));
    }

    /** Where the far clouds' march starts along a view (the shader's farCloudNear), from cloudShape. */
    public static float farCloudNear(float[] cloudShape) {
        return cloudShape[0] < CLOUD_CAMERA_MARGIN && cloudShape[0] + cloudShape[1] > -CLOUD_CAMERA_MARGIN ? FAR_CLOUD_NEAR : 0;
    }

    public static float skyExposure(float sunUp, float sunUpExposed, float look) {
        return 1 - clamp01(sunUp - sunUpExposed) * (1 - looked(UNDERGROUND_SKY_EXPOSURE, look));
    }

    /** B14: the block light's exposure from the sun-up factor (slot 11 z). */
    public static float blockExposure(float sunUp, float look) {
        return 1 - clamp01(sunUp) * (1 - looked(DAY_BLOCK_EXPOSURE, look));
    }

    /** The shader's underwaterExposure from slot 29 (look): UNDERWATER_EXPOSURE x the look weight with the camera in water, else 1. */
    public static float underwaterExposure(float[] look) {
        return look[1] > 0.5f ? looked(UNDERWATER_EXPOSURE, look[0]) : 1;
    }

    private static boolean exposureMode(float[] look, float mode) {
        return Math.abs(look[3] - mode) < 0.5f;
    }

    /** The shader's heldLevelAt layer: the held grid's cell layer read for a face at s along its axis (sign: the normal's). */
    public static int heldFrontLayer(float s, int sign) {
        return (int) Math.floor(s + HELD_FRONT_STEP * sign);
    }

    /**
     * The shader's heldLevelAt, its way: the straight line from the eye (straight) where the grid's way from the eye's cell centre to the
     * surface (grid, times HELD_WAY_SHARE) less the eye's offset from that centre (offset) is no longer, the grid's around a wall where it is.
     */
    public static float heldPath(float straight, float grid, float offset) {
        return Math.max(straight, grid * HELD_WAY_SHARE - offset);
    }

    /** The shader's heldLevelAt: the held level (level) less HELD_FALLOFF per block of the way. */
    public static float heldLevel(float level, float path) {
        return Math.max(level - HELD_FALLOFF * path, 0);
    }

    /** The shader's heldRoom: HeldLight.whiteSurfaceScale. */
    public static float heldRoom(float litMax, float gainMax, float heldMax) {
        float room = Math.max(heldMax / Math.max(litMax, 1e-4f), 1);
        return Math.min(1, room / gainMax);
    }

    /** The light volume's horizontal reach from the camera in blocks, for its slot count along x (lightSize.x). */
    public static float volumeReach(float slotsX) {
        return (float) Math.floor(slotsX * 0.5f) * 16;
    }

    /**
     * B3: whether a vanilla pixel at world (camera relative) and distance dist is vanilla's own cloud: only while the far clouds are off
     * (cloudShape.w 0), W4 gives the layer (cloudShape x bottom, y thickness, 0 for flat clouds; all 0: none) and the light volume is on;
     * within the layer's height; behind is the light byte of the cell half a block behind the surface (-1 unknown): cloud air has sky
     * light VANILLA_CLOUD_SKY; an unknown cell counts only beyond the volume's reach.
     */
    public static boolean vanillaCloud(float[] world, float dist, float[] cloudShape, boolean volumeOn, int behind, float reach) {
        if (cloudShape[3] > 0.5f || !(cloudShape[1] > 0 || cloudShape[0] != 0) || !volumeOn) return false;
        float margin = VANILLA_CLOUD_MARGIN + VANILLA_CLOUD_MARGIN_SHARE * dist;
        if (world[1] < cloudShape[0] - margin || world[1] > cloudShape[0] + Math.max(cloudShape[1], 0) + margin) return false;
        if (behind < 0) return Math.max(Math.abs(world[0]), Math.abs(world[2])) > reach;
        return (behind & 15) >= VANILLA_CLOUD_SKY;
    }

    /**
     * What the shader fetches for one pixel. colour: the main colour (display rgba); sky: nothing wrote the depth; dir: the world view
     * direction (unit); dist: the view distance; fromLod: viewpos.glsl's fromLod; normal: the pixel's world normal (0 for plants, light
     * sources and clouds); lt: lightingAt's result (read only when the pass ran); plantSun: plantSunTex (-1 elsewhere); light: pixelLight's
     * (sky, block, known); sideSky: lightvolume.glsl's sideSky at the surface; held: heldLevelAt's level (heldLevel of heldPath; 0 off); cloud: vanillaCloud;
     * cloudMarch: clouds.glsl's farCloudMarch along dir from farCloudNear to dist (sky: to HAZE_MAX_DISTANCE), its distance counted from the
     * camera, (0, 0, 0) for none (three values: a vanilla-shape cloudMarch, see CloudMath.four); ao: W10's aoAt(aoTex, p, dist) (read only when the pass ran and slot 10 .x > 0; 1 = no occlusion); albedo:
     * terrainAlbedoAt's colour before the lightmap (display rgb) where it holds, else null (read only with the terrain light's source 2).
     */
    public record Pixel(float[] colour, boolean sky, float[] dir, float dist, boolean fromLod, float[] normal, float[] lt, float plantSun,
                        float[] light, float sideSky, float held, boolean cloud, float[] cloudMarch, float ao, float[] albedo, Surface surface) {
        /** A pixel with an albedo, nothing fetched for the surface from below (Surface.NONE). */
        public Pixel(float[] colour, boolean sky, float[] dir, float dist, boolean fromLod, float[] normal, float[] lt, float plantSun,
                     float[] light, float sideSky, float held, boolean cloud, float[] cloudMarch, float ao, float[] albedo) {
            this(colour, sky, dir, dist, fromLod, normal, lt, plantSun, light, sideSky, held, cloud, cloudMarch, ao, albedo, Surface.NONE);
        }

        /** A pixel without an albedo. */
        public Pixel(float[] colour, boolean sky, float[] dir, float dist, boolean fromLod, float[] normal, float[] lt, float plantSun,
                     float[] light, float sideSky, float held, boolean cloud, float[] cloudMarch, float ao) {
            this(colour, sky, dir, dist, fromLod, normal, lt, plantSun, light, sideSky, held, cloud, cloudMarch, ao, null);
        }

        /** A pixel without ambient occlusion (aoAt 1) or an albedo. */
        public Pixel(float[] colour, boolean sky, float[] dir, float dist, boolean fromLod, float[] normal, float[] lt, float plantSun,
                     float[] light, float sideSky, float held, boolean cloud, float[] cloudMarch) {
            this(colour, sky, dir, dist, fromLod, normal, lt, plantSun, light, sideSky, held, cloud, cloudMarch, 1, null);
        }
    }

    /**
     * 2026-11-09 (session 2b): what underwaterView fetches where the view rises to the water's surface: footprint, the blocks one pixel
     * covers there along the view (t / focal / dir.y). Fix session after 2b: what its two screen lookups (scene_copy's underwaterLookup)
     * found: along the refracted ray the land above (landWeight, its main colour, display rgb), along the reflected ray what lies under
     * the water (mirrorWeight, its main colour, its distance from the surface); weight 0 where nothing was found.
     */
    public record Surface(float footprint, float landWeight, float[] landColour, float mirrorWeight, float[] mirrorColour, float mirrorPath) {
        public static final Surface NONE = new Surface(0, 0, null, 0, null, 0);
    }

    /** The composite's cameraUnderwater: the camera in water (slot 29 .y) and the composite drawing the water (slot 35 .y above 0). */
    public static boolean cameraUnderwater(float[][] slots) {
        return slots[LOOK][1] > 0.5f && slots[UNDERWATER_PARAMS][1] > 0;
    }

    /** The composite's underwaterView: the pixel seen from inside water (shown: what it shows, at the underwater exposure). */
    public static float[] underwaterView(Pixel px, float[][] slots, float[] shown) {
        float[] params = slots[UNDERWATER_PARAMS], lightSlot = slots[UNDERWATER_LIGHT];
        float surfaceUp = params[0], h0 = Math.max(surfaceUp, 0), visibility = params[1];
        float[] light = {lightSlot[0], lightSlot[1], lightSlot[2]};
        float t = UnderwaterMath.underwaterSurfaceDistance(surfaceUp, px.dir);
        if (!UnderwaterMath.underwaterThroughSurface(surfaceUp, t, px.dir[1], px.dist, px.sky)) {
            return UnderwaterMath.underwaterMedium(shown, px.sky ? UnderwaterMath.UNDERWATER_LONGEST : px.dist, surfaceUp > 0 ? px.dir[1] : Math.min(px.dir[1], 0),
                    h0, light, visibility);
        }
        float[] a = slots[UNDERWATER_RIPPLE_A], b = slots[UNDERWATER_RIPPLE_B];
        float[] n = WaterMath.rippleNormal(px.dir[0] * t, px.dir[2] * t, new float[]{a[0], a[1], a[2], a[3], b[0], b[1], b[2], b[3]}, params[2], params[3],
                px.surface.footprint());
        float[] r = UnderwaterMath.underwaterRefract(px.dir, n);
        float[] above = new float[3];
        if (UnderwaterMath.dot(r, r) > 0.5f) {
            int[] as = UnderwaterUniforms.AIR_SLOTS;
            Atmosphere air = new Atmosphere(slots[as[0]], slots[as[1]], slots[as[2]], slots[as[3]], slots[as[4]], slots[as[5]], slots[as[6]],
                    slots[as[7]], slots[as[8]], slots[as[9]]);
            above = AtmosphereMath.atmosphereSky(air) ? add(add(AtmosphereMath.skyColour(air, r), AtmosphereMath.sunGlow(air, r)), WaterMath.sunDisc(air, r, slots[CELESTIAL]))
                    : displayLinear(px.colour);
            above = add(above, auroraSky(slots, r));
            if (px.surface.landWeight() > 0) above = mix(above, displayLinear(px.surface.landColour()), px.surface.landWeight());
        }
        float[] seen = px.surface.mirrorWeight() > 0 ? scale(displayLinear(px.surface.mirrorColour()), underwaterExposure(slots[LOOK])) : new float[3];
        float[] below = UnderwaterMath.underwaterMirrored(px.dir, n, seen, px.surface.mirrorPath(), px.surface.mirrorWeight(), light, visibility);
        return UnderwaterMath.underwaterMedium(UnderwaterMath.underwaterWindow(px.dir, n, above, below), t, px.dir[1], h0, light, visibility);
    }

    private static float[] displayLinear(float[] c) {
        return new float[]{PostMath.displayToLinear(c[0]), PostMath.displayToLinear(c[1]), PostMath.displayToLinear(c[2])};
    }

    private static float[] mix(float[] a, float[] b, float w) {
        float k = Math.max(0, Math.min(1, w));
        return new float[]{a[0] + (b[0] - a[0]) * k, a[1] + (b[1] - a[1]) * k, a[2] + (b[2] - a[2]) * k};
    }

    /**
     * scene_copy.comp particleCover: the cover of a particle of colour own drawn by vanilla over behind where the frame shows shown (all
     * display rgb): shown's share of the way from behind to own, 1 where own and behind are too close to tell or that blend leaves more
     * than PARTICLE_BLEND_RESIDUAL_MAX of shown unexplained (particles overlapping there).
     */
    public static float particleCover(float[] shown, float[] behind, float[] own) {
        float ee = 0, se = 0;
        for (int i = 0; i < 3; i++) {
            float e = own[i] - behind[i];
            ee += e * e;
            se += (shown[i] - behind[i]) * e;
        }
        if (ee < PARTICLE_COVER_SPREAD_MIN) return 1;
        float cover = clamp01(se / ee), rr = 0;
        for (int i = 0; i < 3; i++) {
            float r = shown[i] - behind[i] - (own[i] - behind[i]) * cover;
            rr += r * r;
        }
        return rr > PARTICLE_BLEND_RESIDUAL_MAX ? 1 : cover;
    }

    /**
     * scene_copy.comp main: what lies behind a translucent particle whose pixel showed behind (display rgb) before the particles, from
     * its tile: the composite (shown) of the tile pixels nothing was drawn over (open), weighted by how alike their colours before the
     * particles (tileBehind) are, with the guess (the shader's particleBehindGuess) at PARTICLE_GUESS_WEIGHT: where no pixel of the tile
     * showed it (a large particle over the whole tile) the guess, and no step between tiles that have a few such pixels and tiles without.
     */
    public static float[] particleBehind(float[] behind, float[][] shown, float[][] tileBehind, boolean[] open, float[] guess) {
        float[] sum = scale(guess, PARTICLE_GUESS_WEIGHT);
        float weight = PARTICLE_GUESS_WEIGHT;
        for (int i = 0; i < shown.length; i++) {
            if (!open[i]) continue;
            float d = 0;
            for (int c = 0; c < 3; c++) d += (tileBehind[i][c] - behind[c]) * (tileBehind[i][c] - behind[c]);
            float w = (float) Math.exp(-d / (PARTICLE_BEHIND_MATCH * PARTICLE_BEHIND_MATCH));
            for (int c = 0; c < 3; c++) sum[c] += shown[i][c] * w;
            weight += w;
        }
        return scale(sum, 1 / weight);
    }

    /** scene_copy.comp main: the particle composited as an opaque surface (particle) laid at its cover over what lies behind it (back). */
    public static float[] particleOver(float[] back, float[] particle, float cover) {
        return cover >= PARTICLE_COVER_OPAQUE ? particle : mix(back, particle, cover);
    }

    /** scene_copy.comp albedoMatches: albedo (display) times vanilla's lightmap at (block, sky) gives vanilla's pixel (display rgb). */
    public static boolean albedoMatches(float[] albedo, float[] vanilla, float block, float sky, Lightmap lm) {
        float[] lmd = lightmapDisplay(lm, block, sky);
        for (int i = 0; i < 3; i++) {
            if (Math.abs(albedo[i] * lmd[i] - vanilla[i]) > TERRAIN_ALBEDO_MATCH_ABS + TERRAIN_ALBEDO_MATCH_REL * vanilla[i]) return false;
        }
        return true;
    }

    /** scene_copy.comp lightmapDisplay: vanilla's lightmap colour as vanilla multiplies it (display values). */
    static float[] lightmapDisplay(Lightmap lm, float block, float sky) {
        float[] l = lightmapLinear(lm, block, sky);
        return new float[]{PostMath.linearToDisplay(l[0] / PostMath.SCENE_WHITE), PostMath.linearToDisplay(l[1] / PostMath.SCENE_WHITE),
                PostMath.linearToDisplay(l[2] / PostMath.SCENE_WHITE)};
    }

    /** The struct Atmosphere from the composite's slots 3..7, 9, 25 and (session 8) the tints 48..50. */
    public static Atmosphere atmosphere(float[][] slots) {
        return new Atmosphere(slots[3], slots[4], slots[5], slots[6], slots[7], slots[9], slots[25], slots[48], slots[49], slots[50]);
    }

    /** 2026-11-25: behind far cloud covering this much of a sky pixel the aurora is not marched (scene_copy.comp). */
    public static final float AURORA_CLOUD_HIDDEN = 0.995f;

    /** The composite's farClouds: the far cloud layer premultiplied (rgb the light, a the cover), 0 where none. */
    private static float[] farClouds(Atmosphere a, float[][] slots, float[] dir, float[] march) {
        if (slots[CLOUD_SHAPE][3] < 0.5f || !AtmosphereMath.atmosphereSky(a) || !(CloudMath.four(march)[2] > 0)) return new float[4];
        return AtmosphereMath.cloudOver(a, new CloudLight(slots[CLOUD_LIT], slots[CLOUD_AMBIENT], slots[CLOUD_LIGHT_DIR]), march, dir, 1);
    }

    private static float[] over(float[] colour, float[] r) {
        return new float[]{colour[0] * (1 - r[3]) + r[0], colour[1] * (1 - r[3]) + r[1], colour[2] * (1 - r[3]) + r[2]};
    }

    /**
     * 2026-11-09 (session 5): the composite's auroraSky along a sky direction: aurora.glsl's aurora with AURORA_STEPS samples (the mirror
     * takes the per-pixel jitter as 0: only the frame's phase, slot 47 .w), nothing without a strength.
     */
    public static float[] auroraSky(float[][] slots, float[] dir) {
        float[] params = slots[AURORA];
        if (!(params[0] > 0)) return new float[3];
        float j = params[3] - (float) Math.floor(params[3]);
        return AuroraMath.aurora(dir, params, slots[AURORA_TINTS], slots[AURORA_TINTS + 1], slots[AURORA_TINTS + 2], AuroraMath.AURORA_STEPS, j);
    }

    /** The shader's main for one pixel: rgba written to sceneOut. slots: SLOTS vec4 (the matrix slots unused here). */
    public static float[] composite(Pixel px, float[][] slots, Lightmap lm) {
        return composite(px, slots, lm, 1);
    }

    /**
     * 2026-11-10: with sunShare, the share of the sun's disc the screen shows open (sunopen.glsl's sunOpenShare, the same for every
     * pixel of a frame): the sun's glow in the haze in front of a surface near the sun (WaterMath.sunOpenWeight) goes with it.
     */
    public static float[] composite(Pixel px, float[][] slots, Lightmap lm, float sunShare) {
        float[] scene = {PostMath.displayToLinear(px.colour[0]), PostMath.displayToLinear(px.colour[1]), PostMath.displayToLinear(px.colour[2])};
        Atmosphere a = atmosphere(slots);
        if (px.sky) {
            if (cameraUnderwater(slots)) return rgba(underwaterView(px, slots, new float[3]), 0);
            if (!AtmosphereMath.atmosphereOn(a) || a.mode() == AtmosphereMath.ATMOSPHERE_NO_SKY)
                return rgba(scale(add(scene, auroraSky(slots, px.dir)), underwaterExposure(slots[LOOK])), 0);
            float[] celestial = slots[CELESTIAL];
            float[] stars = scale(AtmosphereMath.vanillaStars(a, px.dir, scene, slots[VANILLA_SKY], slots[VANILLA_FOG], slots[STAR_GATE]),
                    WaterMath.vanillaMoonKept(a, px.dir, celestial));
            //Session 12: the star colour (the .TINTED build; 1 at its default)
            stars = mul(stars, WaterMath.vanillaStarTint(a, px.dir, slots[STAR_TINT]));
            float[] sky = add(add(add(AtmosphereMath.skyColour(a, px.dir), AtmosphereMath.sunGlow(a, px.dir)),
                    add(WaterMath.sunDisc(a, px.dir, celestial), WaterMath.moonDisc(a, px.dir, celestial))), stars);
            //2026-11-25: the clouds first, the aurora only where they leave it showing
            float[] cloud = farClouds(a, slots, px.dir, px.cloudMarch);
            if (cloud[3] < AURORA_CLOUD_HIDDEN) sky = add(sky, auroraSky(slots, px.dir));
            return rgba(scale(over(sky, cloud), underwaterExposure(slots[LOOK])), 0);
        }
        float[] lighting = slots[LIGHTING], water = slots[WATER], lightFrac = slots[LIGHT_FRAC], lightMode = slots[LIGHT_MODE], look = slots[LOOK];
        boolean passRan = lighting[2] > 0.5f;
        float weight = clamp01(look[0]);
        int code = LightingMath.alphaCode(px.colour[3]);
        boolean plant = code == LightingMath.PLANT_ALPHA_CODE, emissive = LightingMath.isEmissiveCode(code), ore = code == LightingMath.ORE_ALPHA_CODE;
        boolean cloud = !px.fromLod && px.cloud;
        float[] lt = passRan ? px.lt : new float[]{1, 1, 0, 1};
        float plantSun = passRan && plant ? px.plantSun : -1;
        float kind = passRan && !cloud ? lt[2] : 0;
        boolean isWater = kind > 0;
        float[] lightNormal = isWater ? new float[]{0, 1, 0} : px.normal;
        boolean known = px.light[2] > 0.5f;
        boolean hasAlbedo = px.light[2] > 1.5f && px.albedo != null && albedoMatches(px.albedo, px.colour, px.light[1], px.light[0], lm);
        float sky = known ? px.light[0] : 15, block = known ? px.light[1] : 0;
        float skyT = sky, blockT = block;
        //2026-11-08: how much of the pixel is light (a light-emitting fluid all of it, a light source its bright texels)
        boolean emissiveFluid = emissive && code == LightingMath.EMISSIVE_FLUID_ALPHA_CODE;
        float emission = 0;
        if (emissive && !cloud && !px.fromLod) {
            float[] base = {px.colour[0], px.colour[1], px.colour[2]};
            if (hasAlbedo) {
                base = px.albedo;
            } else if (known) {
                float[] lmd = lightmapDisplay(lm, block, sky);
                for (int i = 0; i < 3; i++) base[i] = Math.min(px.colour[i] / Math.max(lmd[i], ORE_LIGHTMAP_MIN), 1);
            }
            emission = emissiveFluid ? 1 : lightSourceShare(base, px.normal);
        }
        float[] lit = scene;
        float[] share = {1, 1, 1};
        float sunPart = 0;
        if (!cloud && emission < 1) {
            boolean ownSun = plant && plantSun >= 0;
            float direct = ownSun ? plantSun : lt[1], visibility = ownSun ? plantSun : lt[3];
            if (known) {
                float lift = passRan ? RelightMath.lift(visibility, lightFrac[3]) : 0;
                if (passRan) skyT = RelightMath.liftedSky(sky, lift);
                //2026-12-06: sky-0 water that sees open air sideways is lifted as the sky-lit water beside it (RelightMath.waterOpenLifted)
                if (isWater && !px.fromLod && lightMode[2] > 0.5f) {
                    skyT = Math.max(Math.max(skyT, 15 * RelightMath.waterSky(sky, px.sideSky)), RelightMath.waterOpenLifted(sky, lift, px.sideSky));
                }
                if (slots[HELD_ORIGIN][3] > 0.5f && slots[LIGHT_CAMERA][3] > 0.5f && !px.fromLod) blockT = Math.max(blockT, px.held);
            }
            //Final fix R5: each lightmap colour sampled once, equal levels reuse a sample (as the shader)
            float[] lightAll = lightmapLinear(lm, blockT, skyT);
            float[] lightSky = blockT == block ? lightAll : lightmapLinear(lm, block, skyT);
            float[] lightNow = skyT == sky ? lightSky : lightmapLinear(lm, block, sky);
            float[] dark = new float[3], skyOnly = new float[3], blockOnly = new float[3];
            float[] gain = {1, 1, 1};
            float floorWeight = 0;
            float[] relit = scene;
            if (known) {
                if (hasAlbedo) {
                    //2026-10-23: vanilla's own product at the new levels (the held light's too); 2026-11-28: as the change from vanilla's
                    // own pixel (the stored levels are rounded, vanilla's colour is not)
                    float[] lmd = lightmapDisplay(lm, blockT, skyT), was = lightmapDisplay(lm, block, sky);
                    relit = new float[3];
                    for (int i = 0; i < 3; i++) {
                        relit[i] = Math.max(scene[i] + (PostMath.displayToLinear(px.albedo[i] * lmd[i])
                                - PostMath.displayToLinear(px.albedo[i] * was[i])) * PostMath.SCENE_WHITE, 0);
                    }
                } else {
                    for (int i = 0; i < 3; i++) {
                        gain[i] = RelightMath.gain(lightNow[i], lightSky[i]);
                    }
                    floorWeight = RelightMath.floorWeight(lightNow, lightSky);
                    if (blockT > block) {
                        float[] held = new float[3];
                        for (int i = 0; i < 3; i++) held[i] = Math.min(lightAll[i] / Math.max(lightSky[i], 1e-4f), HELD_MAX_GAIN);
                        float scale = heldRoom(max3(mul(scene, gain)), Math.max(max3(held), 1), max3(lightAll));
                        for (int i = 0; i < 3; i++) gain[i] *= Math.max(held[i] * scale, 1);
                    }
                    relit = mul(scene, gain);
                }
                dark = lightmapLinear(lm, 0, 0);
                skyOnly = skyT == 0 ? dark : (blockT == 0 ? lightAll : lightmapLinear(lm, 0, skyT));
                blockOnly = blockT == 0 ? dark : (skyT == 0 ? lightAll : lightmapLinear(lm, blockT, 0));
                share = skyLitShare(skyOnly, lightAll, dark);
            }
            float skyLight = clamp01(skyT / 15);
            float sunWeight = passRan ? lighting[1] : 0;
            float shade = 1;
            if (!plant && kind == 0) shade = px.fromLod ? mix(1, bakedShade(lightNormal), LOD_FACE_SHADE_SHARE) : bakedShade(lightNormal);
            float skyFactor = LightingMath.sunShadingAt(direct, skyLight, sunWeight, lighting[3]) * faceUnshade(shade, sunWeight);
            float directShare = direct * LightingMath.skyGate(skyLight);
            float shadeL = LightingMath.shadeLevel(lighting[3]), sunL = LightingMath.sunLevel(lighting[3]);
            sunPart = (sunL - shadeL) * directShare / (shadeL + (sunL - shadeL) * directShare);
            float[] tint = mul(passRan ? lightTint(directShare, slots[LIGHT_SUN][3] * slots[LIGHT_SHADE][3], slots[LIGHT_SUN], slots[LIGHT_SHADE]) : new float[]{1, 1, 1},
                    moonTint(slots[MOON_LIGHT]));
            //Final fix R1: none of the exposures gated by the lighting pass; the sky-light ones not on light an active volume does not
            // know yet (follow-up 1: with the volume off every pixel takes them)
            boolean exposed = known || slots[LIGHT_CAMERA][3] < 0.5f;
            float se = exposed ? skyExposure(water[2], water[3], weight) : 1, be = blockExposure(water[2], weight);
            if (exposed && exposureMode(look, AtmosphereMath.ATMOSPHERE_SKY)) se *= skyWeatherExposure(look[2], water[2], water[3], weight);
            //2026-10-28: the block-lit light's colour and falloff
            float[] blockShare = new float[3];
            for (int i = 0; i < 3; i++) blockShare[i] = (1 - share[i]) * be;
            if (known && slots[BLOCK_LIGHT][3] > 0) {
                float[] blockLit = new float[3], blockFloor = new float[3];
                for (int i = 0; i < 3; i++) {
                    blockLit[i] = (1 - share[i]) * lightAll[i];
                    blockFloor[i] = (1 - share[i]) * dark[i];
                }
                blockShare = mul(blockShare, blockLightFactor(blockLit, blockFloor, blockOnly, lightmapLinear(lm, 15, 0), dark, slots[BLOCK_LIGHT],
                        slots[BLOCK_LIGHT][3]));
            }
            float[] perLight = new float[3];
            for (int i = 0; i < 3; i++) perLight[i] = share[i] * skyFactor * tint[i] * se + blockShare[i];
            //W10: the ambient occlusion takes the sky light's ambient part and the lightmap's floor (AmbientOcclusion.occludedLight)
            float[] ao = {1, 1, 1};
            if (passRan && lighting[0] > 0) {
                float occlusion = AmbientOcclusion.strengthApplied(px.ao, lighting[0]);
                if (occlusion < 1) {
                    float[] floorShare = known ? AmbientOcclusion.floorShare(skyOnly, blockOnly, dark) : new float[3];
                    float ambient = LightingMath.sunShadingAt(0, skyLight, sunWeight, lighting[3]) * faceUnshade(shade, sunWeight);
                    float[] occludable = new float[3];
                    for (int i = 0; i < 3; i++) occludable[i] = share[i] * ambient * tint[i] * se + blockShare[i] * floorShare[i];
                    ao = AmbientOcclusion.occludedLight(perLight, occludable, occlusion);
                }
            }
            lit = new float[3];
            for (int i = 0; i < 3; i++) lit[i] = relit[i] * perLight[i] * ao[i];
            if (exposureMode(look, AtmosphereMath.ATMOSPHERE_NO_SKY)) lit = scale(lit, looked(NO_SKY_EXPOSURE, weight));
            if (isWater && floorWeight > 0) {
                float[] t = WaterMath.waterTransmittance(kind * water[0]);
                for (int i = 0; i < 3; i++) lit[i] = mix(lit[i], Math.max(lit[i], lightAll[i] * perLight[i] * RelightMath.WATER_ALBEDO), floorWeight * (1 - t[i]));
            }
            if (isWater) lit = WaterMath.waterColour(lit, kind * water[0], mul(scale(mul(mul(lightAll, perLight), ao), water[1]), slots[WATER_TINT]));
        }
        //2026-10-28: light sources glow; an ore's specks add their own light (its albedo, or vanilla's colour over vanilla's lightmap)
        float[] glow = slots[GLOW];
        if (emission > 0) {
            float[] glowing = mul(scale(scene, lightGlow(px.colour, glow[0] * (emissiveFluid ? FLUID_GLOW_SCALE : 1))), slots[GLOW_TINT]);
            float[] mixed = new float[3];
            for (int i = 0; i < 3; i++) mixed[i] = mix(lit[i], glowing[i], emission);
            lit = mixed;
        } else if (ore && !cloud && !px.fromLod && glow[1] > 0) {
            float[] base = new float[]{px.colour[0], px.colour[1], px.colour[2]};
            boolean readable = true;
            if (hasAlbedo) {
                base = px.albedo;
            } else if (known) {
                float[] lmd = lightmapDisplay(lm, block, sky);
                readable = Math.max(lmd[0], Math.max(lmd[1], lmd[2])) >= ORE_LIGHTMAP_MIN;
                for (int i = 0; i < 3; i++) base[i] = Math.min(px.colour[i] / Math.max(lmd[i], ORE_LIGHTMAP_MIN), 1);
            }
            //One pixel has no neighbours here, so no speck (the shader's oreSpeckAt reads the ore's pixels around it)
            if (readable) lit = add(lit, oreGlow(base, oreSpeck(px.colour, new float[0][]), bakedShade(px.normal), glow[1]));
        }
        int debug = (int) Math.floor(lightMode[0] + 0.5f);
        if (debug >= DEBUG_SKY_VIEW && debug <= DEBUG_SHARE_VIEW) return rgba(debugView(debug, known, skyT, blockT, share, sunPart), 0);
        if (debug == DEBUG_SOURCE_VIEW) return rgba(sourceView(px.light[2], px.fromLod, hasAlbedo), 0);
        float hazeSky = isWater ? RelightMath.skyShare(sky) : clamp01(skyT / 15);
        float amount = AtmosphereMath.hazeAmount(a, known && !cloud ? hazeSky : 1, px.fromLod);
        float sunWeight = a.mode() == AtmosphereMath.ATMOSPHERE_SKY ? WaterMath.sunOpenWeight(AtmosphereMath.dot(px.dir, a.sun())) : 0;
        float sunOpen = sunWeight > 0 ? WaterMath.sunOpenAt(sunShare, sunWeight) : 1;
        float[] hazed = AtmosphereMath.applyHazeOpen(a, lit, px.dir, px.dist, amount, sunOpen);
        float border = a.mode() == AtmosphereMath.ATMOSPHERE_SKY ? borderAmount(slots[BORDER_FOG], px.dir, px.dist, px.fromLod) : 0;
        if (border > 0) {
            float[] behind = add(AtmosphereMath.skyColour(a, px.dir), scale(AtmosphereMath.glowLobeOpen(a, px.dir, sunOpen),
                    AtmosphereMath.glowGain(AtmosphereMath.skyAirMass(px.dir[1]))));
            for (int i = 0; i < 3; i++) hazed[i] += (behind[i] - hazed[i]) * border;
        }
        //2026-10-28: the weather fog (BORDER .w): surfaces under the sky fade by distance (Gaussian) into the horizon's fog (2026-11-15, session
        // 25: the atmosphere's own colour, no longer vanilla's blue-grey fog hue)
        float weather = slots[BORDER_FOG][3];
        if (weather > 0 && a.mode() == AtmosphereMath.ATMOSPHERE_SKY && !cloud) {
            float k = weather * Math.min(px.dist, AtmosphereMath.HAZE_MAX_DISTANCE);
            float t = (float) Math.exp(-k * k * amount);
            float[] fog = AtmosphereMath.fogColour(a, px.dir);
            for (int i = 0; i < 3; i++) hazed[i] = fog[i] + (hazed[i] - fog[i]) * t;
        }
        float[] shown = scale(over(hazed, farClouds(a, slots, px.dir, px.cloudMarch)), underwaterExposure(look));
        if (cameraUnderwater(slots)) shown = underwaterView(px, slots, shown);
        return rgba(shown, passRan && !cloud ? WaterMath.reflectionMark(kind) : 0);
    }

    /** B18: the light debug views. */
    public static float[] debugView(int view, boolean known, float sky, float block, float[] share, float sunPart) {
        if (!known) return new float[]{DEBUG_UNKNOWN_RED, DEBUG_UNKNOWN_GREEN, DEBUG_UNKNOWN_BLUE};
        if (view == DEBUG_SKY_VIEW) {
            float v = PostMath.displayToLinear(clamp01(sky / 15));
            return new float[]{v, v, v};
        }
        if (view == DEBUG_BLOCK_VIEW) {
            float v = PostMath.displayToLinear(clamp01(block / 15));
            return new float[]{v, v, v};
        }
        float s = PostMath.luminance(share[0], share[1], share[2]);
        float sun = s * clamp01(sunPart);
        return new float[]{sun, 1 - s, s - sun};
    }

    /**
     * 2026-10-23, debug view 5: green the terrain light with an albedo, cyan without (source 2), blue the light volume, yellow the
     * LOD pass (1), else the unknown colour.
     */
    public static float[] sourceView(float source, boolean fromLod, boolean albedo) {
        if (source < 0.5f) return new float[]{DEBUG_UNKNOWN_RED, DEBUG_UNKNOWN_GREEN, DEBUG_UNKNOWN_BLUE};
        if (source > 1.5f) return albedo ? new float[]{0, 1, 0} : new float[]{0, 1, 1};
        return fromLod ? new float[]{1, 1, 0} : new float[]{0, 0, 1};
    }

    /** scene_copy.comp borderAmount: the border fog's share at a vanilla surface (dir, dist from the camera), 0 for LOD pixels or off. */
    public static float borderAmount(float[] borderFog, float[] dir, float dist, boolean fromLod) {
        if (borderFog[2] < 0.5f || fromLod) return 0;
        float d = (float) Math.hypot(dir[0] * dist, dir[2] * dist);
        float t = Math.max(0, Math.min(1, (d - borderFog[0]) / (borderFog[1] - borderFog[0])));
        return t * t * (3 - 2 * t);
    }

    private static float[] rgba(float[] c, float a) {
        return new float[]{c[0], c[1], c[2], a};
    }

    private static float[] add(float[] a, float[] b) {
        return new float[]{a[0] + b[0], a[1] + b[1], a[2] + b[2]};
    }

    private static float[] mul(float[] a, float[] b) {
        return new float[]{a[0] * b[0], a[1] * b[1], a[2] * b[2]};
    }

    private static float[] scale(float[] a, float s) {
        return new float[]{a[0] * s, a[1] * s, a[2] * s};
    }

    private static float max3(float[] a) {
        return Math.max(a[0], Math.max(a[1], a[2]));
    }

    static float mix(float a, float b, float t) {
        return a + (b - a) * t;
    }

    static float clamp01(float v) {
        return v > 0 ? Math.min(v, 1) : 0;
    }
}
