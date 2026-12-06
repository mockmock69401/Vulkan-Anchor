package net.vulkanmod.visuals.render;

/** P7l design 3.3-3.5: the relighting maths, mirrored by lightvolume.glsl and scene_copy.comp (change both together). */
public final class RelightMath {
    /** Largest linear gain from a lifted sky light: 8-bit colour near black shows its steps when stretched further. */
    public static final float MAX_GAIN = 4f;
    /** The side sky ring around water: axes at SIDE_NEAR and SIDE_FAR blocks, diagonals at the rounded 0.707 of them. */
    public static final int SIDE_NEAR = 16, SIDE_FAR = 32, SIDE_DIAGONAL_NEAR = 11, SIDE_DIAGONAL_FAR = 23;
    /**
     * The share of the target light water's body scatters back, its scattered light at least this bright where the gain hit
     * the cap (gate G7l: 0.2 everywhere turned all near water a bright teal; about open water's own body brightness).
     */
    public static final float WATER_ALBEDO = 0.08f;

    private RelightMath() {
    }

    /** strength: Sky Light Ambient x day. */
    public static float lift(float sunVisible, float strength) {
        return clamp01(sunVisible) * clamp01(strength);
    }

    /**
     * 2026-11-21 (the user, Tensura pack: bright lines along a cave's ledges): no lift where vanilla's sky light is 0 (no open air to
     * the sky, so the sun visibility there is the shadow map's error), faded in to sky light 1. lightvolume.glsl mirrors this.
     */
    public static float liftedSky(float sky, float lift) {
        return sky + (15 - sky) * clamp01(lift) * clamp01(sky);
    }

    /** Linear lightmap colours, one channel. */
    public static float gain(float vanillaLinear, float targetLinear) {
        return Math.min(targetLinear / Math.max(vanillaLinear, 1e-4f), MAX_GAIN);
    }

    /** Gate G7l: the gain hit MAX_GAIN (vanilla too dark to scale, e.g. an island's black core): water then gets its floor. */
    public static boolean capped(float vanillaLinear, float targetLinear) {
        return targetLinear / Math.max(vanillaLinear, 1e-4f) > MAX_GAIN;
    }

    /** lightvolume.glsl's LIGHT_WATER_FLOOR_FULL: the floor is whole from this many times MAX_GAIN (the largest channel's ratio). */
    public static final float WATER_FLOOR_FULL = 4f;

    /**
     * 2026-11-22 (the user, Mosslorn: shaded water under a building over the street was flat grey in straight-edged patches): the
     * water floor's weight, 0 up to the cap and 1 from WATER_FLOOR_FULL times it, smooth between, by the largest channel's ratio of
     * the target to vanilla's linear light. lightvolume.glsl's relightFloorWeight mirrors this.
     */
    public static float floorWeight(float[] vanillaLinear, float[] targetLinear) {
        float r = 0;
        for (int i = 0; i < 3; i++) r = Math.max(r, targetLinear[i] / Math.max(vanillaLinear[i], 1e-4f));
        float t = clamp01((r - MAX_GAIN) / (MAX_GAIN * WATER_FLOOR_FULL - MAX_GAIN));
        return t * t * (3 - 2 * t);
    }

    public static float skyShare(float sky) {
        return clamp01(sky / 15f);
    }

    public static float vis(float sky) {
        float v = clamp01(sky / 15f);
        return v * v;
    }

    public static float waterSky(float sky, float side) {
        return Math.max(vis(sky), clamp01(side));
    }

    public static float waterLiftedSky(float lifted, float waterSky) {
        return Math.max(lifted, 15 * clamp01(waterSky));
    }

    /**
     * 2026-12-06 (per-pixel light audit, Nightfall Craft: moonlit water under a big tree in dark patches): lightvolume.glsl's
     * waterOpenLifted. Water at sky light 0 (under a high canopy or overhang, past vanilla's 15-block flood fill) that sees open air
     * sideways is lifted by the light's visibility as sky-1 water is, faded in by the side sky from 0 to SIDE_OPEN_LOW (the reported
     * patch's side sky was 0.03 to 0.16 where the moon reached it); with side 0 (a cave pool: rock or a single doorway) it stays as
     * liftedSky leaves it. From sky light 1 on it is liftedSky.
     */
    public static float waterOpenLifted(float sky, float lift, float side) {
        float open = Math.max(clamp01(sky), smoothstep(SIDE_OPEN_LOW, side));
        return sky + (15 - sky) * clamp01(lift) * open;
    }

