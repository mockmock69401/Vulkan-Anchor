package net.vulkanmod.visuals.render;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** P7l design 3.4, 3.5: the relighting maths that lightvolume.glsl and scene_copy.comp mirror. */
class RelightMathTest {
    @Test
    void theSunLiftsTheSkyAndShadeKeepsIt() {
        assertEquals(15f, RelightMath.liftedSky(4, RelightMath.lift(1, 1)), 1e-6f);
        assertEquals(4f, RelightMath.liftedSky(4, RelightMath.lift(0, 1)), 1e-6f);
        assertEquals(9.5f, RelightMath.liftedSky(4, RelightMath.lift(1, 0.5f)), 1e-6f);
        assertEquals(0f, RelightMath.lift(1, 0));
        assertEquals(1f, RelightMath.lift(3, 2));
    }

    @Test
    void aCaveWithoutSkyLightIsNotLiftedByTheSun() {
        assertEquals(0f, RelightMath.liftedSky(0, RelightMath.lift(1, 1)), 0f);
        assertEquals(0.5f + 14.5f * 0.5f, RelightMath.liftedSky(0.5f, RelightMath.lift(1, 1)), 1e-6f);
        assertEquals(15f, RelightMath.liftedSky(1, RelightMath.lift(1, 1)), 0f);
        String glsl = net.vulkanmod.visuals.vk.shader.ShaderFiles.read("post/lightvolume.glsl");
        assertTrue(glsl.contains("return sky + (15.0 - sky)*clamp(lift, 0.0, 1.0)*clamp(sky, 0.0, 1.0);"));
    }

    @Test
    void theGainStopsAtFour() {
        assertEquals(2f, RelightMath.gain(0.25f, 0.5f), 1e-6f);
        assertEquals(RelightMath.MAX_GAIN, RelightMath.gain(0.01f, 1f), 0f);
        assertEquals(RelightMath.MAX_GAIN, RelightMath.gain(0f, 1f), 0f);
        assertEquals(1f, RelightMath.gain(0.3f, 0.3f), 1e-6f);
    }

    @Test
    void sunShadingCountsAsFarAsTheSkyIsSeen() {
        assertEquals(0f, RelightMath.skyShare(0));
        assertEquals(1f, RelightMath.skyShare(15), 0f);
        assertEquals(0.25f, RelightMath.vis(7.5f), 1e-6f);
    }

    /** Design 3.5: an island's shade on the sea sees the sky sideways; cave water does not. */
    @Test
    void waterSeesTheSkySideways() {
        assertEquals(1f, RelightMath.waterSky(0, RelightMath.side(new int[]{15, 15, 15, 15, 15, 15, 15, 15})), 0f);
        assertEquals(0f, RelightMath.waterSky(0, RelightMath.side(new int[]{0, -1, 0, 0, 0, 0, 0, 0})), 0f);
        //2026-11-19: the brightest direction, faded in by the share of the horizon seen open: one doorway lifts nothing, two half,
        // a roof open on two sides (three directions or more) as before
        assertEquals(0f, RelightMath.side(new int[]{-1, 0, 15, 0, 0, 0, 0, 0}), 0f);
        assertEquals(0.5f, RelightMath.side(new int[]{15, 15, 0, 0, 0, 0, 0, 0}), 1e-6f);
        assertEquals(1f, RelightMath.side(new int[]{15, 15, 15, 0, 0, 0, 0, 0}), 0f);
        assertEquals(1f, RelightMath.side(new int[]{15, 15, 15, 15, 15, 15, 0, 0}), 0f);
        assertEquals(RelightMath.vis(12), RelightMath.waterSky(12, 0.2f), 1e-6f);
        assertEquals(15f, RelightMath.waterLiftedSky(3, 1), 0f);
        assertEquals(7f, RelightMath.waterLiftedSky(7, 0.1f), 0f);
    }

