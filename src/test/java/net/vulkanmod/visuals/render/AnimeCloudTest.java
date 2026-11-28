package net.vulkanmod.visuals.render;

import net.vulkanmod.visuals.config.PostOn;
import net.vulkanmod.visuals.config.VisualsConfig;
import net.vulkanmod.visuals.vk.shader.ShaderFiles;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Session 11 (2026-11-10): the anime clouds (clouds.glsl's anime part, CloudMath's mirror, CloudUniforms). */
class AnimeCloudTest {
    private static final byte[] MAP = CloudMath.withNoise(new byte[CloudMath.MAP * CloudMath.MAP * 4]);
    private static final float[] UP = {0, 1, 0};

    private static CloudMath.Realistic layer(float cover) {
        return new CloudMath.Realistic(200, CloudMath.ANIME_THICKNESS, 8192, 1000, 1500, cover);
    }

    /** Every ANIME_ constant of clouds.glsl is CloudMath's field of the same name and value, and every such field is in the shader. */
    @Test
    void everyShaderConstantEqualsTheMirrorsField() throws Exception {
        String text = ShaderFiles.read("post/clouds.glsl");
        Matcher m = Pattern.compile("(?m)^\\s*const\\s+(float|int)\\s+(ANIME_\\w+)\\s*=\\s*([-+0-9.eE]+)\\s*;").matcher(text);
        int found = 0;
        while (m.find()) {
            Field f = CloudMath.class.getField(m.group(2));
            double want = Double.parseDouble(m.group(3));
            assertEquals(m.group(1).equals("int") ? int.class : float.class, f.getType(), m.group(2));
            assertEquals(want, ((Number) f.get(null)).doubleValue(), 1e-6 * Math.max(1, Math.abs(want)), m.group(2));
            found++;
        }
        assertTrue(found >= 30, "constants found: " + found);
        for (Field f : CloudMath.class.getFields()) {
            if (!Modifier.isStatic(f.getModifiers()) || !f.getName().startsWith("ANIME_") || f.getName().equals("ANIME_LIFT") || f.getName().equals("ANIME_THICKNESS")) continue;
            assertTrue(Pattern.compile("const\\s+(float|int|vec3)\\s+" + f.getName() + "\\b").matcher(text).find(), f.getName() + " missing in clouds.glsl");
        }
        //The lattices' cells divide vanilla's 3072-block period (the offset wraps there) at every cloud size, and JITTER + MAX keeps a
        // sphere within the 2 x 2 cells on a point's side
        for (float size = 0.5f; size <= 2; size += 0.25f) {
            float k = CloudMath.animeThickness(size) / CloudMath.ANIME_THICKNESS;
            for (float base : new float[]{CloudMath.ANIME_PUFF_CELL}) {
                double cells = CloudMath.PERIOD / CloudMath.animeCell(base, k);
                assertEquals(Math.round(cells), cells, 1e-3, "whole cells at size " + size);
            }
        }
        assertTrue(CloudMath.ANIME_PUFF_JITTER + CloudMath.ANIME_PUFF_MAX <= 1 + 1e-6f);
        //The style's dispatch: the quality after ANIME_Z; the realistic style below it; the reflection's short march
        assertTrue(text.contains("return cloudOffset.z >= 1.0 && cloudOffset.z < float(ANIME_Z);"));
        assertTrue(text.contains("int samples = a >= 2 ? ANIME_SAMPLES_HIGH : (a == 1 ? ANIME_SAMPLES_MEDIUM : ANIME_SAMPLES_LOW);"));
        assertEquals(CloudMath.ANIME_SAMPLES_LOW, CloudMath.animeSamples(0));
        assertEquals(CloudMath.ANIME_SAMPLES_MEDIUM, CloudMath.animeSamples(1));
        assertEquals(CloudMath.ANIME_SAMPLES_HIGH, CloudMath.animeSamples(2));
        String reflection = ShaderFiles.read("post/reflection.comp");
        assertTrue(reflection.contains("animeMarch(origin, dir, HAZE_MAX_DISTANCE, cloudLightDir.xyz, jitter, ANIME_REFLECT_SAMPLES, false)"));
        //Left out of the lean reflection build with the realistic march (VkPostProcess picks the lean one when Values.realistic() is false)
        int lean = reflection.indexOf("#ifndef REFLECT_LEAN"), anime = reflection.indexOf("if (cloudAnime())"), end = reflection.indexOf("#endif", lean);
        assertTrue(lean >= 0 && lean < anime && anime < end, "the anime branch sits in the non-lean part");
    }

