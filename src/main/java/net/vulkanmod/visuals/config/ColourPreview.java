package net.vulkanmod.visuals.config;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.vulkanmod.config.gui.PageHeader;
import net.vulkanmod.config.gui.render.GuiRenderer;
import net.vulkanmod.config.gui.util.VTheme;
import net.vulkanmod.config.gui.widget.ColourOptionWidget;
import net.vulkanmod.config.option.ColourOption;
import net.vulkanmod.visuals.render.ShaderColours.Colour;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static net.vulkanmod.visuals.render.PostProcessSettings.KEY_PREFIX;

/**
 * 2026-12-06 (the user: "색 기능에 프리뷰 기능을 만들어보고 싶어. 프리뷰 화면에서 각 부분을 선택해서 컬러피킹이 가능하게", then "해상도가 낮아도
 * 괜찮으니 실제처럼 조금 더 디테일하게"): the colours page's preview, above its list. Five small scenes (day, dusk, night, weather and water,
 * particles), tabbed, painted pixel by pixel on the CPU into a low-resolution picture (PIXEL GUI pixels a pixel, Minecraft's blocky look):
 * graded skies, noise clouds lit from above, block terrain with sunlit tops and shaded sides, a lake that mirrors the sky, aurora curtains,
 * rain, snow, the water seen from under its surface, and the vanilla particle groups. Every pixel also records which of ShaderColours'
 * colours it shows: the mouse over it marks that colour's pixels and names it, a click opens its picker (as a click on its row's swatch).
 * The colours are the page's as shown now (a pick shows at once, before Apply). A colour whose setting is off (its row greyed out) is drawn
 * but not picked.
 *
 * <p>The scenes sketch what each colour tints, not the shader's picture: the shader mixes them with the light, the time and the weather.</p>
 */
public final class ColourPreview implements PageHeader {
    private enum Tab {
        DAY("day"), DUSK("dusk"), NIGHT("night"), WEATHER("weather"), PARTICLES("particles");

        final String key;

        Tab(String key) {
            this.key = key;
        }
    }

    /** The open tab, for the session (an Apply builds the page again). */
    private static Tab tab = Tab.DAY;

    private static final int TAB_HEIGHT = 14;
    /** GUI pixels per picture pixel. */
    private static final int PIXEL = 2;
    /** How often the picture is painted again (it moves: clouds, rain, particles). */
    private static final long REPAINT_MS = 40;

    private static final ResourceLocation TEXTURE = ResourceLocation.fromNamespaceAndPath("vulkanmod", "colour_preview");
    private static DynamicTexture texture;
    private static int texW, texH;

    private final Map<Colour, ColourOption> options;
    private static final Colour[] COLOURS = Colour.values();

    /** The picture: its colour (0xRRGGBB) and which colour each pixel shows (Colour.ordinal() + 1, 0: none). */
    private int w, h;
    private int[] rgb = new int[0];
    private byte[] ids = new byte[0];
    private long paintedAt;
    private Tab paintedTab;
    private int paintedHover = -1;
    /** The colour under the mouse (Colour.ordinal() + 1, 0: none). */
    private int hover;
    /** Where the picture was drawn last (GUI pixels). */
    private int boxX, boxY;
    /**
     * 2026-12-06 (the user: "색상 선택화면에서 입자 부분에 애니메이션이 적용되어 있어서 선택하기 어려워. 범위를 정하고 호버 가능하게 만들어줘"):
     * on the particles tab, a fixed column (ZONE_W picture pixels wide) for each particle colour, in the order drawn; the mouse anywhere in a
     * column is over its colour. Null on the other tabs, where the mouse picks the pixel under it.
     */
    private Colour[] zones;
    private int zoneW;

    ColourPreview(Map<Colour, ColourOption> options) {
        this.options = new EnumMap<>(options);
    }

    private static int sceneHeight(int width) {
        int h = Math.max(72, Math.min(112, Math.round(width * 0.27f)));
        return h - h % PIXEL;
    }

    @Override
    public int height(int width) {
        return TAB_HEIGHT + 2 + sceneHeight(width);
    }

    /** The colour as the page shows it now (its option's new value), or its default when the page has no option for it. */
    private int c(Colour c) {
        ColourOption o = this.options.get(c);
        return (o != null ? o.getNewValue() : c.defaultRgb()) & 0xFFFFFF;
    }

    private boolean pickable(Colour c) {
        ColourOption o = this.options.get(c);
        return o != null && o.getWidget().active;
    }

    // ---- drawing ----

    @Override
    public void render(int x, int y, int width, double mouseX, double mouseY) {
        Font font = Minecraft.getInstance().font;
        //the tabs: the open one in the foreground colour over a light line
        int tx = x + 2;
        for (Tab t : Tab.values()) {
            Component name = Component.translatable("vulkanmod.options.preview.tab." + t.key);
            int tw = font.width(name);
            boolean over = mouseX >= tx - 3 && mouseX < tx + tw + 3 && mouseY >= y && mouseY < y + TAB_HEIGHT;
            GuiRenderer.drawString(font, name, tx, y + 2, t == tab || over ? VTheme.FG : VTheme.FG_MUTED);
            if (t == tab) GuiRenderer.fill(tx - 1, y + TAB_HEIGHT - 3, tx + tw + 1, y + TAB_HEIGHT - 1, VTheme.FG);
            tx += tw + 12;
        }
        Component hint = Component.translatable("vulkanmod.options.preview.hint");
        int hw = font.width(hint);
        if (tx + hw + 8 < x + width) GuiRenderer.drawString(font, hint, x + width - hw - 2, y + 2, VTheme.FG_DISABLED);

        int sy = y + TAB_HEIGHT + 2;
        int bw = width / PIXEL, bh = sceneHeight(width) / PIXEL;
        this.boxX = x;
        this.boxY = sy;
        this.resize(bw, bh);
        this.hover = this.idAt(mouseX, mouseY);

        long now = Util.getMillis();
        if (now - this.paintedAt >= REPAINT_MS || this.paintedTab != tab || this.paintedHover != this.hover) {
            this.paint(now / 1000f);
            this.upload();
            this.paintedAt = now;
            this.paintedTab = tab;
            this.paintedHover = this.hover;
        }
        GuiRenderer.guiGraphics.blit(TEXTURE, x, sy, bw * PIXEL, bh * PIXEL, 0f, 0f, bw, bh, bw, bh);
    }

