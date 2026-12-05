package net.vulkanmod.visuals.render;

import net.vulkanmod.visuals.particle.LavaEffectMath;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 2026-12-03: the lava bubbles' sites (LavaBubbleMath, netherlook.glsl's NETHER_BUBBLE_*) and the look of what rises off the lava. */
class LavaBubbleMathTest {

    @Test
    void aSitePopsOncePerPeriod() {
        for (int[] c : new int[][]{{0, 0, 31}, {-7, 12, 31}, {40, -3, 64}, {-100, -100, -20}}) {
            float period = LavaBubbleMath.period(c[0], c[1], c[2]), offset = LavaBubbleMath.offset(c[0], c[1], c[2]);
            assertTrue(period >= LavaBubbleMath.PERIOD_MIN && period <= LavaBubbleMath.PERIOD_MAX);
            assertTrue(offset >= 0 && offset <= period);
            int pops = 0;
            float last = -1;
            float step = 1 / 60f;
            for (int i = 0; i < 60 * 600; i++) {
                float t0 = 1000 + i * step, t1 = t0 + step;
                if (LavaBubbleMath.popsBetween(t0, t1, period, offset)) {
                    pops++;
                    //It pops where the shader's local time passes GROW
                    float s = LavaBubbleMath.local(t1, period, offset);
                    assertTrue(s >= LavaBubbleMath.GROW - 1e-3f && s <= LavaBubbleMath.GROW + step + 1e-3f, "local " + s);
                    if (last >= 0) assertEquals(period, t1 - last, 2 * step);
                    last = t1;
                }
            }
            assertEquals(600 / period, pops, 1.0);
        }
        //Not over the clock's wrap, nor without time passing
        assertFalse(LavaBubbleMath.popsBetween(25599.9f, 0.1f, 8f, 0f));
        assertFalse(LavaBubbleMath.popsBetween(5f, 5f, 8f, 0f));
    }

    @Test
    void aSiteAndItsRingStayInItsCell() {
        float reach = LavaBubbleMath.RING_REACH * LavaBubbleMath.RADIUS_MAX;
        for (int cx = -40; cx < 40; cx += 3) {
            for (int cz = -40; cz < 40; cz += 7) {
                double x = LavaBubbleMath.centreX(cx, cz), z = LavaBubbleMath.centreZ(cx, cz);
                double x0 = cx * LavaBubbleMath.CELL, z0 = cz * LavaBubbleMath.CELL;
                assertTrue(x - reach >= x0 && x + reach <= x0 + LavaBubbleMath.CELL, "x " + cx + " " + cz);
                assertTrue(z - reach >= z0 && z + reach <= z0 + LavaBubbleMath.CELL, "z " + cx + " " + cz);
                float r = LavaBubbleMath.radius(cx, cz);
                assertTrue(r >= LavaBubbleMath.RADIUS_MIN && r <= LavaBubbleMath.RADIUS_MAX);
                assertEquals(cx, LavaBubbleMath.cell(x));
                assertEquals(cz, LavaBubbleMath.cell(z));
            }
        }
    }

    @Test
    void aboutShareOfCellsHaveASite() {
        int sites = 0, n = 0;
        for (int cx = -50; cx < 50; cx++) {
            for (int cz = -50; cz < 50; cz++) {
                n++;
                if (LavaBubbleMath.hasSite(cx, cz, 31)) sites++;
            }
        }
        assertEquals(LavaBubbleMath.SHARE, sites / (float) n, 0.03f);
        //The level changes which cells have one; the centre does not depend on it
        int differ = 0;
        for (int cx = 0; cx < 100; cx++) if (LavaBubbleMath.hasSite(cx, 3, 31) != LavaBubbleMath.hasSite(cx, 3, 32)) differ++;
        assertTrue(differ > 20);
    }

    @Test
    void theShaderClockWrapsAsTheUniformDoes() {
        assertEquals(10f, LavaBubbleMath.shaderSeconds(10.0), 0f);
        assertEquals(10f, LavaBubbleMath.shaderSeconds(HeatMath.HEAT_TIME_WRAP + 10.0), 1e-3f);
        assertEquals(LavaBubbleMath.GROW, LavaBubbleMath.local(LavaBubbleMath.GROW + 3 * 8f, 8f, 0f), 1e-4f);
    }

    @Test
    void theFlameSinksWithTheDome() {
        float r = LavaBubbleMath.RADIUS_MAX;
        assertEquals(LavaBubbleMath.RISE * r, LavaBubbleMath.apex(0f, r), 1e-6f);
        assertEquals(0f, LavaBubbleMath.apex(LavaBubbleMath.SINK, r), 1e-6f);
        assertEquals(0f, LavaBubbleMath.apex(2 * LavaBubbleMath.SINK, r), 1e-6f);
        float last = Float.MAX_VALUE;
        for (float age = 0; age <= LavaBubbleMath.SINK; age += 0.05f) {
            float h = LavaBubbleMath.apex(age, r);
            assertTrue(h <= last && h >= 0f);
            last = h;
        }
        //The sparks come while the flame still burns, and its dome stands until the flame has mostly gone
        assertTrue(LavaEffectMath.SPARK_AT > 0f && LavaEffectMath.SPARK_AT < 1f);
        assertTrue(LavaBubbleMath.SINK >= LavaEffectMath.TONGUE_LIFE - LavaEffectMath.TONGUE_FADE);
    }

