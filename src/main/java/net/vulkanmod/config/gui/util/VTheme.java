package net.vulkanmod.config.gui.util;

/**
 * 2026-12-06 (the user: "디자인은 아티팩트의 대시보드 디자인시스템을 따라 줘"): the settings screens' design tokens, after the artifact
 * dashboard's dark look (ground, card, text, muted text, border line, good / warning / bad, popover) in GUI pixels, with the anchor's red
 * as the accent. Corners stay square and edges one pixel, as Minecraft's own screens.
 *
 * <p>Cards: CARD with a 1px BORDER_LINE edge and PAD_LG inside. Text: FG for names and values, FG_MUTED for captions (a summary, a
 * subtitle, a disabled control), headings bold. Status: OK, WARN, BAD (a block's note is WARN). Space: XS..XL.</p>
 */
public final class VTheme {
    private VTheme() {
    }

    //---- colour ----
    /** The dim over the world behind a modal. */
    public static final int SCRIM = 0xA0000000;
    /** A window's ground (the modal's content area). */
    public static final int GROUND = 0xFF1C1B1A;
    /** A darker band: the modal's sidebar, title bar and footer. */
    public static final int GROUND_DEEP = 0xFF151413;
    /** A card (a block of options). */
    public static final int CARD = 0xD8262523;
    /** A card's edge and the hairlines between its rows. */
    public static final int BORDER_LINE = 0xFF3A3936;
    /** The hairline between rows inside a card. */
    public static final int ROW_LINE = 0xFF302F2C;
    /** A window frame's outer pixel (Minecraft's black outline) and inner highlight. */
    public static final int FRAME_OUTER = 0xFF000000, FRAME_HIGHLIGHT = 0x26FFFFFF;

    public static final int FG = 0xFFF0EFEC;
    public static final int FG_MUTED = 0xFF9A978F;
    public static final int FG_DISABLED = 0xFF6A6863;

    public static final int OK = 0xFF2FBF4F;
    public static final int WARN = 0xFFDB9300;
    public static final int BAD = 0xFFEC7E7E;

    /**
     * 2026-12-06 (the user: "모달 창에 테마 색상이 들어간 곳 중 스크롤 바, 레인지 바, 토글버튼, 적용버튼의 색상을 전부 없애줘"): the controls
     * carry no colour. A slider's fill, a switch that is on and a choice's mark are a light grey over the dark track, lighter under the mouse.
     */
    public static final int CONTROL = 0xFFA8A59E;
    public static final int CONTROL_HOVER = 0xFFD0CDC6;
    /** A scrollbar's thumb, and under the mouse or while dragged. */
    public static final int THUMB = 0xFF6A6863, THUMB_HOVER = 0xFF9A978F;

    /** A selected sidebar item (Claude's settings: a lighter band), and a row or item under the mouse. */
    public static final int SELECTED = 0xFF34332F;
    public static final int HOVER = 0x14FFFFFF;

    /** A control's track (a switch that is off, a slider's rail) and its fill. */
    public static final int TRACK = 0xFF4A4843;
    public static final int KNOB = 0xFFF0EFEC;

    /** The tooltip popover. */
    public static final int POPOVER = 0xF5302F2C;

    //---- space (GUI pixels) ----
    public static final int XS = 2, SM = 4, MD = 6, LG = 8, XL = 12;

    //---- motion ----
    /** The ease-out the dashboard's motion uses, over t in 0..1. */
    public static float easeOut(float t) {
        t = Math.max(0, Math.min(1, t));
        float u = 1 - t;
        return 1 - u * u * u;
    }

    /** colour with its alpha multiplied by a (0..1). */
    public static int alpha(int colour, float a) {
        int al = Math.round(((colour >>> 24) & 0xFF) * Math.max(0, Math.min(1, a)));
        return (al << 24) | (colour & 0xFFFFFF);
    }

    /** a and b mixed, t = 0 is a. */
    public static int mix(int a, int b, float t) {
        t = Math.max(0, Math.min(1, t));
        int r = 0;
        for (int s = 0; s < 32; s += 8) {
            int ca = (a >>> s) & 0xFF, cb = (b >>> s) & 0xFF;
            r |= (Math.round(ca + (cb - ca) * t) & 0xFF) << s;
        }
        return r;
    }
}