    private void resize(int bw, int bh) {
        if (bw != this.w || bh != this.h) {
            this.w = bw;
            this.h = bh;
            this.rgb = new int[bw * bh];
            this.ids = new byte[bw * bh];
            this.paintedAt = 0;
        }
        if (texture == null || texW != bw || texH != bh) {
            texture = new DynamicTexture(bw, bh, false);
            texW = bw;
            texH = bh;
            Minecraft.getInstance().getTextureManager().register(TEXTURE, texture);
            this.paintedAt = 0;
        }
    }

    /** The picture into the texture, the colour under the mouse lightened and outlined. */
    private void upload() {
        NativeImage img = texture.getPixels();
        if (img == null) return;
        int hv = this.hover;
        for (int y = 0; y < this.h; y++) {
            for (int x = 0; x < this.w; x++) {
                int i = y * this.w + x;
                int c = this.rgb[i];
                if (hv != 0 && this.zones != null && this.zoneAt(x) == hv) c = add(c, 0xFFFFFF, 0.1f);
                if (hv != 0 && this.ids[i] == hv) {
                    boolean edge = x == 0 || y == 0 || x == this.w - 1 || y == this.h - 1 || this.ids[i - 1] != hv || this.ids[i + 1] != hv
                            || this.ids[i - this.w] != hv || this.ids[i + this.w] != hv;
                    c = edge ? (((Util.getMillis() / 250) & 1) == 0 ? 0xFFFFFF : 0x202020) : add(c, 0xFFFFFF, 0.18f);
                }
                img.setPixelRGBA(x, y, 0xFF000000 | ((c & 0xFF) << 16) | (c & 0xFF00) | ((c >> 16) & 0xFF));
            }
        }
        texture.upload();
    }

    private int idAt(double mx, double my) {
        int px = (int) Math.floor((mx - this.boxX) / PIXEL), py = (int) Math.floor((my - this.boxY) / PIXEL);
        if (px < 0 || py < 0 || px >= this.w || py >= this.h) return 0;
        if (this.zones != null) return this.zoneAt(px);
        return this.ids[py * this.w + px];
    }

    /** The particle colour whose column holds picture column px (Colour.ordinal() + 1, 0: none). */
    private int zoneAt(int px) {
        int k = px / this.zoneW;
        return k < this.zones.length ? this.zones[k].ordinal() + 1 : 0;
    }

    // ---- the painting ----

    private void paint(float t) {
        java.util.Arrays.fill(this.ids, (byte) 0);
        this.zones = null;
        switch (tab) {
            case DAY -> this.day(t);
            case DUSK -> this.dusk(t);
            case NIGHT -> this.night(t);
            case WEATHER -> this.weather(t);
            case PARTICLES -> this.particles(t);
        }
    }

    private void put(int x, int y, int col, Colour id) {
        if (x < 0 || y < 0 || x >= this.w || y >= this.h) return;
        int i = y * this.w + x;
        this.rgb[i] = col;
        this.ids[i] = id == null ? 0 : (byte) (id.ordinal() + 1);
    }

    /** col over the pixel at alpha a; the pixel shows id when a is at least 0.5 (null keeps its id). */
    private void blend(int x, int y, int col, float a, Colour id) {
        if (x < 0 || y < 0 || x >= this.w || y >= this.h || a <= 0) return;
        int i = y * this.w + x;
        this.rgb[i] = mix(this.rgb[i], col, Math.min(1, a));
        if (id != null && a >= 0.5f) this.ids[i] = (byte) (id.ordinal() + 1);
    }

    /** col added to the pixel, times f; the pixel shows id when f is at least idAbove. */
    private void glow(int x, int y, int col, float f, Colour id, float idAbove) {
        if (x < 0 || y < 0 || x >= this.w || y >= this.h || f <= 0) return;
        int i = y * this.w + x;
        this.rgb[i] = add(this.rgb[i], col, f);
        if (id != null && f >= idAbove) this.ids[i] = (byte) (id.ordinal() + 1);
    }

    private int get(int x, int y) {
        x = Math.max(0, Math.min(this.w - 1, x));
        y = Math.max(0, Math.min(this.h - 1, y));
        return this.rgb[y * this.w + x];
    }

    // -- colour and noise --

    private static int rgbOf(float r, float g, float b) {
        int ri = Math.max(0, Math.min(255, Math.round(r))), gi = Math.max(0, Math.min(255, Math.round(g))), bi = Math.max(0, Math.min(255, Math.round(b)));
        return (ri << 16) | (gi << 8) | bi;
    }

    private static int mix(int a, int b, float t) {
        t = Math.max(0, Math.min(1, t));
        return rgbOf(((a >> 16) & 0xFF) * (1 - t) + ((b >> 16) & 0xFF) * t, ((a >> 8) & 0xFF) * (1 - t) + ((b >> 8) & 0xFF) * t,
                (a & 0xFF) * (1 - t) + (b & 0xFF) * t);
    }

    private static int mul(int a, int b) {
        return rgbOf(((a >> 16) & 0xFF) * ((b >> 16) & 0xFF) / 255f, ((a >> 8) & 0xFF) * ((b >> 8) & 0xFF) / 255f, (a & 0xFF) * (b & 0xFF) / 255f);
    }

    private static int scale(int a, float f) {
        return rgbOf(((a >> 16) & 0xFF) * f, ((a >> 8) & 0xFF) * f, (a & 0xFF) * f);
    }

    private static int add(int a, int b, float f) {
        return rgbOf(((a >> 16) & 0xFF) + ((b >> 16) & 0xFF) * f, ((a >> 8) & 0xFF) + ((b >> 8) & 0xFF) * f, (a & 0xFF) + (b & 0xFF) * f);
    }

    private static float hash(int x, int y) {
        int h = x * 374761393 + y * 668265263;
        h = (h ^ (h >>> 13)) * 1274126177;
        h ^= h >>> 16;
        return (h & 0xFFFFFF) / (float) 0x1000000;
    }

    private static float noise(float x, float y) {
        int xi = (int) Math.floor(x), yi = (int) Math.floor(y);
        float fx = x - xi, fy = y - yi;
        fx = fx * fx * (3 - 2 * fx);
        fy = fy * fy * (3 - 2 * fy);
        float a = hash(xi, yi), b = hash(xi + 1, yi), c = hash(xi, yi + 1), d = hash(xi + 1, yi + 1);
        float top = a + (b - a) * fx, bottom = c + (d - c) * fx;
        return top + (bottom - top) * fy;
    }

