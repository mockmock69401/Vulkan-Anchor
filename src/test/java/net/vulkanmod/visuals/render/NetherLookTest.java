package net.vulkanmod.visuals.render;

import net.vulkanmod.visuals.config.ColourPresets;
import net.vulkanmod.visuals.vk.shader.ShaderFiles;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 2026-11-24 (the user's six Anime Nether references): under the Anime palette, in the Nether only, the small flames are dark red, the
 * fire is cel-shaded (a yellow body with sky blue blotches, coming and going: "나타났다 사라지는 방식으로") and, since 2026-12-02, the lava
 * flows in long streaks with its shore a glowing rift's edge; Default and Horror keep the Nether as it was.
 */
class NetherLookTest {
    private static final String COPY = ShaderFiles.read("post/scene_copy.comp").replace(String.valueOf((char) 13), "");
    private static final String LOOK = ShaderFiles.read("post/netherlook.glsl").replace(String.valueOf((char) 13), "");
    private static final String LIGHTING = ShaderFiles.read("post/lighting.glsl").replace(String.valueOf((char) 13), "");

    @Test
    void onlyTheAnimeNether() {
        assertTrue(DimensionUniforms.netherLook(DimensionUniforms.Kind.HOT, ColourPresets.ANIME));
        for (int palette : new int[]{ColourPresets.DEFAULT, ColourPresets.HORROR, ColourPresets.CUSTOM}) {
            assertFalse(DimensionUniforms.netherLook(DimensionUniforms.Kind.HOT, palette), "palette " + palette);
        }
        assertFalse(DimensionUniforms.netherLook(DimensionUniforms.Kind.OTHER, ColourPresets.ANIME));
        assertFalse(DimensionUniforms.netherLook(DimensionUniforms.Kind.END, ColourPresets.ANIME));
        assertEquals(0, DimensionUniforms.off().netherLook());
        assertEquals(1, DimensionUniforms.off().withNetherLook(1).withGalaxy(0).withStarShadow(0).withPortalLook(2).netherLook());
        assertTrue(COPY.contains("#import <vulkanmod:visuals/post/netherlook.glsl>"));
        assertTrue(COPY.contains("if (endLightParams.w > 0.5 && !fromLod) {"));
    }

    /** A fire's quads carry their own mark (243), a light source's like the others' (free at both stages of the terrain shaders). */
    @Test
    void fireHasItsOwnMark() {
        assertEquals(243, Math.round(FoliageMarker.FIRE_ALPHA * 255 - 0.25f));
        assertEquals(243, LightingMath.FIRE_ALPHA_CODE);
        assertTrue(LightingMath.isEmissiveCode(LightingMath.FIRE_ALPHA_CODE));
        assertTrue(LIGHTING.contains("const int FIRE_ALPHA_CODE = 243;"));
        assertTrue(LIGHTING.contains("return code == EMISSIVE_ALPHA_CODE || code == EMISSIVE_FLUID_ALPHA_CODE || code == FIRE_ALPHA_CODE;"));
        //Not one of terrain.vsh's vertex marks (wind 248-250, water 247, hanging 144-239)
        int code = LightingMath.FIRE_ALPHA_CODE;
        assertTrue(code > FoliageMarker.HANG_BASE + 4 * FoliageMarker.HANG_LEVELS - 1 && code < 247);
        //Outside a build thread no block is a fire: the light source's mark as before
        assertEquals(FoliageMarker.EMISSIVE_ALPHA, FoliageMarker.alpha(null, 1f, true));
    }

    /**
     * The small flames dark red (red well over green and blue); the embers keep the palette's colour ("불씨만 되돌려줘"); the smoke a warm ash
     * ("일반 불은 끝 부분이 회색으로 보이고 있어": red over green over blue, no grey).
     */
    @Test
    void theSmallFlamesAreDarkRed() {
        assertEquals(2, net.vulkanmod.visuals.particle.ParticleLookAccess.netherAnimeColours().length);
        int flames = net.vulkanmod.visuals.particle.ParticleLookAccess.netherAnimeColour("flames");
        int r = (flames >> 16) & 0xFF, g = (flames >> 8) & 0xFF, b = flames & 0xFF;
        assertTrue(r < 200 && r > 3 * g && r > 3 * b, Integer.toHexString(flames));
        assertEquals(-1, net.vulkanmod.visuals.particle.ParticleLookAccess.netherAnimeColour("embers"));
        int smoke = net.vulkanmod.visuals.particle.ParticleLookAccess.netherAnimeColour("smoke");
        int sr = (smoke >> 16) & 0xFF, sg = (smoke >> 8) & 0xFF, sb = smoke & 0xFF;
        assertTrue(sr > sg + 40 && sg > sb, Integer.toHexString(smoke));
    }

    /** "영혼불은 일반불과 구분이 잘 안가. 영혼불을 본래의 색으로 되돌리고": soul fire and a soul campfire keep a light source's mark. */
    @Test
    void soulFireKeepsItsOwnLook() {
        String marker = readSource("net/vulkanmod/visuals/render/FoliageMarker.java");
        assertTrue(marker.contains("if (state.is(net.minecraft.world.level.block.Blocks.SOUL_FIRE) || state.is(net.minecraft.world.level.block.Blocks.SOUL_CAMPFIRE)) {"));
    }

    private static String readSource(String path) {
        try {
            return java.nio.file.Files.readString(java.nio.file.Path.of("src/main/java", path)).replace(String.valueOf((char) 13), "");
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /**
     * 2026-11-25 (the user: "테두리를 기준으로 잡지 말고 ... 얼룩처럼"): the flame looks at no neighbour and has no fringe outside it; its blue
     * blotches drift with noise fixed in the world.
     */
    @Test
    void theFlameHasNoRim() {
        assertFalse(LOOK.contains("netherFireFringe"));
        assertFalse(COPY.contains("netherFireFringe"));
        assertTrue(LOOK.contains("vec3 netherFireLook(vec3 lit, vec3 vanilla, vec3 pos, float t) {"));
        assertTrue(LOOK.contains("netherNoise(vec3(pos.xz*NETHER_FIRE_BLOTCH_SCALE + pos.y*0.7, t*NETHER_FIRE_BLOTCH_SPEED))"));
        String fire = LOOK.substring(LOOK.indexOf("vec3 netherFireLook("), LOOK.indexOf("vec3 netherLavaPlain("));
        assertFalse(fire.contains("texelFetch"));
        //"일반불에 흰색 느낌을 줄여줘": no white heart, and no blotch over a flame's dim tips (where it fell to a grey)
        assertFalse(fire.contains("vec3(1.0)"));
        assertTrue(fire.contains("*smoothstep(NETHER_FIRE_BLOTCH_BRIGHT_FROM, NETHER_FIRE_BLOTCH_BRIGHT_TO, m);"));
    }

    /**
     * 2026-12-02 (the user, with a video of a glowing rift in a night sky: "네더에서의 용암 얼룩을 영상과 같이 표현했으면 좋겠어. 이펙트만 참고하고
     * 색은 용암에 어울리는 색으로 바꿔줘. 기존 용암 텍스쳐는 숨김처리 하고 흐르는 듯한 이펙트로 대체해줘"): vanilla's lava texture is hidden on
     * every face; a pool flows in long streaks, its shore is the rift's torn glowing edge in lava's colours (the cyan is gone), and a fall's
     * faces stream down in the same colours. Only a top takes the edge (seen from under a lava ceiling, every face below was a shore).
     */
    @Test
    void lavaFlowsAndItsShoreGlows() {
        //The texture hidden: the look reads no texel, its light is the glow of vanilla lava's mean texel (lava_still.png)
        assertTrue(LOOK.contains("vec3 netherLavaLook(ivec2 p, ivec2 size, vec3 plain, float dist, float pixelAngle, vec3 pos, float t, vec3 normal) {"));
        assertTrue(COPY.contains("lit = netherLavaLook(p, size, tintedGlow(vanillaToScene(plainLava)*lightGlow(plainLava, glowParams.x*FLUID_GLOW_SCALE)),"));
        assertEquals(212, constant("NETHER_LAVA_PLAIN_R"));
        assertEquals(90, constant("NETHER_LAVA_PLAIN_G"));
        assertEquals(18, constant("NETHER_LAVA_PLAIN_B"));
        String lava = LOOK.substring(LOOK.indexOf("vec3 netherLavaLook("));
        assertTrue(lava.contains("return netherHeat(heat)*luminance(plain);"));
        assertFalse(lava.contains("lit"));
        assertFalse(LOOK.contains("NETHER_LAVA_BLUE"));
        assertFalse(LOOK.contains("NETHER_LAVA_TEXTURE"));
        //Every face: a pool's top flows and takes the edge, a fall's faces (the normal is passed whole) stream down
        assertTrue(COPY.contains("dot(normalWorld, normalWorld) > 0.25 ? normalWorld : vec3(0.0, 1.0, 0.0));"));
        assertTrue(lava.contains("heat = pool*(normal.y > 0.0 ? netherEdgeHeat(body, p, size, dist, pixel, footprint, pos.xz, t) : body);"));
        assertTrue(lava.contains("heat += (1.0 - pool)*netherFallHeat(pos, normal, footprint, t);"));
        assertTrue(LOOK.contains("float down = pos.y + t*NETHER_FALL_SPEED;"));
        //The edge's core is hotter than the ramp's white, so it blooms; the body never passes the white
        assertTrue(LOOK.contains("mix(NETHER_PULSE_CORE_LOW, NETHER_EDGE_CORE_HEAT, pulse)"));
        assertTrue(LOOK.contains("return clamp(NETHER_LAVA_HEAT + streaks.x + NETHER_ENVELOPE_HEAT*(e - 0.5)"));
        assertTrue(constant("NETHER_EDGE_CORE_HEAT") > 1);
        assertTrue(LOOK.contains("clamp((h - NETHER_HEAT_PALE_AT)/(1.0 - NETHER_HEAT_PALE_AT), 0.0, NETHER_HEAT_OVER));"));
        //A narrow channel keeps the glow in proportion to its width, its two banks found along the axis their taps share
        assertTrue(LOOK.contains("NETHER_EDGE_NARROW_SHARE*shore.y"));
        assertTrue(LOOK.contains("axis += vec2(cos(2.0*a), sin(2.0*a));"));
        //Neither a pillar in front of the lava nor the face of one standing in it is a shore, only that face's foot (in game: a glowing
        // line ran up a pillar's sides); nor a particle over the lava, which has lava again just past it (in game: a ring of glow round
        // each lava pop). Both are asked of the boundary a search meets, so the halving stays one-sided
        assertTrue(LOOK.contains("return (mat3(invView)*met).y - surface < NETHER_SHORE_RISE && netherShoreClear(p + ivec2(round(dir*(hi + beyond))), size, cover, past)"));
        //Nor a pixel with nothing drawn or an LOD
        assertTrue(LOOK.contains("if (depth == FAR || clampedToLod(depth)) {"));
    }

    /**
     * The heat ramp: darker always goes toward red, as a cooling body's glow does, never to a dim yellow (2026-11-24: "내려오는 용암과
     * 바닥용암이 겹치는 부분에서 색감이 이상하게 보이고 있어", a shaded yellow read as a dull olive): from the crimson trough to the white-hot core
     * every stop is brighter and greener (relative to red) than the last.
     */
    @Test
    void coolerLavaIsRedderNeverOlive() {
        String[] stops = {"DEEP", "RED", "ORANGE", "GOLD", "PALE", "WHITE"};
        for (int i = 1; i < stops.length; i++) {
            String a = "NETHER_HEAT_" + stops[i - 1], b = "NETHER_HEAT_" + stops[i];
            assertTrue(constant(b + "_LIGHT") > constant(a + "_LIGHT"), b);
            assertTrue(constant(b + "_G") / constant(b + "_R") > constant(a + "_G") / constant(a + "_R"), b);
        }
    }

    private static float constant(String name) {
        String key = "const float " + name + " = ";
        int at = LOOK.indexOf(key);
        assertTrue(at >= 0, name);
        return Float.parseFloat(LOOK.substring(at + key.length(), LOOK.indexOf(';', at)));
    }
}
