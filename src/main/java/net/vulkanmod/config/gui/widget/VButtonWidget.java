package net.vulkanmod.config.gui.widget;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.ComponentPath;
import net.minecraft.client.gui.navigation.FocusNavigationEvent;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;
import net.vulkanmod.config.gui.render.GuiRenderer;
import net.vulkanmod.config.gui.util.VTheme;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

import java.util.function.Consumer;

public class VButtonWidget extends VAbstractWidget {
    boolean selected = false;
    Consumer<VButtonWidget> onPress;

    float alpha = 1.0f;

    public VButtonWidget(int x, int y, int width, int height, Component message, Consumer<VButtonWidget> onPress) {
        this.setPosition(x, y, width, height);

        this.message = message;
        this.onPress = onPress;
    }

    /**
     * 2026-12-06 (the dashboard's design): NAV, a sidebar item (the selected one a lighter band with the accent at its left, as Claude's
     * settings); SECONDARY, a button with an edge; PRIMARY, the accent button (Apply).
     */
    public enum Style {NAV, SECONDARY, PRIMARY}

    private Style style = Style.SECONDARY;

    public VButtonWidget setStyle(Style style) {
        this.style = style;
        return this;
    }

    public void renderWidget(double mouseX, double mouseY) {
        if (!this.isVisible()) return;

        int x1 = this.x + this.width, y1 = this.y + this.height;
        float hover = this.isActive() ? this.getHoverMultiplier(150) : 0;
        int textColor = this.isActive() ? VTheme.FG : VTheme.FG_DISABLED;
        switch (this.style) {
            case NAV -> {
                if (this.selected) {
                    GuiRenderer.fill(this.x, this.y, x1, y1, VTheme.SELECTED);
                } else if (hover > 0) {
                    GuiRenderer.fill(this.x, this.y, x1, y1, VTheme.alpha(VTheme.HOVER, hover));
                }
                if (!this.selected && this.isActive()) textColor = VTheme.mix(VTheme.FG_MUTED, VTheme.FG, hover);
            }
            case SECONDARY -> {
                GuiRenderer.fill(this.x, this.y, x1, y1, VTheme.mix(VTheme.GROUND_DEEP, VTheme.SELECTED, hover));
                GuiRenderer.renderBorder(this.x, this.y, x1, y1, 1, VTheme.mix(VTheme.BORDER_LINE, VTheme.FG_MUTED, hover));
                GuiRenderer.fill(this.x + 1, this.y + 1, x1 - 1, this.y + 2, VTheme.FRAME_HIGHLIGHT);
            }
            case PRIMARY -> {
                //2026-12-06 (the user: "적용버튼의 색상을 전부 없애줘"): grey, a step lighter than a secondary button and with a lighter edge
                int fill = this.isActive() ? VTheme.mix(VTheme.SELECTED, 0xFF4A4843, hover) : VTheme.GROUND_DEEP;
                GuiRenderer.fill(this.x, this.y, x1, y1, fill);
                GuiRenderer.renderBorder(this.x, this.y, x1, y1, 1, this.isActive() ? VTheme.mix(VTheme.FG_DISABLED, VTheme.FG_MUTED, hover) : VTheme.BORDER_LINE);
                GuiRenderer.fill(this.x + 1, this.y + 1, x1 - 1, this.y + 2, VTheme.FRAME_HIGHLIGHT);
                if (!this.isActive()) textColor = VTheme.FG_DISABLED;
            }
        }

        //keyboard focus: an accent edge
        if (this.focused) GuiRenderer.renderBorder(this.x, this.y, x1, y1, 1, VTheme.FG);

        if (this.centeredText) {
            GuiRenderer.drawCenteredString(
                    Minecraft.getInstance().font,
                    this.message,
                    this.x + this.width / 2, (this.y + this.height / 2) - 4,
                    textColor);
        }
        else {
            GuiRenderer.drawString(Minecraft.getInstance().font,
                                   this.message,
                                   this.x + this.margin, (this.y + this.height / 2) - 4,
                                   textColor);
        }

    }

    public void onClick(double mX, double mY) {
        this.onPress.accept(this);
    }

    public void setSelected(boolean selected) {
        this.selected = selected;
    }

    public boolean isVisible() {
        return visible;
    }

    @Override
    public boolean isActive() {
        return active;
    }

    public void setActive(boolean active) {
        this.active = active;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (!this.active || !this.visible) {
            return false;
        }
        if (keyCode == GLFW.GLFW_KEY_ENTER
                || keyCode == GLFW.GLFW_KEY_KP_ENTER
                || keyCode == GLFW.GLFW_KEY_SPACE) {
            this.playDownSound(Minecraft.getInstance().getSoundManager());
            this.onPress.accept(this);
            return true;
        }
        return false;
    }

    @Override
    public void setFocused(boolean focused) {
        this.focused = focused;
    }

    @Override
    public boolean isFocused() {
        return this.focused;
    }

    @Override
    public NarrationPriority narrationPriority() {
        if (!this.visible) {
            return NarrationPriority.NONE;
        }
        if (this.focused) {
            return NarrationPriority.FOCUSED;
        }
        if (this.hovered) {
            return NarrationPriority.HOVERED;
        }
        return NarrationPriority.NONE;
    }

    @Override
    public void updateNarration(NarrationElementOutput output) {
        if (!this.visible) {
            return;
        }
        output.add(NarratedElementType.TITLE, this.message);
        if (!this.active) {
            output.add(NarratedElementType.USAGE,
                    Component.translatable("vulkanmod.options.narration.disabled"));
        } else if (this.focused) {
            output.add(NarratedElementType.USAGE,
                    Component.translatable("narration.button.usage.focused"));
        } else if (this.hovered) {
            output.add(NarratedElementType.USAGE,
                    Component.translatable("narration.button.usage.hovered"));
        }
    }

    @Override
    public @Nullable ComponentPath nextFocusPath(FocusNavigationEvent event) {
        if (!this.active || !this.visible)
            return null;
        return ComponentPath.leaf(this);
    }

    @Override
    public ScreenRectangle getRectangle() {
        return new ScreenRectangle(this.x, this.y, this.width, this.height);
    }

}