    private static float fbm(float x, float y, int octaves) {
        float sum = 0, amp = 0.5f, norm = 0;
        for (int i = 0; i < octaves; i++) {
            sum += noise(x, y) * amp;
            norm += amp;
            x = x * 2.03f + 17.1f;
            y = y * 2.03f + 5.7f;
            amp *= 0.5f;
        }
        return sum / norm;
    }

    private static float smooth(float e0, float e1, float x) {
        float t = Math.max(0, Math.min(1, (x - e0) / (e1 - e0)));
        return t * t * (3 - 2 * t);
    }

    /** A block texture's speckle: col a little lighter or darker per pixel. */
    private static int speckle(int col, int x, int y, float amount) {
        return scale(col, 1 - amount + 2 * amount * hash(x * 7 + 3, y * 13 + 1));
    }

    // -- shared pieces --

    /** The block size of the terrain (picture pixels). */
    private int block() {
        return Math.max(3, this.h / 13);
    }

    /** Ground column tops: blocks of block() pixels, about baseY, amp blocks of noise up or down. */
    private int[] heights(float seed, int baseY, int amp) {
        int b = this.block();
        int[] top = new int[this.w];
        for (int x = 0; x < this.w; x++) {
            int col = Math.floorDiv(x, b);
            float n = fbm(col * 0.31f, seed, 2);
            top[x] = baseY - Math.round(n * amp * 1.6f - amp * 0.3f) * b;
        }
        return top;
    }

    /**
     * Grass blocks from tops down: the top row of each column lit by light (id lightId), the faces below shaded by shade (id shadeId), a
     * step that faces the sun (on the right) half lit. dark scales everything (night).
     */
    private void ground(int[] top, int x0, int x1, int light, Colour lightId, int shade, Colour shadeId, float dark) {
        int b = this.block();
        int grass = 0x6FAE47, dirt = 0x8A6140, side = 0x5D8C3A;
        for (int x = Math.max(0, x0); x < Math.min(this.w, x1); x++) {
            int t0 = top[x];
            boolean stepRight = x + 1 < this.w && top[x + 1] > t0;
            for (int y = Math.max(0, t0); y < this.h; y++) {
                int d = y - t0;
                int col;
                Colour id;
                if (d == 0) {
                    col = mul(speckle(grass, x, y, 0.12f), light);
                    id = lightId;
                } else {
                    int base = d < b / 2 + 1 ? side : dirt;
                    col = mul(speckle(base, x, y, 0.14f), shade);
                    if ((d % b) == 0 || (x % b) == 0) col = scale(col, 0.9f);
                    if (stepRight && d < (top[x + 1] - t0)) col = mix(col, mul(speckle(base, x, y, 0.1f), light), 0.45f);
                    col = scale(col, 1 - Math.min(0.45f, d / (float) this.h));
                    id = shadeId;
                }
                this.put(x, y, scale(col, dark), id);
            }
        }
    }

    /** A tree standing on the ground at x (its trunk 1 pixel, its leaves a blob lit on its top and right). */
    private void tree(int x, int groundY, int light, int shade, float dark) {
        int b = this.block();
        int trunkH = b + b / 2;
        for (int y = groundY - trunkH; y < groundY; y++) this.put(x, y, scale(mul(0x6B4F2C, shade), dark), Colour.SHADE_LIGHT);
        int cy = groundY - trunkH - b / 2, r = b;
        for (int dy = -r; dy <= r / 2 + 1; dy++) {
            for (int dx = -r - 1; dx <= r + 1; dx++) {
                if (dx * dx + dy * dy * 2 > (r + 1) * (r + 1) || hash(x + dx, cy + dy) < 0.12f) continue;
                boolean lit = dy < 0 || dx > r / 2;
                int leaf = speckle(0x3F8A2E, x + dx, cy + dy, 0.18f);
                this.put(x + dx, cy + dy, scale(mul(leaf, lit ? light : shade), dark), lit ? Colour.SUNLIGHT : Colour.SHADE_LIGHT);
            }
        }
    }

    /** A water surface from x0 to x1 at y0 down to the bottom, mirroring the picture above it, tinted by water, glinting under the sun. */
    private void lake(int x0, int x1, int y0, int water, float t, int sparkle, float sparkleX) {
        for (int y = y0; y < this.h; y++) {
            int d = y - y0;
            for (int x = Math.max(0, x0); x < Math.min(this.w, x1); x++) {
                int wob = Math.round((noise(x * 0.25f + t * 0.6f, d * 0.9f) - 0.5f) * 3);
                int mirrored = this.get(x + wob, y0 - 1 - d * 2);
                float fres = 0.55f - Math.min(0.35f, d / (float) this.h);
                int col = mix(scale(water, 0.85f), mirrored, fres);
                if (hash(x, d + (int) (t * 3)) > 0.93f && noise(x * 0.5f, d + t) > 0.55f) col = add(col, 0xFFFFFF, 0.12f);
                float sp = (float) Math.exp(-Math.abs(x - sparkleX) / (this.w * 0.05f));
                if (sparkle != 0 && hash(x * 3, d * 5 + (int) (t * 6)) > 0.85f - sp * 0.25f) col = add(col, sparkle, 0.5f * sp);
                this.put(x, y, col, Colour.WATER);
            }
        }
        for (int x = Math.max(0, x0); x < Math.min(this.w, x1); x++) this.put(x, y0, add(this.get(x, y0), 0xFFFFFF, 0.12f), Colour.WATER);
    }

    // -- the scenes --

