package net.vulkanmod.visuals.render;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;

/**
 * 2026-11-28 (the user: "구름을 떠있는 게 아닌 그림으로 구현해봐줘. 그림이기 때문에 가까이 접근할 수 없는 형태야 ... 구름 사진은
 * 미리 만들어놓은 덩어리에 색을 입혀 조합하는 형태로 접근해줘"; then "우선 애니메이션 스타일 구름만 사진으로 적용해줘", "구름 샘플이
 * 아랫부분이 잘린 형태여서 부자연스러워 보여. 그리고 기존 구름만큼 디테일이 있어야 해" and "자연스러워 보일 정도로 구름 샘플의 수를
 * 늘려봐줘"): the anime style's clouds are painted on the sky at infinity. This bakes the pieces they are put together from: an atlas of
 * COLS x ROWS slots of SLOT texels, our own procedural drawings (Genshin Impact screenshots were looked at for the mood only):
 * CUMULUS_SLOTS fair-weather cumulus, each slot its own random build (single heaps, tall towers, low rows, clusters of two or three heaps;
 * puffs melted into a heap with a flattish, lumpy, rounded base, cauliflower buds along the lobes, brushy edges, torn-off scraps, two-tone
 * painted shading lit from above with a brush's grain), HEAVY_SLOTS heavy rain heaps for the storm deck, and WISP_SLOTS thin cirrus
 * streaks. Each texel holds the cover, the light (0 the shaded underside .. 1 the lit top), the rim (1 at the outline, fading inward) and
 * the height in the cloud (0 its base .. 1 its top), the last three premultiplied by the cover so the mip levels (LEVELS, box-filtered)
 * blend cleanly. clouds.glsl paintedClouds tints and places them.
 */
public final class PaintedClouds {
    public static final int SLOT = 512, COLS = 8, ROWS = 4, WIDTH = SLOT * COLS, HEIGHT = SLOT * ROWS, LEVELS = 5;
    /** Slots 0..CUMULUS_SLOTS-1 the fair-weather cumulus, the HEAVY_SLOTS from HEAVY_FIRST the rain heaps, the WISP_SLOTS from WISP_FIRST the cirrus. */
    public static final int CUMULUS_SLOTS = 24, HEAVY_FIRST = 24, HEAVY_SLOTS = 4, WISP_FIRST = 28, WISP_SLOTS = 4;
    /** Every drawing keeps MARGIN of its slot clear (the coarser mip levels do not bleed into the next slot). */
    public static final float MARGIN = 24f / SLOT;
    /** The base's height in its slot and the edge's softness (slot units: a few texels, a painted edge). */
    public static final float BASE = 0.2f, EDGE = 0.006f;
    /** The light from upper left, toward the viewer (the drawings' own light; the sky's colours tint it), and the shading's two tones. */
    public static final float LIGHT_X = -0.35f, LIGHT_Y = 0.75f, LIGHT_Z = 0.55f, TONE_LOW = 0.26f, TONE_HIGH = 0.4f, SHADE_FLOOR = 0.12f;
    /** The underside darkens over UNDERSIDE above the base to UNDERSIDE_SHADE of its light; the rim fades over RIM inward. */
    public static final float UNDERSIDE = 0.12f, UNDERSIDE_SHADE = 0.55f, RIM = 0.035f;
    /** Each puff squashed this much below its centre (a flattish, round base, not a cut). */
    public static final float FLAT = 1.7f;
    /**
     * 2026-11-29 (the user: "원래 구름처럼 수채화 느낌이 강하게 남아있어야 해"): the watercolour: the outline's raggedness, how much
     * softer its wet stretches are, the dry-brush gaps' depth, the tone boundary's broad wander, the shade's mottling, the pigment pooled
     * where the washes met and at the outline, and the paper's grain.
     */
    public static final float WATER_RAGGED = 0.028f, WATER_FEATHER = 5f, WATER_DRY = 0.55f, WATER_BLOTCH = 0.6f, WATER_MOTTLE = 0.22f,
            WATER_POOL = 0.1f, WATER_GRAIN = 0.06f;