    /** 2026-12-06: the side sky's grid stays on the world when the camera crosses a block (the water's shade kept its shape) */
    @Test
    void theSideGridStaysOnTheWorld() {
        //World x 103.7 seen from the camera's block 100 and from 101: one corner (100), one weight ((103.7 - 0.5 - 100)/4)
        assertEquals(100, RelightMath.sideCorner(100, 3.7f));
        assertEquals(100, RelightMath.sideCorner(101, 2.7f));
        assertEquals(0.8f, RelightMath.sideWeight(100, 3.7f), 1e-5f);
        assertEquals(0.8f, RelightMath.sideWeight(101, 2.7f), 1e-5f);
        //Negative coordinates: world x -3.8 (h -4.3) lies in the grid cell from -8
        assertEquals(-8, RelightMath.sideCorner(-5, 1.2f));
        assertEquals(-8, RelightMath.sideCorner(-3, -0.8f));
        assertEquals(0.925f, RelightMath.sideWeight(-5, 1.2f), 1e-5f);
        assertEquals(0.925f, RelightMath.sideWeight(-3, -0.8f), 1e-5f);
    }

    /** 2026-11-20: water whose sky light is already full (sunlit, lifted to 15) keeps 15 whatever it sees sideways, so the shader skips the walk. */
    @Test
    void fullSkyLightSkipsTheSideWalk() {
        for (float sky = 0; sky <= 15; sky += 0.5f) {
            for (float side = -0.5f; side <= 1.5f; side += 0.25f) {
                assertEquals(15f, RelightMath.waterLiftedSky(15, RelightMath.waterSky(sky, side)), 0f);
            }
        }
        assertEquals(15f, RelightMath.liftedSky(9, RelightMath.lift(1, 1)), 0f);
        String comp = net.vulkanmod.visuals.vk.shader.ShaderFiles.read("post/scene_copy.comp");
        assertTrue(comp.contains("if (water && !fromLod && lightMode.z > 0.5 && skyT < 15.0) {"));
        //2026-12-06: the lift (the sun's or the moon's visibility x lightFrac.w) also lifts sky-0 water that sees open air sideways
        assertTrue(comp.contains("float lift = passRan ? clamp(visibility, 0.0, 1.0)*clamp(lightFrac.w, 0.0, 1.0) : 0.0;"));
        assertTrue(comp.contains("skyT = max(max(skyT, 15.0*waterSky(sky, side)), waterOpenLifted(sky, lift, side));"));
    }

    /** 2026-11-19: the ring counts only through open air: a cave pool behind rock does not see the open air outside it. */
    @Test
    void theSideSkyNeedsOpenAirOnTheWay() {
        int[] east = {RelightMath.SIDE_FAR, 0}, diagonal = {RelightMath.SIDE_DIAGONAL_FAR, -RelightMath.SIDE_DIAGONAL_FAR};
        //the cells sit at the near and far rings
        assertArrayEquals(new int[]{RelightMath.SIDE_NEAR, 0}, RelightMath.sideCell(east, RelightMath.SIDE_STEPS / 2 - 1));
        assertArrayEquals(new int[]{RelightMath.SIDE_DIAGONAL_NEAR, -RelightMath.SIDE_DIAGONAL_NEAR}, RelightMath.sideCell(diagonal, 1));
        assertArrayEquals(new int[]{-RelightMath.SIDE_DIAGONAL_FAR, 0}, RelightMath.sideCell(new int[]{-23, 0}, 3));
        //an island's shade on the sea: open air under it, its sky light rising toward the open sea (8 blocks a cell, 1 level a block)
        assertEquals(15, RelightMath.sideSeen(0, new int[]{5, 13, 15, 15}, east));
        //water under an overhang beside the open sea
        assertEquals(15, RelightMath.sideSeen(12, new int[]{15, 15, 15, 15}, east));
        //a cave pool: rock between it and the open air outside the hill
        assertEquals(0, RelightMath.sideSeen(0, new int[]{0, 0, 15, 15}, east));
        assertEquals(0, RelightMath.sideSeen(0, new int[]{0, 15, 15, 15}, east));
        //a sealed room: the near ring is still inside, the far ring outside
        assertEquals(0, RelightMath.sideSeen(0, new int[]{0, 0, 0, 15}, east));
        //a tunnel out to a cave mouth: open air all the way, the light rising toward the mouth
        assertEquals(15, RelightMath.sideSeen(0, new int[]{0, 7, 15, 15}, east));
        //a pillar of rock beside lit water hides what lies behind it
        assertEquals(0, RelightMath.sideSeen(12, new int[]{0, 15, 15, 15}, east));
        //an unknown cell ends the walk: only the near ring was reached
        assertEquals(11, RelightMath.sideSeen(3, new int[]{9, 11, -1, 15}, east));
        assertEquals(0, RelightMath.sideSeen(0, new int[]{-1, 0, 15, 15}, east));
        //a diagonal's cells are 5-6 blocks apart on each axis: Manhattan distance (10, then 12)
        assertEquals(15, RelightMath.sideSeen(0, new int[]{0, 9, 15, 15}, diagonal));
        assertEquals(0, RelightMath.sideSeen(0, new int[]{0, 0, 15, 15}, diagonal));
        //the 4 nearest cells blend bilinearly
        assertEquals(0.5f, RelightMath.sideBlend(0, 1, 0, 1, 0.5f, 0.3f), 1e-6f);
        assertEquals(0.25f, RelightMath.sideBlend(0, 0, 0, 1, 0.5f, 0.5f), 1e-6f);
        assertEquals(1f, RelightMath.sideBlend(0, 0, 0, 1, 1, 1), 0f);
    }