    private void day(float t) {
        int sky = c(Colour.DAY_SKY), fog = c(Colour.FOG), sunGlow = c(Colour.SUN_GLOW), sun = c(Colour.SUNLIGHT), shade = c(Colour.SHADE_LIGHT),
                cloud = c(Colour.CLOUDS), water = c(Colour.WATER);
        int horizon = Math.round(this.h * 0.56f);
        float sunX = this.w * 0.8f, sunY = this.h * 0.18f;
        for (int y = 0; y < horizon; y++) {
            float v = y / (float) horizon;
            for (int x = 0; x < this.w; x++) {
                int col = mix(scale(sky, 0.78f), mix(sky, fog, 0.6f), (float) Math.pow(v, 1.5));
                Colour id = v > 0.66f ? Colour.FOG : Colour.DAY_SKY;
                float d = (float) Math.hypot(x - sunX, (y - sunY) * 1.1f) / this.h;
                float g = (float) Math.exp(-d * 5.5f) * 0.85f;
                col = add(col, sunGlow, g);
                if (g > 0.4f) id = Colour.SUN_GLOW;
                if (d < 0.065f) {
                    col = mix(0xFFFDF0, sunGlow, 0.2f);
                    id = Colour.SUN_GLOW;
                }
                //clouds: noise in a band, lit from above (the noise a little higher is thinner: a lit top)
                float band = smooth(0.04f, 0.18f, v) * (1 - smooth(0.42f, 0.75f, v));
                float n = fbm((x + t * 1.2f) / 18f, y / 7f, 4) * band;
                if (n > 0.3f) {
                    float a = smooth(0.3f, 0.42f, n);
                    float above = fbm((x + t * 1.2f) / 18f, (y - 2) / 7f, 4) * band;
                    float lit = Math.max(0, Math.min(1, 0.75f + (n - above) * 6));
                    int cc = mix(mix(cloud, sky, 0.35f), cloud, lit);
                    col = mix(col, add(cc, sunGlow, g * 0.4f), a);
                    if (a > 0.5f) id = Colour.CLOUDS;
                }
                this.put(x, y, col, id);
            }
        }
        //far hills in the haze, and the far land under them down to the near ground
        for (int x = 0; x < this.w; x++) {
            int hy = horizon - 1 - Math.round(fbm(x / 26f, 3.3f, 3) * this.h * 0.16f);
            for (int y = Math.max(0, hy); y < this.h; y++) {
                this.put(x, y, mix(mul(0x5E8A55, sun), mix(sky, fog, 0.7f), 0.62f), Colour.FOG);
            }
        }
        int b = this.block();
        int[] top = this.heights(1.7f, horizon + 2 * b, 2);
        int sea = horizon + 2 * b + b / 2;
        int lake0 = Math.round(this.w * 0.36f), lake1 = Math.round(this.w * 0.58f);
        for (int x = lake0; x < lake1; x++) top[x] = this.h + 1;
        this.ground(top, 0, this.w, sun, Colour.SUNLIGHT, shade, Colour.SHADE_LIGHT, 1);
        this.lake(lake0, lake1, sea, water, t, sunGlow, sunX);
        for (float tx : new float[]{0.08f, 0.23f, 0.68f, 0.9f}) {
            int x = Math.round(this.w * tx);
            this.tree(x, top[x], sun, shade, 1);
        }
    }

    private void dusk(float t) {
        int sky = c(Colour.DAY_SKY), night = c(Colour.NIGHT_SKY), rise = c(Colour.SUNRISE), set = c(Colour.SUNSET), sunGlow = c(Colour.SUN_GLOW),
                cloud = c(Colour.CLOUDS), sun = c(Colour.SUNLIGHT), shade = c(Colour.SHADE_LIGHT), water = c(Colour.WATER);
        int horizon = Math.round(this.h * 0.62f);
        float sunX = this.w * 0.8f, sunY = horizon - this.h * 0.1f;
        for (int y = 0; y < horizon; y++) {
            float v = y / (float) horizon;
            for (int x = 0; x < this.w; x++) {
                float u = x / (float) this.w;
                int topCol = mix(scale(sky, 0.6f), night, 0.35f);
                int low = mix(rise, set, smooth(0.35f, 0.65f, u));
                int col = mix(topCol, low, (float) Math.pow(v, 1.4));
                Colour id = v < 0.42f ? Colour.DAY_SKY : u < 0.5f ? Colour.SUNRISE : Colour.SUNSET;
                float d = (float) Math.hypot(x - sunX, (y - sunY) * 1.2f) / this.h;
                float g = (float) Math.exp(-d * 4.5f) * 0.9f;
                col = add(col, sunGlow, g);
                if (g > 0.45f) id = Colour.SUN_GLOW;
                if (d < 0.07f) {
                    col = mix(0xFFF6DC, sunGlow, 0.3f);
                    id = Colour.SUN_GLOW;
                }
                //long thin clouds lit from below by the low sun
                float n = fbm((x + t * 0.8f) / 34f, y / 3.2f, 3) * smooth(0.18f, 0.32f, v) * (1 - smooth(0.62f, 0.85f, v));
                if (n > 0.3f) {
                    float a = smooth(0.3f, 0.4f, n) * 0.95f;
                    int cc = mix(scale(cloud, 0.55f), mix(low, sunGlow, 0.3f), 0.55f + 0.4f * v);
                    col = mix(col, cc, a);
                    if (a > 0.5f) id = Colour.CLOUDS;
                }
                this.put(x, y, col, id);
            }
        }
        //the far land, dark under the low sky
        for (int y = horizon; y < this.h; y++) {
            for (int x = 0; x < this.w; x++) this.put(x, y, mix(scale(mul(0x3E5A34, sun), 0.35f), mix(rise, set, x / (float) this.w), 0.25f), null);
        }
        int b = this.block();
        int[] top = this.heights(5.2f, horizon + b, 2);
        int lake0 = Math.round(this.w * 0.5f), lake1 = Math.round(this.w * 0.95f);
        for (int x = lake0; x < lake1; x++) top[x] = this.h + 1;
        //the land against the low light: its tops warmed by the sunlight, its faces in the dark
        this.ground(top, 0, this.w, sun, Colour.SUNLIGHT, scale(shade, 0.45f), Colour.SHADE_LIGHT, 0.55f);
        this.lake(lake0, lake1, horizon + b + b / 2, water, t, sunGlow, sunX);
        for (float tx : new float[]{0.12f, 0.3f}) {
            int x = Math.round(this.w * tx);
            this.tree(x, top[x], sun, scale(shade, 0.4f), 0.45f);
        }
    }