    /** 2026-12-04 (the review): at a low view the shader draws the dome lower than its top (SHIFT), and the flame stands on it as drawn. */
    @Test
    void theFlameStandsOnTheDomeAsDrawn() {
        float r = LavaBubbleMath.RADIUS_MAX, top = LavaBubbleMath.apex(0f, r);
        //From high over it, or straight over it, the dome shows its true top
        assertEquals(top, LavaBubbleMath.shownApex(0f, r, 1f, 10f, 0f), 1e-6f);
        assertEquals(top, LavaBubbleMath.shownApex(0f, r, 0f, 5f, 0f), 1e-6f);
        //From the shore, 1.7 over the lava and 10 away: the shader caps the raise there, so it draws the crest on the lava SHIFT beyond the
        // centre, and the flame's foot lies on the ray from the eye through it
        float shift = LavaBubbleMath.SHIFT, shown = LavaBubbleMath.shownApex(0f, r, 10f, 1.7f, 0f);
        float steepThere = 1.7f / (10f + shift);
        assertTrue(top / steepThere >= shift);
        float rayOverCentre = 1.7f * shift / (10f + shift);
        assertEquals(rayOverCentre, shown, 1e-5f);
        assertTrue(shown < top);
        //Close by (2 away, 1.73 up), where the centre's own slope would stand it too high
        assertEquals(Math.min(top, shift * 1.73f / (2f + shift)), LavaBubbleMath.shownApex(0f, r, 2f, 1.73f, 0f), 1e-5f);
        //Gone once the dome has sunk; never under the lava, even with the eye below the surface
        assertEquals(0f, LavaBubbleMath.shownApex(LavaBubbleMath.SINK, r, 10f, 1.7f, 0f), 1e-6f);
        assertTrue(LavaBubbleMath.shownApex(0f, r, 10f, -1f, 0f) > 0f);
    }

    @Test
    void whatRisesFadesInAndOut() {
        //The tongue: up at once, gone at its end, never taller than its cap
        assertEquals(1f, LavaEffectMath.tongueAlpha(0f), 0f);
        assertEquals(0f, LavaEffectMath.tongueAlpha(LavaEffectMath.TONGUE_LIFE), 1e-6f);
        for (float age = 0; age < LavaEffectMath.TONGUE_LIFE; age += 0.01f) {
            assertTrue(LavaEffectMath.tongueHeight(age, LavaBubbleMath.RADIUS_MAX) <= LavaEffectMath.TONGUE_HEIGHT_MAX + 1e-6f);
            assertTrue(LavaEffectMath.tongueHeight(age, LavaBubbleMath.RADIUS_MIN) > 0f);
        }
        //A spark rises and falls back below where it was thrown within its life
        float rise = LavaEffectMath.SPARK_RISE_MAX;
        assertTrue(LavaEffectMath.sparkRise(rise / LavaEffectMath.SPARK_GRAVITY, rise) > 0.5f);
        assertTrue(LavaEffectMath.sparkRise(LavaEffectMath.SPARK_LIFE_MAX * 1.5f, LavaEffectMath.SPARK_RISE_MIN) < 0f);
        //Embers and wisps start and end unseen, and never pass full (a wisp its peak)
        for (float life : new float[]{LavaEffectMath.EMBER_LIFE_MIN, LavaEffectMath.EMBER_LIFE_MAX}) {
            assertEquals(0f, LavaEffectMath.emberAlpha(0f, life, 1f), 1e-6f);
            assertEquals(0f, LavaEffectMath.emberAlpha(life, life, 1f), 1e-6f);
            for (float age = 0; age < life; age += 0.05f) {
                float a = LavaEffectMath.emberAlpha(age, life, 3f);
                assertTrue(a >= 0f && a <= 1f);
            }
        }
        for (float age = 0; age < LavaEffectMath.WISP_LIFE_MIN; age += 0.05f) {
            float a = LavaEffectMath.wispAlpha(age, LavaEffectMath.WISP_LIFE_MIN, LavaEffectMath.WISP_ALPHA_MAX);
            assertTrue(a >= 0f && a <= LavaEffectMath.WISP_ALPHA_MAX);
        }
        assertEquals(0f, LavaEffectMath.wispAlpha(LavaEffectMath.WISP_LIFE_MAX, LavaEffectMath.WISP_LIFE_MAX, 1f), 1e-6f);
    }
}
