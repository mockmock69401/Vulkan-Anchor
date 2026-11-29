package net.vulkanmod.config.gui;

import com.mojang.blaze3d.systems.RenderSystem;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.vulkanmod.config.gui.render.GuiRenderer;
import net.vulkanmod.config.gui.page.SettingsPageListener;
import net.vulkanmod.config.gui.widget.OptionWidget;
import net.vulkanmod.config.gui.widget.VAbstractWidget;
import net.vulkanmod.config.option.Option;
import net.vulkanmod.vulkan.util.ColorUtil;
import org.jetbrains.annotations.Nullable;

import java.util.List;

public class VOptionList extends GuiElement implements SettingsPageListener {
    private final List<Entry> children = new ObjectArrayList<>();
    boolean scrolling = false;
    float scrollAmount = 0.0f;
    int itemWidth;
    int totalItemHeight;
    int itemHeight;
    int itemMargin;
    int listLength = 0;
    Entry focused;

    public VOptionList(int x, int y, int width, int height, int itemHeight) {
        this.setPosition(x, y, width, height);

        this.width = width;
        this.height = height;

        this.itemWidth = this.width - 7;
        this.itemHeight = itemHeight;
        this.itemMargin = 3;
        this.totalItemHeight = this.itemHeight + this.itemMargin;
    }

    @SuppressWarnings("unused")
    public void addButton(OptionWidget<?> widget) {
        this.addEntry(new Entry(widget, widget.x, widget.width, this.itemMargin));
    }

    public void addAll(OptionBlock[] blocks) {
        for (OptionBlock block : blocks) {
            int x0 = this.x;
            int width = this.itemWidth;
            int height = this.itemHeight;

            String title = block.title();
            if (title != null && !title.isEmpty()) {
                this.addEntry(Entry.text(Kind.TITLE, title, 10, 0xFFFFFFFF));
            }

            var options = block.options();
            String[] subtitles = block.subtitles();
            for (int i = 0; i < options.length; i++) {
                if (subtitles != null && i < subtitles.length && subtitles[i] != null) {
                    this.addEntry(Entry.text(Kind.SUBTITLE, subtitles[i], i == 0 ? 2 : 8, SUBTITLE_COLOUR));
                }
                OptionWidget<?> widget = options[i].getWidget();
                widget.setDimensions(x0, 0, width, height);
                this.addEntry(new Entry(widget, x0, width, this.itemMargin));
            }

            String note = block.note();
            if (note != null && !note.isEmpty()) {
                var font = Minecraft.getInstance().font;
                for (var line : font.getSplitter().splitLines(note, width - 16, net.minecraft.network.chat.Style.EMPTY)) {
                    this.addEntry(Entry.text(Kind.NOTE, line.getString(), 2, NOTE_COLOUR));
                }
            }

            this.addEntry(Entry.text(Kind.SPACER, null, 10, 0));
        }
    }

    private void addEntry(Entry entry) {
        this.children.add(entry);
        this.listLength += entry.getTotalHeight();
    }

    @SuppressWarnings("unused")
    public void clearEntries() {
        this.listLength = 0;
        this.children.clear();
    }

    protected void updateScrollingState(double mouseX, int button) {
        this.scrolling = button == 0 && mouseX >= (double) this.getScrollbarPosition() && mouseX < (double) (this.getScrollbarPosition() + 6);
    }

    protected float getScrollAmount() {
        return scrollAmount;
    }

    public void setScrollAmount(double d) {
        this.scrollAmount = (float) Mth.clamp(d, 0.0, this.getMaxScroll());
    }

    private int getItemCount() {
        return this.children.size();
    }

    GuiEventListener getFocused() {
        return focused;
    }

