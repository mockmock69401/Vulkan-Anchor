package net.vulkanmod.visuals.render;

import net.vulkanmod.visuals.vk.shader.ShaderFiles;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.lang.reflect.Field;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 2026-11-28: the painted clouds' pieces (PaintedClouds): our own drawings, flat-bottomed heaps lit from above, thin wisps, clean margins. */
class PaintedCloudsTest {
    private static final byte[][] ATLAS = PaintedClouds.bake();

    private static float at(int slot, float x, float y, int channel) {
        int sx = (slot % PaintedClouds.COLS) * PaintedClouds.SLOT, sy = (slot / PaintedClouds.COLS) * PaintedClouds.SLOT;
        int col = sx + Math.min(PaintedClouds.SLOT - 1, (int) (x * PaintedClouds.SLOT)), row = sy + Math.min(PaintedClouds.SLOT - 1, (int) ((1 - y) * PaintedClouds.SLOT));
        return (ATLAS[0][(row * PaintedClouds.WIDTH + col) * 4 + channel] & 255) / 255f;
    }

    @Test
    void theAtlasAndItsMips() {
        assertEquals(PaintedClouds.LEVELS, ATLAS.length);
        for (int l = 0; l < ATLAS.length; l++) assertEquals((PaintedClouds.WIDTH >> l) * (PaintedClouds.HEIGHT >> l) * 4, ATLAS[l].length);
    }

    @Test
    void everySlotKeepsItsMarginClear() {
        for (int slot = 0; slot < PaintedClouds.COLS * PaintedClouds.ROWS; slot++) {
            for (int i = 0; i < PaintedClouds.SLOT; i++) {
                float u = (i + 0.5f) / PaintedClouds.SLOT, m = PaintedClouds.MARGIN * 0.5f;
                for (float[] p : new float[][]{{u, m}, {u, 1 - m}, {m, u}, {1 - m, u}}) {
                    assertEquals(0, at(slot, p[0], p[1], 0), 0f, "slot " + slot + " at " + p[0] + ", " + p[1]);
                }
            }
        }
    }

    @Test
    void cumulusAreFlatBottomedHeapsLitFromAbove() {
        for (int slot = 0; slot < PaintedClouds.WISP_FIRST; slot++) {
            //nothing below the base, a solid heap just above it in the middle
            assertEquals(0, at(slot, 0.5f, PaintedClouds.BASE - 0.09f, 0), 0f, "slot " + slot);
            assertTrue(at(slot, 0.5f, PaintedClouds.BASE + 0.05f, 0) > 0.95f, "slot " + slot);
            //the top lit, the underside shaded (light premultiplied: the cover is 1 at both)
            //(the brightest top across the middle: a column may fall on a lobe's shaded side)
            float top = 0, base = at(slot, 0.5f, PaintedClouds.BASE + 0.02f, 1);
            for (float x = 0.3f; x <= 0.7f; x += 0.05f) {
                for (float y = 0.95f; y > PaintedClouds.BASE; y -= 0.005f) {
                    if (at(slot, x, y, 0) > 0.99f) {
                        top = Math.max(top, at(slot, x, y - 0.02f, 1));
                        break;
                    }
                }
            }
            assertTrue(top > base + 0.25f, "slot " + slot + ": top " + top + ", base " + base);
            //covers a fair share of its slot
            int covered = 0;
            for (int i = 0; i < 64; i++) for (int j = 0; j < 64; j++) if (at(slot, (i + 0.5f) / 64, (j + 0.5f) / 64, 0) > 0.5f) covered++;
            assertTrue(covered > 64 * 64 / 16 && covered < 64 * 64 * 3 / 4, "slot " + slot + ": " + covered);
        }
    }

