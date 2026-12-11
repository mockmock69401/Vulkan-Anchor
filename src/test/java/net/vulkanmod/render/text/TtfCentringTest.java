package net.vulkanmod.render.text;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 2026-10-31 (the user: a font smaller than the default should sit in the middle of the line spacing): a TTF font whose letters are
 * shorter than vanilla's moves them so their middle is the line's (9 GUI pixels, vanilla's line height).
 */
class TtfCentringTest {
    /** The user's test font (medium_font.ttf, size 8): 'A' 2.28..6.22 and '가' 1.85..6.66 GUI pixels below the line's top. */
    @Test
    void aSmallFontMovesToTheLinesMiddle() {
        assertEquals(4.5f - (1.85f + 6.66f) / 2, TtfCentring.shift(1.85f, 6.66f, 0f), 1e-5f);
        assertTrue(TtfCentring.shift(1.85f, 6.66f, 0f) > 0, "a little down");
    }

    /**
     * 2026-12-11: Prominence II's ko_kr pack, Mulmaru (size 8, shift [0, 0]): 'A' 0.67..6.67 and '가' 0..7.33 below the line's top by
     * the bearings, drawn 3 higher (BakedGlyph), from -3. It moves down 3, its Hangul's tops to the line's top as vanilla's letters.
     */
    @Test
    void aTallFontDrawnAboveTheLineMovesDownToIt() {
        assertEquals(3f, TtfCentring.shift(0f, 7.33f, 0f), 1e-6f);
        assertEquals(4f, TtfCentring.shift(-1f, 8f, 0f), 1e-6f);
    }

    @Test
    void aTallFontItsPackShiftsDownStays() {
        assertEquals(0f, TtfCentring.shift(0f, 7.33f, 3f));
        assertEquals(0f, TtfCentring.shift(0f, 7.33f, 5f), "already lower than vanilla's letters: left as the pack has it");
        assertEquals(1f, TtfCentring.shift(0f, 7.33f, 2f), 1e-6f);
    }

    @Test
    void aSmallFontIgnoresThePacksShift() {
        assertEquals(TtfCentring.shift(1.85f, 6.66f, 0f), TtfCentring.shift(1.85f, 6.66f, 3f));
    }

    @Test
    void aSmallFontHighUpMovesDown() {
        assertEquals(2.5f, TtfCentring.shift(0f, 4f, 0f), 1e-6f);
    }

    @Test
    void aSmallFontLowDownMovesUp() {
        assertEquals(-2f, TtfCentring.shift(4f, 9f, 0f), 1e-6f);
    }

    @Test
    void noReferenceLettersNoMove() {
        assertEquals(0f, TtfCentring.shift(Float.NaN, Float.NaN, 0f));
    }
}