    /**
     * 2026-12-06 (per-pixel light audit, Nightfall Craft: hard stair-stepped edges on the shade under a big tree; a first fix lit a cave
     * pool with one doorway in diagonal patches): a grid corner walks from its own cell's level, the same for every water pixel, and the
     * pixel trusts it by how far that level lies from its own for the distance between them; a wall between them leaves it nothing.
     */
    @Test
    void aCornerWalksFromItsOwnCellAndThePixelTrustsIt() {
        int[] west = {-RelightMath.SIDE_FAR, 0};
        int[] fromWest = {15, 15, 15, 15};
        //Under a roof open to the west only: the west and the two west diagonals reach the open sky, the rest meet rock
        int[][] levels = new int[RelightMath.SIDE_DIRECTIONS][];
        int[][] ring = RelightMath.ring();
        for (int i = 0; i < RelightMath.SIDE_DIRECTIONS; i++) {
            levels[i] = ring[RelightMath.SIDE_DIRECTIONS + i][0] < 0 ? fromWest : new int[]{0, 0, 0, 0};
        }
        //The air's sky light falls 1 a block east from the corner's 9; the water is a level under the air above it, dithered a quarter
        // step down: every pixel between this corner and the next ones trusts it fully and gets the corner's whole value
        for (float p = 0; p < RelightMath.SIDE_GRID; p += 0.0625f) {
            for (float q : new float[]{0, 1.5f, 3.9f}) {
                float sky = 9 - p - 1.25f;
                assertEquals(1f, RelightMath.sideTrust(9, sky, new float[]{p, q}), 0f, "pixel " + p + ", " + q);
                assertEquals(1f, RelightMath.sideSkyCell(9, sky, new float[]{p, q}, levels), 0f, "pixel " + p + ", " + q);
                //a gradient along both axes (the air falling 1 a block toward the pixel on each)
                assertEquals(1f, RelightMath.sideTrust(9, 9 - p - q - 1.25f, new float[]{p, q}), 0f);
            }
        }
        //Walked from the water's own level instead, the corner's bright side read as a wall past a threshold of that level: its value
        // flipped between neighbouring pixels. The walk from the corner's own level reaches it from every pixel
        assertEquals(0, RelightMath.sideSeen(9 - 1 - 1.25f, fromWest, west));
        assertEquals(15, RelightMath.sideSeen(9, fromWest, west));
        //Trust fades over SIDE_START_SOFT levels past the distance plus SIDE_START_SLACK: no step between pixels
        assertEquals(0.5f, RelightMath.sideTrust(9, 9 - 1 - RelightMath.SIDE_START_SLACK - 1, new float[]{1, 0}), 1e-5f);
        assertEquals(0f, RelightMath.sideTrust(9, 9 - 1 - RelightMath.SIDE_START_SLACK - RelightMath.SIDE_START_SOFT, new float[]{1, 0}), 1e-5f);
        //The sky nibble decides: a corner at sky 0 with block light (a torch's air, an opaque light block such as glowstone, 0xF0) walks
        // as rock does, from the water's level; block light beside sky light changes nothing
        for (int own : new int[]{0x40, 0xF0, 0x30}) {
            assertEquals(RelightMath.sideSkyCell(0, 6, new float[]{2, 1.5f}, levels), RelightMath.sideSkyCell(own, 6, new float[]{2, 1.5f}, levels), 0f);
        }
        assertEquals(RelightMath.sideSkyCell(9, 7.75f, new float[]{0, 0}, levels), RelightMath.sideSkyCell(0x59, 7.75f, new float[]{0, 0}, levels), 0f);
        //A wall: open air at 15 on the far side of rock from sky-0 water counts for nothing from any corner of its grid cell
        for (float[] start : new float[][]{{-2, 0}, {0.5f, 0.5f}, {3.9f, 3.9f}, {-3.9f, 3.9f}}) {
            assertEquals(0f, RelightMath.sideSkyCell(15, 0, start, levels), 0f);
        }
        //a sky-4 pool behind rock as well, within its grid cell
        assertEquals(0f, RelightMath.sideSkyCell(15, 4, new float[]{2, 2}, levels), 0f);
        //An unknown corner gives nothing; a solid one walks from the water's level with its first step faded, not cut: 8 blocks to a
        // 15 from sky 7 passes, from 6 half, from 5 not (cut, the water's level 6.9 to 7 flipped it from none to all)
        assertEquals(0f, RelightMath.sideSkyCell(-1, 9, new float[]{0, 0}, levels), 0f);
        assertEquals(15f, RelightMath.sideSeenSoft(7, fromWest, west), 0f);
        assertEquals(7.5f, RelightMath.sideSeenSoft(6, fromWest, west), 1e-5f);
        assertEquals(0f, RelightMath.sideSeenSoft(5, fromWest, west), 0f);
        assertEquals(0, RelightMath.sideSeen(6.9f, fromWest, west));
        //(the west diagonals' first cells are 10 blocks away: 9 levels up from 6 passes them whole)
        assertEquals(RelightMath.side(new float[]{0, 7.5f, 0, 0, 0, 0, 15, 15}),
                RelightMath.sideSkyCell(0, 6, new float[]{0, 0}, levels), 1e-5f);
        //the start from each corner: the pixel's offset from the near corner, less a grid cell from the far one
        assertEquals(3.2f, RelightMath.sideStart(100, 3.7f, false), 1e-5f);
        assertEquals(3.2f - RelightMath.SIDE_GRID, RelightMath.sideStart(100, 3.7f, true), 1e-5f);
        assertEquals(RelightMath.sideStart(100, 3.7f, false), RelightMath.sideStart(101, 2.7f, false), 1e-5f);
    }

