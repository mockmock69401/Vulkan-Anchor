package net.vulkanmod.visuals.render;

/**
 * 2026-12-03 (the user, with a video of a toon lava lake: "용암 버블, 불꽃이 튀는 것 ... 잘 보고 만들어줘"): the Anime Nether lava's bubble
 * sites, netherlook.glsl's NETHER_BUBBLE_* mirrored. With these, the Java side (LavaVents) spawns a bubble's flame and sparks where and when
 * the shader pops its dome. Keep the two in step; NetherLookTest reads both.
 *
 * <p>A lava top is cut into CELL x CELL cells. A cell has at most one site, hashed (GalaxyMath.galaxyHash, the shader's bit for bit) from the
 * cell and the lava block's y (its level):
 * <ul>
 * <li>whether it has one (SHARE of cells do);</li>
 * <li>its period between pops (PERIOD_MIN..PERIOD_MAX seconds);</li>
 * <li>its phase.</li>
 * </ul>
 * The site's centre and its dome's radius are hashed from the cell alone. That way the Java side knows which column to look down for lava
 * before it knows the level. On the shader's clock s = mod(t + offset, period), the dome swells over [0, GROW), pops at GROW, sinks over
 * SINK (from RISE times its radius over the surface, as (1 - s/SINK)^2), and a ring spreads over RING.
 */
public final class LavaBubbleMath {
    private LavaBubbleMath() {
    }

    public static final float CELL = 5.0f;
    public static final float SHARE = 0.55f;
    public static final float PERIOD_MIN = 7.0f, PERIOD_MAX = 12.0f;
    public static final float JITTER = 0.4f;
    public static final float RADIUS_MIN = 0.7f, RADIUS_MAX = 1.0f;
    public static final float GROW = 2.5f, SINK = 0.9f, RING = 1.0f, RING_REACH = 1.4f;
    /** The dome's top over the surface at the pop, per block of its radius (the flame stands on it and sinks with it). */
    public static final float RISE = 0.4f;
    /**
     * How far (blocks along the lava) the shader shows the dome raised toward the eye at most (it stays in its cell): at a low view the
     * dome is drawn lower than RISE would stand it, and the flame stands on it as drawn (shownApex).
     */
    public static final float SHIFT = 0.45f;
    /** The hash's stride between a site's values (galaxyHash(cell.x, level + STRIDE*k, cell.z)). */
    public static final int STRIDE = 7919;

    /** The k-th hash of the cell at a level (level 0 for the values that do not depend on it). */
    static float hash(int cellX, int cellZ, int level, int k) {
        return GalaxyMath.galaxyHash(cellX, level + STRIDE * k, cellZ);
    }

    public static int cell(double coordinate) {
        return (int) Math.floor(coordinate / CELL);
    }

    public static boolean hasSite(int cellX, int cellZ, int level) {
        return hash(cellX, cellZ, level, 0) < SHARE;
    }

    public static float period(int cellX, int cellZ, int level) {
        return PERIOD_MIN + (PERIOD_MAX - PERIOD_MIN) * hash(cellX, cellZ, level, 1);
    }

    public static float offset(int cellX, int cellZ, int level) {
        return hash(cellX, cellZ, level, 2) * period(cellX, cellZ, level);
    }

    /** The site's centre, x (absolute blocks). */
    public static double centreX(int cellX, int cellZ) {
        return (cellX + 0.5 + (hash(cellX, cellZ, 0, 3) - 0.5) * JITTER) * CELL;
    }

    /** The site's centre, z (absolute blocks). */
    public static double centreZ(int cellX, int cellZ) {
        return (cellZ + 0.5 + (hash(cellX, cellZ, 0, 4) - 0.5) * JITTER) * CELL;
    }

    /** The dome's radius (blocks). */
    public static float radius(int cellX, int cellZ) {
        return RADIUS_MIN + (RADIUS_MAX - RADIUS_MIN) * hash(cellX, cellZ, 0, 5);
    }

    /** The shader's clock for the flow clock's seconds: wrapped as DimensionUniforms wraps it (the float the shader receives). */
    public static float shaderSeconds(double flowSeconds) {
        return (float) (flowSeconds - Math.floor(flowSeconds / HeatMath.HEAT_TIME_WRAP) * HeatMath.HEAT_TIME_WRAP);
    }

    /** The site's local time at shader time t: GLSL's mod(t + offset, period). */
    public static float local(float t, float period, float offset) {
        float x = t + offset;
        return x - period * (float) Math.floor(x / period);
    }

    /** The dome's top over the surface (blocks) at age seconds after its pop, for its radius: it sinks back over SINK. */
    public static float apex(float age, float radius) {
        float f = Math.max(0f, 1f - age / SINK);
        return RISE * radius * f * f;
    }

    /**
     * The dome's top as the shader shows it to an eye at (dx, dy, dz) from the site's centre (blocks, the eye less the centre): the view ray
     * through the crest it draws passes over the centre this high. netherBubble raises the dome toward the eye at most SHIFT blocks, so
     * when capped the crest is drawn on the lava SHIFT beyond the centre, and its steep (max(eye.y, 0.05) / |eye.xz| of the unit way to
     * the eye) is taken there; the cap holds exactly where the apex reaches SHIFT times that slope.
     */
    public static float shownApex(float age, float radius, float dx, float dy, float dz) {
        float across = (float) Math.sqrt(dx * dx + dz * dz) + SHIFT;
        float len = (float) Math.sqrt(across * across + dy * dy);
        return Math.min(apex(age, radius), SHIFT * Math.max(dy, 0.05f * len) / across);
    }

    /**
     * Whether a site of this period and offset pops in (t0, t1] (shader seconds). Never over the clock's wrap (t1 &lt;= t0), which happens
     * once in HEAT_TIME_WRAP seconds; nothing pops then.
     */
    public static boolean popsBetween(float t0, float t1, float period, float offset) {
        if (!(t1 > t0)) return false;
        return Math.floor((t1 + offset - GROW) / period) > Math.floor((t0 + offset - GROW) / period);
    }
}
