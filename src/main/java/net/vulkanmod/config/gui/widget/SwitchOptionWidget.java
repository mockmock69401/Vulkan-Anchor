package net.vulkanmod.config.gui.widget;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.Component;
import net.vulkanmod.config.gui.render.GuiRenderer;
import net.vulkanmod.config.option.SwitchOption;
import net.vulkanmod.config.gui.util.VTheme;

public class SwitchOptionWidget extends OptionWidget<SwitchOption> {
    private boolean focused;

    public SwitchOptionWidget(SwitchOption option, Component name) {
        super(option, name);
        updateDisplayedValue();
    }

    /** 2026-12-06 (the dashboard's design): a pixel toggle at the control's right, its knob right and the track light grey when on. */
    private static final int TRACK_W = 22, TRACK_H = 10;

    @Override
    protected void renderControls(double mouseX, double mouseY) {
        boolean on = this.option.getNewValue();
        //its outline (one pixel outside the track) ends at controlEnd
        int x1 = this.controlEnd() - 1, x0 = x1 - TRACK_W;
        int y0 = this.y + (this.height - TRACK_H) / 2, y1 = y0 + TRACK_H;
        int track = on ? (this.active ? (this.controlHovered ? VTheme.CONTROL_HOVER : VTheme.CONTROL) : VTheme.FG_DISABLED)
                : (this.active && this.controlHovered ? VTheme.FG_DISABLED : VTheme.TRACK);
        GuiRenderer.fill(x0, y0, x1, y1, track);
        GuiRenderer.renderBorder(x0 - 1, y0 - 1, x1 + 1, y1 + 1, 1, 0x66000000);
        int knobX = on ? x1 - 9 : x0 + 1;
        GuiRenderer.fill(knobX, y0 + 1, knobX + 8, y1 - 1, !this.active ? VTheme.FG_MUTED : on ? VTheme.GROUND_DEEP : VTheme.KNOB);
        //the knob's shade: Minecraft's pixel bevel
        GuiRenderer.fill(knobX, y1 - 2, knobX + 8, y1 - 1, 0x40000000);

        Font font = Minecraft.getInstance().font;
        Component text = this.getDisplayedValue();
        int color = !this.active ? VTheme.FG_DISABLED : on ? VTheme.FG : VTheme.FG_MUTED;
        GuiRenderer.drawString(font, text, x0 - 6 - font.width(text), this.y + (this.height - 8) / 2, color);
    }

    public void onClick(double mouseX, double mouseY) {
        this.option.setNewValue(!this.option.getNewValue());
        updateDisplayedValue();
    }

    @Override
    public void onRelease(double mouseX, double mouseY) {

    }

    @Override
    protected void onDrag(double mouseX, double mouseY, double deltaX, double deltaY) {

    }

    protected void updateDisplayedValue() {
        this.displayedValue = option.getNewValue()
                ? Component.translatable("options.on")
                : Component.translatable("options.off");
    }

    @Override
    public void setFocused(boolean bl) {
        this.focused = bl;
    }

    @Override
    public boolean isFocused() {
        return this.focused;
    }

}
