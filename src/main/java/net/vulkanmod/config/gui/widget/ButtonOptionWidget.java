package net.vulkanmod.config.gui.widget;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.vulkanmod.config.gui.render.GuiRenderer;
import net.vulkanmod.config.option.ButtonOption;
import net.vulkanmod.config.gui.util.VTheme;

/** A ButtonOption's row: one button across the row, the option's name centred on it; a click anywhere on it presses. */
public class ButtonOptionWidget extends OptionWidget<ButtonOption> {

    public ButtonOptionWidget(ButtonOption option, Component name) {
        super(option, name);
    }

    /**
     * 2026-12-06 (the user: "호버할 때 제외하곤 카드(상자형태) 사용은 자제"): a row like the others, its name at the left and a chevron at its
     * right (it opens or does something), boxed only under the mouse.
     */
    @Override
    public void renderWidget(double mouseX, double mouseY) {
        this.renderRowHover();
        this.renderControls(mouseX, mouseY);
    }

    @Override
    protected void renderControls(double mouseX, double mouseY) {
        int color = this.active ? VTheme.FG : VTheme.FG_DISABLED;
        int ty = this.y + (this.height - 8) / 2;
        GuiRenderer.drawString(Minecraft.getInstance().font, this.getName(), this.x + 8, ty, color);
        boolean over = this.active && this.hovered;
        GuiRenderer.chevron(this.x + this.width - 14, ty + 1, false, over ? VTheme.FG : VTheme.FG_MUTED);
    }

    @Override
    protected boolean clicked(double mouseX, double mouseY) {
        return this.active && this.visible && mouseX >= this.x && mouseY >= this.y && mouseX < this.x + this.width && mouseY < this.y + this.height;
    }

    @Override
    public void onClick(double mouseX, double mouseY) {
        this.option.press();
    }

    @Override
    public void onRelease(double mouseX, double mouseY) {
    }

    @Override
    protected void onDrag(double mouseX, double mouseY, double deltaX, double deltaY) {
    }
}