    private void night(float t) {
        int night = c(Colour.NIGHT_SKY), stars = c(Colour.STARS), main = c(Colour.AURORA_MAIN), upper = c(Colour.AURORA_UPPER),
                lower = c(Colour.AURORA_LOWER), end = c(Colour.AURORA_END), moon = c(Colour.MOON), torch = c(Colour.BLOCK_LIGHT),
                cave = c(Colour.CAVE), shade = c(Colour.SHADE_LIGHT);
        int horizon = Math.round(this.h * 0.66f);
        for (int y = 0; y < horizon; y++) {
            float v = y / (float) horizon;
            for (int x = 0; x < this.w; x++) {
                int col = mix(scale(night, 0.5f), mix(night, 0x2A3348, 0.25f), v);
                Colour id = Colour.NIGHT_SKY;
                float s = hash(x, y);
                if (s > 0.982f && v < 0.92f) {
                    float tw = 0.55f + 0.45f * (float) Math.sin(t * 2.2f + s * 90);
                    col = mix(col, stars, tw * (s > 0.995f ? 1 : 0.7f));
                    id = Colour.STARS;
                }
                this.put(x, y, col, id);
            }
        }
        //an aurora's curtains: its lower fringe, its main colour fading up, its upper colour at the top; drifting rays
        int ax1 = Math.round(this.w * 0.62f);
        for (int x = 0; x < ax1; x++) {
            float base = this.h * (0.4f + 0.06f * (float) Math.sin(x * 0.07f + t * 0.5f) + 0.05f * (noise(x * 0.04f + t * 0.15f, 2) - 0.5f));
            float height = this.h * (0.24f + 0.12f * noise(x * 0.06f, t * 0.25f));
            float ray = 0.6f + 0.4f * noise(x * 0.45f + t * 0.8f, 7);
            float edge = smooth(0, 0.08f, x / (float) ax1) * (1 - smooth(0.85f, 1, x / (float) ax1));
            for (int y = Math.max(0, Math.round(base - height)); y <= Math.round(base) + 1 && y < horizon; y++) {
                float f = (base - y) / height;
                float in = (float) Math.pow(Math.max(0, 1 - f), 1.4) * ray * edge;
                int col;
                Colour id;
                if (f < 0.07f) {
                    col = lower;
                    id = Colour.AURORA_LOWER;
                } else if (f > 0.72f) {
                    col = mix(main, upper, smooth(0.72f, 0.95f, f));
                    in = Math.max(in, 0.35f * edge * ray);
                    id = Colour.AURORA_UPPER;
                } else {
                    col = main;
                    id = Colour.AURORA_MAIN;
                }
                this.glow(x, y, col, in, id, 0.22f);
            }
        }
        //the moon: a disc with darker seas, a soft halo
        float mx = this.w * 0.66f, my = this.h * 0.2f, mr = this.h * 0.075f;
        for (int y = Math.round(my - mr * 4); y < my + mr * 4; y++) {
            for (int x = Math.round(mx - mr * 4); x < mx + mr * 4; x++) {
                float d = (float) Math.hypot(x - mx, y - my);
                if (d <= mr) {
                    int disc = mix(moon, 0xFFFFFF, 0.35f);
                    if (noise(x * 0.6f, y * 0.6f) > 0.62f) disc = scale(disc, 0.82f);
                    this.put(x, y, disc, Colour.MOON);
                } else {
                    this.glow(x, y, moon, 0.35f * (float) Math.exp(-(d - mr) / (mr * 0.9f)), Colour.MOON, 0.12f);
                }
            }
        }
        //the End, in a window of its own: its aurora over the void and an end stone island
        int ex0 = Math.round(this.w * 0.78f), ey0 = Math.round(this.h * 0.08f), ex1 = Math.round(this.w * 0.97f), ey1 = Math.round(this.h * 0.52f);
        for (int y = ey0; y < ey1; y++) {
            for (int x = ex0; x < ex1; x++) {
                boolean frame = x == ex0 || y == ey0 || x == ex1 - 1 || y == ey1 - 1;
                if (frame) {
                    this.put(x, y, 0x3A3936, null);
                    continue;
                }
                float v = (y - ey0) / (float) (ey1 - ey0);
                int col = mix(0x0B0814, 0x1E1430, v);
                Colour id = null;
                float band = (float) Math.sin((x - ex0) * 0.35f + t * 0.9f) * 0.08f + 0.42f;
                float in = (float) Math.exp(-Math.abs(v - band) * 9) * (0.6f + 0.4f * noise(x * 0.5f, t));
                if (v < band) in *= 0.7f + 0.3f * (1 - (band - v) * 3);
                col = add(col, end, in);
                if (in > 0.25f) id = Colour.AURORA_END;
                if (hash(x, y) > 0.985f) col = add(col, 0xFFFFFF, 0.4f);
                if (v > 0.82f && Math.abs(x - (ex0 + ex1) / 2f) < (ex1 - ex0) * (0.42f - (v - 0.82f) * 1.6f)) col = speckle(0xDCDDA2, x, y, 0.1f);
                this.put(x, y, col, id);
            }
        }
        //the land: moonlit tops, dark faces; a hill on the right with a cave lit by the cave's colour
        int b = this.block();
        int[] top = this.heights(9.1f, horizon + 2 * b, 1);
        int hill0 = Math.round(this.w * 0.66f);
        this.ground(top, 0, hill0, mix(moon, 0x404040, 0.5f), Colour.MOON, scale(shade, 0.25f), null, 0.6f);
        int hillTop = horizon - b;
        for (int x = hill0; x < this.w; x++) {
            int t0 = hillTop + (x < hill0 + b ? (hill0 + b - x) : 0);
            for (int y = t0; y < this.h; y++) {
                int col = speckle(0x6E6E6E, x, y, 0.12f);
                if ((y - t0) % b == 0 || (x % b) == 0) col = scale(col, 0.88f);
                col = y == t0 ? mul(col, mix(moon, 0x707070, 0.4f)) : scale(col, 0.32f);
                this.put(x, y, col, y == t0 ? Colour.MOON : null);
            }
        }
        int cx0 = hill0 + 3 * b, cx1 = Math.min(this.w - b, cx0 + 4 * b), cy0 = hillTop + b + b / 2;
        for (int y = cy0; y < this.h; y++) {
            for (int x = cx0; x < cx1; x++) {
                float depth = Math.min(1, (y - cy0) / (float) (this.h - cy0) * 0.5f + Math.abs(x - (cx0 + cx1) / 2f) / (cx1 - cx0) * 0.6f);
                int col = mul(speckle(0x5A5A5A, x, y, 0.15f), cave);
                this.put(x, y, scale(col, 0.55f - depth * 0.35f), Colour.CAVE);
            }
        }
        //a torch on the ground and its light on the blocks around it
        int tx = Math.round(this.w * 0.3f), ty = top[tx];
        float reach = this.h * 0.38f;
        for (int y = Math.round(ty - reach); y < this.h; y++) {
            for (int x = Math.round(tx - reach); x < tx + reach; x++) {
                if (x < 0 || y < 0 || x >= this.w || y >= this.h || y < top[Math.max(0, Math.min(this.w - 1, x))]) continue;
                float d = (float) Math.hypot(x - tx, (y - ty) * 1.3f) / reach;
                float f = Math.max(0, 1 - d);
                this.glow(x, y, torch, f * f * 0.9f, Colour.BLOCK_LIGHT, 0.2f);
            }
        }
        for (int y = ty - b - 1; y < ty; y++) this.put(tx, y, 0x7A5A32, Colour.BLOCK_LIGHT);
        this.put(tx, ty - b - 2, mix(0xFFFFFF, torch, 0.4f), Colour.BLOCK_LIGHT);
        this.put(tx, ty - b - 3, mix(0xFFFFFF, torch, 0.6f), Colour.BLOCK_LIGHT);
        for (int y = ty - b - 6; y < ty - b; y++) {
            for (int x = tx - 4; x <= tx + 4; x++) {
                float d = (float) Math.hypot(x - tx, y - (ty - b - 2));
                this.glow(x, y, torch, 0.35f * (float) Math.exp(-d / 1.6f), Colour.BLOCK_LIGHT, 0.12f);
            }
        }
    }

