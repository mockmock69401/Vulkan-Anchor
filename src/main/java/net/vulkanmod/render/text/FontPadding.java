package net.vulkanmod.render.text;

import com.mojang.blaze3d.font.SheetGlyphInfo;

/**
 * 2026-12-11 (the user: faint lines above bold text, Prominence II's ko_kr pack font): vanilla packs a font page's glyphs one texel
 * apart, and the pages' mip levels (FontMipmaps) average blocks of up to 2^(LEVELS - 1) texels, so a minified glyph sampled its
 * neighbours' edges at its own quad's edges: faint lines left of plain glyphs, and above, below and right of bold ones (whose quad
 * covers the widened slot), which the anti-aliased text's coverage boost made plainer. An oversampled glyph (the minified ones: TTF)
 * takes a transparent border of PAD texels on each side of its slot: no mip block then holds texels of two glyphs. The glyph is drawn
 * where it was (its bearings move out by the border) and its advance does not change.
 */
public final class FontPadding {
    /** Texels of transparent border: the largest mip block's side, so a block that crosses the slot's edge holds only borders. */
    public static final int PAD = 1 << (FontMipmaps.LEVELS - 1);

    private FontPadding() {
    }

    /** glyph with its border, or glyph itself where it is not oversampled (pixel fonts are drawn at or above their size). */
    public static SheetGlyphInfo pad(SheetGlyphInfo glyph) {
        return glyph == null || glyph instanceof Padded || glyph.getOversample() <= 1f ? glyph : new Padded(glyph);
    }

    static final class Padded implements SheetGlyphInfo {
        private final SheetGlyphInfo glyph;

        Padded(SheetGlyphInfo glyph) {
            this.glyph = glyph;
        }

        @Override
        public int getPixelWidth() {
            return this.glyph.getPixelWidth() + 2 * PAD;
        }

        @Override
        public int getPixelHeight() {
            return this.glyph.getPixelHeight() + 2 * PAD;
        }

        @Override
        public void upload(int x, int y) {
            this.glyph.upload(x + PAD, y + PAD);
        }

        @Override
        public boolean isColored() {
            return this.glyph.isColored();
        }

        @Override
        public float getOversample() {
            return this.glyph.getOversample();
        }

        @Override
        public float getBearingX() {
            return this.glyph.getBearingX() - PAD / this.glyph.getOversample();
        }

        @Override
        public float getBearingY() {
            return this.glyph.getBearingY() - PAD / this.glyph.getOversample();
        }
    }
}