    // ---- clouds.glsl paintedClouds' constants (the shader's PAINT_ names; PaintedCloudsTest compares them) ----
    /** The dome: a direction goes to dir.xz / (dir.y + PAINT_CURVE) (overhead large, toward the horizon under half the size and flattened). */
    public static final float PAINT_CURVE = 0.7f;
    /** The cumulus: a cell of PAINT_CELL plane units holds at most one, PAINT_SIZE_MIN..MAX cells tall (more of the small ones) and PAINT_ASPECT times as wide. */
    public static final float PAINT_CELL = 0.375f, PAINT_SIZE_MIN = 0.7f, PAINT_SIZE_MAX = 1.2f, PAINT_ASPECT = 1.5f;
    /** A cell holds one where its value lies under PAINT_COVER times the coverage, fading in over PAINT_FADE; a storm grows them by up to PAINT_STORM_GROW. */
    public static final float PAINT_COVER = 1.8f, PAINT_FADE = 0.15f, PAINT_STORM_GROW = 0.12f;
    /** Fading in, a piece grows from PAINT_GROW_FROM of its size, opaque over the first PAINT_FADE_OPAQUE of it (no ghosts). */
    public static final float PAINT_GROW_FROM = 0.4f, PAINT_FADE_OPAQUE = 0.35f;
    /** Toward the zenith (PAINT_ZENITH_LOW..HIGH of the direction's height) the share falls to PAINT_ZENITH_SHARE of itself. */
    public static final float PAINT_ZENITH_LOW = 0.55f, PAINT_ZENITH_HIGH = 0.95f, PAINT_ZENITH_SHARE = 0.4f;
    /** The clusters: a value noise over PAINT_CLUSTER_CELLS cumulus cells moves each cell's share by up to PAINT_CLUSTER of itself (crowds and clear patches). */
    public static final float PAINT_CLUSTER = 1.0f;
    public static final int PAINT_CLUSTER_CELLS = 4;
    /** The small clouds around the crowds: cells of PAINT_SMALL_CELL, PAINT_SMALL_SIZE of a cumulus' size, at PAINT_SMALL_COVER of the cumulus' share. */
    public static final float PAINT_SMALL_CELL = 0.1875f, PAINT_SMALL_SIZE = 0.8f, PAINT_SMALL_COVER = 0.5f;
    /** The cirrus behind them: cells of PAINT_WISP_CELL, PAINT_WISP_SIZE of a cumulus' size, PAINT_WISP_ASPECT wide, at PAINT_WISP_COVER times the coverage, PAINT_WISP_ALPHA opaque, drifting at PAINT_WISP_DRIFT of the cumulus' speed. */
    public static final float PAINT_WISP_CELL = 1.125f, PAINT_WISP_SIZE = 0.9f, PAINT_WISP_ASPECT = 2.0f, PAINT_WISP_COVER = 1.0f, PAINT_WISP_ALPHA = 0.35f,
            PAINT_WISP_DRIFT = 0.75f;
    /** The storm deck: an overcast fill up to PAINT_DECK_FILL, heavy heaps in cells of PAINT_DECK_CELL as many as the storm, PAINT_DECK_SIZE of a cumulus' size, darker by PAINT_DECK_DIM. */
    public static final float PAINT_DECK_CELL = 0.75f, PAINT_DECK_SIZE = 1.15f, PAINT_DECK_DIM = 0.3f, PAINT_DECK_FILL = 0.7f;
    /** The light as the march's weights: lit PAINT_TONE_DARK..1, sky-lit PAINT_AMBIENT_LOW..1; a storm dims the lit tops by up to PAINT_STORM_DIM. */
    public static final float PAINT_TONE_DARK = 0.35f, PAINT_AMBIENT_LOW = 0.45f, PAINT_STORM_DIM = 0.6f;
    /** They fade in over PAINT_HORIZON of the direction's height; the haze takes them at PAINT_DISTANCE / (dir.y + PAINT_CURVE) blocks. */
    public static final float PAINT_HORIZON = 0.05f, PAINT_DISTANCE = 4000.0f;
    /** The rim's glow toward the sun (or moon): PAINT_RIM at its centre, falling off as the cosine to PAINT_RIM_POWER. */
    public static final float PAINT_RIM = 1.2f, PAINT_RIM_POWER = 6.0f;
    /** The coarsest mip level read; a reflected ray's pixel angle. */
    public static final float PAINT_MAX_LOD = LEVELS - 1, PAINT_REFLECT_PIXEL = 0.004f;
    /** The atlas' layout as the shader reads it. */
    public static final int PAINT_SLOT = SLOT, PAINT_COLS = COLS, PAINT_ROWS = ROWS, PAINT_CUMULUS = CUMULUS_SLOTS, PAINT_HEAVY_FIRST = HEAVY_FIRST,
            PAINT_HEAVY = HEAVY_SLOTS, PAINT_WISP_FIRST = WISP_FIRST, PAINT_WISPS = WISP_SLOTS;
    /** 2026-11-29: the composite's watercolour over the painted clouds (clouds.glsl paintedWatercolour): the ragged edges' and the blotchy tones' noise scales (blocks a plane unit) and strengths, and how far the light goes to the blotchy tones. */
    public static final float PAINT_WC_RAGGED_SCALE = 1600.0f, PAINT_WC_RAGGED = 0.9f, PAINT_WC_BLOTCH_SCALE = 400.0f, PAINT_WC_BLOTCH = 0.5f, PAINT_WC_POSTER = 0.7f, PAINT_WC_EDGE = 0.2f, PAINT_WC_MOTTLE = 0.1f;