    @Test
    void wispsAreThinStreaks() {
        for (int slot = PaintedClouds.WISP_FIRST; slot < PaintedClouds.WISP_FIRST + PaintedClouds.WISP_SLOTS; slot++) {
            int covered = 0;
            for (int i = 0; i < 64; i++) for (int j = 0; j < 64; j++) if (at(slot, (i + 0.5f) / 64, (j + 0.5f) / 64, 0) > 0.3f) covered++;
            assertTrue(covered > 40 && covered < 64 * 64 / 5, "slot " + slot + ": " + covered);
        }
    }

    /** The shader's PAINT_ constants are PaintedClouds' (and every PAINT_ field is in the shader). */
    @Test
    void theShaderMatchesTheMirror() throws Exception {
        String text = ShaderFiles.read("post/clouds.glsl");
        Matcher m = Pattern.compile("(?m)^\\s*const\\s+(float|int)\\s+(PAINT_\\w+)\\s*=\\s*([-+0-9.eE]+)\\s*;").matcher(text);
        int found = 0;
        while (m.find()) {
            Field f = PaintedClouds.class.getField(m.group(2));
            assertEquals(m.group(1).equals("int") ? int.class : float.class, f.getType(), m.group(2));
            assertEquals(Double.parseDouble(m.group(3)), ((Number) f.get(null)).doubleValue(), 1e-6, m.group(2));
            found++;
        }
        assertTrue(found >= 25, "constants found: " + found);
        for (Field f : PaintedClouds.class.getFields()) {
            if (f.getName().startsWith("PAINT_")) assertTrue(text.contains(" " + f.getName() + " = "), f.getName() + " missing in clouds.glsl");
        }
        //the drift wraps on whole periods of both layers' 256-cell hashes
        double cells = PaintedClouds.DRIFT_WRAP / PaintedClouds.PAINT_CELL, wisps = PaintedClouds.DRIFT_WRAP * PaintedClouds.PAINT_WISP_DRIFT / PaintedClouds.PAINT_WISP_CELL;
        assertEquals(0, cells % 256, 1e-6);
        assertEquals(0, wisps % 256, 1e-3);
        assertEquals(0, PaintedClouds.DRIFT_WRAP / PaintedClouds.PAINT_DECK_CELL % 256, 1e-3, "the storm deck's cells");
        assertEquals(0, PaintedClouds.DRIFT_WRAP / PaintedClouds.PAINT_SMALL_CELL % 256, 1e-3, "the small clouds' cells");
        assertEquals(0, cells % (256 * PaintedClouds.PAINT_CLUSTER_CELLS), 1e-3, "the crowding's lattice");
        //every cell whose piece may reach the point is read: its centre within the middle half of its cell, its half diagonal at the largest size
        assertTrue(text.contains("float reach = PAINT_SIZE_MAX*scale*grow*length(vec2(aspect, 1.0))*0.5;"));
        assertTrue(text.contains("ivec2 lo = ivec2(floor(q - reach - 0.75));") && text.contains("ivec2 hi = ivec2(floor(q + reach - 0.25));"));
        assertTrue(text.contains("vec2 centre = vec2(c) + 0.25 + 0.5*vec2(paintByte(h, 2), paintByte(h, 3));"));
    }

