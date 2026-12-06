package net.vulkanmod.config.gui;

import com.mojang.blaze3d.systems.RenderSystem;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.vulkanmod.config.gui.render.GuiRenderer;
import net.vulkanmod.config.gui.page.SettingsPageListener;
import net.vulkanmod.config.gui.util.VTheme;
import net.vulkanmod.config.gui.widget.OptionWidget;
import net.vulkanmod.config.gui.widget.VAbstractWidget;
import net.vulkanmod.config.option.Option;
import org.jetbrains.annotations.Nullable;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * An option page's scrolling list. 2026-12-06 (the user: the artifact dashboard's design; "호버할 때 제외하곤 카드(상자형태) 사용은
 * 자제"): each block is its rows under its bold title, a hairline between them and no box (a row shows one only under the mouse), its
 * note a warning caption below it; a block's folds (OptionBlock.Fold) are accordions whose rows
 * show only while open. Which folds are open is kept for the session (OPEN), so an Apply, which rebuilds the lists, leaves them as they were.
 */
public class VOptionList extends GuiElement implements SettingsPageListener {
    /** The keys of the open folds (OptionBlock.Fold.key), for the session. */
    private static final Set<String> OPEN = new HashSet<>();

    private final List<Entry> children = new ObjectArrayList<>();
    /** The entries shown: every one but the rows of a closed fold (layout()). */
    private final List<Entry> shown = new ObjectArrayList<>();
    boolean scrolling = false;
    float scrollAmount = 0.0f;
    int itemWidth;
    int itemHeight;
    int listLength = 0;
    Entry focused;
    private int blockCount;

    /** The indent of a fold's rows under its header. */
    private static final int FOLD_INDENT = 10;

    public VOptionList(int x, int y, int width, int height, int itemHeight) {
        this.setPosition(x, y, width, height);

        this.width = width;
        this.height = height;

        this.itemWidth = this.width - 7;
        this.itemHeight = itemHeight;
    }

    public static boolean isOpen(String foldKey) {
        return OPEN.contains(foldKey);
    }

    /** Opens or closes the fold key in every list (it takes effect in a list at its next layout, which toggleFold runs). */
    public static void setOpen(String foldKey, boolean open) {
        if (open) OPEN.add(foldKey);
        else OPEN.remove(foldKey);
    }

    /** Opens or closes a fold of this list (by its key, or the key's last part) and lays it out again; false when it has none such. */
    public boolean setFoldOpen(String foldKey, boolean open) {
        for (Entry e : this.children) {
            if (e.heads != null && (e.heads.key().equals(foldKey) || e.heads.key().endsWith("." + foldKey))) {
                setOpen(e.heads.key(), open);
                this.layout();
                return true;
            }
        }
        return false;
    }

    public void addAll(OptionBlock[] blocks) {
        for (OptionBlock block : blocks) {
            int b = this.blockCount++;
            int x0 = this.x;
            int width = this.itemWidth;
            int height = this.itemHeight;

            String title = block.title();
            if (title != null && !title.isEmpty()) {
                this.children.add(Entry.text(Kind.TITLE, title, b));
            }

            var options = block.options();
            for (int i = 0; i < options.length; i++) {
                OptionBlock.Fold fold = block.foldOf(i);
                boolean header = fold != null && i == fold.start();
                OptionWidget<?> widget = options[i].getWidget();
                widget.nameIndent = 0;
                if (header && !fold.led()) {
                    //a fold headed by its title: a row of its own above its options
                    Entry h = Entry.text(Kind.FOLD, fold.title(), b);
                    h.rowHeight = height;
                    h.heads = fold;
                    h.foldOptions = java.util.Arrays.copyOfRange(options, fold.start(), fold.start() + fold.count());
                    this.children.add(h);
                }
                Entry e;
                if (header && fold.led()) {
                    //a fold headed by its first option: that option's row, a chevron before its name
                    widget.nameIndent = 10;
                    widget.setDimensions(x0, 0, width, height);
                    e = new Entry(Kind.FOLD, widget, x0, width, null, b);
                    e.heads = fold;
                    e.foldOptions = java.util.Arrays.copyOfRange(options, fold.start() + 1, fold.start() + fold.count());
                } else {
                    boolean inside = fold != null;
                    int indent = inside ? FOLD_INDENT : 0;
                    widget.setDimensions(x0 + indent, 0, width - indent, height);
                    e = new Entry(Kind.WIDGET, widget, x0 + indent, width - indent, null, b);
                    if (inside) e.in = fold;
                }
                this.children.add(e);
            }

            String note = block.note();
            if (note != null && !note.isEmpty()) {
                var font = Minecraft.getInstance().font;
                boolean first = true;
                for (var line : font.getSplitter().splitLines(note, width - 16, net.minecraft.network.chat.Style.EMPTY)) {
                    Entry n = Entry.text(Kind.NOTE, line.getString(), b);
                    n.firstNote = first;
                    first = false;
                    this.children.add(n);
                }
            }

            this.children.add(Entry.text(Kind.SPACER, null, b));
        }
        this.layout();
    }

