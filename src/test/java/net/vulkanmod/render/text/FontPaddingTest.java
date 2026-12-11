package net.vulkanmod.render.text;

import com.mojang.blaze3d.font.SheetGlyphInfo;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 2026-12-11 (faint lines around TTF text, above bold glyphs most): an oversampled glyph gets a transparent border as wide as the
 * deepest mip block, and is drawn where it was.
 */
class FontPaddingTest {
    private static final class Glyph implements SheetGlyphInfo {
        final float oversample;
        int uploadX = -1, uploadY = -1;

        Glyph(float oversample) {
            this.oversample = oversample;
        }

        @Override public int getPixelWidth() { return 40; }
        @Override public int getPixelHeight() { return 56; }
        @Override public void upload(int x, int y) { this.uploadX = x; this.uploadY = y; }
        @Override public boolean isColored() { return false; }
        @Override public float getOversample() { return this.oversample; }
        @Override public float getBearingX() { return 0.5f; }
        @Override public float getBearingY() { return 0.25f; }
    }

    @Test
    void theBorderIsTheDeepestMipBlock() {
        assertEquals(1 << (FontMipmaps.LEVELS - 1), FontPadding.PAD);
    }

    @Test
    void anOversampledGlyphIsDrawnWhereItWas() {
        Glyph plain = new Glyph(8f);
        SheetGlyphInfo padded = FontPadding.pad(plain);
        int pad = FontPadding.PAD;
        assertEquals(40 + 2 * pad, padded.getPixelWidth());
        assertEquals(56 + 2 * pad, padded.getPixelHeight());
        //the same texels on screen: the slot's corner moves out by the border, its far corner too
        assertEquals(plain.getLeft(), padded.getLeft() + pad / 8f, 1e-6f);
        assertEquals(plain.getUp(), padded.getUp() + pad / 8f, 1e-6f);
        assertEquals(plain.getRight(), padded.getRight() - pad / 8f, 1e-6f);
        assertEquals(plain.getDown(), padded.getDown() - pad / 8f, 1e-6f);
        padded.upload(100, 200);
        assertEquals(100 + pad, plain.uploadX);
        assertEquals(200 + pad, plain.uploadY);
    }

    @Test
    void pixelFontsAndPaddedGlyphsStayAsTheyAre() {
        Glyph pixel = new Glyph(1f);
        assertSame(pixel, FontPadding.pad(pixel));
        SheetGlyphInfo once = FontPadding.pad(new Glyph(8f));
        assertSame(once, FontPadding.pad(once));
    }
}