    /** GLSL's smoothstep(0, edge, x). */
    private static float smoothstep(float edge, float x) {
        float t = clamp01(x / edge);
        return t * t * (3 - 2 * t);
    }

    /** lightvolume.glsl's LIGHT_SIDE_OPEN_LOW and _HIGH: the share of the horizon seen open over which the side sky fades in. */
    public static final float SIDE_OPEN_LOW = 0.125f, SIDE_OPEN_HIGH = 0.375f;

    /**
     * The side sky from the 8 directions' levels (sideSeen; -1 unknown counts as 0): the brightest / 15, faded in by the share of the
     * horizon seen open (their mean / 15) from SIDE_OPEN_LOW to SIDE_OPEN_HIGH (smoothstep). 2026-11-19: the brightest alone lifted a
     * cave pool's cells to full sky light through one doorway, in blocky patches; the mean alone darkened water under a roof open on
     * two sides and stepped from cell to cell.
     */
    public static float side(int[] directionLevels) {
        float[] seen = new float[directionLevels.length];
        for (int i = 0; i < seen.length; i++) seen[i] = directionLevels[i];
        return side(seen);
    }

    /** side for directions whose levels a solid corner's soft first step faded (sideSeenSoft). */
    public static float side(float[] directionLevels) {
        float sum = 0, best = 0;
        for (float s : directionLevels) {
            sum += Math.max(s, 0);
            best = Math.max(best, s);
        }
        float t = clamp01((sum / (15f * SIDE_DIRECTIONS) - SIDE_OPEN_LOW) / (SIDE_OPEN_HIGH - SIDE_OPEN_LOW));
        return best / 15f * t * t * (3 - 2 * t);
    }

    /**
     * lightvolume.glsl's LIGHT_SIDE_FULL_SUM: the directions' level sum at which the open share reaches SIDE_OPEN_HIGH (15 x 8 x 0.375),
     * where side is exactly its brightest / 15; with a brightest of 15 that is 1 and the walk's later directions cannot change it.
     */
    public static final int SIDE_FULL_SUM = 45;

    /** The ring's directions: +x, -x, +z, -z and the four diagonals. */
    public static final int SIDE_DIRECTIONS = 8;

    /** lightvolume.glsl's LIGHT_SIDE_STEPS: cells read along each of the 8 directions out to the far ring (the near ring is the middle one). */
    public static final int SIDE_STEPS = 4;

    /** lightvolume.glsl's LIGHT_SIDE_GRID: the world grid (blocks) whose corners the side sky is read at. */
    public static final int SIDE_GRID = 4;

    /**
     * lightvolume.glsl's sideSky blends sideSkyCell (side of the 8 directions' sideSeen) at the 4 corners of the SIDE_GRID-block grid
     * cell around the surface point bilinearly: under a roof open on one side one block's value lay on the water in patches.
     */
    public static float sideBlend(float s00, float s10, float s01, float s11, float tx, float tz) {
        float a = s00 + (s10 - s00) * tx, b = s01 + (s11 - s01) * tx;
        return a + (b - a) * tz;
    }

    /**
     * 2026-12-06 (water's shade changed as the camera moved): lightvolume.glsl's sideSky grid corner on one horizontal axis, in world
     * blocks, for a surface point rel blocks from the camera's block corner camera: the multiple of SIDE_GRID at or below the point's
     * block centre, whatever the camera's block (the grid was counted from it, so it slid when the camera crossed a block).
     */
    public static int sideCorner(int camera, float rel) {
        int block = camera + (int) Math.floor(rel - 0.5f);
        return block - Math.floorMod(block, SIDE_GRID);
    }

    /** The bilinear weight of the far corner (sideCorner + SIDE_GRID) on that axis, 0..1. */
    public static float sideWeight(int camera, float rel) {
        float h = rel - 0.5f;
        int cell = (int) Math.floor(h);
        return (Math.floorMod(camera + cell, SIDE_GRID) + h - cell) / SIDE_GRID;
    }