    /** 2026-11-29: cloudOffset.z from PAINT_Z on (PAINT_Z plus the storm): the anime style painted (Fake Clouds on; clouds.glsl cloudPainted). */
    public static final int PAINT_Z = 8;

    /** 2026-11-29: a cell's piece steps PAINT_PICK_X along x and PAINT_PICK_Y along y through its layer's (paintPick). */
    public static final int PAINT_PICK_X = 2, PAINT_PICK_Y = 7;

    /** clouds.glsl paintPick: cell (cx, cy)'s piece among count (24 or 4) from offset. */
    public static int pick(int cx, int cy, int count, int offset) {
        int x = cx & 255, y = cy & 255;
        if (count == 4) return ((x & 1) + 2 * (y & 1) + offset) & 3;
        return (PAINT_PICK_X * x + PAINT_PICK_Y * y + offset) % count;
    }

    /** Vanilla's drift in blocks per plane unit; the drift wraps every DRIFT_WRAP plane units (whole periods of every layer's 256-cell hash). */
    public static final float DRIFT_BLOCKS = 240.0f, DRIFT_WRAP = 1536.0f;

    /** The painted clouds' drift in plane units (cloudOffset.x): vanilla's (CloudMath.CLOUD_DRIFT a tick), wrapped. */
    public static float drift(int ticks, float partialTick) {
        double blocks = (ticks + (double) partialTick) * CloudMath.CLOUD_DRIFT;
        return (float) ((blocks / DRIFT_BLOCKS) % DRIFT_WRAP);
    }

    /** The storm 0..1 (cloudOffset.z's fraction): the rain's or the thunder's, whichever is more. */
    public static float storm(float rain, float thunder) {
        float r = Float.isFinite(rain) ? rain : 0, t = Float.isFinite(thunder) ? thunder : 0;
        return Math.max(0, Math.min(1, Math.max(r, t)));
    }

    private static volatile CompletableFuture<byte[][]> bake;

    private PaintedClouds() {
    }

    /** Starts baking the atlas in the background (once). */
    public static void start() {
        if (bake == null) {
            synchronized (PaintedClouds.class) {
                if (bake == null) bake = CompletableFuture.supplyAsync(PaintedClouds::bake);
            }
        }
    }

    /** The baked atlas, its LEVELS mip levels as RGBA8 rows from the top, or null while it bakes or before start(). */
    public static byte[][] ready() {
        CompletableFuture<byte[][]> b = bake;
        return b != null && b.isDone() && !b.isCompletedExceptionally() ? b.join() : null;
    }