    private void weather(float t) {
        int over = c(Colour.OVERCAST), fog = c(Colour.FOG), rain = c(Colour.RAIN), snow = c(Colour.SNOW), water = c(Colour.WATER),
                under = c(Colour.UNDERWATER), shade = c(Colour.SHADE_LIGHT);
        int surface = Math.round(this.h * 0.52f);
        for (int y = 0; y < surface; y++) {
            float v = y / (float) surface;
            for (int x = 0; x < this.w; x++) {
                float n = fbm((x + t * 2) / 30f, y / 6f, 3);
                int col = mix(scale(over, 0.7f + 0.2f * n), mix(over, fog, 0.65f), (float) Math.pow(v, 1.3));
                this.put(x, y, col, v > 0.7f ? Colour.FOG : Colour.OVERCAST);
            }
        }
        //far hills in the fog
        for (int x = 0; x < this.w; x++) {
            int hy = surface - 1 - Math.round(fbm(x / 24f, 8.8f, 3) * this.h * 0.12f);
            for (int y = Math.max(0, hy); y < surface; y++) this.put(x, y, mix(0x55664F, mix(over, fog, 0.7f), 0.7f), Colour.FOG);
        }
        int b = this.block();
        int lake0 = Math.round(this.w * 0.2f), lake1 = Math.round(this.w * 0.8f);
        //the lake: its surface, then the water seen from under it with light bands, kelp, a sandy floor
        int floor = this.h - b;
        for (int y = surface; y < this.h; y++) {
            for (int x = lake0; x < lake1; x++) {
                int col;
                Colour id;
                if (y <= surface + 1) {
                    col = mix(water, over, y == surface ? 0.5f : 0.25f);
                    id = Colour.WATER;
                } else if (y >= floor - Math.round(noise(x * 0.3f, 1) * 2)) {
                    col = mul(speckle(0xD8C890, x, y, 0.1f), mix(under, 0xFFFFFF, 0.4f));
                    id = Colour.UNDERWATER;
                } else {
                    float d = (y - surface) / (float) (this.h - surface);
                    col = mix(mix(under, 0xFFFFFF, 0.15f), scale(under, 0.4f), d);
                    float caustic = noise(x * 0.35f + t * 0.7f, y * 0.35f - t * 0.4f);
                    if (caustic > 0.62f) col = add(col, 0xFFFFFF, (caustic - 0.62f) * 0.9f * (1 - d));
                    id = Colour.UNDERWATER;
                }
                this.put(x, y, col, id);
            }
        }
        for (float kx : new float[]{0.32f, 0.47f, 0.66f}) {
            int x0 = Math.round(this.w * kx);
            for (int y = floor - 1, i = 0; y > surface + 4 && i < this.h / 3; y--, i++) {
                int x = x0 + Math.round((float) Math.sin(y * 0.5f + t * 1.5f + kx * 20));
                this.put(x, y, mul(0x3E7A35, mix(under, 0xFFFFFF, 0.5f)), Colour.UNDERWATER);
            }
        }
        //the shores: grass on the rainy side, snow on the cold side
        for (int x = 0; x < this.w; x++) {
            if (x >= lake0 && x < lake1) continue;
            boolean cold = x >= lake1;
            int t0 = cold ? surface - b : surface - b / 2;
            for (int y = t0; y < this.h; y++) {
                int d = y - t0;
                int col;
                Colour id = null;
                if (cold && d < 2) {
                    col = speckle(mix(snow, 0xFFFFFF, 0.35f), x, y, 0.05f);
                    id = Colour.SNOW;
                } else if (!cold && d == 0) {
                    col = speckle(scale(0x5B9A3E, 0.8f), x, y, 0.1f);
                } else {
                    col = mul(speckle(0x7A5638, x, y, 0.14f), shade);
                    if (d % b == 0 || x % b == 0) col = scale(col, 0.88f);
                    col = scale(col, 0.75f);
                }
                this.put(x, y, col, id);
            }
        }
        //rain over the left, slanting, a splash where it meets the water; snow over the right, drifting
        int mid = this.w / 2;
        for (int i = 0; i < this.w / 4; i++) {
            float hx = hash(i, 11), hy = hash(i, 23);
            int span = surface + 2;
            int x0 = Math.round(hx * mid);
            int y0 = Math.round((hy * span + t * 70) % span) - 4;
            for (int k = 0; k < 4; k++) this.blend(x0 - k / 2, y0 + k, mix(rain, 0xFFFFFF, 0.2f), 0.85f - k * 0.1f, Colour.RAIN);
            if (x0 > lake0 && y0 > surface - 6) this.blend(x0 - 1, surface, 0xFFFFFF, 0.5f, null);
        }
        for (int i = 0; i < this.w / 5; i++) {
            float hx = hash(i, 41), hy = hash(i, 57);
            int span = surface - 1;
            int x = mid + Math.round(hx * (this.w - mid) + 2 * (float) Math.sin(t * 1.3f + i));
            int y = Math.round((hy * span + t * 9) % span);
            this.blend(x, y, mix(snow, 0xFFFFFF, 0.3f), 1, Colour.SNOW);
            if (hash(i, 3) > 0.6f) {
                this.blend(x + 1, y, snow, 0.6f, Colour.SNOW);
                this.blend(x, y + 1, snow, 0.6f, Colour.SNOW);
            }
        }
    }