    /**
     * The block: the anime style lifts the base by ANIME_LIFT, is animeThickness thick, has ANIME_Z plus the quality and the jitter phase
     * in z and the realistic coverage in w; its light is the sky's sunlight (boosted when low) and the sky's colour above. The default
     * (the vanilla shape) is untouched.
     */
    @Test
    void theBlockCarriesTheStyle() {
        float[] vanilla = clouds(settings(c -> {
        }), frame(0, 1), 1).slots();
        assertEquals(0f, vanilla[6], "the default style is still the vanilla shape");
        for (int q = 0; q <= CloudMath.QUALITY_MAX; q++) {
            int quality = q;
            CloudUniforms.Values v = clouds(settings(c -> {
                c.cloudStyle = CloudMath.STYLE_ANIME;
                c.cloudQuality = quality;
            }), frame(0, 7), 7);
            float[] s = v.slots();
            assertTrue(v.on());
            assertEquals(192 + CloudMath.CLOUD_LIFT + CloudMath.ANIME_LIFT - 100, s[0], 1e-4f);
            assertEquals(CloudMath.ANIME_THICKNESS, s[1], 1e-6f);
            assertEquals(CloudMath.ANIME_Z + q, (int) Math.floor(s[6]), "the quality after ANIME_Z");
            assertEquals((7 * (double) CloudUniforms.REAL_PHASE_STEP) % 1, s[6] - Math.floor(s[6]), 1e-4);
            assertEquals(CloudMath.REAL_COVER, s[7], 1e-6f);
            assertTrue(v.realistic(), "a marched style: the full reflection build");
        }
        assertEquals(CloudMath.animeThickness(2), clouds(settings(c -> {
            c.cloudStyle = CloudMath.STYLE_ANIME;
            c.cloudSize = 200;
        }), frame(0, 1), 1).slots()[1], 1e-4f);
        assertEquals(CloudMath.REAL_COVER * (1 + CloudUniforms.REAL_RAIN), clouds(settings(c -> c.cloudStyle = CloudMath.STYLE_ANIME), frame(1, 1), 1).slots()[7], 1e-5f);
        //2026-11-29: Fake Clouds on: painted (PAINT_Z plus the storm, the wind's drift alone); off (above) the marched clouds
        assertFalse(clouds(settings(c -> c.cloudStyle = CloudMath.STYLE_ANIME), frame(0, 1), 1).painted());
        CloudUniforms.Values fake = clouds(settings(c -> {
            c.cloudStyle = CloudMath.STYLE_ANIME;
            c.fakeClouds = true;
        }), frame(1, 1), 1);
        assertTrue(fake.painted());
        assertEquals(PaintedClouds.PAINT_Z + CloudUniforms.REAL_PHASE_MAX, fake.slots()[6], 1e-4f, "the storm in rain");
        assertEquals(CloudMath.REAL_COVER * (1 + CloudUniforms.REAL_RAIN), fake.slots()[7], 1e-5f);
        assertFalse(clouds(settings(c -> c.fakeClouds = true), frame(0, 1), 1).painted(), "the vanilla shape is never painted");
        CloudUniforms.Values off = clouds(settings(c -> {
            c.cloudStyle = CloudMath.STYLE_ANIME;
            c.farClouds = false;
        }), frame(0, 1), 1);
        assertFalse(off.on());
        assertEquals(CloudMath.CLOUD_THICKNESS, off.slots()[1], "far clouds off: vanilla's layer for vanilla's own clouds");
        //The light
        PostProcessSettings s = settings(c -> c.cloudStyle = CloudMath.STYLE_ANIME);
        AtmosphereFrame f = frame(0, 1);
        AtmosphereUniforms.Values a = AtmosphereUniforms.compute(s, f, 1, true, false);
        float[] zenith = AtmosphereMath.skyColour(a.atmosphere(), UP), sun = a.atmosphere().sunLight();
        AtmosphereMath.CloudLight light = CloudUniforms.compute(s, f, a, 1, true, true, 16).light();
        float boost = CloudUniforms.animeBoost(sun, 0);
        for (int i = 0; i < 3; i++) {
            assertEquals(CloudUniforms.ANIME_AMBIENT * zenith[i], light.ambient()[i], 1e-6f);
            assertEquals(CloudUniforms.ANIME_LIGHT * boost * sun[i], light.lit()[i], 1e-5f);
        }
    }

