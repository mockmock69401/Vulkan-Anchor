package net.vulkanmod.render.text;

import it.unimi.dsi.fastutil.ints.IntSet;
import org.lwjgl.stb.STBTTFontinfo;
import org.lwjgl.stb.STBTruetype;
import org.lwjgl.system.MemoryStack;

import java.nio.IntBuffer;

/**
 * 2026-10-31 (the user: a font smaller than the default should sit in the middle of the line spacing): a TTF font's letters stand on
 * its baseline wherever its ascent puts it. A font whose reference letters are shorter than vanilla's ('A' fills 0..7 below the
 * line's top) moves its glyphs so their middle is the middle of the line (vanilla's 9 GUI pixels; the user chose the line's middle
 * over vanilla letters' middle, 3.5).
 *
 * <p>2026-12-11 (the user: Prominence II's ko_kr pack font, Mulmaru, sits too high): BakedGlyph draws every glyph 3 GUI pixels above
 * its bearing, which a bitmap font's bearing (3 for an ascent of 7) makes up and a TTF font's does not, so a TTF font as tall as
 * vanilla's whose pack does not shift it stands with its letters' tops 3 pixels above the line (Mulmaru's Hangul from -3, over the
 * chat background's top). Such a font moves down until its letters' tops are vanilla's, the line's top; one its pack already shifts
 * down there, or lower, stays.</p>
 */
public final class TtfCentring {
    /** Vanilla's letter height ('A'): shorter fonts are centred. */
    static final float VANILLA_LETTERS = 7f;
    /** Font.lineHeight. */
    static final float LINE_HEIGHT = 9f;
    /** What BakedGlyph.render takes from every glyph's bearing (a bitmap font's bearing has it, a TTF font's does not). */
    static final float BAKED_GLYPH_RISE = 3f;
    /** A Latin capital and a Hangul syllable: what a line's letters fill. */
    private static final int[] REFERENCE = {'A', 0xAC00};

    private TtfCentring() {
    }

    /**
     * GUI pixels to move the glyphs down (negative: up) for reference letters from top to bottom below the line's top, as the glyph
     * bearings place them, in a font its pack shifts shiftY down.
     */
    static float shift(float top, float bottom, float shiftY) {
        if (Float.isNaN(top) || Float.isNaN(bottom)) return 0f;
        if (bottom - top < VANILLA_LETTERS) return LINE_HEIGHT / 2f - (top + bottom) / 2f;
        float drawnTop = top + shiftY - BAKED_GLYPH_RISE;
        return drawnTop < 0f ? -drawnTop : 0f;
    }

    /**
     * The shift for a TrueTypeGlyphProvider: font, its skipped codepoints, pointScale and ascent (oversampled pixels) and oversample
     * as it keeps them, and the pack's shift down (GUI pixels). Glyph tops are (ascent - y1 * pointScale) / oversample below the
     * line's top (TrueTypeGlyphProvider.Glyph).
     */
    public static float shift(STBTTFontinfo font, IntSet skip, float pointScale, float ascent, float oversample, float shiftY) {
        float top = Float.NaN, bottom = Float.NaN;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer x0 = stack.mallocInt(1), y0 = stack.mallocInt(1), x1 = stack.mallocInt(1), y1 = stack.mallocInt(1);
            for (int codepoint : REFERENCE) {
                if (skip.contains(codepoint)) continue;
                int glyph = STBTruetype.stbtt_FindGlyphIndex(font, codepoint);
                if (glyph == 0 || !STBTruetype.stbtt_GetGlyphBox(font, glyph, x0, y0, x1, y1)) continue;
                float t = (ascent - y1.get(0) * pointScale) / oversample, b = (ascent - y0.get(0) * pointScale) / oversample;
                top = Float.isNaN(top) ? t : Math.min(top, t);
                bottom = Float.isNaN(bottom) ? b : Math.max(bottom, b);
            }
        }
        return shift(top, bottom, shiftY);
    }
}