    private void particles(float t) {
        int b = this.block();
        int ground = this.h - b - 1;
        //a cave wall and its stone floor
        for (int y = 0; y < this.h; y++) {
            for (int x = 0; x < this.w; x++) {
                int col;
                if (y < ground) {
                    float n = fbm(x / 9f, y / 9f, 3);
                    col = scale(speckle(mix(0x26262C, 0x3A3A42, n), x, y, 0.08f), 0.8f);
                } else {
                    col = speckle(0x5E5E62, x, y, 0.12f);
                    if ((y - ground) % b == 0 || x % b == 0) col = scale(col, 0.85f);
                    if (y == ground) col = scale(col, 1.2f);
                }
                this.put(x, y, col, null);
            }
        }
        int cw = this.w / 7;
        Colour[] order = {Colour.PARTICLE_SMOKE, Colour.PARTICLE_FLAMES, Colour.PARTICLE_EMBERS, Colour.PARTICLE_DRIPS,
                Colour.PARTICLE_MAGIC, Colour.PARTICLE_AMBIENT, Colour.PARTICLE_COMBAT};
        this.zones = order;
        this.zoneW = cw;
        for (int k = 0; k < order.length; k++) {
            Colour pc = order[k];
            int col = c(pc);
            int cx = cw * k + cw / 2;
            switch (pc) {
                case PARTICLE_SMOKE -> {
                    this.campfire(cx, ground, b, false, 0);
                    for (int i = 0; i < 6; i++) {
                        float f = (t * 0.25f + i / 6f) % 1f;
                        float px = cx + (float) Math.sin(f * 5 + i) * 2 + f * 4, py = ground - b - f * (ground - b);
                        float r = 1.2f + f * b * 0.9f;
                        this.puff(px, py, r, col, 0.85f - 0.55f * f, pc);
                    }
                }
                case PARTICLE_FLAMES -> {
                    this.campfire(cx, ground, b, true, col);
                    float fh = b * 2.2f;
                    for (int y = Math.round(ground - b / 2f - fh); y < ground - b / 2; y++) {
                        float f = (ground - b / 2f - y) / fh;
                        float halfW = (b * 0.9f) * (1 - f) + 0.5f;
                        for (int x = Math.round(cx - halfW); x <= cx + halfW; x++) {
                            float n = noise(x * 0.8f, y * 0.6f + t * 6);
                            if (n < f * 0.9f + 0.15f) continue;
                            float core = 1 - Math.abs(x - cx) / (halfW + 0.5f);
                            this.put(x, y, mix(col, 0xFFFBE8, core * (1 - f) * 0.7f), pc);
                        }
                    }
                }
                case PARTICLE_EMBERS -> {
                    for (int y = ground - b; y < ground; y++) {
                        for (int x = cx - b; x < cx + b; x++) {
                            float n = noise(x * 0.7f, y * 0.7f + t * 0.5f);
                            this.put(x, y, mix(0x3A1206, 0xE8641E, n > 0.55f ? 1 : n), null);
                        }
                    }
                    for (int i = 0; i < 9; i++) {
                        float f = (t * 0.35f + i / 9f) % 1f;
                        int ex = Math.round(cx + (hash(i, 5) - 0.5f) * b * 2.4f + (float) Math.sin(t * 2 + i) * 2);
                        int ey = Math.round(ground - b - 1 - f * (ground - b) * 0.9f);
                        this.put(ex, ey, mix(col, 0xFFFFFF, 0.25f * (1 - f)), pc);
                        this.glow(ex, ey + 1, col, 0.35f * (1 - f), null, 1);
                    }
                }
                case PARTICLE_DRIPS -> {
                    //a pointed dripstone from the ceiling, drops falling, a little puddle
                    for (int y = 0; y < b * 2 + 2; y++) {
                        int half = Math.max(0, b - y / 2);
                        for (int x = cx - half; x <= cx + half; x++) this.put(x, y, speckle(0x7C6654, x, y, 0.12f), null);
                    }
                    for (int i = 0; i < 2; i++) {
                        float f = (t * 0.55f + i / 2f) % 1f;
                        int dy = Math.round(b * 2 + 3 + f * f * (ground - b * 2 - 5));
                        this.put(cx, dy, col, pc);
                        this.put(cx, dy + 1, col, pc);
                        this.put(cx, dy - 1, mix(col, 0xFFFFFF, 0.3f), pc);
                    }
                    for (int x = cx - b / 2 - 1; x <= cx + b / 2 + 1; x++) this.put(x, ground, mix(col, 0x5E5E62, 0.35f), pc);
                }
                case PARTICLE_MAGIC -> {
                    //an enchanting table and the glyphs flying to its book
                    for (int y = ground - b; y < ground; y++) {
                        for (int x = cx - b; x < cx + b; x++) {
                            int tc = y == ground - b ? 0xB22A2A : (x == cx - b || x == cx + b - 1) && y == ground - b + 1 ? 0x5ED8D0 : 0x241B34;
                            this.put(x, y, speckle(tc, x, y, 0.08f), null);
                        }
                    }
                    for (int x = cx - b / 2; x <= cx + b / 2; x++) this.put(x, ground - b - 1, 0xE6DCC0, null);
                    for (int i = 0; i < 7; i++) {
                        float f = (t * 0.3f + i / 7f) % 1f;
                        double a = i * 2.4 + t * 0.6;
                        float rr = b * 2.2f * (1 - f);
                        int gx = (int) Math.round(cx + Math.cos(a) * rr), gy = (int) Math.round(ground - b - 3 - b * 1.2f * (1 - f) + Math.sin(a) * rr * 0.4);
                        this.put(gx, gy, col, pc);
                        if (hash(i, 9) > 0.5f) this.put(gx + 1, gy, col, pc);
                        else this.put(gx, gy - 1, col, pc);
                    }
                }
                case PARTICLE_AMBIENT -> {
                    for (int i = 0; i < 16; i++) {
                        float hx = hash(i, 71), hy = hash(i, 73);
                        int ax = Math.round(cx - cw * 0.45f + hx * cw * 0.9f + (float) Math.sin(t * 0.7f + i) * 2);
                        int ay = Math.round((hy * ground + t * (2 + i % 3)) % ground);
                        float tw = 0.5f + 0.5f * (float) Math.sin(t * 3 + i);
                        this.blend(ax, ay, col, 0.5f + 0.5f * tw, pc);
                    }
                }
                case PARTICLE_COMBAT -> {
                    //a zombie and the crits flying off it
                    int zx = cx - 1;
                    for (int y = ground - b * 3; y < ground; y++) {
                        for (int x = zx - 1; x <= zx + 1; x++) {
                            int zc = y < ground - b * 2 - 1 ? 0x5C8F4A : y < ground - b ? 0x2E8C8C : 0x3A3A8C;
                            this.put(x, y, speckle(zc, x, y, 0.1f), null);
                        }
                    }
                    for (int i = 0; i < 5; i++) {
                        float f = (t * 0.7f + i / 5f) % 1f;
                        double a = i * 1.25 + 0.3;
                        int sx = (int) Math.round(zx + Math.cos(a) * (2 + f * b * 2.2)), sy = (int) Math.round(ground - b * 2 - Math.sin(a) * (2 + f * b * 1.8));
                        float al = 1 - f * 0.7f;
                        this.blend(sx, sy, col, al, pc);
                        this.blend(sx - 1, sy, col, al * 0.8f, pc);
                        this.blend(sx + 1, sy, col, al * 0.8f, pc);
                        this.blend(sx, sy - 1, col, al * 0.8f, pc);
                        this.blend(sx, sy + 1, col, al * 0.8f, pc);
                    }
                }
                default -> {
                }
            }
        }
    }