    /** A low sun's light is raised toward ANIME_BOOST_LUMA keeping its hue, at most ANIME_BOOST_MAX times; a bright one is left alone. */
    @Test
    void aLowSunStaysBright() {
        assertEquals(1f, CloudUniforms.animeBoost(new float[]{1, 1, 1}));
        assertEquals(1f, CloudUniforms.animeBoost(new float[]{0, 0, 0}));
        float[] low = {0.5f, 0.3f, 0.15f};
        float b = CloudUniforms.animeBoost(low);
        float luma = 0.2126f * low[0] + 0.7152f * low[1] + 0.0722f * low[2];
        assertEquals(CloudUniforms.ANIME_BOOST_LUMA, luma * b, 1e-5f);
        assertEquals(CloudUniforms.ANIME_BOOST_MAX, CloudUniforms.animeBoost(new float[]{0.01f, 0.01f, 0.01f}), 1e-6f, "the moon stays dark");
        //Rain takes the boost away: the light it dims stays dim
        assertEquals(b, CloudUniforms.animeBoost(low, 0), 1e-6f);
        assertEquals(1f, CloudUniforms.animeBoost(low, 1), 1e-6f);
        assertTrue(CloudUniforms.animeBoost(low, 0.5f) > 1 && CloudUniforms.animeBoost(low, 0.5f) < b);
    }

    /**
     * The puffs: wherever a cloud stands its bottom and top lie in the layer, most of the base lies flat on the layer's floor (the spheres
     * cut flat), the tops vary, and the shape repeats every PERIOD blocks.
     */
    @Test
    void thePuffsHaveFlatBasesAndRoundedTops() {
        CloudMath.Realistic r = layer(CloudMath.REAL_COVER);
        int cloudy = 0, flat = 0;
        float lo = Float.MAX_VALUE, hi = 0;
        for (int x = 0; x < 3072; x += 7) {
            for (int z = 0; z < 3072; z += 11) {
                float[] bt = CloudMath.animeShape(MAP, r, x, z);
                if (bt[1] <= bt[0]) continue;
                cloudy++;
                assertTrue(bt[0] >= 0 && bt[0] < r.thickness() * 0.5f, "bottom " + bt[0]);
                assertTrue(bt[1] > 0 && bt[1] <= r.thickness() + 1e-4f, "top " + bt[1]);
                assertTrue(bt[2] >= 0 && bt[2] <= 1, "puffs " + bt[2]);
                if (bt[0] < 0.5f) flat++;
                lo = Math.min(lo, bt[1]);
                hi = Math.max(hi, bt[1]);
                assertArrayEquals(bt, CloudMath.animeShape(MAP, r, x + (float) CloudMath.PERIOD, z - 2 * (float) CloudMath.PERIOD), 0.1f);
            }
        }
        double share = cloudy / (3072.0 / 7 * 3072 / 11);
        assertTrue(share > 0.08 && share < 0.4, "sky share " + share);
        assertTrue(flat > 0.5 * cloudy, "flat bases " + flat + " of " + cloudy);
        assertTrue(hi - lo > 0.4f * r.thickness(), "the tops vary " + lo + ".." + hi);
        //No coverage, no cloud; more coverage, more cloud
        assertEquals(0, count(layer(0)));
        assertTrue(count(layer(0.6f)) > count(r));
    }