    /** Cell j (0..SIDE_STEPS-1) along a far-ring offset (x, z), as the shader's integer division gives it. */
    public static int[] sideCell(int[] far, int j) {
        return new int[]{far[0] * (j + 1) / SIDE_STEPS, far[1] * (j + 1) / SIDE_STEPS};
    }

    /**
     * 2026-11-19 (cave water hazy through the rock): the sky level a direction's ring cells give, from the sky level the walk starts at
     * (the grid corner's own cell's; sideSkyCell) and the sky levels (-1 unknown) of its SIDE_STEPS cells (sideCell) along the far-ring
     * offset far. The walk stops at an unknown cell or where the level jumps by more than the Manhattan distance between two cells
     * (vanilla's sky light changes by at most 1 per block of open air: a jump is a wall); a ring cell counts only when reached. 0 when
     * none is.
     */
    public static int sideSeen(float from, int[] levels, int[] far) {
        int best = 0;
        float prev = from;
        int[] last = {0, 0};
        for (int j = 0; j < SIDE_STEPS; j++) {
            if (levels[j] < 0) break;
            int[] at = sideCell(far, j);
            if (Math.abs(levels[j] - prev) > Math.abs(at[0] - last[0]) + Math.abs(at[1] - last[1])) break;
            if (j == SIDE_STEPS / 2 - 1 || j == SIDE_STEPS - 1) best = Math.max(best, levels[j]);
            if (best == 15) break;
            prev = levels[j];
            last = at;
        }
        return best;
    }

    /**
     * lightvolume.glsl's LIGHT_SIDE_START_SLACK: how much further than the distance between them the grid corner's level may lie from
     * the water's while the water pixel trusts it fully (the water's own level is one under the air above it, and the terrain light
     * dithers it a quarter step).
     */
    public static final float SIDE_START_SLACK = 1.5f;
    /** lightvolume.glsl's LIGHT_SIDE_START_SOFT: the levels past that over which the trust (and a solid corner's first step) fades to none. */
    public static final float SIDE_START_SOFT = 2f;

    /**
     * 2026-12-06 (per-pixel light audit, Nightfall Craft: hard stair-stepped edges on the shade under a big tree): how far a water pixel
     * at sky light sky trusts a grid corner whose own cell is at sky light corner, start blocks away (sideStart), 0..1: fully while the
     * levels differ by no more than that distance plus SIDE_START_SLACK, none from SIDE_START_SOFT levels more (a wall between them).
     */
    public static float sideTrust(float corner, float sky, float[] start) {
        float allowed = Math.abs(start[0]) + Math.abs(start[1]) + SIDE_START_SLACK;
        return clamp01((allowed + SIDE_START_SOFT - Math.abs(corner - sky)) / SIDE_START_SOFT);
    }

    /**
     * sideSeen for a solid grid corner (its cell's byte 0), which walks from the water's own sky level: the first step's allowed jump
     * is then a threshold on that level, so past it the direction's level fades out over SIDE_START_SOFT instead of breaking.
     */
    public static float sideSeenSoft(float sky, int[] levels, int[] far) {
        float best = 0, prev = sky, pass = 1;
        int[] last = {0, 0};
        for (int j = 0; j < SIDE_STEPS; j++) {
            if (levels[j] < 0) break;
            int[] at = sideCell(far, j);
            float allowed = Math.abs(at[0] - last[0]) + Math.abs(at[1] - last[1]);
            float jump = Math.abs(levels[j] - prev);
            if (j == 0) {
                pass = clamp01((allowed + SIDE_START_SOFT - jump) / SIDE_START_SOFT);
                if (pass <= 0) break;
            } else if (jump > allowed) {
                break;
            }
            if (j == SIDE_STEPS / 2 - 1 || j == SIDE_STEPS - 1) best = Math.max(best, pass * levels[j]);
            if (best >= 15) break;
            prev = levels[j];
            last = at;
        }
        return best;
    }