    /** The atlas and its mip levels. */
    public static byte[][] bake() {
        byte[][] levels = new byte[LEVELS][];
        byte[] top = new byte[WIDTH * HEIGHT * 4];
        for (int slot = 0; slot < COLS * ROWS; slot++) {
            Drawing d = drawing(slot);
            int sx = (slot % COLS) * SLOT, sy = (slot / COLS) * SLOT;
            IntStream.range(0, SLOT).parallel().forEach(row -> {
                float y = 1 - (row + 0.5f) / SLOT;
                for (int col = 0; col < SLOT; col++) {
                    float[] t = d.texel((col + 0.5f) / SLOT, y);
                    int i = ((sy + row) * WIDTH + sx + col) * 4;
                    top[i] = byte8(t[0]);
                    top[i + 1] = byte8(t[1] * t[0]);
                    top[i + 2] = byte8(t[2] * t[0]);
                    top[i + 3] = byte8(t[3] * t[0]);
                }
            });
        }
        levels[0] = top;
        for (int l = 1; l < LEVELS; l++) levels[l] = half(levels[l - 1], WIDTH >> (l - 1), HEIGHT >> (l - 1));
        return levels;
    }

    /** One slot's drawing, in slot coordinates (x right, y up, 0..1): {cover, light, rim, height}, not premultiplied. */
    public static float[] texel(int slot, float x, float y) {
        return drawing(slot).texel(x, y);
    }

    private static byte byte8(float v) {
        return (byte) Math.round(Math.max(0, Math.min(1, v)) * 255);
    }

    private static byte[] half(byte[] src, int w, int h) {
        int hw = w / 2, hh = h / 2;
        byte[] out = new byte[hw * hh * 4];
        for (int y = 0; y < hh; y++) {
            for (int x = 0; x < hw; x++) {
                for (int c = 0; c < 4; c++) {
                    int s = (src[((2 * y) * w + 2 * x) * 4 + c] & 255) + (src[((2 * y) * w + 2 * x + 1) * 4 + c] & 255)
                            + (src[((2 * y + 1) * w + 2 * x) * 4 + c] & 255) + (src[((2 * y + 1) * w + 2 * x + 1) * 4 + c] & 255);
                    out[(y * hw + x) * 4 + c] = (byte) ((s + 2) / 4);
                }
            }
        }
        return out;
    }

    // ---- the drawings ----

    private record Puff(float x, float y, float r) {
    }

    /** One heap of a drawing: its centre and width across the slot, its height, how peaked (lower: rounder), its lean, its puffs. */
    private record Heap(float centre, float width, float rise, float peak, float lean, int count) {
    }

    /** A slot's drawing: puffs (a cumulus) or streaks (the cirrus). */
    private interface Drawing {
        float[] texel(float x, float y);
    }

    private static float between(Random rnd, float a, float b) {
        return a + (b - a) * rnd.nextFloat();
    }

