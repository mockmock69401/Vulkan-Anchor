package net.vulkanmod.config.gui;

import com.google.common.collect.Lists;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.VideoSettingsScreen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.vulkanmod.Initializer;
import net.vulkanmod.config.RenderScale;
import net.vulkanmod.config.gui.render.GuiRenderer;
import net.vulkanmod.config.gui.util.VGuiConstants;
import net.vulkanmod.config.gui.util.VTheme;
import net.vulkanmod.config.gui.widget.*;
import net.vulkanmod.config.option.*;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class VOptionScreen extends Screen {
    public final static int MARGIN = 10;

    private final Screen parent;

    private final List<ModSettingsEntry> modSettingsEntries;

    /** Every entry's pages (the sidebar's and the modal's): Apply, Undo and the changed state go over all of them. */
    private final List<OptionPage> optionPages;
    private List<OptionDraft> pendingDraftsToRestore = List.of();
    private boolean applyingSettings;

    /** The open sidebar page, by its index in optionPages. */
    private int currentListIdx = 0;

    //2026-11-29 (the user: "sodium쪽 세팅 UI처럼 페이지 가로를 가운데로"): the page buttons, the list and its scrollbar form one column
    // centred on the screen; contentLeft and contentRight are its edges, listLeft and listWidth the option list's
    private int contentLeft;
    private int contentRight;
    private int listLeft;
    private int listWidth;

    /** Set only by VisualsOptionScreenPilot (vm hover): the widget the screen renders as hovered, to shoot its tooltip. */
    private VAbstractWidget pilotHover;
    /**
     * 2026-12-06 (the user: "호버할 때 나오는 설명글에 초반 딜레이를 1.5초정도 넣어줘"): what the mouse rests on (a widget, or a header's tooltip
     * text) and since when; its tooltip shows once it has rested TOOLTIP_DELAY_MS (at once for the pilot's vm hover).
     */
    private Object tooltipKey;
    private long tooltipSince;
    private static final long TOOLTIP_DELAY_MS = 1500;
    /** Set only by VisualsOptionScreenPilot (vm mouse, vm previewhover): where the screen draws the mouse, or null. */
    private int[] pilotMouse;

    private VButtonWidget applyButton;
    private VButtonWidget undoButton;

    private final List<VAbstractWidget> iconWidgets = Lists.newArrayList();
    /** The sidebar's page buttons, by the page's index in optionPages. */
    private final Map<Integer, VButtonWidget> pageButtons = new HashMap<>();
    private final List<VButtonWidget> buttons = Lists.newArrayList();

    /** 2026-11-10 (session 8): the colour picker over the screen (ColourOptionWidget), null when none; modal while open. */
    private ColourPickerPopup popup;

    /**
     * 2026-12-06: the window of an entry shown in a modal (ModSettingsEntry.inModal: the shaders), null when closed; it takes every event
     * while open (the picker over it first). modalEntry and modalPage remember it across a rebuild (Apply, a resize).
     */
    private SettingsModal modal;
    private ModSettingsEntry modalEntry;
    private int modalPage;


    public VOptionScreen(Component title, Screen parent) {
        super(title);
        this.parent = parent;

        this.optionPages = new ArrayList<>();
        this.modSettingsEntries = new ArrayList<>(ModSettingsRegistry.INSTANCE.getModEntries());
    }

    @Override
    protected void init() {
        //a resize rebuilds the options: a picker open on the old ones is dropped; 2026-12-06: the lists keep their scroll
        this.popup = null;
        float[] scroll = this.scrollAmounts();
        this.initOptionsPages();

        if (this.optionPages.isEmpty()) {
            throw new IllegalStateException("Default Options weren't added!");
        }

        this.buildLayout();
        this.restoreScroll(scroll);

        this.updateState();
    }

    //2026-11-29 (the user: "상단에 support me 영역과 검색 영역을 지워줘"): no top bar, the list starts level with the mod icon
    private static final int LIST_TOP = 4, LIST_BOTTOM = 40, ITEM_HEIGHT = SettingsModal.ROW_HEIGHT, LIST_MAX_WIDTH = 420;
    /** The gap between the page buttons and the list, and the scrollbar's room right of the list. */
    private static final int PAGE_GAP = 8, SCROLLBAR_ROOM = 4;

    /** The list's width on a screen width wide. */
    private static int listWidth(int width) {
        int fixed = VGuiConstants.PAGE_BUTTON_WIDTH + PAGE_GAP + SCROLLBAR_ROOM;
        return Math.max(120, Math.min(width - 2 * MARGIN - fixed, LIST_MAX_WIDTH));
    }

    /** The column's width (the page buttons, the list and its scrollbar) on a screen width wide: the settings window's width too. */
    public static int columnWidth(int width) {
        return VGuiConstants.PAGE_BUTTON_WIDTH + PAGE_GAP + SCROLLBAR_ROOM + listWidth(width);
    }

    private void computeColumn() {
        this.listWidth = listWidth(this.width);
        int contentWidth = columnWidth(this.width);
        this.contentLeft = Math.max(MARGIN, (this.width - contentWidth) / 2);
        this.contentRight = this.contentLeft + contentWidth;
        this.listLeft = this.contentLeft + VGuiConstants.PAGE_BUTTON_WIDTH + PAGE_GAP;
    }

    private void buildLayout() {
        this.computeColumn();
        this.buildLists(this.listLeft, LIST_TOP, this.listWidth, this.height - LIST_TOP - LIST_BOTTOM, ITEM_HEIGHT);

        this.buildPage();
        //an open window comes back on the page it showed
        if (this.modal != null) this.modalPage = this.modal.pageIndex();
        this.modal = this.modalEntry != null ? this.newModal(this.modalEntry, this.modalPage, false) : null;
    }

    private void initOptionsPages() {
        List<OptionDraft> preservedDrafts = this.applyingSettings ? List.of() : this.capturePendingOptionDrafts();
        this.optionPages.clear();

        for (var modPageSet : this.modSettingsEntries) {
            modPageSet.initPages();

            this.optionPages.addAll(modPageSet.getPages());
        }
        //2026-12-06: an entry shown in a modal is a button in its host page's first block (the shaders: Graphics)
        for (var modal : this.modSettingsEntries) {
            if (!modal.isModal()) continue;
            String host = Component.translatable(modal.hostPageKey()).getString();
            for (var entry : this.modSettingsEntries) {
                if (entry.isModal()) continue;
                for (OptionPage page : entry.getPages()) {
                    if (!page.name.equals(host)) continue;
                    ButtonOption open = new ButtonOption(modal.openLabel());
                    open.setTooltip(Component.translatable("vulkanmod.options.modal.open.tooltip"));
                    open.setOnPress(() -> this.openModal(modal, this.modalEntry == modal ? this.modalPage : 0));
                    OptionBlock[] blocks = new OptionBlock[page.optionBlocks.length + 1];
                    blocks[0] = new OptionBlock(modal.modName.getString(), new Option<?>[]{open});
                    System.arraycopy(page.optionBlocks, 0, blocks, 1, page.optionBlocks.length);
                    page.optionBlocks = blocks;
                }
            }
        }
        this.pendingDraftsToRestore = preservedDrafts;
    }

    private boolean isModalPage(OptionPage page) {
        for (var entry : this.modSettingsEntries) if (entry.isModal() && entry.getPages().contains(page)) return true;
        return false;
    }

    private void buildLists(int left, int top, int listWidth, int listHeight, int itemHeight) {
        SettingsModal.Box box = SettingsModal.layout(this.width, this.height);
        for (OptionPage page : this.optionPages) {
            if (this.isModalPage(page)) {
                //2026-12-06: the modal's pages fill its content box, under their header
                PageHeader header = page.getHeader();
                int listY = box.listTop(header == null ? 0 : header.height(box.contentWidth()));
                page.createList(box.contentX(), listY, box.contentWidth(), Math.max(40, box.contentBottom() - listY), SettingsModal.ROW_HEIGHT);
            } else {
                page.createList(left, top, listWidth, listHeight, itemHeight);
            }
            page.updateOptionStates();
        }
        this.restoreOptionDrafts(this.pendingDraftsToRestore);
        this.pendingDraftsToRestore = List.of();
        for (OptionPage page : this.optionPages) page.updateOptionStates();
    }

    private void buildPage() {
        this.buttons.clear();
        this.pageButtons.clear();
        this.iconWidgets.clear();

        this.setFocused(null);
        this.clearWidgets();

        int x = this.contentLeft;
        int y = 4;

        int width = VGuiConstants.PAGE_BUTTON_WIDTH;
        int j = 0;
        for (var modEntry : this.modSettingsEntries) {
            if (modEntry.isModal()) {
                j += modEntry.getPages().size();
                continue;
            }
            ModIconWidget iconWidget = new ModIconWidget(modEntry.modName, modEntry.getIcon(), x, y, width, 28);
            this.iconWidgets.add(iconWidget);
            this.addWidget(iconWidget);
            y += 30;

            var pages = modEntry.getPages();
            for (OptionPage page : pages) {
                final int finalIdx = j;
                VButtonWidget widget = new VButtonWidget(x, y, width, VGuiConstants.WIDGET_HEIGHT, Component.nullToEmpty(page.name), button -> this.setOptionList(finalIdx));
                widget.setTextLayout(false, 12);
                widget.setStyle(VButtonWidget.Style.NAV);
                this.buttons.add(widget);
                this.pageButtons.put(j, widget);
                this.addWidget(widget);

                y += VGuiConstants.WIDGET_HEIGHT + 1;
                j++;
            }
        }

        //2026-11-29 (the user: "Experimental 아래쪽에 Github 바로가기 버튼"): the project's page, under the last page button
        VButtonWidget github = new VButtonWidget(x, y + 6, width, VGuiConstants.WIDGET_HEIGHT, Component.translatable("vulkanmod.options.buttons.github"),
                button -> net.minecraft.Util.getPlatform().openUri(GITHUB_URL));
        github.setTextLayout(false, 12);
        github.setStyle(VButtonWidget.Style.NAV);
        this.buttons.add(github);
        this.addWidget(github);

        if (!this.pageButtons.containsKey(this.currentListIdx)) this.currentListIdx = this.pageButtons.keySet().stream().min(Integer::compare).orElse(0);
        this.pageButtons.get(this.currentListIdx).setSelected(true);
        this.addWidget(this.optionPages.get(this.currentListIdx).getOptionList());

        this.addBottomButtons();
        //2026-12-06: the new Apply and Undo show whether anything waits (they were shown as changed until the next click)
        this.updateState();
    }

    /** The project's GitHub page (the GitHub button under the page buttons). */
    public static final String GITHUB_URL = "https://github.com/mockmock69401/Vulkan-Anchor";

    private void addBottomButtons() {
        int padding = 10;
        int buttonWidth = Minecraft.getInstance().font.width(CommonComponents.GUI_DONE) + 2 * padding;
        int x0 = this.contentRight - buttonWidth;
        int y0 = this.height - VGuiConstants.WIDGET_HEIGHT - 10;

        VButtonWidget doneButton = new VButtonWidget(x0, y0, buttonWidth, VGuiConstants.WIDGET_HEIGHT,
                CommonComponents.GUI_DONE, button -> Minecraft.getInstance().setScreen(this.parent));

        buttonWidth = Minecraft.getInstance().font.width(Component.translatable("vulkanmod.options.buttons.apply")) + 2 * padding;
        x0 -= (buttonWidth + VGuiConstants.WIDGET_MARGIN);
        this.applyButton = new VButtonWidget(x0, y0, buttonWidth, VGuiConstants.WIDGET_HEIGHT,
                Component.translatable("vulkanmod.options.buttons.apply"), button -> this.applyOptions());
        this.applyButton.setStyle(VButtonWidget.Style.PRIMARY);

        buttonWidth = Minecraft.getInstance().font.width(Component.translatable("vulkanmod.options.buttons.undo")) + 2 * padding;
        x0 -= (buttonWidth + VGuiConstants.WIDGET_MARGIN);
        this.undoButton = new VButtonWidget(x0, y0, buttonWidth, VGuiConstants.WIDGET_HEIGHT,
                Component.translatable("vulkanmod.options.buttons.undo"), button -> undo());

        this.buttons.add(this.applyButton);
        this.buttons.add(doneButton);
        this.buttons.add(this.undoButton);

        this.addWidget(this.applyButton);
        this.addWidget(doneButton);
        this.addWidget(this.undoButton);
    }

    // ---- the modal ----

    private SettingsModal newModal(ModSettingsEntry entry, int page, boolean fadeIn) {
        return new SettingsModal(entry, this.width, this.height, page, new SettingsModal.Host() {
            @Override
            public boolean modified() {
                return VOptionScreen.this.isModified();
            }

            @Override
            public void apply() {
                VOptionScreen.this.applyOptions();
            }

            @Override
            public void undo() {
                VOptionScreen.this.undo();
            }

            @Override
            public void close() {
                VOptionScreen.this.closeModal();
            }
        }, fadeIn);
    }

    /** Opens entry's pages in the modal at page (its index among the entry's pages). */
    public void openModal(ModSettingsEntry entry, int page) {
        this.modalEntry = entry;
        this.modalPage = page;
        this.modal = this.newModal(entry, page, true);
    }

    /** Closes the window, playing its close (2026-12-06). */
    public void closeModal() {
        if (this.modal != null) this.modal.startClose();
        this.modalEntry = null;
        this.updateState();
    }

    /** Closes the window at once (the pilot, a sidebar page shown over it). */
    public void closeModalNow() {
        this.modal = null;
        this.modalEntry = null;
        this.updateState();
    }

    /** The open modal, or null. */
    public SettingsModal modal() {
        return this.modal;
    }

    /** VisualsOptionScreenPilot: shows page, in the sidebar or in its entry's modal. */
    public void showPage(OptionPage page) {
        for (var entry : this.modSettingsEntries) {
            int at = entry.getPages().indexOf(page);
            if (at < 0) continue;
            if (entry.isModal()) {
                if (this.modal != null && this.modal.entry() == entry) {
                    this.modal.setPage(at);
                    this.modalPage = at;
                } else this.openModal(entry, at);
            } else {
                this.closeModalNow();
                this.setOptionList(this.optionPages.indexOf(page));
            }
            return;
        }
        throw new IllegalArgumentException("not a page of this screen: " + page.name);
    }

    /** The list in front (the modal's page's, or the sidebar page's). */
    public VOptionList currentList() {
        if (this.modal != null) return this.modal.list();
        return this.optionPages.get(this.currentListIdx).getOptionList();
    }

    /** 2026-11-10 (session 8): shows the colour picker over the screen; it takes every click and key until it closes. */
    public void openPopup(ColourPickerPopup popup) {
        this.popup = popup;
        //2026-12-06: over the colours page, the picker leaves its preview in view (a pick shows on it at once)
        int[] clear = popup != null && this.modal != null ? this.modal.headerBox() : null;
        if (clear != null) popup.keepClear(clear[0], clear[1], clear[2], clear[3], this.height);
    }

    /** The open colour picker, or null. */
    public ColourPickerPopup popup() {
        return this.popup;
    }

    //After the picker handled an event: drop it once closed, and show whether anything changed (Apply, Undo)
    private boolean afterPopup() {
        if (this.popup != null && this.popup.closed()) this.popup = null;
        this.updateState();
        return true;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (this.popup != null) {
            if (!this.popup.mouseClicked(mouseX, mouseY, button)) this.popup.close(true);
            return this.afterPopup();
        }
        if (this.modal != null) {
            SettingsModal m = this.modal;
            m.mouseClicked(mouseX, mouseY, button);
            if (this.modal == m) this.modalPage = m.pageIndex();
            if (button == 0) this.setDragging(true);
            this.updateState();
            return true;
        }
        GuiEventListener focusedBeforeClick = this.getFocused();
        for (GuiEventListener element : this.children()) {
            if (element.mouseClicked(mouseX, mouseY, button)) {
                if (this.getFocused() == focusedBeforeClick && this.children().contains(element)) {
                    this.setFocused(element);
                }
                if (button == 0) {
                    this.setDragging(true);
                }

                this.updateState();
                return true;
            }
        }

        return false;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double deltaX, double deltaY) {
        if (this.popup != null) {
            this.popup.mouseDragged(mouseX, mouseY);
            return this.afterPopup();
        }
        if (this.modal != null) {
            this.modal.mouseDragged(mouseX, mouseY, button, deltaX, deltaY);
            this.updateState();
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, deltaX, deltaY);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double xScroll, double amount) {
        if (this.popup != null) return true;
        if (this.modal != null) {
            this.modal.mouseScrolled(mouseX, mouseY, amount);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, xScroll, amount);
    }

    @Override
    public boolean charTyped(char c, int modifiers) {
        if (this.popup != null) {
            this.popup.charTyped(c);
            return this.afterPopup();
        }
        return super.charTyped(c, modifiers);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (this.popup != null) {
            this.popup.mouseReleased();
            this.setDragging(false);
            return this.afterPopup();
        }
        this.setDragging(false);
        if (this.modal != null) {
            this.modal.mouseReleased(mouseX, mouseY, button);
            this.updateState();
            return true;
        }
        this.updateState();
        return this.getChildAt(mouseX, mouseY)
                   .filter(guiEventListener -> guiEventListener.mouseReleased(mouseX, mouseY, button))
                   .isPresent();
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().setScreen(this.parent);
    }

    @Override
    public void renderBackground(GuiGraphics guiGraphics, int i, int j, float f) {
        if (this.minecraft.level == null) {
            this.renderPanorama(guiGraphics, f);
            this.renderBlurredBackground(f);
            this.renderMenuBackground(guiGraphics);
        } else {
            this.renderBlurredBackground(f);
            this.renderTransparentBackground(guiGraphics);
        }
    }

    @Override
    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float delta) {
        if (this.pilotHover != null) {
            //over the option's name, left of its control (where the last frame drew it)
            mouseX = this.pilotHover.x + this.pilotHover.width / 4;
            mouseY = this.pilotHover.y + this.pilotHover.height / 2;
        } else if (this.pilotMouse != null) {
            mouseX = this.pilotMouse[0];
            mouseY = this.pilotMouse[1];
        }
        GuiRenderer.guiGraphics = guiGraphics;
        this.renderBackground(guiGraphics, 0, 0, delta);

        GuiRenderer.guiGraphics = guiGraphics;
        GuiRenderer.pose = guiGraphics.pose();
        RenderSystem.enableBlend();

        if (this.modal != null && this.modal.closed()) this.modal = null;
        //under the modal the screen does not follow the mouse
        int mx = this.modal == null ? mouseX : -1000, my = this.modal == null ? mouseY : -1000;

        VOptionList currentList = this.optionPages.get(this.currentListIdx).getOptionList();

        //2026-12-06: the sidebar and the list are parted by a hairline, not boxes
        GuiRenderer.fill(this.listLeft - PAGE_GAP / 2, 4, this.listLeft - PAGE_GAP / 2 + 1, this.height - LIST_BOTTOM, VTheme.BORDER_LINE);

        currentList.updateState(mx, my);
        currentList.renderWidget(mx, my);

        for (var widget : iconWidgets) {
            widget.render(mx, my);
        }

        for (VButtonWidget button : buttons) {
            button.updateState(mx, my);
            button.render(mx, my);
        }

        VAbstractWidget hoveredWidget = null;

        for (var b : buttons) {
            if (b.isMouseOver(mx, my)) {
                hoveredWidget = b;
                break;
            }
        }

        if (hoveredWidget == null) {
            hoveredWidget = currentList.getHoveredWidget(mx, my);
        }

        List<FormattedCharSequence> headerTooltip = null;
        boolean tooltipAtOnce = false;
        if (this.modal != null) {
            //the screen's text is batched and drawn after the fills: draw it now, then the window in front of it
            guiGraphics.flush();
            guiGraphics.pose().pushPose();
            guiGraphics.pose().translate(0, 0, 200);
            this.modal.renderScrim(this.width, this.height);
            //2026-12-06: the window fades and rises in as it opens, and back as it closes (the shader colour's alpha fades all of it)
            float shown = this.modal.shown();
            boolean moving = shown < 1;
            if (moving) {
                guiGraphics.flush();
                guiGraphics.pose().translate(0, this.modal.offsetY(), 0);
                RenderSystem.enableBlend();
                RenderSystem.setShaderColor(1, 1, 1, shown);
            }
            int wmx = moving ? -1000 : mouseX, wmy = moving ? -1000 : mouseY;
            this.modal.render(wmx, wmy, this.width, this.height);
            if (moving) {
                guiGraphics.flush();
                RenderSystem.setShaderColor(1, 1, 1, 1);
            }
            guiGraphics.pose().popPose();
            hoveredWidget = moving ? null : this.modal.hoveredWidget(mouseX, mouseY);
            if (this.pilotHover != null) hoveredWidget = this.pilotHover;
            List<Component> lines = moving ? null : this.modal.headerTooltip(mouseX, mouseY);
            if (lines != null && !lines.isEmpty()) {
                headerTooltip = new ArrayList<>();
                for (Component c : lines) headerTooltip.addAll(this.font.split(c, 200));
                tooltipAtOnce = this.modal.headerTooltipAtOnce(mouseX, mouseY);
            }
        }

        if (this.popup != null) {
            //the list's text is batched and drawn after the fills: draw it now, then the picker in front of it
            guiGraphics.flush();
            guiGraphics.pose().pushPose();
            guiGraphics.pose().translate(0, 0, 400);
            this.popup.render(mouseX, mouseY, this.width, this.height);
            guiGraphics.pose().popPose();
            return;
        }

        Object key = headerTooltip != null ? lines0(headerTooltip) : hoveredWidget;
        long now = net.minecraft.Util.getMillis();
        if (!java.util.Objects.equals(key, this.tooltipKey)) {
            this.tooltipKey = key;
            this.tooltipSince = now;
        }
        if (this.pilotHover == null && !tooltipAtOnce && now - this.tooltipSince < TOOLTIP_DELAY_MS) return;

        if (headerTooltip != null) {
            guiGraphics.flush();
            guiGraphics.pose().pushPose();
            guiGraphics.pose().translate(0, 0, 400);
            this.renderPopoverAt(headerTooltip, mouseX + 10, mouseY + 12, 0);
            guiGraphics.pose().popPose();
        } else if (hoveredWidget != null) {
            //as the picker: the list's batched text first, so the popover covers it
            guiGraphics.flush();
            guiGraphics.pose().pushPose();
            guiGraphics.pose().translate(0, 0, 400);
            this.renderPopover(hoveredWidget);
            guiGraphics.pose().popPose();
        }
    }

    /** A header tooltip's text, to tell one tooltip from another. */
    private static String lines0(List<FormattedCharSequence> lines) {
        StringBuilder sb = new StringBuilder();
        for (FormattedCharSequence line : lines) {
            line.accept((index, style, codePoint) -> {
                sb.appendCodePoint(codePoint);
                return true;
            });
            sb.append('|');
        }
        return sb.toString();
    }

    private static final int POPOVER_PADDING = 5, POPOVER_GAP = 2, LINE_HEIGHT = 10;

    /**
     * 2026-11-29 (the user: "호버 툴팁은 해당 항목 아래쪽에 표기해줘. 공간이 없는 경우 위쪽에"): the hovered option's tooltip in a box
     * right under it, as wide as the option at most, or right above it when the screen has no room below.
     */
    private void renderPopover(VAbstractWidget widget) {
        int maxWidth = Math.min(widget.getWidth(), this.width - 2 * MARGIN);
        var lines = this.getWidgetTooltip(widget, maxWidth - 2 * POPOVER_PADDING);
        if (lines.isEmpty()) {
            return;
        }
        this.renderPopoverAt(lines, widget.x, widget.y + widget.getHeight() + POPOVER_GAP, widget.y - POPOVER_GAP);
    }

    /** A popover of lines at (x, y), or ending at aboveY when it has no room below (2026-12-06: the dashboard's popover). */
    private void renderPopoverAt(List<FormattedCharSequence> lines, int x, int y, int aboveY) {
        int boxWidth = GuiRenderer.getMaxTextWidth(this.font, lines) + 2 * POPOVER_PADDING;
        int boxHeight = lines.size() * LINE_HEIGHT + 2 * POPOVER_PADDING - 2;
        x = Math.max(MARGIN, Math.min(x, this.width - MARGIN - boxWidth));
        if (y + boxHeight > this.height - 4) y = (aboveY > 0 ? aboveY : y - 24) - boxHeight;
        y = Math.max(4, y);

        GuiRenderer.fill(x + 2, y + 2, x + boxWidth + 2, y + boxHeight + 2, 0x60000000);
        GuiRenderer.fill(x, y, x + boxWidth, y + boxHeight, VTheme.POPOVER);
        GuiRenderer.renderBorder(x, y, x + boxWidth, y + boxHeight, 1, VTheme.BORDER_LINE);

        int textY = y + POPOVER_PADDING;
        for (var text : lines) {
            GuiRenderer.drawString(this.font, text, x + POPOVER_PADDING, textY, VTheme.FG);
            textY += LINE_HEIGHT;
        }
    }

    private List<FormattedCharSequence> getWidgetTooltip(VAbstractWidget widget, int wrapWidth) {
        var tooltip = widget.getTooltip();
        var impact = widget.getImpact();

        List<FormattedCharSequence> textList = new ArrayList<>();
        if (tooltip != null) {
            textList.addAll(this.font.split(tooltip, wrapWidth));
        }

        if (impact != null) {
            textList.addAll(this.font.split(Component.translatable("vulkanmod.options.performanceImpact", impact.component()), wrapWidth));
        }

        return textList;
    }

    /** VisualsOptionScreenPilot (vm hover): render as if the mouse were over widget; null gives the mouse back. */
    public void setPilotHover(VAbstractWidget widget) {
        this.pilotHover = widget;
    }

    /** VisualsOptionScreenPilot (vm mouse): render as if the mouse were at (x, y); null gives the mouse back. */
    public void setPilotMouse(int[] at) {
        this.pilotMouse = at;
    }

    /** VisualsOptionScreenPilot (vm changed): the names of the options that differ from their applied value. */
    public List<String> changedOptions() {
        List<String> names = new ArrayList<>();
        for (var page : this.optionPages) {
            for (var block : page.optionBlocks) {
                for (var o : block.options()) if (o.isChanged()) names.add(page.name + ": " + o.getName().getString() + " " + o.getNewValue());
            }
        }
        return names;
    }

    private boolean isModified() {
        boolean modified = false;
        for (var page : this.optionPages) {
            modified |= page.optionChanged();
        }
        return modified;
    }

    private void updateState() {
        if (this.applyButton == null | this.undoButton == null) return;
        boolean modified = this.isModified();

        this.applyButton.active = modified;
        this.undoButton.visible = modified;
    }

    private void setOptionList(int i) {
        this.currentListIdx = i;

        this.buildPage();

        this.pageButtons.get(i).setSelected(true);
    }

    private void undo() {
        for (OptionPage page : this.optionPages) {
            page.resetToOriginalState();
            page.updateOptionStates();
        }

        buildPage();
        this.updateState();
    }

    private void applyOptions() {
        int previousGuiScale = this.minecraft.options.guiScale().get();
        int previousRenderScale = RenderScale.clamp(Initializer.CONFIG.renderScale);
        List<OptionPage> pages = List.copyOf(this.optionPages);
        this.applyingSettings = true;
        try {
            for (var page : pages) {
                page.applyOptionChanges();
                page.updateOptionStates();
            }

            for (var modEntry : this.modSettingsEntries) {
                modEntry.runOnApply();
            }
        } finally {
            this.applyingSettings = false;
        }

        boolean displayResizeRequired = previousGuiScale != this.minecraft.options.guiScale().get()
                || previousRenderScale != RenderScale.clamp(Initializer.CONFIG.renderScale);
        if (displayResizeRequired) {
            //the resize runs init(), which keeps each list's scroll and the open window's page
            this.minecraft.resizeDisplay();
            this.updateState();
        } else {
            this.rebuildPagesFromCurrentOptions();
        }
    }

    /**
     * Builds the pages again from the options as applied. 2026-12-06 (the user: "적용 버튼을 누르면 스크롤 위치가 초기화되고 있어"): each
     * list keeps its scroll (the folds keep their state themselves, VOptionList), and an open modal stays on its page.
     */
    private void rebuildPagesFromCurrentOptions() {
        float[] scroll = this.scrollAmounts();
        this.initOptionsPages();
        this.buildLayout();
        this.restoreScroll(scroll);

        this.applyButton.active = false;
        this.undoButton.visible = false;
    }

    /** Each page's list's scroll, by page index (null before the first build). */
    private float[] scrollAmounts() {
        if (this.optionPages.isEmpty()) return null;
        float[] scroll = new float[this.optionPages.size()];
        for (int i = 0; i < scroll.length; i++) {
            VOptionList list = this.optionPages.get(i).getOptionList();
            scroll[i] = list == null ? 0 : list.getScrollAmount();
        }
        return scroll;
    }

    private void restoreScroll(float[] scroll) {
        if (scroll == null) return;
        for (int i = 0; i < Math.min(scroll.length, this.optionPages.size()); i++) {
            VOptionList list = this.optionPages.get(i).getOptionList();
            if (list != null) list.setScrollAmount(scroll[i]);
        }
    }

    private List<OptionDraft> capturePendingOptionDrafts() {
        List<OptionDraft> drafts = new ArrayList<>();
        for (int pageIndex = 0; pageIndex < optionPages.size(); pageIndex++) {
            OptionPage page = optionPages.get(pageIndex);
            for (int blockIndex = 0; blockIndex < page.optionBlocks.length; blockIndex++) {
                Option<?>[] options = page.optionBlocks[blockIndex].options();
                for (int optionIndex = 0; optionIndex < options.length; optionIndex++) {
                    Option<?> option = options[optionIndex];
                    if (option.isChanged()) {
                        drafts.add(new OptionDraft(
                                pageIndex, page.name,
                                blockIndex, page.optionBlocks[blockIndex].title(),
                                optionIndex, option.draftIdentity(), option.getNewValue()));
                    }
                }
            }
        }
        return List.copyOf(drafts);
    }

    private void restoreOptionDrafts(List<OptionDraft> drafts) {
        for (OptionDraft draft : drafts) {
            if (draft.pageIndex() < 0 || draft.pageIndex() >= optionPages.size()) {
                continue;
            }
            OptionPage page = optionPages.get(draft.pageIndex());
            if (!java.util.Objects.equals(draft.pageName(), page.name)) {
                continue;
            }
            if (draft.blockIndex() < 0 || draft.blockIndex() >= page.optionBlocks.length) {
                continue;
            }
            OptionBlock block = page.optionBlocks[draft.blockIndex()];
            if (!java.util.Objects.equals(draft.blockTitle(), block.title())) {
                continue;
            }
            Option<?>[] options = block.options();
            if (draft.optionIndex() < 0 || draft.optionIndex() >= options.length) {
                continue;
            }
            Option<?> option = options[draft.optionIndex()];
            Object value = draft.value();
            if (!draft.optionIdentity().equals(option.draftIdentity())
                    || !option.acceptsDraftValue(value)) {
                continue;
            }
            setOptionNewValue(option, value);
        }
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void setOptionNewValue(Option option, Object value) {
        option.setNewValue(value);
    }

    private record OptionDraft(
            int pageIndex,
            String pageName,
            int blockIndex,
            String blockTitle,
            int optionIndex,
            String optionIdentity,
            Object value) {
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (this.popup != null) {
            this.popup.keyPressed(keyCode);
            return this.afterPopup();
        }
        if (this.modal != null) {
            this.modal.keyPressed(keyCode);
            if (this.modal != null) this.modalPage = this.modal.pageIndex();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_P
                && Screen.hasShiftDown()) {
            Minecraft.getInstance().setScreen(new VideoSettingsScreen(this, Minecraft.getInstance(), Minecraft.getInstance().options));

            return false;
        }

        return super.keyPressed(keyCode, scanCode, modifiers);
    }
}
