package net.vulkanmod.config.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.vulkanmod.config.gui.render.GuiRenderer;
import net.vulkanmod.config.gui.util.VTheme;

import java.util.List;

/**
 * 2026-12-06 (the user: "\"실험적 기능입니다. 다음 버전에서...\" 안내 문구는 페이지 최상단에 표시해줘"): a page's note above its list, in the
 * warning colour, wrapped to the page's width and starting where the rows' names start.
 */
public class PageNote implements PageHeader {
    private static final int LINE = 10;
    private final String text;

    public PageNote(String text) {
        this.text = text;
    }

    private List<String> lines(int width) {
        return Minecraft.getInstance().font.getSplitter().splitLines(this.text, width - 2 * VOptionList.NAME_X, Style.EMPTY)
                .stream().map(l -> l.getString()).toList();
    }

    @Override
    public int height(int width) {
        return this.lines(width).size() * LINE;
    }

    @Override
    public void render(int x, int y, int width, double mouseX, double mouseY) {
        int ly = y + 1;
        for (String line : this.lines(width)) {
            GuiRenderer.drawString(Minecraft.getInstance().font, Component.literal(line), x + VOptionList.NAME_X, ly, VTheme.WARN);
            ly += LINE;
        }
    }

    @Override
    public boolean mouseClicked(int x, int y, int width, double mouseX, double mouseY, int button) {
        return false;
    }

    @Override
    public List<Component> tooltip(int x, int y, int width, double mouseX, double mouseY) {
        return null;
    }
}