    /** The height bound skips the puffs only where the full shape also says outside: inside or not, the same answer everywhere. */
    @Test
    void theHeightBoundNeverChangesTheAnswer() {
        CloudMath.Realistic r = layer(CloudMath.REAL_COVER * 1.5f);
        java.util.Random rnd = new java.util.Random(11);
        int inside = 0;
        for (int i = 0; i < 200000; i++) {
            float x = rnd.nextFloat() * 3072, z = rnd.nextFloat() * 3072, h = rnd.nextFloat() * r.thickness();
            float[] full = CloudMath.animeShape(MAP, r, x, z), bounded = CloudMath.animeShape(MAP, r, x, z, h);
            boolean a = h > full[0] && h < full[1], b = h > bounded[0] && h < bounded[1];
            assertEquals(a, b, x + " " + z + " " + h);
            if (a) inside++;
        }
        assertTrue(inside > 1000, "inside " + inside);
    }

    private static int count(CloudMath.Realistic r) {
        int n = 0;
        for (int x = 0; x < 3072; x += 13) {
            for (int z = 0; z < 3072; z += 17) {
                float[] bt = CloudMath.animeShape(MAP, r, x, z);
                if (bt[1] > bt[0]) n++;
            }
        }
        return n;
    }

    /** The cloud count and size reach the anime clouds through the noise map: fewer clouds at count 50, bigger patches at size 200. */
    @Test
    void theCountAndSizeShapeTheAnimeClouds() {
        CloudMath.Realistic r = layer(CloudMath.REAL_COVER);
        byte[] fewer = CloudMath.withNoise(new byte[CloudMath.MAP * CloudMath.MAP * 4], 1, 0.5f);
        int def = 0, few = 0;
        for (int x = 0; x < 3072; x += 13) {
            for (int z = 0; z < 3072; z += 17) {
                float[] a = CloudMath.animeShape(MAP, r, x, z), b = CloudMath.animeShape(fewer, r, x, z);
                if (a[1] > a[0]) def++;
                if (b[1] > b[0]) few++;
            }
        }
        assertTrue(few < 0.8 * def, few + " vs " + def);
    }