    /**
     * lightvolume.glsl's sideSkyCell: the side sky a grid corner gives a water pixel at sky light sky, start blocks from it (sideStart),
     * from the corner cell's byte own (-1 unknown, else its sky level in the low nibble, block light above) and the sky levels (-1
     * unknown) of the SIDE_STEPS cells of each of the 8 directions (levels[i] along ring()'s far offset SIDE_DIRECTIONS + i). A corner
     * with sky light walks from its own level, the same for every pixel, and counts by the pixel's sideTrust; one at sky 0 (rock, an
     * opaque light block, dark or only block-lit air) walks from the water's level (sideSeenSoft). The walk started from the water's level for every corner, so its first step's threshold on that
     * level flipped the corner's value between neighbouring pixels.
     */
    public static float sideSkyCell(int own, float sky, float[] start, int[][] levels) {
        if (own < 0) return 0;
        boolean known = (own & 15) != 0;
        float trust = 1;
        if (known) {
            trust = sideTrust(own & 15, sky, start);
            if (trust <= 0) return 0;
        }
        int[][] ring = ring();
        float[] seen = new float[SIDE_DIRECTIONS];
        for (int i = 0; i < SIDE_DIRECTIONS; i++) {
            int[] far = ring[SIDE_DIRECTIONS + i];
            seen[i] = known ? sideSeen(own & 15, levels[i], far) : sideSeenSoft(sky, levels[i], far);
        }
        return trust * side(seen);
    }

    /**
     * The water pixel's position (blocks, one axis) from a grid corner, as lightvolume.glsl's sideSky passes it to sideSkyCell for its
     * trust (sideTrust):
     * from the near corner (sideCorner) sideWeight x SIDE_GRID, from the far one that less SIDE_GRID.
     */
    public static float sideStart(int camera, float rel, boolean farCorner) {
        return sideWeight(camera, rel) * SIDE_GRID - (farCorner ? SIDE_GRID : 0);
    }

    /** The 16 ring offsets (x, z): at SIDE_NEAR then SIDE_FAR, +x, -x, +z, -z, then the four diagonals. */
    public static int[][] ring() {
        int[][] r = new int[16][];
        for (int i = 0; i < 2; i++) {
            int d = i == 0 ? SIDE_NEAR : SIDE_FAR, k = i == 0 ? SIDE_DIAGONAL_NEAR : SIDE_DIAGONAL_FAR;
            int[][] o = {{d, 0}, {-d, 0}, {0, d}, {0, -d}, {k, k}, {k, -k}, {-k, k}, {-k, -k}};
            System.arraycopy(o, 0, r, i * 8, 8);
        }
        return r;
    }

    /** Gate G7l: the face's dominant world axis (0 x, 1 y, 2 z) from its normal. */
    public static int faceAxis(float nx, float ny, float nz) {
        float ax = Math.abs(nx), ay = Math.abs(ny), az = Math.abs(nz);
        return ax >= ay && ax >= az ? 0 : ay >= az ? 1 : 2;
    }

    /**
     * Gate G7l: the cell layer in front of a face at surface coordinate s along its axis (sign: the normal's), half a block
     * out. Vanilla lights a face by the air in front of it; the half-block step keeps depth noise from picking the block itself.
     */
    public static int frontLayer(float s, int sign) {
        return (int) Math.floor(s + 0.5f * sign);
    }

    /**
     * Sky and block light from the 4 front-layer cells around a point (index bit 0: u + 1, bit 1: v + 1; -1 unknown) at
     * fractions tu, tv, bilinear. Solid cells (0) are skipped while any other is lit; with all weight on skipped cells the
     * lit ones count equally. {sky, block, 1}, or {0, 0, 0} when a cell is unknown.
     */
    public static float[] faceBlend(int[] cells, float tu, float tv) {
        boolean anyLit = false;
        for (int c : cells) {
            if (c < 0) return new float[]{0, 0, 0};
            anyLit |= c != 0;
        }
        float sky = 0, block = 0, weights = 0, plainSky = 0, plainBlock = 0, count = 0;
        for (int i = 0; i < 4; i++) {
            if (anyLit && cells[i] == 0) continue;
            float w = ((i & 1) != 0 ? tu : 1 - tu) * ((i & 2) != 0 ? tv : 1 - tv);
            sky += (cells[i] & 15) * w;
            block += (cells[i] >> 4) * w;
            weights += w;
            plainSky += cells[i] & 15;
            plainBlock += cells[i] >> 4;
            count++;
        }
        return weights > 1e-6f ? new float[]{sky / weights, block / weights, 1} : new float[]{plainSky / count, plainBlock / count, 1};
    }

    private static float clamp01(float v) {
        return Math.max(0, Math.min(1, v));
    }
}