    void setFocused(Entry focussed) {
        this.focused = focussed;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        this.updateScrollingState(mouseX, button);
        if (this.isMouseOver(mouseX, mouseY)) {
            Entry entry = this.getEntryAtPos(mouseX, mouseY);
            if (entry != null && entry.mouseClicked(mouseX, mouseY, button)) {
                setFocused(entry);
                entry.setFocused(true);
                return true;
            }

            return button == 0;
        }

        return false;
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (this.isValidClickButton(button)) {
            Entry entry = this.getEntryAtPos(mouseX, mouseY);
            if (entry != null) {
                if (entry.mouseReleased(mouseX, mouseY, button)) {
                    entry.setFocused(false);
                    setFocused(null);
                    return true;
                }
            }
        }
        return false;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double deltaX, double deltaY) {
        if (button != 0) {
            return false;
        }

        if (this.getFocused() != null) {
            return this.getFocused().mouseDragged(mouseX, mouseY, button, deltaX, deltaY);
        }

        if (!this.scrolling) {
            return false;
        }

        double maxScroll = this.getMaxScroll();
        if (mouseY < this.y) {
            this.setScrollAmount(0.0);
        } else if (mouseY > this.getBottom()) {
            this.setScrollAmount(maxScroll);
        } else if (maxScroll > 0.0) {
            double barHeight = (double) this.height * this.height / this.getTotalLength();
            double scrollFactor = Math.max(1.0, maxScroll / (this.height - barHeight));
            this.setScrollAmount(this.getScrollAmount() + deltaY * scrollFactor);
        }

        return true;
    }

    public boolean mouseScrolled(double mouseX, double mouseY, double xScroll, double yScroll) {
        this.setScrollAmount(this.getScrollAmount() - yScroll * (double) this.totalItemHeight / 2.0);
        return true;
    }

    public int getMaxScroll() {
        return Math.max(0, this.getTotalLength() - (this.height));
    }

    protected int getTotalLength() {
        return this.listLength;
    }

    public int getBottom() {
        return this.y + this.height;
    }

    @Nullable
    protected VOptionList.Entry getEntryAtPos(double x, double y) {
        int x0 = this.x;

        if (x > this.getScrollbarPosition() || x < (double) x0)
            return null;

        for (var entry : this.children) {
            VAbstractWidget widget = entry.widget;
            if (widget != null && y >= widget.y && y <= widget.y + widget.height) {
                return entry;
            }
        }
        return null;
    }

    @Override
    public void updateState(double mX, double mY) {
        if (this.focused != null)
            return;

        super.updateState(mX, mY);
    }

    public void renderWidget(int mouseX, int mouseY) {
        GuiRenderer.enableScissor(x, y, x + width, y + height);

        this.renderList(mouseX, mouseY);
        GuiRenderer.disableScissor();


        int maxScroll = this.getMaxScroll();
        if (maxScroll > 0) {
            RenderSystem.enableBlend();

            int height = this.getHeight();
            int totalLength = this.getTotalLength();
            int barHeight = (int) ((float) (height * height) / totalLength);
            barHeight = Mth.clamp(barHeight, 32, height - 8);

            int scrollAmount = (int) this.getScrollAmount();
            int barY = scrollAmount * (height - barHeight) / maxScroll + this.getY();
            barY = Math.max(barY, this.getY());

            int scrollbarPosition = this.getScrollbarPosition();
            int thickness = 3;

            int backgroundColor = ColorUtil.ARGB.pack(0.8f, 0.8f, 0.8f, 0.2f);
            GuiRenderer.fill(scrollbarPosition, this.getY(), scrollbarPosition + thickness, this.getY() + height, backgroundColor);

            int barColor = ColorUtil.ARGB.pack(0.3f, 0.0f, 0.0f, 0.6f);
            GuiRenderer.fill(scrollbarPosition, barY, scrollbarPosition + thickness, barY + barHeight, barColor);
        }
    }

    protected int getScrollbarPosition() {
        return this.x + this.width;
    }

    public VAbstractWidget getHoveredWidget(double mouseX, double mouseY) {
        if (this.focused != null)
            return focused.widget;

        if (!this.isMouseOver(mouseX, mouseY))
            return null;

        for (VOptionList.Entry entry : this.children) {
            var widget = entry.widget;

            if (widget == null || !widget.isMouseOver(mouseX, mouseY))
                continue;
            return widget;
        }
        return null;
    }

    protected void renderList(int mouseX, int mouseY) {
        int itemCount = this.getItemCount();

        int rowTop = this.y - (int) this.getScrollAmount();
        for (int j = 0; j < itemCount; ++j) {
            VOptionList.Entry entry = this.getEntry(j);

            if (rowTop + entry.getTotalHeight() >= this.y && rowTop <= (this.y + this.height)) {
                boolean updateState = this.focused == null;
                entry.render(rowTop, mouseX, mouseY, updateState, this.x, this.itemWidth);
            } else if (entry.widget != null) {
                //2026-11-29: an option scrolled out of view still moves with the list, so the mouse (a hover, a click) cannot
                // find it where it was last drawn
                entry.widget.y = rowTop;
            }

            rowTop += entry.getTotalHeight();
        }
    }

