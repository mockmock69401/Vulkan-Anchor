package net.vulkanmod.config.gui.util;

import net.vulkanmod.vulkan.util.ColorUtil;

public class VGuiConstants {
    public static final int COLOR_WHITE = ColorUtil.ARGB.pack(1f, 1f, 1f, 1f);
    public static final int COLOR_BLACK = ColorUtil.ARGB.pack(0f, 0f, 0f, 1f);
    public static final int COLOR_GRAY = ColorUtil.ARGB.pack(0.6f, 0.6f, 0.6f, 1f);
    public static final int COLOR_RED = ColorUtil.ARGB.pack(0.4f, 0.05f, 0.05f, 0.8f);

    //2026-11-29: room for "Vulkan Anchor" beside its icon without scrolling
    public static final int PAGE_BUTTON_WIDTH = 116;
    public static final int WIDGET_HEIGHT = 20;
    public static final int WIDGET_MARGIN = 5;

}