    private static Drawing drawing(int slot) {
        Random rnd = new Random(0x5EED_C10DL + slot * 7919L);
        if (slot >= WISP_FIRST) return wisps(rnd);
        List<Heap> heaps = new ArrayList<>();
        boolean heavy = slot >= HEAVY_FIRST;
        if (heavy) {
            //rain heaps: two broad, tall heaps run together
            heaps.add(new Heap(between(rnd, 0.36f, 0.42f), between(rnd, 0.44f, 0.5f), between(rnd, 0.45f, 0.6f), between(rnd, 0.6f, 0.9f), between(rnd, -0.3f, 0.3f), 18));
            heaps.add(new Heap(between(rnd, 0.6f, 0.66f), between(rnd, 0.4f, 0.46f), between(rnd, 0.3f, 0.5f), between(rnd, 0.6f, 0.9f), between(rnd, -0.3f, 0.3f), 16));
        } else {
            switch (slot % 4) {
                case 0 -> //a single heap
                        heaps.add(new Heap(0.5f, between(rnd, 0.5f, 0.78f), between(rnd, 0.25f, 0.45f), between(rnd, 0.7f, 1.2f), between(rnd, -0.35f, 0.35f), 14 + rnd.nextInt(8)));
                case 1 -> //a tower
                        heaps.add(new Heap(between(rnd, 0.46f, 0.54f), between(rnd, 0.38f, 0.5f), between(rnd, 0.5f, 0.66f), between(rnd, 0.5f, 0.8f), between(rnd, -0.25f, 0.25f), 14 + rnd.nextInt(6)));
                case 2 -> { //a big heap with a small one beside it
                    boolean left = rnd.nextBoolean();
                    heaps.add(new Heap(left ? 0.56f : 0.44f, between(rnd, 0.46f, 0.56f), between(rnd, 0.3f, 0.48f), between(rnd, 0.7f, 1.1f), between(rnd, -0.3f, 0.3f), 14));
                    heaps.add(new Heap(left ? 0.24f : 0.76f, between(rnd, 0.22f, 0.3f), between(rnd, 0.12f, 0.22f), between(rnd, 0.7f, 1.1f), between(rnd, -0.3f, 0.3f), 8));
                }
                default -> { //a low row of three
                    for (int i = 0; i < 3; i++) {
                        heaps.add(new Heap(0.25f + 0.25f * i + between(rnd, -0.03f, 0.03f), between(rnd, 0.22f, 0.3f), between(rnd, 0.1f, 0.24f),
                                between(rnd, 0.7f, 1.2f), between(rnd, -0.35f, 0.35f), 8));
                    }
                }
            }
        }
        return cumulus(rnd, heaps, 4 + rnd.nextInt(16), heavy);
    }

    /** A dome's height over its disc (negative outside: the height field stays smooth across the seams). */
    private static float dome(Puff p, float x, float y) {
        float dx = x - p.x, dy = y - p.y, q = p.r * p.r - dx * dx - dy * dy;
        return q > 0 ? (float) Math.sqrt(q) : -(float) Math.sqrt(-q);
    }

    /** The heap's height field: the domes' smooth maximum (k wide), for a normal without seams between the puffs (domes more than 10 k below the highest add nothing). */
    private static float heapHeight(List<Puff> puffs, float x, float y) {
        float k = 0.02f, max = -1e9f;
        float[] h = new float[puffs.size()];
        for (int i = 0; i < h.length; i++) max = Math.max(max, h[i] = dome(puffs.get(i), x, y));
        float sum = 0;
        for (float v : h) if (v > max - 10 * k) sum += (float) Math.exp((v - max) / k);
        return max + k * (float) Math.log(sum);
    }