    /**
     * 2026-12-06 (per-pixel light audit, Nightfall Craft: moonlit water under a big tree in dark patches): sky-0 water that sees open
     * air sideways is lifted where the light reaches, as sky-1 water is; a cave pool (side 0) is not.
     */
    @Test
    void skyZeroWaterThatSeesOpenAirIsLifted() {
        assertEquals(0f, RelightMath.waterOpenLifted(0, 1, 0), 0f);
        assertEquals(15f, RelightMath.waterOpenLifted(0, 1, RelightMath.SIDE_OPEN_LOW), 0f);
        assertEquals(15f, RelightMath.waterOpenLifted(0, 1, 0.5f), 0f);
        assertEquals(7.5f, RelightMath.waterOpenLifted(0, 1, RelightMath.SIDE_OPEN_LOW / 2), 1e-5f);
        //the reported patch: side 0.1 where the moon reached it
        assertTrue(RelightMath.waterOpenLifted(0, 1, 0.1f) > 13f);
        assertEquals(0f, RelightMath.waterOpenLifted(0, 0, 1), 0f);
        assertEquals(7.5f, RelightMath.waterOpenLifted(0, 0.5f, 1), 1e-5f);
        for (float sky : new float[]{1, 4, 9, 14}) {
            for (float lift : new float[]{0, 0.5f, 1}) {
                for (float side : new float[]{0, 0.3f, 1}) {
                    assertEquals(RelightMath.liftedSky(sky, lift), RelightMath.waterOpenLifted(sky, lift, side), 1e-5f);
                }
            }
        }
        //never below liftedSky, the side sky's own level, or the water's
        for (float sky = 0; sky <= 15; sky += 0.25f) {
            assertTrue(RelightMath.waterOpenLifted(sky, 0.7f, 0.05f) >= RelightMath.liftedSky(sky, 0.7f) - 1e-5f);
            assertTrue(RelightMath.waterOpenLifted(sky, 0.7f, 0.05f) >= sky - 1e-5f);
        }
    }