    /** The anime style with Fake Clouds on draws them (the composite over the sky alone, the reflection), the wind alone moving them; storms and deserts set their cover. */
    @Test
    void theAnimeStyleIsPainted() throws Exception {
        String copy = ShaderFiles.read("post/scene_copy.comp"), reflection = ShaderFiles.read("post/reflection.comp");
        assertTrue(copy.contains("layout(binding = 31) uniform sampler2D paintedAtlas;") && reflection.contains("layout(binding = 18) uniform sampler2D paintedAtlas;"));
        assertTrue(copy.contains("if (cloudPainted() && maxDist < HAZE_MAX_DISTANCE) {"), "the land in front hides them");
        //2026-11-29: from PAINT_Z on, above the marched anime style's ANIME_Z plus its quality (0..2) and jitter phase
        assertTrue(PaintedClouds.PAINT_Z >= CloudMath.ANIME_Z + CloudMath.QUALITY_MAX + 1);
        String clouds = ShaderFiles.read("post/clouds.glsl");
        assertTrue(clouds.contains("return cloudOffset.z >= float(PAINT_Z);"));
        int painted = clouds.indexOf("if (cloudPainted()) {\n        //2026-11-28: painted on the sky"), marched = clouds.indexOf("return animeMarch(origin, dir, maxDist");
        assertTrue(painted >= 0 && painted < marched, "farCloudMarch paints before it marches the anime style");
        assertTrue(reflection.indexOf("if (cloudPainted()) {") < reflection.indexOf("#ifndef REFLECT_LEAN"));
        assertTrue(copy.contains("m = scene ? vec4(0.0) : paintedClouds(dir, cloudLightDir.xyz, 2.0*abs(invVanillaProj[1][1])/float(hs.y), true);"), "at half size over the sky");
        assertEquals(0f, PaintedClouds.drift(0, 0), 0f);
        assertTrue(PaintedClouds.drift(1200, 0) > 0);
        assertEquals(0f, PaintedClouds.storm(0, 0), 0f);
        assertEquals(1f, PaintedClouds.storm(0.4f, 1), 0f);
        assertEquals(0f, PaintedClouds.storm(Float.NaN, -1), 0f);
    }

    /** 2026-11-29: the nearest clouds are never the same piece: within three cells out of 24, among the 8 around a cell out of 4. */
    @Test
    void neighboursPickDifferentPieces() {
        for (int x = -40; x < 300; x += 7) {
            for (int y = -40; y < 300; y += 5) {
                if ((x & 255) > 252 || (y & 255) > 252 || (x & 255) < 3 || (y & 255) < 3) continue;//the drift's wrap
                int own = PaintedClouds.pick(x, y, PaintedClouds.PAINT_CUMULUS, 3), four = PaintedClouds.pick(x, y, 4, 13);
                for (int dx = -3; dx <= 3; dx++) {
                    for (int dy = -3; dy <= 3; dy++) {
                        if (dx == 0 && dy == 0) continue;
                        assertTrue(own != PaintedClouds.pick(x + dx, y + dy, PaintedClouds.PAINT_CUMULUS, 3), x + "," + y + " +" + dx + "," + dy);
                        if (Math.abs(dx) <= 1 && Math.abs(dy) <= 1) assertTrue(four != PaintedClouds.pick(x + dx, y + dy, 4, 13));
                    }
                }
            }
        }
    }

    /** With PAINTED_DUMP set: the atlas tinted (light blue-grey to white over a sky blue) to that PNG, for a look. */
    @Test
    void dumpForALook() throws Exception {
        String path = System.getenv("PAINTED_DUMP");
        if (path == null) return;
        BufferedImage img = new BufferedImage(PaintedClouds.WIDTH / 2, PaintedClouds.HEIGHT / 2, BufferedImage.TYPE_INT_RGB);
        byte[] l1 = ATLAS[1];
        for (int y = 0; y < img.getHeight(); y++) {
            for (int x = 0; x < img.getWidth(); x++) {
                int i = (y * img.getWidth() + x) * 4;
                float a = (l1[i] & 255) / 255f, light = (l1[i + 1] & 255) / 255f, rim = (l1[i + 2] & 255) / 255f;
                float[] sky = {0.33f, 0.6f, 0.92f}, shade = {0.55f, 0.6f, 0.85f}, lit = {1f, 0.98f, 0.95f};
                int rgb = 0;
                for (int c = 0; c < 3; c++) {
                    float cloud = shade[c] * (a - light) + lit[c] * light + 0.15f * rim;
                    float v = sky[c] * (1 - a) + cloud;
                    rgb = rgb << 8 | Math.round(Math.max(0, Math.min(1, v)) * 255);
                }
                img.setRGB(x, y, rgb);
            }
        }
        ImageIO.write(img, "png", new File(path));
    }
}
