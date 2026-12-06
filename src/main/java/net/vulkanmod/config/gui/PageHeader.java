package net.vulkanmod.config.gui;

import net.minecraft.network.chat.Component;

import java.util.List;

/**
 * 2026-12-06: something a settings page shows above its option list, in the box (x, y, width, height(width)) the screen gives it each
 * call: the shader colours page's preview, whose parts open their colour's picker.
 */
public interface PageHeader {
    /** Its height at width. */
    int height(int width);

    void render(int x, int y, int width, double mouseX, double mouseY);

    /** A click inside its box: true when it used it. */
    boolean mouseClicked(int x, int y, int width, double mouseX, double mouseY, int button);

    /** The tooltip for the mouse at (mouseX, mouseY) inside its box, or null. */
    List<Component> tooltip(int x, int y, int width, double mouseX, double mouseY);

    /** Whether its tooltip shows at once instead of after the screen's tooltip delay. */
    default boolean tooltipAtOnce() {
        return false;
    }
}