    /** lightvolume.glsl's sideSky follows sideSeen: its step count and its open-air rule. */
    @Test
    void theShaderReadsTheSideSkyAsMirrored() throws java.io.IOException {
        String glsl = new String(RelightMathTest.class.getResourceAsStream("/assets/vulkanmod/visuals/shaders/post/lightvolume.glsl").readAllBytes(),
                java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(glsl.contains("const int LIGHT_SIDE_STEPS = " + RelightMath.SIDE_STEPS + ";"));
        assertTrue(glsl.contains("ivec2 at = o[i]*(j + 1)/LIGHT_SIDE_STEPS;"));
        //sideSkyCell: the corner's own cell, the pixel's trust in it, and the walk from its level (a solid corner's from the water's)
        assertTrue(glsl.contains("int own = lightByte(b);"));
        assertTrue(glsl.contains("if (own < 0) {"));
        assertTrue(glsl.contains("bool known = (own & 15) != 0;"));
        assertTrue(glsl.contains("float from = sky;"));
        assertTrue(glsl.contains("from = float(own & 15);"));
        assertTrue(glsl.contains("if (known) {"));
        assertTrue(glsl.contains("float allowed = abs(start.x) + abs(start.y) + LIGHT_SIDE_START_SLACK;"));
        assertTrue(glsl.contains("trust = clamp((allowed + LIGHT_SIDE_START_SOFT - abs(from - sky))/LIGHT_SIDE_START_SOFT, 0.0, 1.0);"));
        assertTrue(glsl.contains("const float LIGHT_SIDE_START_SLACK = " + RelightMath.SIDE_START_SLACK + ";"));
        assertTrue(glsl.contains("const float LIGHT_SIDE_START_SOFT = " + RelightMath.SIDE_START_SOFT + ";"));
        assertTrue(glsl.contains("float prev = from;"));
        assertTrue(glsl.contains("if (j == 0 && !known) {"));
        assertTrue(glsl.contains("if (seen >= 15.0) {"));
        assertTrue(glsl.contains("pass = clamp((allowed + LIGHT_SIDE_START_SOFT - abs(level - prev))/LIGHT_SIDE_START_SOFT, 0.0, 1.0);"));
        assertTrue(glsl.contains("} else if (abs(level - prev) > allowed) {"));
        assertTrue(glsl.contains("seen = max(seen, pass*level);"));
        //each corner gets the pixel's position from it (sideStart)
        assertTrue(glsl.contains("vec2 at = t*float(LIGHT_SIDE_GRID);"));
        assertTrue(glsl.contains("float s00 = sideSkyCell(b, sky, at);"));
        assertTrue(glsl.contains("float s10 = sideSkyCell(b + ivec3(LIGHT_SIDE_GRID, 0, 0), sky, at - vec2(g, 0.0));"));
        assertTrue(glsl.contains("float s01 = sideSkyCell(b + ivec3(0, 0, LIGHT_SIDE_GRID), sky, at - vec2(0.0, g));"));
        assertTrue(glsl.contains("float s11 = sideSkyCell(b + ivec3(LIGHT_SIDE_GRID, 0, LIGHT_SIDE_GRID), sky, at - vec2(g, g));"));
        assertTrue(glsl.contains("float open = max(clamp(sky, 0.0, 1.0), smoothstep(0.0, LIGHT_SIDE_OPEN_LOW, side));"));
        assertTrue(glsl.contains("return sky + (15.0 - sky)*clamp(lift, 0.0, 1.0)*open;"));
        assertTrue(glsl.contains("if (j == LIGHT_SIDE_STEPS/2 - 1 || j == LIGHT_SIDE_STEPS - 1) {"));
        assertTrue(glsl.contains("return trust*best/15.0*smoothstep(LIGHT_SIDE_OPEN_LOW, LIGHT_SIDE_OPEN_HIGH, sum/(15.0*8.0));"));
        assertTrue(glsl.contains("const float LIGHT_SIDE_OPEN_LOW = " + RelightMath.SIDE_OPEN_LOW + ";"));
        assertTrue(glsl.contains("const float LIGHT_SIDE_OPEN_HIGH = " + RelightMath.SIDE_OPEN_HIGH + ";"));
        assertEquals(8, RelightMath.SIDE_DIRECTIONS);
        assertTrue(glsl.contains("float sideSky(vec3 world, float sky) {"));
        assertTrue(glsl.contains("return mix(mix(s00, s10, t.x), mix(s01, s11, t.x), t.y);"));
        assertTrue(glsl.contains("const int LIGHT_SIDE_GRID = " + RelightMath.SIDE_GRID + ";"));
        assertTrue(glsl.contains("const int LIGHT_SIDE_FULL_SUM = " + RelightMath.SIDE_FULL_SUM + ";"));
        assertTrue(glsl.contains("if (best >= 15.0 && sum >= float(LIGHT_SIDE_FULL_SUM)) {"));
    }

    /**
     * 2026-11-21 (Sunlit frozen ocean at night): the walk ends once its answer is fixed. A direction's walk past a ring cell of 15 cannot
     * raise it, and once the brightest is 15 and the sum is SIDE_FULL_SUM the side is exactly 1 whatever the other directions give.
     */
    @Test
    void theSideWalkEndsOnlyWhereItsAnswerIsFixed() {
        assertEquals(RelightMath.SIDE_OPEN_HIGH, RelightMath.SIDE_FULL_SUM / (15f * RelightMath.SIDE_DIRECTIONS), 0f);
        int[] east = {32, 0};
        for (int far = 0; far <= 15; far++) {
            assertEquals(15, RelightMath.sideSeen(15, new int[]{15, 15, 15, far}, east));
        }
        for (int a = 0; a <= 15; a++) {
            for (int b = 0; b <= 15; b++) {
                assertEquals(1f, RelightMath.side(new int[]{15, 15, 15, a, b, 0, 0, 0}), 0f);
                assertEquals(1f, RelightMath.side(new int[]{15, 15, 15, a, b, a, b, 15}), 0f);
            }
        }
        //short of the sum the later directions still count
        assertTrue(RelightMath.side(new int[]{15, 15, 14, 0, 0, 0, 0, 0}) < 1f);
    }

    @Test
    void theRingIsSixteenCellsAtSixteenAndThirtyTwo() {
        int[][] r = RelightMath.ring();
        assertEquals(16, r.length);
        assertArrayEquals(new int[]{16, 0}, r[0]);
        assertArrayEquals(new int[]{11, 11}, r[4]);
        assertArrayEquals(new int[]{-32, 0}, r[9]);
        assertArrayEquals(new int[]{-23, -23}, r[15]);
    }

    /** Gate G7l: the face's dominant world axis, and the layer of cells in front of it (stable against depth noise). */
    @Test
    void theFrontLayerIsTheAirInFrontOfTheFace() {
        assertEquals(1, RelightMath.faceAxis(0.1f, 0.98f, -0.2f));
        assertEquals(0, RelightMath.faceAxis(-0.9f, 0.3f, 0.3f));
        assertEquals(2, RelightMath.faceAxis(0.2f, -0.1f, -0.97f));
        //a water surface at 62.89 (8/9 of a block) and a top face at 63, each with +-0.3 blocks of depth noise: the air at 63
        for (float noise = -0.3f; noise <= 0.3f; noise += 0.1f) {
            assertEquals(63, RelightMath.frontLayer(62.89f + noise, 1));
            assertEquals(63, RelightMath.frontLayer(63f + noise, 1));
            assertEquals(62, RelightMath.frontLayer(63f + noise, -1));
        }
    }

    /** Design 3.3, gate G7l: the 4 front-layer cells, bilinear; solid cells (0) skipped while another is lit; unknown → unknown. */
    @Test
    void faceBlendSkipsSolidCells() {
        int lit = 15 | 2 << 4;
        assertArrayEquals(new float[]{15, 2, 1}, RelightMath.faceBlend(new int[]{lit, 0, lit, 0}, 0.9f, 0.5f), 1e-5f);
        assertArrayEquals(new float[]{0, 0, 1}, RelightMath.faceBlend(new int[4], 0.5f, 0.5f), 0f);
        assertEquals(10f, RelightMath.faceBlend(new int[]{15, 5, 15, 5}, 0.5f, 0.5f)[0], 1e-5f);
        assertEquals(7.5f, RelightMath.faceBlend(new int[]{15, 5, 15, 5}, 0.75f, 0.3f)[0], 1e-5f);
        assertEquals(0f, RelightMath.faceBlend(new int[]{15, 15, -1, 15}, 0.5f, 0.5f)[2]);
        assertArrayEquals(new float[]{15, 0, 1}, RelightMath.faceBlend(new int[]{0, 15, 0, 0}, 0f, 0f), 0f);
    }

    /** Gate G7l: water's scattered light gets its floor only where the gain hit the cap (an island's black core). */
    @Test
    void theWaterFloorIsOnlyForCappedGains() {
        assertEquals(0.08f, RelightMath.WATER_ALBEDO, 0f);
        assertFalse(RelightMath.capped(0.5f, 0.9f));
        assertFalse(RelightMath.capped(0.25f, 1f));
        assertTrue(RelightMath.capped(0.01f, 1f));
        assertTrue(RelightMath.capped(0f, 0.2f));
    }

    /**
     * 2026-11-22 (the user, Mosslorn: shaded water under a building over the street turned flat grey in straight-edged patches): the
     * floor fades in past the cap instead of switching on, so water just past it keeps its texture, and near-black water still gets
     * the whole floor. The shader's function is the same.
     */
    @Test
    void theWaterFloorFadesInPastTheCap() throws Exception {
        float[] target = {1, 1, 1};
        //Up to the cap: none; at the cap's crossing it starts from 0 (no step), whole from WATER_FLOOR_FULL times the cap
        assertEquals(0f, RelightMath.floorWeight(new float[]{0.5f, 0.5f, 0.5f}, target), 0f);
        assertEquals(0f, RelightMath.floorWeight(new float[]{0.25f, 0.25f, 0.25f}, target), 0f);
        assertEquals(0f, RelightMath.floorWeight(new float[]{0.2499f, 0.2499f, 0.2499f}, target), 1e-3f);
        float full = 1 / (RelightMath.MAX_GAIN * RelightMath.WATER_FLOOR_FULL);
        assertEquals(1f, RelightMath.floorWeight(new float[]{full, full, full}, target), 1e-5f);
        assertEquals(1f, RelightMath.floorWeight(new float[]{0, 0, 0}, target), 0f);
        //Dim water a little past the cap keeps most of its own colour; it never decreases as vanilla gets darker
        float dim = RelightMath.floorWeight(new float[]{0.18f, 0.18f, 0.18f}, target);
        assertTrue(dim > 0 && dim < 0.1f, "dim: " + dim);
        float prev = 0;
        for (float v = 0.3f; v >= 0.001f; v *= 0.9f) {
            float w = RelightMath.floorWeight(new float[]{v, v, v}, target);
            assertTrue(w >= prev - 1e-6f && w >= 0 && w <= 1, v + " -> " + w);
            prev = w;
        }
        //The largest channel's ratio decides
        assertEquals(RelightMath.floorWeight(new float[]{0.01f, 0.01f, 0.01f}, target), RelightMath.floorWeight(new float[]{0.5f, 0.01f, 0.5f}, target), 0f);
        String glsl = net.vulkanmod.visuals.vk.shader.ShaderFiles.read("post/lightvolume.glsl");
        assertTrue(glsl.contains("const float LIGHT_WATER_FLOOR_FULL = " + RelightMath.WATER_FLOOR_FULL + ";"));
        assertTrue(glsl.contains("return smoothstep(LIGHT_MAX_GAIN, LIGHT_MAX_GAIN*LIGHT_WATER_FLOOR_FULL, max(r.r, max(r.g, r.b)));"));
        String comp = net.vulkanmod.visuals.vk.shader.ShaderFiles.read("post/scene_copy.comp");
        assertTrue(comp.contains("vec3 bodyShare = vec3(1.0) - waterTransmittance(kind*waterParams.x);"));
        assertTrue(comp.contains("lit = mix(lit, max(lit, lightAll*perLight*LIGHT_WATER_ALBEDO), floorWeight*bodyShare);"));
        assertFalse(comp.contains("relightCapped("));
    }
}
