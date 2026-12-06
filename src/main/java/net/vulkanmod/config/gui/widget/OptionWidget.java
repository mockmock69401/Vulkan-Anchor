package net.vulkanmod.config.gui.widget;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.narration.NarratableEntry;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;
import net.vulkanmod.config.gui.render.GuiRenderer;
import net.vulkanmod.config.gui.util.VTheme;
import net.vulkanmod.config.option.Option;
import net.vulkanmod.config.option.PerformanceImpact;
import org.jetbrains.annotations.NotNull;

public abstract class OptionWidget<O extends Option<?>> extends VAbstractWidget implements NarratableEntry {
    public int controlX;
    public int controlWidth;
    private final Component name;
    protected Component displayedValue;

    protected boolean controlHovered;
    /** 2026-12-06: room left of the name (a led fold's header draws its chevron there, VOptionList). */
    public int nameIndent;
    /**
     * 2026-12-06 (the user: "하위항목들 중 이름이 중복되는 항목 (예: 안개 > 안개 높이)을 빼줘"): the name the row shows under a heading that
     * already says what it is about (Fog > Height), or null for its own name.
     */
    private Component shortName;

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

    /**
     * 2026-12-06 (the user: "우측 레인지 바와 텍스트(설정 4개) 시작점, 토글 버튼의 시작점이 안 맞아"): every row's control ends this far in from the
     * row's right edge: a slider's rail and value, a choice's right arrow, a switch's outline and an accordion's count.
     */
    public static final int END_INSET = 12;

    /** The x every control on this row ends at (END_INSET). */
    protected int controlEnd() {
        return this.x + this.width - END_INSET;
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
        this.renderRowHover();

        int color = this.active ? VTheme.FG : VTheme.FG_DISABLED;

        Font textRenderer = minecraftClient.font;
        Component nameComp = this.shownName();

        GuiRenderer.drawString(
                textRenderer,
                nameComp.getVisualOrderText(),
                this.x + 8 + this.nameIndent,
                this.y + (this.height - 8) / 2,
                color
        );
        //2026-12-06 (the user: "변경사항에 기울임 글꼴을 적용하지 말고 ... 이름 뒤 작은 점으로 만들어줘"): a setting changed and not yet applied
        // has a small dot after its name, in the colour of the footer's "changes not applied" mark (as a closed accordion's head)
        if (this.option.isChanged()) {
            int nx = this.x + 8 + this.nameIndent + textRenderer.width(nameComp) + 4;
            GuiRenderer.fill(nx, this.y + this.height / 2 - 1, nx + 3, this.y + this.height / 2 + 2, VTheme.WARN);
        }


        this.renderInline();
        this.renderControls(mouseX, mouseY);
    }

    /** 2026-12-06 (the user: "호버할 때 제외하곤 카드(상자형태) 사용은 자제"): the mouse over the row gives it a light box. 2026-12-06 (the user:
     * "버튼 왼쪽 라인은 빼줘"): no accent line at its left. */
    protected void renderRowHover() {
        float hover = this.active && this.visible ? this.getHoverMultiplier(150) : 0;
        if (hover > 0) {
            GuiRenderer.fill(this.x, this.y + 1, this.x + this.width, this.y + this.height, VTheme.alpha(VTheme.HOVER, hover));
            GuiRenderer.renderBorder(this.x, this.y + 1, this.x + this.width, this.y + this.height, 1, VTheme.alpha(VTheme.BORDER_LINE, hover));
        }
    }

    private void renderInline() {
        if (this.inlineLabel == null) return;
        int x0 = this.inlineX(), y0 = this.y + INLINE_INSET, x1 = x0 + this.inlineWidth(), y1 = this.y + this.height - INLINE_INSET;
        //a text button: muted, boxed only under the mouse
        if (this.inlineHovered) {
            GuiRenderer.fill(x0, y0, x1, y1, VTheme.SELECTED);
            GuiRenderer.renderBorder(x0, y0, x1, y1, 1, VTheme.FG_MUTED);
        }
        Font font = Minecraft.getInstance().font;
        GuiRenderer.drawString(font, this.inlineLabel.getVisualOrderText(), x0 + INLINE_PADDING, this.y + (this.height - 8) / 2,
                !this.active ? VTheme.FG_DISABLED : this.inlineHovered ? VTheme.FG : VTheme.FG_MUTED);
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

    public void setShortName(Component shortName) {
        this.shortName = shortName;
    }

    /** The name the row shows: its short name under its heading, else its name. */
    public Component shownName() {
        return this.shortName != null ? this.shortName : this.getName();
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