    /**
     * 2026-11-16 (the user: the size changed how many clumps there were, not how big): the size scales a whole cloud alike. The layer's
     * thickness is in proportion to it, so the puffs' lattice follows the weather's octaves (CloudMath.cells) at every size; on a full map
     * a column at the same place in lattice cells is the same column scaled, and a ray straight up through it is as opaque. On the real
     * maps a clump's width along a line grows with the size, and the clouds cover the same share of the weather.
     */
    @Test
    void theSizeScalesTheWholeCloud() {
        float[] sizes = {0.5f, 1, 2};
        for (float size : sizes) {
            assertEquals(CloudMath.ANIME_THICKNESS * size, CloudMath.animeThickness(size), 1e-4f);
            float cell = CloudMath.animeCell(CloudMath.ANIME_PUFF_CELL, size);
            float weather = (float) CloudMath.PERIOD / CloudMath.cells(64, size);
            float cell1 = CloudMath.animeCell(CloudMath.ANIME_PUFF_CELL, 1), weather1 = (float) CloudMath.PERIOD / CloudMath.cells(64, 1);
            assertEquals(cell1 / weather1, cell / weather, 0.05f * cell1 / weather1, "the puffs follow the weather at size " + size);
        }
        //A full map: every puff stands at full size, so the same lattice place is the same column scaled
        byte[] full = new byte[CloudMath.MAP * CloudMath.MAP * 4];
        java.util.Arrays.fill(full, (byte) 255);
        float[][] at = {{3.3f, 7.6f}, {5.05f, 2.2f}, {11.7f, 4.45f}, {8.5f, 8.5f}};
        for (float[] u : at) {
            CloudMath.Realistic one = new CloudMath.Realistic(200, CloudMath.animeThickness(1), 8192, 0, 0, 1f);
            float c1 = CloudMath.animeCell(CloudMath.ANIME_PUFF_CELL, 1);
            float[] s1 = CloudMath.animeShape(full, one, u[0] * c1, u[1] * c1);
            float[] m1 = CloudMath.animeMarch(full, new CloudMath.Realistic(200, CloudMath.animeThickness(1), 8192, u[0] * c1, u[1] * c1, 1f),
                    new float[3], UP, 1e6f, UP, 0.5f, CloudMath.ANIME_SAMPLES_HIGH);
            assertTrue(s1[1] > s1[0], "a full map has a cloud at " + u[0] + ", " + u[1]);
            for (float size : sizes) {
                float c = CloudMath.animeCell(CloudMath.ANIME_PUFF_CELL, size);
                CloudMath.Realistic r = new CloudMath.Realistic(200, CloudMath.animeThickness(size), 8192, u[0] * c, u[1] * c, 1f);
                float[] s = CloudMath.animeShape(full, r, u[0] * c, u[1] * c);
                assertEquals(s1[1] / c1, s[1] / c, 0.03f * s1[1] / c1, "the top scales at size " + size);
                assertEquals(s1[0] / c1, s[0] / c, 0.03f * Math.max(s1[1] / c1, 0.01f), "the base scales at size " + size);
                float[] m = CloudMath.animeMarch(full, r, new float[3], UP, 1e6f, UP, 0.5f, CloudMath.ANIME_SAMPLES_HIGH);
                assertEquals(m1[2], m[2], 0.05f, "as opaque at size " + size);
            }
        }
        //The real maps: the mean run of cloud along lines (a clump's width) grows with the size (session 18's lattice: 108 / 163 / 215
        // blocks at 50 / 100 / 200%, so 1.3x from 100 to 200; now 84 / 163 / 251), and the clouds cover the same share of the weather's
        // cloudy texels at every size (the weather's own share moves with the size: the count drops other clumps on each size's map)
        float[] width = new float[sizes.length], share = new float[sizes.length];
        for (int i = 0; i < sizes.length; i++) {
            byte[] map = CloudMath.withNoise(new byte[CloudMath.MAP * CloudMath.MAP * 4], sizes[i], 1);
            CloudMath.Realistic r = new CloudMath.Realistic(200, CloudMath.animeThickness(sizes[i]), 8192, 0, 0, CloudMath.REAL_COVER);
            int inside = 0, count = 0, total = 0, cloudy = 0;
            for (int z = 0; z < CloudMath.PERIOD; z += 48) {
                boolean was = false;
                for (int x = 0; x < CloudMath.PERIOD; x += 4) {
                    float[] s = CloudMath.animeShape(map, r, x, z);
                    boolean in = s[1] > s[0];
                    if (in) inside++;
                    if (in && !was) count++;
                    was = in;
                    total++;
                }
            }
            for (int t = 0; t < CloudMath.MAP * CloudMath.MAP; t++) {
                if ((map[t * 4 + 1] & 0xFF) / 255f > 1 - CloudMath.REAL_COVER) cloudy++;
            }
            width[i] = 4f * inside / Math.max(count, 1);
            share[i] = (inside / (float) total) / (cloudy / (float) (CloudMath.MAP * CloudMath.MAP));
        }
        assertTrue(width[1] > 1.4f * width[0] && width[2] > 1.4f * width[1], "wider with the size: " + java.util.Arrays.toString(width));
        assertTrue(Math.abs(share[0] / share[1] - 1) < 0.15f && Math.abs(share[2] / share[1] - 1) < 0.15f, "the weather's share alike: " + java.util.Arrays.toString(share));
    }

    /**
     * The light is soft (no bands): it rises smoothly from ANIME_SHADOW facing away to 1 facing the light, it is darker toward every puff's
     * edge and toward the base, the sky light dims toward the base, and the light at the horizon is ANIME_FLAT.
     */
    @Test
    void theLightIsSoft() {
        float[] sun = {0.6f, 0.8f, 0};
        assertEquals(CloudMath.ANIME_SHADOW, CloudMath.animeLight(new float[]{-0.6f, -0.8f, 0}, 1, 1, sun)[0], 1e-4f);
        assertEquals(1f, CloudMath.animeLight(sun, 1, 1, sun)[0], 1e-4f);
        //Smooth: turning the normal in small steps never jumps by more than a few percent
        float prev = Float.NaN;
        for (int i = 0; i <= 180; i++) {
            double a = Math.toRadians(i);
            float[] n = {(float) Math.cos(a) * 0.6f - (float) Math.sin(a) * 0.8f, (float) Math.cos(a) * 0.8f + (float) Math.sin(a) * 0.6f, 0};
            float v = CloudMath.animeLight(n, 1, 1, sun)[0];
            if (!Float.isNaN(prev)) assertTrue(Math.abs(v - prev) < 0.04f, "step at " + i + ": " + prev + " -> " + v);
            prev = v;
        }
        assertEquals(1 - CloudMath.ANIME_CREASE_SHADE, CloudMath.animeLight(sun, 0, 1, sun)[0], 1e-4f, "a puff's edge is shaded");
        assertEquals(CloudMath.ANIME_LOW_LIT, CloudMath.animeLight(sun, 1, 0, sun)[0], 1e-4f, "the base is darker");
        assertEquals(CloudMath.ANIME_AMBIENT_LOW, CloudMath.animeLight(sun, 1, 0, sun)[1], 1e-4f, "the base gets less sky light");
        assertEquals(1f, CloudMath.animeLight(sun, 1, 1, sun)[1], 1e-4f);
        assertEquals(CloudMath.ANIME_FLAT, CloudMath.animeLight(new float[]{0, -1, 0}, 1, 1, new float[]{1, 0, 0})[0], 1e-4f, "the light at the horizon");
    }