    private static Drawing cumulus(Random rnd, List<Heap> heaps, int scraps, boolean heavy) {
        List<Puff> puffs = new ArrayList<>(), lobes = new ArrayList<>();
        for (Heap h : heaps) {
            float left = h.centre - h.width / 2;
            //the outline's height along the heap: a lopsided bump (peak shapes it, lean tips it), jittered so no two heaps match
            float[] wobble = new float[8];
            for (int i = 0; i < wobble.length; i++) wobble[i] = (rnd.nextFloat() - 0.5f) * 0.25f;
            List<Puff> outline = new ArrayList<>();
            for (int i = 0; i < h.count * 3 / 2; i++) {
                float u = (float) (0.5 + (rnd.nextFloat() - 0.5) * (0.6 + 0.4 * rnd.nextFloat()));
                u = Math.max(0.04f, Math.min(0.96f, u));
                float bulge = (float) Math.sin(Math.PI * u);
                float scale = Math.min(1, h.width / 0.6f + 0.25f);
                float r = (0.035f + 0.08f * bulge) * scale * (0.6f + 0.8f * rnd.nextFloat()) * (heavy ? 1.1f : 1);
                double tipped = Math.max(0, Math.min(1, u + h.lean * u * (1 - u)));
                float top = (float) (h.rise * Math.pow(Math.sin(Math.PI * tipped), h.peak) * (1 + wobble[(int) Math.min(wobble.length - 1, u * wobble.length)]) + 0.05);
                float y = BASE + top - r * (0.55f + 0.35f * rnd.nextFloat());
                outline.add(new Puff(left + u * h.width, Math.max(y, BASE + r * 0.15f), r));
            }
            //the body: under each outline puff more puffs down to the base, so the heap is solid
            List<Puff> body = new ArrayList<>();
            for (Puff p : outline) {
                float r = p.r, y = p.y - r * 1.05f;
                while (y > BASE - r * 0.3f) {
                    r *= 0.9f + 0.2f * rnd.nextFloat();
                    body.add(new Puff(p.x + (rnd.nextFloat() - 0.5f) * r * 0.6f, Math.max(y, BASE + r * 0.25f), r));
                    y -= r * 1.05f;
                }
            }
            //cauliflower: small buds along each lobe's upper arc, which also light
            List<Puff> buds = new ArrayList<>();
            for (Puff p : outline) {
                int n = 3 + rnd.nextInt(4);
                for (int i = 0; i < n; i++) {
                    double a = Math.PI * (0.1 + 0.8 * rnd.nextDouble());
                    float r = p.r * (0.22f + 0.22f * rnd.nextFloat()), d = p.r * (0.78f + 0.12f * rnd.nextFloat());
                    buds.add(new Puff((float) (p.x + Math.cos(a) * d), (float) (p.y + Math.sin(a) * d), r));
                }
            }
            puffs.addAll(outline);
            puffs.addAll(body);
            puffs.addAll(buds);
            puffs.add(new Puff(left + 0.07f * h.width, BASE + 0.035f, 0.04f * Math.min(1, h.width / 0.5f)));
            puffs.add(new Puff(left + 0.93f * h.width, BASE + 0.03f, 0.035f * Math.min(1, h.width / 0.5f)));
            lobes.addAll(outline);
            lobes.addAll(buds);
        }
        List<Puff> kept = new ArrayList<>();
        for (Puff p : puffs) {
            float r = Math.min(p.r, Math.min(p.x - MARGIN - 0.02f, 1 - MARGIN - 0.02f - p.x));
            r = Math.min(r, 1 - MARGIN - 0.02f - p.y);
            if (r > 0.006f) kept.add(new Puff(p.x, p.y, r));
        }
        lobes.removeIf(p -> p.x - p.r < MARGIN || p.x + p.r > 1 - MARGIN || p.y + p.r > 1 - MARGIN);
        //scraps: small puffs just off the outline (the upper half), the wind's torn bits
        List<Puff> bits = new ArrayList<>();
        for (int i = 0; i < scraps; i++) {
            Puff host = kept.get(rnd.nextInt(kept.size()));
            double a = Math.PI * (0.05 + 0.9 * rnd.nextDouble());
            float d = host.r * (1.15f + 0.45f * rnd.nextFloat());
            float r = 0.006f + rnd.nextFloat() * 0.014f;
            float x = (float) (host.x + Math.cos(a) * d), y = (float) (host.y + Math.sin(a) * d);
            if (x > MARGIN + r + 0.02f && x < 1 - MARGIN - r - 0.02f && y > BASE + 0.03f && y < 1 - MARGIN - r - 0.02f) bits.add(new Puff(x, y, r));
        }
        float lowX = 1, highX = 0, highY = BASE;
        for (Puff p : kept) {
            lowX = Math.min(lowX, p.x - p.r);
            highX = Math.max(highX, p.x + p.r);
            highY = Math.max(highY, p.y + p.r);
        }
        for (Puff p : bits) highY = Math.max(highY, p.y + p.r);
        float x0 = lowX - 0.06f, x1 = highX + 0.06f, y1 = highY + 0.06f, topY = highY;
        long seed = rnd.nextLong();
        float shadeFloor = heavy ? SHADE_FLOOR * 0.6f : SHADE_FLOOR;
        float ln = (float) Math.sqrt(LIGHT_X * LIGHT_X + LIGHT_Y * LIGHT_Y + LIGHT_Z * LIGHT_Z);
        return (x, y) -> {
            if (x < x0 || x > x1 || y > y1 || y < BASE - 0.12f) return new float[4];
            //the heap: puffs melted together (a smooth minimum of their distances), each squashed FLAT below its centre (a flattish,
            // lumpy, round base, not a cut); the puffs farther than the nearest so far skipped
            float d = 1e9f, k = 0.012f;
            for (Puff p : kept) {
                float dx = x - p.x, dy = y - p.y;
                if (dy < 0) dy *= FLAT;
                if (Math.abs(dx) - p.r > d + k || Math.abs(dy) - p.r > d + k) continue;
                float dist = (float) Math.sqrt(dx * dx + dy * dy) - p.r;
                float hh = Math.max(k - Math.abs(d - dist), 0) / k;
                d = Math.min(d, dist) - hh * hh * k * 0.25f;
            }
            //brushy edges: the outline moved by noise, more on the base (a softer, torn underside). 2026-11-29 (the user: "원래 구름처럼
            // 수채화 느낌이 강하게 남아있어야 해"): ragged as a loaded brush drags (a finer, stronger octave), the edge's softness changing
            // along it (wet, feathered here, crisp there), dry-brush gaps just inside it
            float under = 1 - smoothstep(BASE, BASE + 0.06f, y);
            float heap = d + (fbm(x * 9, y * 9, seed, 3) - 0.5f) * (0.03f + 0.03f * under) + (fbm(x * 26, y * 26, seed ^ 0x9E37L, 2) - 0.5f) * WATER_RAGGED;
            float bit = 1e9f;
            for (Puff p : bits) bit = Math.min(bit, (float) Math.hypot(x - p.x, y - p.y) - p.r + (noise(x * 60, y * 60, seed) - 0.5f) * 0.006f);
            float dist = Math.min(heap, bit);
            float wet = EDGE * (1 + WATER_FEATHER * fbm(x * 5, y * 5, seed ^ 0x3AL, 2) + 2 * under);
            float cover = smoothstep(wet, -EDGE, dist);
            float inside = smoothstep(-0.03f, -0.005f, dist);
            cover *= 1 - WATER_DRY * inside * smoothstep(0.62f, 0.78f, fbm(x * 38, y * 38, seed ^ 0x41L, 2));
            if (x < MARGIN || x > 1 - MARGIN || y < MARGIN || y > 1 - MARGIN) cover = 0;
            if (!(cover > 0)) return new float[4];
            //light: the lobes' and buds' smooth height field against the drawing's light, in two painted tones with a brushy edge between
            float lam = 0.7f;//the scraps: lit
            if (heap <= bit) {
                float e = 0.003f, h0 = heapHeight(lobes, x, y);
                float gx = (heapHeight(lobes, x + e, y) - h0) / e, gy = (heapHeight(lobes, x, y + e) - h0) / e;
                gx = Math.max(-4, Math.min(4, gx));
                gy = Math.max(-4, Math.min(4, gy));
                float nl = (float) Math.sqrt(gx * gx + gy * gy + 1);
                lam = (-gx * LIGHT_X - gy * LIGHT_Y + LIGHT_Z) / (nl * ln);
            }
            //2026-11-29: watercolour washes: the two tones' boundary wanders in broad blotches (the paint bled), the shade mottled, a darker
            // line where the washes met and dried (pigment pooled at the wet edge), and the same pooling just inside the outline
            lam += (fbm(x * 5, y * 5, seed ^ 0x51L, 3) - 0.5f) * WATER_BLOTCH + (fbm(x * 16, y * 16, seed ^ 0x52L, 2) - 0.5f) * 0.25f;
            float tone = smoothstep(TONE_LOW, TONE_HIGH, lam);
            float light = shadeFloor + (1 - shadeFloor) * tone;
            light += (fbm(x * 8, y * 8, seed ^ 0x53L, 2) - 0.5f) * WATER_MOTTLE * (1 - tone);
            light -= WATER_POOL * 4 * tone * (1 - tone);
            light -= WATER_POOL * smoothstep(-0.03f, -0.004f, dist) * (1 - smoothstep(-0.004f, 0, dist));
            //the paper's grain, and the underside's shade
            light *= 1 - WATER_GRAIN + 2 * WATER_GRAIN * noise(x * 110, y * 110, seed ^ 0x77L);
            light *= UNDERSIDE_SHADE + (1 - UNDERSIDE_SHADE) * smoothstep(BASE - 0.02f, BASE + UNDERSIDE, y);
            float rim = smoothstep(-RIM, 0, dist);
            float height = Math.max(0, Math.min(1, (y - BASE) / Math.max(topY - BASE, 1e-3f)));
            return new float[]{cover, Math.max(0, Math.min(1, light)), rim, height};
        };
    }