    /** A campfire's logs (glowing in the flames' colour when lit) on the ground at cx. */
    private void campfire(int cx, int ground, int b, boolean lit, int flame) {
        for (int y = ground - b / 2 - 1; y < ground; y++) {
            for (int x = cx - b; x <= cx + b; x++) {
                int col = speckle((x + y) % 3 == 0 ? 0x4A3420 : 0x6E4E30, x, y, 0.1f);
                if (lit && y == ground - 1 && Math.abs(x - cx) < b - 1) col = mix(col, flame, 0.6f);
                this.put(x, y, col, null);
            }
        }
    }

    /** A soft round puff of smoke. */
    private void puff(float px, float py, float r, int col, float a, Colour id) {
        for (int y = Math.round(py - r - 1); y <= py + r + 1; y++) {
            for (int x = Math.round(px - r - 1); x <= px + r + 1; x++) {
                float d = (float) Math.hypot(x - px, y - py) / r;
                if (d > 1) continue;
                this.blend(x, y, mix(col, 0xFFFFFF, 0.1f * (1 - d)), a * (1 - d * d), id);
            }
        }
    }

    // ---- input ----

    @Override
    public boolean mouseClicked(int x, int y, int width, double mouseX, double mouseY, int button) {
        if (button != 0 || mouseX < x || mouseX >= x + width || mouseY < y || mouseY >= y + this.height(width)) return false;
        Font font = Minecraft.getInstance().font;
        if (mouseY < y + TAB_HEIGHT) {
            int tx = x + 2;
            for (Tab t : Tab.values()) {
                int tw = font.width(Component.translatable("vulkanmod.options.preview.tab." + t.key));
                if (mouseX >= tx - 3 && mouseX < tx + tw + 3) {
                    tab = t;
                    click();
                    return true;
                }
                tx += tw + 12;
            }
            return true;
        }
        int id = this.idAt(mouseX, mouseY);
        if (id > 0 && this.pickable(COLOURS[id - 1])) {
            click();
            ((ColourOptionWidget) this.options.get(COLOURS[id - 1]).getWidget()).openPicker();
        }
        return true;
    }

    private static void click() {
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
    }

    @Override
    public boolean tooltipAtOnce() {
        //2026-12-06 (the user: "색상을 화면에서 설정하는 툴팁은 딜레이 없이 바로 뜨게"): the part's name and colour as the mouse moves over it
        return true;
    }

    @Override
    public List<Component> tooltip(int x, int y, int width, double mouseX, double mouseY) {
        int id = this.idAt(mouseX, mouseY);
        if (id <= 0) return null;
        Colour c = COLOURS[id - 1];
        List<Component> lines = new ArrayList<>();
        lines.add(Component.translatable(KEY_PREFIX + c.key()).withStyle(net.minecraft.ChatFormatting.BOLD)
                .append(Component.literal("  " + ColourOption.hex(this.c(c))).withStyle(net.minecraft.ChatFormatting.GRAY)));
        lines.add(Component.translatable(this.pickable(c) ? "vulkanmod.options.preview.pick" : "vulkanmod.options.preview.off")
                .withStyle(this.pickable(c) ? net.minecraft.ChatFormatting.GRAY : net.minecraft.ChatFormatting.GOLD));
        return lines;
    }

    /** VisualsOptionScreenPilot (vm preview TAB): opens a tab. */
    public static void showTab(String key) {
        for (Tab t : Tab.values()) {
            if (t.key.equals(key)) {
                tab = t;
                return;
            }
        }
        throw new IllegalArgumentException("no preview tab " + key);
    }

    /** VisualsOptionScreenPilot: the colours drawn on the open tab. */
    public List<Colour> shownColours() {
        List<Colour> shown = new ArrayList<>();
        for (byte id : this.ids) if (id > 0 && !shown.contains(COLOURS[id - 1])) shown.add(COLOURS[id - 1]);
        return shown;
    }

    /** VisualsOptionScreenPilot: a point (GUI pixels) inside colour c's pixels drawn last, away from their edge when it can, or null. */
    public int[] pointOf(Colour c) {
        int want = c.ordinal() + 1;
        if (this.zones != null) {
            for (int k = 0; k < this.zones.length; k++) {
                if (this.zones[k] == c) return new int[]{this.boxX + (k * this.zoneW + this.zoneW / 2) * PIXEL, this.boxY + this.h * PIXEL / 2};
            }
            return null;
        }
        int[] any = null;
        for (int y = 1; y < this.h - 1; y++) {
            for (int x = 1; x < this.w - 1; x++) {
                int i = y * this.w + x;
                if (this.ids[i] != want) continue;
                int[] at = {this.boxX + x * PIXEL + PIXEL / 2, this.boxY + y * PIXEL + PIXEL / 2};
                if (this.ids[i - 1] == want && this.ids[i + 1] == want && this.ids[i - this.w] == want && this.ids[i + this.w] == want) return at;
                if (any == null) any = at;
            }
        }
        return any;
    }
}
