package net.vulkanmod.config.gui.widget;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.narration.NarratableEntry;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;
import net.vulkanmod.config.gui.render.GuiRenderer;
import net.vulkanmod.config.option.Option;
import net.vulkanmod.config.option.PerformanceImpact;
import net.vulkanmod.vulkan.util.ColorUtil;
import org.jetbrains.annotations.NotNull;

public abstract class OptionWidget<O extends Option<?>> extends VAbstractWidget implements NarratableEntry {
    public int controlX;
    public int controlWidth;
    private final Component name;
    protected Component displayedValue;

    protected boolean controlHovered;

    final O option;

    /**
     * 2026-11-29 (the user: Reset to Defaults "성능 프리셋 왼쪽 화살표 바로 왼쪽에"): a small button inside the row, just left of the
     * control; null when the row has none. inlineKey names it for VisualsOptionScreenPilot (vm press).
     */
    private Component inlineLabel;
    private Runnable inlineAction;
    private String inlineKey;
    private boolean inlineHovered;

    public OptionWidget(O option, Component name) {
        this.option = option;
        this.name = name;
        this.displayedValue = Component.literal("N/A");
    }

    @Override
    public void setDimensions(int x, int y, int width, int height) {
        super.setDimensions(x, y, width, height);

        this.controlWidth = Math.min((int) (width * 0.5f) - 8, 120);
        this.controlX = this.x + this.width - this.controlWidth - 8;
    }

    /** Puts a small button labelled label left of the control, running action when clicked. */
    public void setInlineButton(String key, Component label, Runnable action) {
        this.inlineKey = key;
        this.inlineLabel = label;
        this.inlineAction = action;
    }

    /** The inline button's key, or null. */
    public String inlineKey() {
        return this.inlineKey;
    }

    /** Runs the inline button's action, as a click on it does. */
    public void pressInline() {
        if (this.inlineAction != null) this.inlineAction.run();
    }

    private static final int INLINE_GAP = 6, INLINE_PADDING = 6, INLINE_INSET = 3;

    private int inlineWidth() {
        return Minecraft.getInstance().font.width(this.inlineLabel) + 2 * INLINE_PADDING;
    }

    private int inlineX() {
        return this.controlX - INLINE_GAP - this.inlineWidth();
    }

    private boolean overInline(double mouseX, double mouseY) {
        if (this.inlineLabel == null) return false;
        int x0 = this.inlineX();
        return mouseX >= x0 && mouseX < x0 + this.inlineWidth() && mouseY >= this.y + INLINE_INSET && mouseY < this.y + this.height - INLINE_INSET;
    }

    public void render(double mouseX, double mouseY) {
        if (!this.visible) {
            return;
        }

        this.updateDisplayedValue();
        this.inlineHovered = this.active && this.overInline(mouseX, mouseY);

        this.controlHovered = mouseX >= this.controlX && mouseY >= this.y && mouseX < this.controlX + this.controlWidth && mouseY < this.y + this.height;
        this.renderWidget(mouseX, mouseY);
    }

    public void renderWidget(double mouseX, double mouseY) {
        Minecraft minecraftClient = Minecraft.getInstance();

        int xPadding = 0;
        int yPadding = 0;

        int color = ColorUtil.ARGB.pack(0.0f, 0.0f, 0.0f, 0.45f);
        GuiRenderer.fill(this.x - xPadding, this.y - yPadding, this.x + this.width + xPadding, this.y + this.height + yPadding, color);

        this.renderHovering(0, 0);

        color = this.active ? 0xFFFFFFFF : 0xFFA0A0A0;

        Font textRenderer = minecraftClient.font;
        Component nameComp = this.getName();

        if (this.option.isChanged()) {
            nameComp = nameComp.copy().withStyle(style -> style.withItalic(true));
        }

        GuiRenderer.drawString(
                textRenderer,
                nameComp.getVisualOrderText(),
                this.x + 8,
                this.y + (this.height - 8) / 2,
                color
        );


        this.renderInline();
        this.renderControls(mouseX, mouseY);
    }

    private void renderInline() {
        if (this.inlineLabel == null) return;
        int x0 = this.inlineX(), y0 = this.y + INLINE_INSET, x1 = x0 + this.inlineWidth(), y1 = this.y + this.height - INLINE_INSET;
        int fill = this.inlineHovered ? ColorUtil.ARGB.pack(1.0f, 1.0f, 1.0f, 0.18f) : ColorUtil.ARGB.pack(0.0f, 0.0f, 0.0f, 0.35f);
        GuiRenderer.fill(x0, y0, x1, y1, fill);
        GuiRenderer.renderBorder(x0, y0, x1, y1, 1, this.active ? 0xFFB0B0B0 : 0xFF606060);
        Font font = Minecraft.getInstance().font;
        GuiRenderer.drawString(font, this.inlineLabel.getVisualOrderText(), x0 + INLINE_PADDING, this.y + (this.height - 8) / 2,
                this.active ? 0xFFFFFFFF : 0xFFA0A0A0);
    }

    protected abstract void renderControls(double mouseX, double mouseY);

    public abstract void onClick(double mouseX, double mouseY);

    public abstract void onRelease(double mouseX, double mouseY);

    protected abstract void onDrag(double mouseX, double mouseY, double deltaX, double deltaY);

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double deltaX, double deltaY) {
        if (this.isValidClickButton(button)) {
            this.onDrag(mouseX, mouseY, deltaX, deltaY);
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (!this.active || !this.visible) {
            return false;
        }

        if (this.isValidClickButton(button) && this.overInline(mouseX, mouseY)) {
            this.playDownSound(Minecraft.getInstance().getSoundManager());
            this.inlineAction.run();
            return true;
        }

        if (this.isValidClickButton(button) && this.clicked(mouseX, mouseY)) {
            this.playDownSound(Minecraft.getInstance().getSoundManager());
            this.onClick(mouseX, mouseY);
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (this.isValidClickButton(button)) {
            this.onRelease(mouseX, mouseY);
            return true;
        }
        return false;
    }

    @Override
    public boolean isMouseOver(double mouseX, double mouseY) {
        return this.active && this.visible && mouseX >= (double)this.x && mouseY >= (double)this.y && mouseX < (double)(this.x + this.width) && mouseY < (double)(this.y + this.height);
    }

    @Override
    public void setFocused(boolean bl) {
        this.focused = bl;
    }

    @Override
    public boolean isFocused() {
        return this.focused;
    }

    protected boolean clicked(double mouseX, double mouseY) {
        return this.active && this.visible && mouseX >= (double)this.controlX && mouseY >= (double)this.y && mouseX < (double)(this.x + this.width) && mouseY < (double)(this.y + this.height);
    }

    public Component getName() {
        return this.name;
    }

    public Component getDisplayedValue() {
        return this.displayedValue;
    }

    protected void updateDisplayedValue() {
        this.displayedValue = this.option.getDisplayedValue();
    }

    public Component getTooltip() {
        return this.option.getTooltip();
    }

    public PerformanceImpact getImpact() {
        return this.option.getImpact();
    }

    @Override
    public @NotNull NarrationPriority narrationPriority() {
        if (this.focused) {
            return NarrationPriority.FOCUSED;
        }
        if (this.hovered) {
            return NarrationPriority.HOVERED;
        }
        return NarrationPriority.NONE;
    }

    @Override
    public final void updateNarration(NarrationElementOutput narrationElementOutput) {
    }

}