    private static Drawing wisps(Random rnd) {
        int n = 3 + rnd.nextInt(3);
        float[] y0 = new float[n], amp = new float[n], freq = new float[n], phase = new float[n], width = new float[n], from = new float[n], to = new float[n];
        for (int i = 0; i < n; i++) {
            y0[i] = 0.3f + 0.4f * rnd.nextFloat();
            amp[i] = 0.02f + 0.06f * rnd.nextFloat();
            freq[i] = 2 + 4 * rnd.nextFloat();
            phase[i] = rnd.nextFloat() * 6.28f;
            width[i] = 0.012f + 0.025f * rnd.nextFloat();
            from[i] = MARGIN + 0.25f * rnd.nextFloat();
            to[i] = 1 - MARGIN - 0.25f * rnd.nextFloat();
        }
        long seed = rnd.nextLong();
        return (x, y) -> {
            float cover = 0;
            for (int i = 0; i < n; i++) {
                if (x < from[i] || x > to[i]) continue;
                float u = (x - from[i]) / (to[i] - from[i]);
                float taper = smoothstep(0, 0.25f, u) * smoothstep(1, 0.6f, u);
                float centre = y0[i] + amp[i] * (float) Math.sin(x * freq[i] + phase[i]);
                float w = width[i] * (0.5f + taper);
                float across = (y - centre) / w;
                float streak = (float) Math.exp(-across * across) * taper;
                //combed: fine streaks along the wind
                streak *= 0.45f + 0.55f * fbm(x * 5, y * 70, seed + i, 3);
                cover = Math.max(cover, streak);
            }
            cover = smoothstep(0.08f, 0.7f, cover);
            if (y < MARGIN || y > 1 - MARGIN) cover = 0;
            return new float[]{cover, 0.95f, 0.3f, 0.85f};
        };
    }