    /** The normal points straight down at a column's bottom and up (the top's) at its top: the flat base shades evenly. */
    @Test
    void theBaseFacesDown() {
        CloudMath.Realistic r = layer(CloudMath.REAL_COVER);
        int checked = 0;
        for (int x = 0; x < 3072 && checked < 200; x += 37) {
            for (int z = 0; z < 3072 && checked < 200; z += 41) {
                //2026-11-23: the column at the watercolour's pushed position (animeWarped), as the normal reads it
                float[] m = CloudMath.animeWarped(MAP, r, x, z);
                float[] bt = CloudMath.animeShape(MAP, r, m[0], m[1]);
                if (!(bt[1] - bt[0] > 10)) continue;
                float[] down = CloudMath.animeNormal(MAP, r, x, r.base() + bt[0], z), up = CloudMath.animeNormal(MAP, r, x, r.base() + bt[1], z);
                assertArrayEquals(new float[]{0, -1, 0}, down, 1e-4f);
                assertTrue(up[1] > 0, "the top faces up: " + up[1]);
                checked++;
            }
        }
        assertTrue(checked > 50, "columns " + checked);
    }

    /**
     * The march: the clouds are opaque inside and soft at their edges (some rays partly covered), its distance lies near the first surface
     * a fine walk finds, and nothing is drawn past ANIME_FADE_FAR: the layer fades out before it ends instead of stopping at a line.
     */
    @Test
    void theMarchIsSoftAndFadesOut() {
        CloudMath.Realistic r = new CloudMath.Realistic(120, CloudMath.ANIME_THICKNESS, 8192, 1000, 1500, CloudMath.REAL_COVER);
        int hits = 0, solid = 0, soft = 0, near = 0;
        for (int i = 0; i < 400; i++) {
            double az = i * 0.0317, el = Math.toRadians(20 + (i % 9) * 6);
            float[] d = {(float) (Math.cos(el) * Math.sin(az)), (float) Math.sin(el), (float) (Math.cos(el) * Math.cos(az))};
            float[] m = CloudMath.animeMarch(MAP, r, new float[3], d, 1e6f, UP, 0.5f, CloudMath.ANIME_SAMPLES_HIGH);
            assertTrue(m[1] <= m[2] + 1e-5f, "sky-lit weight within the coverage");
            float fine = -1;
            for (float t = 120 / d[1]; t < (120 + CloudMath.ANIME_THICKNESS) / d[1]; t += 0.25f) {
                if (CloudMath.animeInside(MAP, r, d[0] * t, d[1] * t, d[2] * t)) {
                    fine = t;
                    break;
                }
            }
            //2026-11-23: a ray through no puff may still meet the faint cirrus rings behind (cirrusRings): count the puffs' rays
            if (fine < 0 || !(m[2] > 0.01f)) continue;
            hits++;
            if (m[2] > 0.95f) solid++;
            else soft++;
            float at = m[3] / CloudMath.ANIME_HAZE;//the distance is the haze's share of it
            if (fine >= 0 && at >= fine - 1 && at < fine + 3 * CloudMath.ANIME_SOFT_BASE + 6) near++;
        }
        assertTrue(hits > 40, "hits " + hits);
        assertTrue(solid > 0.5 * hits, "mostly opaque: " + solid + " of " + hits);
        assertTrue(soft > 0.03 * hits, "soft edges: " + soft + " of " + hits);
        assertTrue(near > 0.85 * hits, near + " of " + hits + " near the first surface");
        assertArrayEquals(new float[4], CloudMath.animeMarch(MAP, layer(0), new float[3], UP, 1e6f, UP, 0.5f, 40), 1e-6f);
        //The fade: full to ANIME_FADE_NEAR, none from ANIME_FADE_FAR; a grazing ray toward the horizon covers nothing beyond it
        assertEquals(1f, CloudMath.animeFade(CloudMath.ANIME_FADE_NEAR), 1e-6f);
        assertEquals(0f, CloudMath.animeFade(CloudMath.ANIME_FADE_FAR), 1e-6f);
        CloudMath.Realistic full = new CloudMath.Realistic(60, CloudMath.ANIME_THICKNESS, 8192, 1000, 1500, 1f);
        for (int i = 0; i < 50; i++) {
            double az = i * 0.13, el = Math.toRadians(0.3 + i * 0.02);
            float[] d = {(float) (Math.cos(el) * Math.sin(az)), (float) Math.sin(el), (float) (Math.cos(el) * Math.cos(az))};
            float[] m = CloudMath.animeMarch(MAP, full, new float[3], d, 1e6f, UP, 0.5f, CloudMath.ANIME_SAMPLES_HIGH);
            assertTrue(m[3] / CloudMath.ANIME_HAZE * Math.cos(el) <= CloudMath.ANIME_FADE_FAR + 1, "drawn at " + m[3]);
        }
    }