    /** Works out the rows shown (a closed fold's are not), which spacers divide, and the list's length; keeps the scroll in range. */
    public void layout() {
        this.shown.clear();
        for (Entry e : this.children) {
            if (e.in == null || OPEN.contains(e.in.key())) this.shown.add(e);
        }
        //a block's spacer divides it from the next; the list's last has nothing under it
        for (int i = 0; i < this.shown.size(); i++) {
            Entry e = this.shown.get(i);
            if (e.kind == Kind.SPACER) e.divides = i + 1 < this.shown.size();
        }
        int length = 0;
        for (Entry e : this.shown) length += e.getTotalHeight();
        this.listLength = length;
        this.setScrollAmount(this.scrollAmount);
    }

    protected void updateScrollingState(double mouseX, int button) {
        this.scrolling = button == 0 && mouseX >= (double) this.getScrollbarPosition() && mouseX < (double) (this.getScrollbarPosition() + 6);
    }

    /** The scroll in pixels from the top (2026-12-06: kept across an Apply, VOptionScreen). */
    public float getScrollAmount() {
        return scrollAmount;
    }

    public void setScrollAmount(double d) {
        this.scrollAmount = (float) Mth.clamp(d, 0.0, this.getMaxScroll());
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
            if (entry != null && entry.heads != null && button == 0 && entry.togglesAt(mouseX)) {
                //a fold's header (left of a led fold's control): open or close it
                Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
                setOpen(entry.heads.key(), !isOpen(entry.heads.key()));
                this.layout();
                return true;
            }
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
        this.setScrollAmount(this.getScrollAmount() - yScroll * (double) this.itemHeight / 2.0);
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
        if (x > this.getScrollbarPosition() || x < (double) this.x || y < this.y || y > this.getBottom())
            return null;

        for (var entry : this.shown) {
            if (!entry.isRow()) continue;
            if (y >= entry.top && y < entry.top + this.itemHeight) {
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

            GuiRenderer.fill(scrollbarPosition, this.getY(), scrollbarPosition + thickness, this.getY() + height, VTheme.alpha(VTheme.TRACK, 0.5f));
            boolean over = this.scrolling || (mouseX >= scrollbarPosition - 1 && mouseX < scrollbarPosition + 6 && mouseY >= barY && mouseY < barY + barHeight);
            GuiRenderer.fill(scrollbarPosition, barY, scrollbarPosition + thickness, barY + barHeight, over ? VTheme.THUMB_HOVER : VTheme.THUMB);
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

        for (VOptionList.Entry entry : this.shown) {
            var widget = entry.widget;

            if (widget == null || !widget.isMouseOver(mouseX, mouseY))
                continue;
            //a led fold's header shows its option's tooltip only over the option, not over its chevron
            if (entry.heads != null && widget instanceof OptionWidget<?> ow && mouseX < ow.x + 8 + ow.nameIndent) return null;
            return widget;
        }
        return null;
    }

    protected void renderList(int mouseX, int mouseY) {
        int rowTop = this.y - (int) this.getScrollAmount();
        boolean overList = this.isMouseOver(mouseX, mouseY);
        for (Entry entry : this.shown) {
            entry.top = rowTop;
            int h = entry.getTotalHeight();
            if (rowTop + h >= this.y && rowTop <= (this.y + this.height)) {
                boolean updateState = this.focused == null;
                entry.render(rowTop, overList ? mouseX : -1, overList ? mouseY : -1, updateState, this.x, this.itemWidth, this.itemHeight);
            } else if (entry.widget != null) {
                //2026-11-29: an option scrolled out of view still moves with the list, so the mouse (a hover, a click) cannot
                // find it where it was last drawn
                entry.widget.y = rowTop;
            }

            rowTop += h;
        }
    }

    protected boolean isValidClickButton(int i) {
        return i == 0;
    }

    /** What a row of the list is: an option, a fold's header (its title or its first option), a block's title, a line of its note, a gap. */
    enum Kind {WIDGET, FOLD, TITLE, NOTE, SPACER}

    /**
     * 2026-12-06 (the user: "제목과 항목 사이 간격은 항목들간 사이 간격보다는 넓어야 해. 디자인시스템 참고해서 여백과 계층"): the dashboard's
     * spacing steps from the inside out. Rows: a row's text sits in the middle of its height (16 GUI pixels text to text in the window).
     * A block's title: TITLE_TOP above it and TITLE_BOTTOM under it, so its first row is further from it (about 21) than rows are from
     * each other. Blocks: SPACER between them, the divider in its middle, so the next block's title is furthest (about 40) from the
     * rows above it.
     */
    private static final int SPACER = 2 * VTheme.XL;
    private static final int TITLE_BOTTOM = VTheme.XL;
    /**
     * 2026-12-06 (the user: "하위 항목 제목 (일반, 후처리, 톤 등)의 크기를 최하위 항목들 대비 1.37배 정도 차이를 줘. 최하위 항목들의 들여쓰기는
     * 없애고 아코디언 하위 항목들에만 들여쓰기를 넣어줘"): a block's title is TITLE_SCALE its rows' text and starts at NAME_X, where the
     * rows' names start (OptionWidget); only a fold's rows sit further in (FOLD_INDENT). 2026-12-06 (the user: "1.37배에서 1.2배로 줄여봐줘"): 1.2.
     */
    static final float TITLE_SCALE = 1.2f;
    static final int NAME_X = 8, TITLE_TOP = VTheme.LG;

    protected static class Entry implements GuiEventListener {
        final Kind kind;
        final VAbstractWidget widget;
        /** An option's x and width in the list (an option in a fold is indented). */
        final int widgetX, widgetWidth;
        final String text;
        /** The block (card) the entry is in, by its index in the list. */
        final int block;
        /** The fold whose rows this option is in (null: always shown), and the fold this entry heads (null: none). */
        OptionBlock.Fold in, heads;
        /** A header's folded options (to show whether any changed). */
        Option<?>[] foldOptions;
        boolean firstNote, divides;
        /** A fold header's height when it is its title (the list's row height). */
        int rowHeight = 20;
        /** Where the entry was drawn last (the list's mouse finds rows by it). */
        int top;

        private Entry(Kind kind, VAbstractWidget widget, int widgetX, int widgetWidth, String text, int block) {
            this.kind = kind;
            this.widget = widget;
            this.widgetX = widgetX;
            this.widgetWidth = widgetWidth;
            this.text = text;
            this.block = block;
        }

        static Entry text(Kind kind, String text, int block) {
            return new Entry(kind, null, 0, 0, text, block);
        }

        /** A row of a card: an option or a fold's header. */
        boolean isRow() {
            return this.kind == Kind.WIDGET || this.kind == Kind.FOLD;
        }

        /** Whether a click at mouseX opens or closes the fold this heads (a led header: left of its option's control). */
        boolean togglesAt(double mouseX) {
            if (this.heads == null) return false;
            if (this.widget instanceof OptionWidget<?> w) return mouseX < w.controlX - 4;
            return true;
        }

        private boolean anyChanged() {
            if (this.foldOptions == null) return false;
            for (Option<?> o : this.foldOptions) if (o.isChanged()) return true;
            return false;
        }

        public void render(int y, int mouseX, int mouseY, boolean updateState, int listX, int listWidth, int rowHeight) {
            var font = Minecraft.getInstance().font;
            switch (this.kind) {
                case TITLE -> {
                    //a block's title: a heading above its rows, TITLE_SCALE the rows' text, its left edge the rows' names'
                    var pose = GuiRenderer.guiGraphics.pose();
                    pose.pushPose();
                    pose.translate(listX + NAME_X, y + TITLE_TOP, 0);
                    pose.scale(TITLE_SCALE, TITLE_SCALE, 1);
                    GuiRenderer.drawString(font, Component.literal(this.text).withStyle(net.minecraft.ChatFormatting.BOLD), 0, 0, VTheme.FG);
                    pose.popPose();
                    return;
                }
                case NOTE -> {
                    //a block's note: a warning caption under its card
                    GuiRenderer.drawString(font, Component.literal(this.text), listX + 8, y + (this.firstNote ? 4 : 1), VTheme.WARN);
                    return;
                }
                case SPACER -> {
                    //2026-12-06 (the user: "아코디언 사이 구분선 없애고 상위항목 (날씨, 상호작용, 하늘 등) 사이에 구분선을 넣어줘"): the one
                    //hairline in a list runs between its blocks; rows and folds have none
                    if (this.divides) GuiRenderer.fill(listX + 2, y + SPACER / 2, listX + listWidth - 2, y + SPACER / 2 + 1, VTheme.BORDER_LINE);
                    return;
                }
                default -> {
                }
            }

            if (this.widget == null) {
                //a fold headed by its title: chevron, title, then how many settings it holds (and a dot when one of them changed)
                boolean open = isOpen(this.heads.key());
                boolean over = mouseX >= listX && mouseX < listX + listWidth && mouseY >= y && mouseY < y + rowHeight;
                if (over) {
                    GuiRenderer.fill(listX, y + 1, listX + listWidth, y + rowHeight, VTheme.HOVER);
                    GuiRenderer.renderBorder(listX, y + 1, listX + listWidth, y + rowHeight, 1, VTheme.BORDER_LINE);
                }
                int ty = y + (rowHeight - 8) / 2;
                GuiRenderer.chevron(listX + 8, ty + 1, open, over ? VTheme.FG : VTheme.FG_MUTED);
                GuiRenderer.drawString(font, Component.literal(this.text), listX + 18, ty, VTheme.FG);
                Component count = Component.translatable("vulkanmod.options.fold.count", this.foldOptions.length);
                int cx = listX + listWidth - OptionWidget.END_INSET - font.width(count);
                GuiRenderer.drawString(font, count, cx, ty, VTheme.FG_MUTED);
                //2026-12-06 (the user: "이름 뒤 작은 점으로"): the dot after the title, as a changed row's after its name
                if (this.anyChanged()) {
                    int nx = listX + 18 + font.width(this.text) + 4;
                    GuiRenderer.fill(nx, y + rowHeight / 2 - 1, nx + 3, y + rowHeight / 2 + 2, VTheme.WARN);
                }
                return;
            }

            //an option: back in its own place if another list moved it
            if (widget.x != this.widgetX || widget.width != this.widgetWidth) {
                ((OptionWidget<?>) widget).setDimensions(this.widgetX, y, this.widgetWidth, widget.height);
            }
            widget.y = y;

            if (updateState)
                widget.updateState(mouseX, mouseY);

            widget.render(mouseX, mouseY);

            if (this.heads != null) {
                boolean open = isOpen(this.heads.key());
                boolean over = mouseX >= listX && mouseX < ((OptionWidget<?>) widget).controlX - 4 && mouseY >= y && mouseY < y + rowHeight;
                GuiRenderer.chevron(widget.x + 7, y + (rowHeight - 8) / 2 + 1, open, over ? VTheme.FG : VTheme.FG_MUTED);
                if (!open && this.anyChanged()) {
                    int nx = widget.x + 8 + ((OptionWidget<?>) widget).nameIndent + font.width(((OptionWidget<?>) widget).shownName()) + 4;
                    GuiRenderer.fill(nx, y + rowHeight / 2 - 1, nx + 3, y + rowHeight / 2 + 2, VTheme.WARN);
                }
            }
        }

        public int getTotalHeight() {
            var font = Minecraft.getInstance().font;
            return switch (this.kind) {
                case TITLE -> TITLE_TOP + Math.round(font.lineHeight * TITLE_SCALE) + TITLE_BOTTOM;
                case NOTE -> font.lineHeight + (this.firstNote ? 4 : 1);
                case SPACER -> SPACER;
                case WIDGET, FOLD -> this.widget != null ? this.widget.getHeight() : this.rowHeight;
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