    // ---- noise ----

    static float smoothstep(float a, float b, float x) {
        float t = Math.max(0, Math.min(1, (x - a) / (b - a)));
        return t * t * (3 - 2 * t);
    }

    private static float hash(int x, int y, long seed) {
        long h = x * 73856093L ^ y * 19349663L ^ seed * 83492791L;
        h ^= h >>> 16;
        h *= 0x7feb352dL;
        h ^= h >>> 15;
        h *= 0x846ca68bL;
        h ^= h >>> 16;
        return (h & 0xFFFFFF) / (float) 0xFFFFFF;
    }

    static float noise(float x, float y, long seed) {
        int ix = (int) Math.floor(x), iy = (int) Math.floor(y);
        float fx = x - ix, fy = y - iy, ux = fx * fx * (3 - 2 * fx), uy = fy * fy * (3 - 2 * fy);
        float a = hash(ix, iy, seed), b = hash(ix + 1, iy, seed), c = hash(ix, iy + 1, seed), d = hash(ix + 1, iy + 1, seed);
        return (a + (b - a) * ux) + ((c + (d - c) * ux) - (a + (b - a) * ux)) * uy;
    }

    static float fbm(float x, float y, long seed, int octaves) {
        float sum = 0, amp = 0.5f, norm = 0;
        for (int o = 0; o < octaves; o++) {
            sum += noise(x, y, seed + o) * amp;
            norm += amp;
            x *= 2.03f;
            y *= 2.03f;
            amp *= 0.5f;
        }
        return sum / norm;
    }
}