    private Entry getEntry(int j) {
        return this.children.get(j);
    }

    protected boolean isValidClickButton(int i) {
        return i == 0;
    }

    /** A block's note under its options: a warning colour. */
    private static final int NOTE_COLOUR = 0xFFFFC870;
    /** 2026-11-29: a subtitle's text (grey, under the white titles), and the hairline under a block's title. */
    private static final int SUBTITLE_COLOUR = 0xFFAAAAAA;
    private static final int TITLE_RULE = 0x55FFFFFF;

    /** What a row of the list is: an option, a block's title, a subtitle in a block, a line of a block's note, or a gap. */
    enum Kind {WIDGET, TITLE, SUBTITLE, NOTE, SPACER}

    protected static class Entry implements GuiEventListener {
        final Kind kind;
        final VAbstractWidget widget;
        /** An option's x and width in the list (an option under a subtitle is indented). */
        final int widgetX, widgetWidth;
        /** The space above a text row, or below an option. */
        final int margin;
        final String text;
        final int textColour;

        private Entry(OptionWidget<?> widget, int widgetX, int widgetWidth, int margin) {
            this(Kind.WIDGET, widget, widgetX, widgetWidth, margin, null, 0);
        }

        private Entry(Kind kind, VAbstractWidget widget, int widgetX, int widgetWidth, int margin, String text, int textColour) {
            this.kind = kind;
            this.widget = widget;
            this.widgetX = widgetX;
            this.widgetWidth = widgetWidth;
            this.margin = margin;
            this.text = text;
            this.textColour = textColour;
        }

        static Entry text(Kind kind, String text, int margin, int colour) {
            return new Entry(kind, null, 0, 0, margin, text, colour);
        }

        public void render(int y, int mouseX, int mouseY, boolean updateState, int listX, int listWidth) {
            var font = Minecraft.getInstance().font;
            switch (this.kind) {
                case TITLE -> {
                    //a block's title: bold, a hairline across the list under it
                    int textY = y + this.margin;
                    GuiRenderer.drawString(font, Component.literal(this.text).withStyle(net.minecraft.ChatFormatting.BOLD), listX + 2, textY, this.textColour);
                    int ruleY = textY + font.lineHeight + 2;
                    GuiRenderer.fill(listX + 2, ruleY, listX + listWidth, ruleY + 1, TITLE_RULE);
                    return;
                }
                case SUBTITLE -> {
                    //a subtitle: its name in grey, aligned with the options' names
                    GuiRenderer.drawString(font, Component.literal(this.text), listX + 8, y + this.margin, this.textColour);
                    return;
                }
                case NOTE -> {
                    GuiRenderer.drawString(font, Component.literal(this.text), listX + 8, y + this.margin, this.textColour);
                    return;
                }
                case SPACER -> {
                    return;
                }
                default -> {
                }
            }

            //an option: back in its own place if another list (the search results) moved it
            if (widget.x != this.widgetX || widget.width != this.widgetWidth) {
                ((OptionWidget<?>) widget).setDimensions(this.widgetX, y, this.widgetWidth, widget.height);
            }
            widget.y = y;

            if (updateState)
                widget.updateState(mouseX, mouseY);

            widget.render(mouseX, mouseY);
        }

        public int getTotalHeight() {
            var font = Minecraft.getInstance().font;
            return switch (this.kind) {
                case TITLE -> this.margin + font.lineHeight + 8;
                case SUBTITLE -> this.margin + font.lineHeight + 4;
                case NOTE -> this.margin + font.lineHeight;
                case SPACER -> this.margin;
                case WIDGET -> widget.height + this.margin;
            };
        }

        @Override
        public boolean mouseClicked(double mouseX, double mouseY, int button) {
            if (widget == null) return false;
            return widget.mouseClicked(mouseX, mouseY, button);
        }

        @Override
        public boolean mouseReleased(double mouseX, double mouseY, int button) {
            if (widget == null) return false;
            return widget.mouseReleased(mouseX, mouseY, button);
        }

        @Override
        public boolean mouseDragged(double mouseX, double mouseY, int button, double deltaX, double deltaY) {
            if (widget == null) return false;
            return widget.mouseDragged(mouseX, mouseY, button, deltaX, deltaY);
        }

        @Override
        public boolean isFocused() {
            return false;
        }

        @Override
        public void setFocused(boolean bl) {
            if (widget != null)
                widget.setFocused(bl);
        }
    }
}
