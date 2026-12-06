package net.vulkanmod.config.gui.widget;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.vulkanmod.config.gui.render.GuiRenderer;
import net.vulkanmod.config.option.RangeOption;
import net.vulkanmod.config.gui.util.VTheme;
import org.lwjgl.glfw.GLFW;

public class RangeOptionWidget extends OptionWidget<RangeOption> {
    private boolean focused;

    public RangeOptionWidget(RangeOption option, Component name) {
        super(option, name);
        this.setValue(option.getScaledValue());
    }

    /** The gap between the value's text and the rail under it. */
    private static final int VALUE_GAP = 3;

    /**
     * 2026-12-06 (the dashboard's design): the value right-aligned over a rail, filled in the accent up to the value, with a square handle
     * there while the mouse is over it.
     */
    @Override
    protected void renderControls(double mouseX, double mouseY) {
        float scaledValue = this.option.getScaledNewValue();
        int x0 = this.controlX + 4, x1 = this.controlX + this.controlWidth - 4;
        int valueX = x0 + Math.round(scaledValue * (x1 - x0));
        //2026-12-06 (the user: "호버할 때 프로그래스 바와 퍼센트 부분의 상하 여백이 부족해보여. 둘 사이 간격을 좁혀봐줘"): the value and the rail
        // close together (VALUE_GAP) as one group in the row's middle, with room above and below inside the row's hover box
        int groupTop = this.y + (this.height - (8 + VALUE_GAP + 2)) / 2;
        int railY = groupTop + 8 + VALUE_GAP;
        boolean hot = this.controlHovered && this.active || this.isFocused();

        GuiRenderer.fill(x0, railY, x1, railY + 2, VTheme.TRACK);
        GuiRenderer.fill(x0, railY, valueX, railY + 2, this.active ? (hot ? VTheme.CONTROL_HOVER : VTheme.CONTROL) : VTheme.FG_DISABLED);
        if (hot) {
            GuiRenderer.fill(valueX - 2, railY - 3, valueX + 2, railY + 5, VTheme.KNOB);
            GuiRenderer.fill(valueX - 2, railY + 4, valueX + 2, railY + 5, 0x40000000);
        }

        int color = this.active ? VTheme.FG : VTheme.FG_DISABLED;
        Font font = Minecraft.getInstance().font;
        var text = this.getDisplayedValue();
        GuiRenderer.drawString(font, text.getVisualOrderText(), x1 - font.width(text), groupTop, color);
    }

    @Override
    public void onClick(double mouseX, double mouseY) {
        this.setValueFromMouse(mouseX);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        boolean isLeft = keyCode == GLFW.GLFW_KEY_LEFT;
        boolean isRight = keyCode == GLFW.GLFW_KEY_RIGHT;

        if (isLeft || isRight) {
            float direction = isLeft ? -1.0f : 1.0f;
            double currentValue = this.option.getScaledValue();
            this.setValue(currentValue + (double) (direction / (float) (this.width - 8)));
        }

        return false;
    }

    @Override
    public void setFocused(boolean bl) {
        this.focused = bl;
    }

    @Override
    public boolean isFocused() {
        return this.focused;
    }

    private void setValueFromMouse(double mouseX) {
        this.setValue((mouseX - (double) (this.controlX + 4)) / (double) ((this.controlWidth) - 8));
    }

    private void setValue(double value) {
        double currentValue = this.option.getScaledValue();
        value = Mth.clamp(value, 0.0, 1.0);
        if (currentValue != value) {
            this.applyNewValue((float) value);
        }
        this.updateDisplayedValue();
    }

    @Override
    protected void onDrag(double mouseX, double mouseY, double deltaX, double deltaY) {
        this.setValueFromMouse(mouseX);
    }

    private void applyNewValue(float value) {
        option.setNewValueFromScaledFloat(value);
    }

    @Override
    public void playDownSound(SoundManager soundManager) {
    }

    @Override
    public void onRelease(double mouseX, double mouseY) {
        if (this.controlHovered) {
            super.playDownSound(Minecraft.getInstance().getSoundManager());
        }
    }
}