    /**
     * 2026-11-28: the reflection's march (ANIME_REFLECT_SAMPLES, below ANIME_SAMPLES_MIN) takes that many samples and gives the clouds
     * about the coverage, sunlight and sky light the earlier 12 gave them along rising reflected rays.
     */
    @Test
    void theReflectionsShortMarchMatchesTheLongerOne() {
        assertTrue(CloudMath.ANIME_REFLECT_SAMPLES < CloudMath.ANIME_SAMPLES_MIN);
        CloudMath.Realistic r = layer(CloudMath.REAL_COVER);
        double cs = 0, cl = 0, ss = 0, sl = 0, as = 0, al = 0;
        for (int i = 0; i < 400; i++) {
            double az = i * 0.0157, el = Math.toRadians(12 + (i % 7) * 3);
            float[] d = {(float) (Math.cos(el) * Math.sin(az)), (float) Math.sin(el), (float) (Math.cos(el) * Math.cos(az))};
            float[] s = CloudMath.animeMarch(MAP, r, new float[]{0, -2, 30}, d, 1e6f, UP, 0.5f, CloudMath.ANIME_REFLECT_SAMPLES);
            float[] l = CloudMath.animeMarch(MAP, r, new float[]{0, -2, 30}, d, 1e6f, UP, 0.5f, 12);
            cs += s[2];
            cl += l[2];
            ss += s[0];
            sl += l[0];
            as += s[1];
            al += l[1];
        }
        assertTrue(cl > 20, "covered rays " + cl);
        assertEquals(1, cs / cl, 0.15, "coverage");
        assertEquals(1, (ss / cs) / (sl / cl), 0.15, "sunlight per coverage");
        assertEquals(1, (as / cs) / (al / cl), 0.15, "sky light per coverage");
    }

    private static PostProcessSettings settings(Consumer<VisualsConfig> edit) {
        VisualsConfig c = PostOn.defaults();
        edit.accept(c);
        return PostProcessSettings.from(c);
    }

    private static AtmosphereFrame frame(float rain, long serial) {
        return new AtmosphereFrame(serial, new Matrix4f(), new Matrix4f(), new Matrix4f(), new Matrix4f(), 100, 63, 0.7f, 0.6f, 0.5f, false, false, 0, rain, 0, null,
                new float[]{121 / 255f, 167 / 255f, 1}, 256, null, new CloudFrame(192, 100, 200, new float[]{1, 1, 1}));
    }

    private static CloudUniforms.Values clouds(PostProcessSettings s, AtmosphereFrame f, long serial) {
        return CloudUniforms.compute(s, f, AtmosphereUniforms.compute(s, f, serial, true, false), serial, true, true, 16);
    }
}
