package net.vulkanmod.visuals.render;

import net.vulkanmod.visuals.config.ColourPresets;
import net.vulkanmod.visuals.vk.shader.ShaderFiles;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 2026-11-24 (the user's six Anime Nether references): under the Anime palette, in the Nether only, the small flames are dark red, the
 * fire is cel-shaded (a yellow body with sky blue blotches, coming and going: "나타났다 사라지는 방식으로") and, since 2026-12-03, the lava
 * is a toon lake: an even orange with a turquoise shore and bubbles; Default and Horror keep the Nether as it was.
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
     * 2026-12-02 (the user: "기존 용암 텍스쳐는 숨김처리 하고 흐르는 듯한 이펙트로 대체해줘"): vanilla's lava texture is hidden on every face.
     * 2026-12-03 (the user, with a video of a toon lava lake: "네더 용암의 색감을 원신 쪽에 좀 더 맞춰줘 ... 파란 느낌 테두리, 용암 버블, 불꽃이
     * 튀는 것, 용암에서 나오는 김, 용암의 모래 질감"): a pool's top is an even orange with soft dunes and sandy grain, its shore lapped by
     * turquoise swells; a fall's faces stream down in the same palette. Only a top takes the shore and the bubbles (seen from under a lava
     * ceiling, every face below was a shore). 2026-12-04 (the user: "블록 주변 흰색 선이 오히려 어색해보이는 거 같아"): no foam line, and
     * nothing of the swells white or cream (a first lighter turquoise read near white over the orange in game).
     */
    @Test
    void lavaIsAToonLakeWithATurquoiseShore() {
        //The texture hidden: the look reads no texel, its light is the glow of vanilla lava's mean texel (lava_still.png)
        assertTrue(LOOK.contains("vec3 netherLavaLook(ivec2 p, ivec2 size, vec3 plain, float dist, float pixelAngle, vec3 pos, float t, vec3 normal) {"));
        assertTrue(COPY.contains("lit = netherLavaLook(p, size, tintedGlow(vanillaToScene(plainLava)*lightGlow(plainLava, glowParams.x*FLUID_GLOW_SCALE)),"));
        assertEquals(212, constant("NETHER_LAVA_PLAIN_R"));
        assertEquals(90, constant("NETHER_LAVA_PLAIN_G"));
        assertEquals(18, constant("NETHER_LAVA_PLAIN_B"));
        String lava = LOOK.substring(LOOK.indexOf("vec3 netherLavaLook("));
        assertTrue(lava.contains("return colour*luminance(plain);"));
        assertFalse(lava.contains("lit"));
        assertFalse(LOOK.contains("NETHER_LAVA_BLUE"));
        assertFalse(LOOK.contains("NETHER_LAVA_TEXTURE"));
        //Every face: a pool's top and bottom flow, only the top takes the shore and the bubbles; a fall's faces stream down
        assertTrue(COPY.contains("dot(normalWorld, normalWorld) > 0.25 ? normalWorld : vec3(0.0, 1.0, 0.0));"));
        assertTrue(lava.contains("colour = pool*netherPoolLook(p, size, dist, pixel, footprint, pos, t, view, normal.y > 0.0);"));
        assertTrue(lava.contains("colour += (1.0 - pool)*netherLavaShade((netherFallHeat(pos, normal, footprint, t) - NETHER_LAVA_HEAT)*NETHER_FALL_SHADE);"));
        assertTrue(LOOK.contains("float down = pos.y + t*NETHER_FALL_SPEED;"));
        String pool = LOOK.substring(LOOK.indexOf("vec3 netherPoolLook("), LOOK.indexOf("vec3 netherLavaLook("));
        int guard = pool.indexOf("if (!top) {\n        return netherLavaShade(s);\n    }");
        assertTrue(guard >= 0 && guard < pool.indexOf("netherShore(p, size, pos)"));
        //The swells turquoise (green over blue over red), their lighter part too and far from a white (red well under green); no foam
        // line round the blocks, nor its beads
        assertTrue(constant("NETHER_RIM_G") > constant("NETHER_RIM_B") && constant("NETHER_RIM_B") > constant("NETHER_RIM_R"));
        assertTrue(constant("NETHER_RIM_PALE_G") > constant("NETHER_RIM_PALE_B") && constant("NETHER_RIM_PALE_B") > constant("NETHER_RIM_PALE_R"));
        assertTrue(constant("NETHER_RIM_PALE_R") < 0.5f * constant("NETHER_RIM_PALE_G"));
        assertFalse(LOOK.contains("NETHER_FOAM"));
        assertFalse(LOOK.contains("NETHER_BEAD"));
    }

    /**
     * 2026-12-04 (the user: "파란 테두리가 항상 있어야 할 필요는 없어", then "파란 테두리는 해변의 물결같은 이팩트로 만들어져야 해"): the
     * turquoise is swells lapping the shore, not a band round it. At a point of the shore one comes each SURF_PERIOD (the reference's waves
     * come every 3 to 4 s): a front born FAR out runs in to the shore and lands as a wash that drains back. Its phase changes along the
     * shore, so the swells run along it; nothing of a swell shows as its period starts or ends, so the loop has no jump; some swells do not
     * come. No pocket fill and no fixed stretches are left.
     */
    @Test
    void theShoreTakesSwellsLikeABeach() {
        String look = LOOK.substring(LOOK.indexOf("vec3 netherShoreLook(vec2 shore, vec2 x, float footprint, float t) {"), LOOK.indexOf("vec3 netherPoolLook("));
        assertTrue(look.contains("float cycle = t/NETHER_SURF_PERIOD"));
        assertTrue(look.contains("+ NETHER_SURF_PHASE_SPAN*galaxyNoise(vec3(x*NETHER_SURF_PHASE_SCALE, t*NETHER_SURF_PHASE_DRIFT + 71.0));"));
        assertTrue(constant("NETHER_SURF_PERIOD") >= 2.5f && constant("NETHER_SURF_PERIOD") <= 4.5f);
        //In to the shore, from FAR out
        assertTrue(look.contains("inner = (NETHER_SURF_FAR - 0.5*NETHER_SURF_BORN_WIDTH)*(1.0 - run);"));
        //Nothing at the period's start and end
        assertTrue(look.contains("life = smoothstep(0.0, NETHER_SURF_BORN, k);"));
        assertTrue(look.contains("life = 1.0 - smoothstep(NETHER_SURF_FADE, 1.0, m);"));
        assertTrue(constant("NETHER_SURF_FADE") < 1f);
        assertTrue(look.contains("return vec3(glow*shown, life*(line + specks - line*specks)*shown,"));
        assertTrue(look.contains("*life*solid*ripe*size;"));
        //The specks and the waves along the shore fade by the most a pixel spans on the face, not across the shore alone (2026-12-04, the
        // review: specks under a pixel tall kept full contrast where the shore runs away from the eye, and an inner corner cut them)
        assertTrue(look.contains("float spread = max(perPixel, footprint);"));
        assertTrue(look.contains("netherDetail(1.0/NETHER_SPECK_SCALE, spread)"));
        assertTrue(look.contains("netherDetail(1.0/NETHER_RIM_WOBBLE_SCALE, spread)"));
        assertFalse(look.contains("netherDetail(1.0/NETHER_SPECK_SCALE, perPixel)"));
        assertTrue(LOOK.contains("vec3 shore = netherShoreLook(netherShore(p, size, pos), pos.xz, footprint, t);"));
        //Some swells do not come
        assertTrue(look.contains("if (size <= 0.0) {"));
        assertTrue(constant("NETHER_SURF_SIZE_FROM") < constant("NETHER_SURF_SIZE_TO"));
        //The lighter turquoise mixed in by the look's third part
        assertTrue(LOOK.contains("netherLavaStop(NETHER_RIM_PALE_R, NETHER_RIM_PALE_G, NETHER_RIM_PALE_B, NETHER_RIM_PALE_LIGHT), shore.z);"));
        assertFalse(LOOK.contains("STRETCH"));
        assertFalse(LOOK.contains("POCKET"));
        assertFalse(LOOK.contains("netherShoreRay"));
    }

    /**
     * 2026-12-03 (in game, the screen searches: a pocket's band came out in jagged steps, the foam line in dashes scattered over the pool):
     * the shore is read block by block round the pixel, so its distance is the nearest shore block's square, exact. A block is a shore
     * where a block's face nearer than a test point, at the lava's level, stands in it (a bank, a rock, a pillar's foot, met by a ray
     * grazing it a block early), where the point shows something lower further off (the lava's edge over a drop), or a surface
     * level with the lava's; lava, anything drawn over the terrain (a strider, a lava pop: the composite's terrainDepth differs), a bridge
     * high over it, nothing drawn or an LOD are not (2026-12-04, the review: lava pops and striders made turquoise squares). Where
     * something is drawn over the test point the block's middle is tested instead (2026-12-04, in game: a spark over a channel's bank
     * broke its turquoise into orange rows).
     */
    @Test
    void theShoreIsReadBlockByBlock() {
        String shore = LOOK.substring(LOOK.indexOf("vec2 netherShore(ivec2 p, ivec2 size, vec3 pos) {"), LOOK.indexOf("vec3 netherShoreLook("));
        assertTrue(shore.contains("vec2 to = clamp(pos.xz, corner, corner + 1.0) - pos.xz;"));
        assertTrue(shore.contains("|| alphaCode(texelFetch(mainColour, q, 0).a) == EMISSIVE_FLUID_ALPHA_CODE) {"));
        assertTrue(shore.contains("for (int probe = 0; probe < 2; probe++) {"));
        int over = shore.indexOf("if (depth != texelFetch(terrainDepth, q, 0).r) {");
        assertTrue(over > 0 && shore.indexOf("at = corner + 0.5 - pos.xz;", over) > over);
        assertTrue(shore.contains("if (depth == FAR || clampedToLod(depth)) {"));
        assertTrue(shore.contains("if (hit.y < NETHER_SHORE_RISE) {"));
        assertTrue(shore.contains("ivec2 block = netherFaceBlock(pos + hit, (rel + hit).xz, tolerance, least) - ivec2(own);"));
        assertTrue(shore.contains("&& least < tolerance) {"));
        //The terrain's own depth is the composite's, taken while the look runs (VkDepthCapture.TERRAIN)
        assertTrue(COPY.contains("layout(binding = 32) uniform sampler2D terrainDepth;"));
        assertTrue(shore.contains("} else if (off <= tolerance || hit.y < -tolerance) {"));
        //The rise lets in a pillar's face within a block of the lava, not a bridge with two blocks of air under it
        assertTrue(constant("NETHER_SHORE_RISE") > 1f && constant("NETHER_SHORE_RISE") < 2f);
        //Every block within RANGE is in the window, and the window's bits fit a uint
        int reach = (int) intConstant("NETHER_SHORE_REACH");
        assertTrue(Math.ceil(constant("NETHER_SHORE_RANGE")) <= reach);
        assertTrue((2 * reach + 1) * (2 * reach + 1) <= 32);
        //A swell's front is born FAR out (its middle, in the waved distance) and its wash stays inside where the swells fade out (from
        // RIM_END); its specks and the wobble can reach into that fade, where they dim smoothly; all of it is gone by RANGE, so no shore
        // beyond the window shows
        assertTrue(constant("NETHER_SURF_FAR") <= constant("NETHER_RIM_END"));
        assertTrue(constant("NETHER_SURF_WASH") < constant("NETHER_RIM_END"));
        assertTrue(constant("NETHER_RIM_END") < constant("NETHER_SHORE_RANGE"));
        assertTrue(LOOK.contains("*(1.0 - smoothstep(NETHER_RIM_END, NETHER_SHORE_RANGE, shore.x));"));
    }

    /**
     * 2026-12-04 (in game): the block a face met in front of a test point belongs to. A side face is crossed along its own axis only:
     * nudged along the ray, a ray grazing a pillar's corner came out in the lava beside it and made that lava a shore. A top face is
     * crossed along the ray: unmoved, a bank's edge read a hair past itself made the channel's lava beside it a shore (specks in its band).
     * The shore and the bubbles' dry check read it the same way.
     */
    @Test
    void aFaceIsReadIntoItsOwnBlock() {
        String face = LOOK.substring(LOOK.indexOf("ivec2 netherFaceBlock(vec3 met, vec2 ahead, float tolerance, out float least) {"),
                LOOK.indexOf("bool netherTerrainAt("));
        assertTrue(face.contains("vec2 into = face.x == least ? vec2(sign(ahead.x), 0.0) : face.z == least ? vec2(0.0, sign(ahead.y))"));
        assertTrue(face.contains(": ahead/max(length(ahead), 1e-4);"));
        assertTrue(face.contains("return ivec2(floor(met.xz + into*tolerance));"));
        String dry = LOOK.substring(LOOK.indexOf("bool netherDryAt("), LOOK.indexOf("float netherBubble("));
        assertTrue(dry.contains("netherFaceBlock(x + (hit - point), hit.xz, tolerance, least) == ivec2(floor(x.xz)) && least < tolerance"));
        assertFalse(LOOK.contains("/far*tolerance"));
    }

    /** The body's stops, trough to glint: each brighter than the last, all an orange (never a red nor an olive), blue under green. */
    @Test
    void theBodyIsAnEvenOrange() {
        String[] stops = {"TROUGH", "BODY", "CREST", "GLINT"};
        for (int i = 0; i < stops.length; i++) {
            String a = "NETHER_LAVA_" + stops[i];
            float g = constant(a + "_G") / constant(a + "_R");
            assertTrue(g > 0.3f && g < 0.5f, a);
            assertTrue(constant(a + "_B") < constant(a + "_G"), a);
            if (i > 0) assertTrue(constant(a + "_LIGHT") > constant("NETHER_LAVA_" + stops[i - 1] + "_LIGHT"), a);
        }
    }

    /** The bubbles: the shader's NETHER_BUBBLE_* and hashes are LavaBubbleMath's, so a pop's flame (LavaVents) stands on its dome. */
    @Test
    void theBubblesAreLavaBubbleMaths() {
        assertEquals(LavaBubbleMath.CELL, constant("NETHER_BUBBLE_CELL"));
        assertEquals(LavaBubbleMath.SHARE, constant("NETHER_BUBBLE_SHARE"));
        assertEquals(LavaBubbleMath.PERIOD_MIN, constant("NETHER_BUBBLE_PERIOD_MIN"));
        assertEquals(LavaBubbleMath.PERIOD_MAX, constant("NETHER_BUBBLE_PERIOD_MAX"));
        assertEquals(LavaBubbleMath.JITTER, constant("NETHER_BUBBLE_JITTER"));
        assertEquals(LavaBubbleMath.RADIUS_MIN, constant("NETHER_BUBBLE_RADIUS_MIN"));
        assertEquals(LavaBubbleMath.RADIUS_MAX, constant("NETHER_BUBBLE_RADIUS_MAX"));
        assertEquals(LavaBubbleMath.GROW, constant("NETHER_BUBBLE_GROW"));
        assertEquals(LavaBubbleMath.SINK, constant("NETHER_BUBBLE_SINK"));
        assertEquals(LavaBubbleMath.RING, constant("NETHER_BUBBLE_RING"));
        assertEquals(LavaBubbleMath.RING_REACH, constant("NETHER_BUBBLE_RING_REACH"));
        assertEquals(LavaBubbleMath.RISE, constant("NETHER_BUBBLE_RISE"));
        assertEquals(LavaBubbleMath.SHIFT, constant("NETHER_BUBBLE_SHIFT"));
        String bubble = LOOK.substring(LOOK.indexOf("float netherBubble("));
        int k = LavaBubbleMath.STRIDE;
        assertTrue(bubble.contains("ivec2 cell = ivec2(floor(pos.xz/NETHER_BUBBLE_CELL));"));
        assertTrue(bubble.contains("int level = int(floor(pos.y));"));
        assertTrue(bubble.contains("if (galaxyHash(ivec3(cell.x, level, cell.y)) >= NETHER_BUBBLE_SHARE) {"));
        assertTrue(bubble.contains("galaxyHash(ivec3(cell.x, level + " + k + ", cell.y))"));
        assertTrue(bubble.contains("float s = mod(t + galaxyHash(ivec3(cell.x, level + " + k + "*2, cell.y))*period, period);"));
        //The centre and the radius from the cell alone (LavaVents looks down the centre's column before it knows the level)
        assertTrue(bubble.contains("galaxyHash(ivec3(cell.x, " + k + "*3, cell.y))"));
        assertTrue(bubble.contains("galaxyHash(ivec3(cell.x, " + k + "*4, cell.y))"));
        assertTrue(bubble.contains("galaxyHash(ivec3(cell.x, " + k + "*5, cell.y))"));
        assertTrue(bubble.contains("vec2 centre = (vec2(cell) + 0.5 + "));
        //No dome where the centre is on a bank (LavaVents pops only a centre over lava)
        assertTrue(bubble.contains("netherDryAt(p, size, pos, vec3(centre.x, pos.y, centre.y))"));
        //The raise toward the eye LavaBubbleMath.shownApex mirrors (the flame stands on the crest as drawn)
        assertTrue(bubble.contains("float steep = max(eye.y, 0.05)/across;"));
        assertTrue(bubble.contains("float shift = min(height/steep, NETHER_BUBBLE_SHIFT);"));
        assertTrue(bubble.contains("vec2 q = at + toEye*shift;"));
    }

    private static float intConstant(String name) {
        String key = "const int " + name + " = ";
        int at = LOOK.indexOf(key);
        assertTrue(at >= 0, name);
        return Integer.parseInt(LOOK.substring(at + key.length(), LOOK.indexOf(';', at)));
    }

    private static float constant(String name) {
        String key = "const float " + name + " = ";
        int at = LOOK.indexOf(key);
        assertTrue(at >= 0, name);
        return Float.parseFloat(LOOK.substring(at + key.length(), LOOK.indexOf(';', at)));
    }
}
