package net.vulkanmod.visuals.particle;

/**
 * 2026-12-03 (the user, with a video of a toon lava lake: "용암 버블, 불꽃이 튀는 것, 용암에서 나오는 김 ... 잘 보고 만들어줘"): the Anime Nether
 * lava's effects over its surface (LavaVents), without the game: what each looks like at an age (seconds of the flow clock since it was
 * born). Every effect's motion is a closed form of its age, so it needs no tick; it freezes with the flow clock while the game is paused.
 *
 * <p>From the reference:
 * <ul>
 * <li>TONGUE: a bubble's pop, a small cel-shaded flame tongue on its dome. It flicks up in GROW_IN, flickers through the TONGUE frames and
 * falls away over its last FADE seconds.</li>
 * <li>SPARK: a few hot dots thrown up from the pop, falling back as they cool.</li>
 * <li>EMBER: dots that rise slowly from the lava and sway, a dozen or so in view.</li>
 * <li>WISP: a thin pale streak of steam that rises off the lava, grows taller and dissolves.</li>
 * </ul>
 */
public final class LavaEffectMath {
    private LavaEffectMath() {
    }

    public static final int TONGUE = 0, SPARK = 1, EMBER = 2, WISP = 3;

    /** The tongue: life, how fast it flicks up, the fade at its end; its size per block of the dome's radius (frames: ParticleSprites). */
    public static final float TONGUE_LIFE = 0.9f, TONGUE_GROW_IN = 0.12f, TONGUE_FADE = 0.35f;
    public static final float TONGUE_WIDTH = 1.0f, TONGUE_HEIGHT = 1.3f, TONGUE_HEIGHT_MAX = 1.2f;
    /** The tongue's top sways this share of its height to each side. */
    public static final float TONGUE_SWAY = 0.08f;

    /**
     * Sparks: how many a pop throws (the flame breaking up, SPARK_AT of its life after the pop, from its top), their rise and spread (blocks
     * a second), the pull back down, life and size (half extent, blocks).
     */
    public static final int SPARKS_MIN = 3, SPARKS_MAX = 6;
    public static final float SPARK_AT = 0.6f;
    public static final float SPARK_RISE_MIN = 2.2f, SPARK_RISE_MAX = 3.6f, SPARK_SPREAD_MIN = 0.4f, SPARK_SPREAD_MAX = 1.0f;
    public static final float SPARK_GRAVITY = 7.0f, SPARK_LIFE_MIN = 0.55f, SPARK_LIFE_MAX = 0.85f, SPARK_SIZE = 0.06f;
    /** A spark's last share of its life fades. */
    public static final float SPARK_FADE = 0.4f;

    /** Embers: rise (blocks a second), sway (blocks, cycles a second), life, size; fading in and out. */
    public static final float EMBER_RISE_MIN = 0.5f, EMBER_RISE_MAX = 1.0f, EMBER_SWAY_MIN = 0.12f, EMBER_SWAY_MAX = 0.25f;
    public static final float EMBER_SWAY_RATE_MIN = 0.35f, EMBER_SWAY_RATE_MAX = 0.7f;
    public static final float EMBER_LIFE_MIN = 4f, EMBER_LIFE_MAX = 8f, EMBER_SIZE_MIN = 0.035f, EMBER_SIZE_MAX = 0.05f;
    public static final float EMBER_FADE_IN = 0.4f, EMBER_FADE_OUT = 1.5f, EMBER_TWINKLE = 0.25f;

    /** Steam: rise (blocks a second), size (blocks, the quad's full width and height, which grows), life, peak opacity, fading. */
    public static final float WISP_RISE_MIN = 0.3f, WISP_RISE_MAX = 0.45f, WISP_WIDTH_MIN = 0.7f, WISP_WIDTH_MAX = 1.0f;
    public static final float WISP_HEIGHT_FROM = 2.2f, WISP_HEIGHT_TO = 3.6f, WISP_LIFE_MIN = 3.5f, WISP_LIFE_MAX = 5f;
    public static final float WISP_ALPHA_MIN = 0.26f, WISP_ALPHA_MAX = 0.36f, WISP_FADE_IN = 0.8f, WISP_FADE_OUT = 1.6f;

    /**
     * Ambient spawns a second per lava cell (LavaBubbleMath.CELL square) at the vanilla particle setting All, and a pop's chance of a wisp.
     */
    public static final float EMBER_RATE = 0.1f, WISP_RATE = 0.04f, WISP_AT_POP = 0.25f;

    public static float smoothstep(float e0, float e1, float x) {
        float t = Math.max(0f, Math.min(1f, (x - e0) / (e1 - e0)));
        return t * t * (3f - 2f * t);
    }

    public static float mix(float a, float b, float t) {
        return a + (b - a) * t;
    }

    /** How long an effect of this kind lives; v is its own 0..1 draw (the spawner's random). */
    public static float life(int kind, float v) {
        return switch (kind) {
            case TONGUE -> TONGUE_LIFE;
            case SPARK -> mix(SPARK_LIFE_MIN, SPARK_LIFE_MAX, v);
            case EMBER -> mix(EMBER_LIFE_MIN, EMBER_LIFE_MAX, v);
            default -> mix(WISP_LIFE_MIN, WISP_LIFE_MAX, v);
        };
    }

    /** The tongue's height (blocks) at age for a dome of this radius: up in GROW_IN, sinking to a third as it fades. */
    public static float tongueHeight(float age, float radius) {
        float full = Math.min(TONGUE_HEIGHT * radius, TONGUE_HEIGHT_MAX);
        float in = smoothstep(0f, TONGUE_GROW_IN, age);
        float out = tongueAlpha(age);
        return full * (0.35f + 0.65f * in) * (0.6f + 0.4f * out);
    }

    public static float tongueWidth(float age, float radius) {
        return TONGUE_WIDTH * radius * (0.8f + 0.2f * smoothstep(0f, TONGUE_GROW_IN, age));
    }

    public static float tongueAlpha(float age) {
        return 1f - smoothstep(TONGUE_LIFE - TONGUE_FADE, TONGUE_LIFE, age);
    }

    /** The tongue's frame (0..frames-1) at age for a seed. */
    public static int tongueFrame(float age, int seed, int frames) {
        return Math.floorMod((int) Math.floor(age * ParticleSprites.TONGUE_FPS) + seed, frames);
    }

    /** A spark's height over where it was thrown (blocks) at age, thrown up at rise blocks a second. */
    public static float sparkRise(float age, float rise) {
        return rise * age - 0.5f * SPARK_GRAVITY * age * age;
    }

    public static float sparkAlpha(float age, float life) {
        return 1f - smoothstep(life * (1f - SPARK_FADE), life, age);
    }

    /** An ember's opacity at age: in over FADE_IN, out over the last FADE_OUT, twinkling by phase. */
    public static float emberAlpha(float age, float life, float phase) {
        float a = smoothstep(0f, EMBER_FADE_IN, age) * (1f - smoothstep(life - EMBER_FADE_OUT, life, age));
        return a * (1f - EMBER_TWINKLE + EMBER_TWINKLE * (float) Math.sin(age * 7f + phase));
    }

    /** A wisp's height (blocks) at age: it grows from HEIGHT_FROM to HEIGHT_TO over its life. */
    public static float wispHeight(float age, float life) {
        return mix(WISP_HEIGHT_FROM, WISP_HEIGHT_TO, Math.min(1f, age / life));
    }

    public static float wispAlpha(float age, float life, float peak) {
        return peak * smoothstep(0f, WISP_FADE_IN, age) * (1f - smoothstep(life - WISP_FADE_OUT, life, age));
    }
}
