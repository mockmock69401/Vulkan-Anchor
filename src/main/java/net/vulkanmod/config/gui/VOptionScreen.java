package net.vulkanmod.config.gui;

import com.google.common.collect.Lists;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.ChatFormatting;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.VideoSettingsScreen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.vulkanmod.config.UpdateChecker;
import net.vulkanmod.Initializer;
import net.vulkanmod.config.RenderScale;
import net.vulkanmod.config.gui.page.OptionPageContent;
import net.vulkanmod.config.gui.page.SettingsPageContent;
import net.vulkanmod.config.gui.render.GuiRenderer;
import net.vulkanmod.config.gui.util.SearchHelper;
import net.vulkanmod.config.gui.util.VGuiConstants;
import net.vulkanmod.config.gui.widget.*;
import net.vulkanmod.config.option.*;
import net.vulkanmod.vulkan.util.ColorUtil;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

public class VOptionScreen extends Screen {
    public final static int MARGIN = 10;

    private final Screen parent;

    private final List<ModSettingsEntry> modSettingsEntries;

    private final List<OptionPage> optionPages;
    private final List<SettingsPageContent> pageContents;
    private List<OptionDraft> pendingDraftsToRestore = List.of();
    private boolean applyingSettings;
    private OptionPage searchResultsPage;

    private int currentListIdx = 0;
    private String selectedPageId;
    private boolean isSearchActive = false;

    //2026-11-29 (the user: "sodium쪽 세팅 UI처럼 페이지 가로를 가운데로"): the page buttons, the list and its scrollbar form one column
    // centred on the screen; contentLeft and contentRight are its edges, listLeft and listWidth the option list's
    private int contentLeft;
    private int contentRight;
    private int listLeft;
    private int listWidth;

    /** Set only by VisualsOptionScreenPilot (vm hover): the widget the screen renders as hovered, to shoot its tooltip. */
    private VAbstractWidget pilotHover;

    private VButtonWidget applyButton;
    private VButtonWidget undoButton;

    private VTextInputWidget searchField;

    private final List<VAbstractWidget> iconWidgets = Lists.newArrayList();
    private final List<VButtonWidget> pageButtons = Lists.newArrayList();
    private final List<VButtonWidget> buttons = Lists.newArrayList();

    /** 2026-11-10 (session 8): the colour picker over the screen (ColourOptionWidget), null when none; modal while open. */
    private ColourPickerPopup popup;


    public VOptionScreen(Component title, Screen parent) {
        super(title);
        this.parent = parent;

        this.optionPages = new ArrayList<>();
        this.pageContents = new ArrayList<>();
        this.modSettingsEntries = new ArrayList<>(ModSettingsRegistry.INSTANCE.getModEntries());
    }

    @Override
    protected void init() {
        //a resize rebuilds the options: a picker open on the old ones is dropped
        this.popup = null;
        if (this.isSearchActive) {
            this.isSearchActive = false;
            this.searchResultsPage = null;
        }
        this.initOptionsPages();

        if (this.pageContents.isEmpty()) {
            throw new IllegalStateException("Default Options weren't added!");
        }

        this.buildLayout();

        this.updateState();
    }

    private static final int LIST_TOP = 32, LIST_BOTTOM = 40, ITEM_HEIGHT = 20, LIST_MAX_WIDTH = 420;
    /** The gap between the page buttons and the list, and the scrollbar's room right of the list. */
    private static final int PAGE_GAP = 6, SCROLLBAR_ROOM = 4;

    private void computeColumn() {
        int fixed = VGuiConstants.PAGE_BUTTON_WIDTH + PAGE_GAP + SCROLLBAR_ROOM;
        this.listWidth = Math.max(120, Math.min(this.width - 2 * MARGIN - fixed, LIST_MAX_WIDTH));
        int contentWidth = fixed + this.listWidth;
        this.contentLeft = Math.max(MARGIN, (this.width - contentWidth) / 2);
        this.contentRight = this.contentLeft + contentWidth;
        this.listLeft = this.contentLeft + VGuiConstants.PAGE_BUTTON_WIDTH + PAGE_GAP;
    }

    private void buildLayout() {
        this.computeColumn();
        this.buildLists(this.listLeft, LIST_TOP, this.listWidth, this.height - LIST_TOP - LIST_BOTTOM, ITEM_HEIGHT);

        this.searchField = createSearchField();

        this.buildPage();
    }

    private void initOptionsPages() {
        List<OptionDraft> preservedDrafts = applyingSettings
                ? List.of()
                : capturePendingOptionDrafts();
        this.optionPages.clear();
        this.pageContents.clear();

        int groupIndex = 0;
        for (var modPageSet : this.modSettingsEntries) {
            modPageSet.initPages();
            int pageIndex = 0;
            for (OptionPage page : modPageSet.getPages()) {
                this.optionPages.add(page);
                this.pageContents.add(new OptionPageContent(
                        "options:" + groupIndex + ":" + pageIndex, page));
                pageIndex++;
            }
            groupIndex++;
        }

        this.pendingDraftsToRestore = preservedDrafts;

        if (selectedPageId == null && !pageContents.isEmpty()) {
            selectedPageId = pageContents.getFirst().id();
        }
        currentListIdx = indexOfPage(selectedPageId);
        if (currentListIdx < 0) {
            currentListIdx = 0;
            selectedPageId = pageContents.getFirst().id();
        }
    }

    private VTextInputWidget createSearchField() {
        int padding = 10;
        int kofiWidth = Minecraft.getInstance().font.width(Component.translatable("vulkanmod.options.buttons.kofi")) + padding;
        int topBarRight = this.contentRight - kofiWidth - VGuiConstants.WIDGET_MARGIN;

        if (UpdateChecker.isUpdateAvailable()) {
            int updateWidth = minecraft.font.width(Component.translatable("vulkanmod.options.buttons.update_available")) + padding;
            topBarRight -= updateWidth + VGuiConstants.WIDGET_MARGIN;
        }

        int width = Math.max(40, topBarRight - this.listLeft);

        return new VTextInputWidget(
                this.listLeft, 4,
                width, VGuiConstants.WIDGET_HEIGHT,
                Component.translatable("vulkanmod.options.searchFieldPlaceholder"),
                widget -> performSearch(widget.getInput())
        );
    }

    private void buildLists(int left, int top, int listWidth, int listHeight, int itemHeight) {
        for (SettingsPageContent page : this.pageContents) {
            page.initialize(left, top, listWidth, listHeight, itemHeight);
        }
        restoreOptionDrafts(pendingDraftsToRestore);
        pendingDraftsToRestore = List.of();
        for (OptionPage page : optionPages) {
            page.updateOptionStates();
        }
    }

    private void performSearch(String query) {
        if (query == null || query.trim().isEmpty()) {
            isSearchActive = false;
            this.currentListIdx = 0;
            this.selectedPageId = this.pageContents.getFirst().id();
            buildPage();
            return;
        }

        String searchTerm = query.toLowerCase().trim();
        List<OptionBlock> searchResults = new ArrayList<>();

        for (OptionPage page : this.optionPages) {
            List<Option<?>> matchingOptions = new ArrayList<>();

            for (OptionBlock block : page.optionBlocks) {
                for (Option<?> option : block.options()) {
                    boolean matches = false;

                    String optionName = option.getName().getString().toLowerCase();
                    String optionTooltip = option.getTooltip() != null ?
                            option.getTooltip().getString().toLowerCase() : "";
                    String displayedValue = option.getDisplayedValue().getString().toLowerCase();

                    if (optionName.contains(searchTerm) ||
                            optionTooltip.contains(searchTerm) ||
                            displayedValue.contains(searchTerm)) {
                        matches = true;
                    }

                    else if (option instanceof CyclingOption<?> cycling) {
                        if (SearchHelper.matchesAnyValue(cycling, searchTerm)) {
                            matches = true;
                        }
                    }

                    if (matches) {
                        matchingOptions.add(option);
                    }
                }
            }

            if (!matchingOptions.isEmpty()) {
                searchResults.add(new OptionBlock("§l" + page.name,
                        matchingOptions.toArray(new Option<?>[0])));
                searchResults.add(new OptionBlock("", new Option<?>[0]));
            }
        }

        searchResultsPage = new OptionPage(
                "Search Results",
                searchResults.toArray(new OptionBlock[0])
        );

        searchResultsPage.createList(this.listLeft, LIST_TOP, this.listWidth, this.height - LIST_TOP - LIST_BOTTOM, ITEM_HEIGHT);

        isSearchActive = true;
        buildPage();
    }

    private void buildPage() {
        this.buttons.clear();
        this.pageButtons.clear();
        this.iconWidgets.clear();

        String savedInput = this.searchField != null ? this.searchField.getInput() : "";
        boolean savedFocused = this.searchField != null && this.searchField.focused;
        boolean savedSelected = this.searchField != null && this.searchField.selected;

        this.setFocused(null);
        this.clearWidgets();

        int x = this.contentLeft;
        int y = 4;

        int width = VGuiConstants.PAGE_BUTTON_WIDTH;
        int j = 0;
        for (var modEntry : this.modSettingsEntries) {
            ModIconWidget iconWidget = new ModIconWidget(modEntry.modName, modEntry.getIcon(), x, y, width, 28);
            this.iconWidgets.add(iconWidget);
            this.addWidget(iconWidget);
            y += 28;

            var pages = modEntry.getPages();
            for (OptionPage ignored : pages) {
                SettingsPageContent page = this.pageContents.get(j);
                final int finalIdx = j;
                VButtonWidget widget = new VButtonWidget(x, y, width, VGuiConstants.WIDGET_HEIGHT,
                        page.title(), button -> this.setOptionList(finalIdx));
                widget.setTextLayout(false, 12);
                this.buttons.add(widget);
                this.pageButtons.add(widget);
                this.addWidget(widget);

                y += VGuiConstants.WIDGET_HEIGHT;
                j++;
            }
        }

        if (!isSearchActive) {
            this.pageButtons.get(this.currentListIdx).setSelected(true);
            this.addWidget(this.pageContents.get(this.currentListIdx).listener());
        } else {
            if (searchResultsPage != null) {
                VOptionList searchList = searchResultsPage.getOptionList();
                this.addWidget(searchList);
                searchResultsPage.updateOptionStates();
            }
        }

        this.addButtonsWithSearchBar();

        this.searchField.setInput(savedInput);
        if (savedFocused) {
            this.searchField.setFocused(true);
            this.searchField.setSelected(savedSelected);
        }
        this.updateState();
    }

    @SuppressWarnings("DuplicatedCode")
    private void addButtonsWithSearchBar() {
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

        buttonWidth = Minecraft.getInstance().font.width(Component.translatable("vulkanmod.options.buttons.undo")) + 2 * padding;
        x0 -= (buttonWidth + VGuiConstants.WIDGET_MARGIN);
        this.undoButton = new VButtonWidget(x0, y0, buttonWidth, VGuiConstants.WIDGET_HEIGHT,
                Component.translatable("vulkanmod.options.buttons.undo"), button -> undo());

        int kofiWidth = Minecraft.getInstance().font.width(Component.translatable("vulkanmod.options.buttons.kofi")) + padding;

        int kofiX = this.contentRight - kofiWidth;
        VButtonWidget supportButton = new VButtonWidget(kofiX, 4, kofiWidth, VGuiConstants.WIDGET_HEIGHT,
                Component.translatable("vulkanmod.options.buttons.kofi"),
                button -> Util.getPlatform().openUri("https://ko-fi.com/rindw"));

        this.buttons.add(this.applyButton);
        this.buttons.add(doneButton);
        this.buttons.add(supportButton);
        this.buttons.add(this.undoButton);

        this.addWidget(this.applyButton);
        this.addWidget(doneButton);
        this.addWidget(supportButton);
        this.addWidget(this.undoButton);
        this.addWidget(this.searchField);

        if (UpdateChecker.isUpdateAvailable()) {
            assert minecraft != null;
            int updateWidth = minecraft.font.width(Component.translatable("vulkanmod.options.buttons.update_available")) + padding;
            var updateButton = new VButtonWidget(
                    kofiX - updateWidth - VGuiConstants.WIDGET_MARGIN, 4,
                    updateWidth, VGuiConstants.WIDGET_HEIGHT,
                    Component.translatable("vulkanmod.options.buttons.update_available").withStyle(ChatFormatting.UNDERLINE),
                    button -> Util.getPlatform().openUri(UpdateChecker.RELEASES_URL)
            );
            this.buttons.add(updateButton);
            this.addWidget(updateButton);
        }
    }

    /** 2026-11-10 (session 8): shows the colour picker over the screen; it takes every click and key until it closes. */
    public void openPopup(ColourPickerPopup popup) {
        this.popup = popup;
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
        return super.mouseDragged(mouseX, mouseY, button, deltaX, deltaY);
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
        }
        GuiRenderer.guiGraphics = guiGraphics;
        this.renderBackground(guiGraphics, 0, 0, delta);

        GuiRenderer.guiGraphics = guiGraphics;
        GuiRenderer.pose = guiGraphics.pose();
        RenderSystem.enableBlend();

        VOptionList searchList = null;
        SettingsPageContent currentContent = null;
        if (isSearchActive && searchResultsPage != null) {
            searchList = searchResultsPage.getOptionList();
            searchList.updateState(mouseX, mouseY);
            searchList.renderWidget(mouseX, mouseY);
        } else {
            currentContent = this.pageContents.get(this.currentListIdx);
            currentContent.updateAvailability();
            currentContent.render(guiGraphics, mouseX, mouseY, delta);
        }

        for (var widget : iconWidgets) {
            widget.render(mouseX, mouseY);
        }

        for (VButtonWidget button : buttons) {
            button.updateState(mouseX, mouseY);
            button.render(mouseX, mouseY);
        }
        searchField.updateState(mouseX, mouseY);
        searchField.render(mouseX, mouseY);

        VAbstractWidget hoveredWidget = null;

        for (var b : buttons) {
            if (b.isMouseOver(mouseX, mouseY)) {
                hoveredWidget = b;
                break;
            }
        }

        if (hoveredWidget == null) {
            if (searchList != null) {
                hoveredWidget = searchList.getHoveredWidget(mouseX, mouseY);
            } else if (currentContent != null) {
                hoveredWidget = currentContent.getHoveredWidget(mouseX, mouseY);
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

        if (hoveredWidget != null) {
            //as the picker: the list's batched text first, so the popover covers it
            guiGraphics.flush();
            guiGraphics.pose().pushPose();
            guiGraphics.pose().translate(0, 0, 400);
            this.renderPopover(hoveredWidget);
            guiGraphics.pose().popPose();
        }
    }

    private static final int POPOVER_PADDING = 5, POPOVER_GAP = 6, POPOVER_MAX_WIDTH = 220, POPOVER_MIN_WIDTH = 140, LINE_HEIGHT = 10;

    /**
     * 2026-11-29 (the user: "툴팁은 호버할 때 팝오버로"): the hovered option's tooltip in a box beside it, at its height: right of the
     * list when there is room, else left of it (over the page buttons), else under the option (or over it at the screen's bottom).
     */
    private void renderPopover(VAbstractWidget widget) {
        int listRight = this.listLeft + this.listWidth + SCROLLBAR_ROOM;
        int rightRoom = this.width - MARGIN - (listRight + POPOVER_GAP);
        int leftRoom = this.listLeft - POPOVER_GAP - MARGIN;

        int boxWidth;
        int x;
        boolean beside = true;
        if (rightRoom >= POPOVER_MIN_WIDTH) {
            boxWidth = Math.min(POPOVER_MAX_WIDTH, rightRoom);
            x = listRight + POPOVER_GAP;
        } else if (leftRoom >= POPOVER_MIN_WIDTH) {
            boxWidth = Math.min(POPOVER_MAX_WIDTH, leftRoom);
            x = this.listLeft - POPOVER_GAP - boxWidth;
        } else {
            boxWidth = Math.min(widget.width, this.width - 2 * MARGIN);
            x = widget.x;
            beside = false;
        }

        var lines = this.getWidgetTooltip(widget, boxWidth - 2 * POPOVER_PADDING);
        if (lines.isEmpty()) {
            return;
        }
        int textWidth = GuiRenderer.getMaxTextWidth(this.font, lines);
        boxWidth = Math.min(boxWidth, textWidth + 2 * POPOVER_PADDING);
        if (beside && x < this.listLeft) x = this.listLeft - POPOVER_GAP - boxWidth;
        int boxHeight = lines.size() * LINE_HEIGHT + 2 * POPOVER_PADDING - 2;

        int y;
        if (beside) {
            y = widget.y + (widget.height - boxHeight) / 2;
        } else {
            y = widget.y + widget.height + 2;
            if (y + boxHeight > this.height - 4) y = widget.y - boxHeight - 2;
        }
        y = Math.max(4, Math.min(y, this.height - boxHeight - 4));

        GuiRenderer.fill(x, y, x + boxWidth, y + boxHeight, ColorUtil.ARGB.pack(0.04f, 0.04f, 0.05f, 0.92f));
        GuiRenderer.renderBorder(x, y, x + boxWidth, y + boxHeight, 1, VGuiConstants.COLOR_RED);

        int textY = y + POPOVER_PADDING;
        for (var text : lines) {
            GuiRenderer.drawString(this.font, text, x + POPOVER_PADDING, textY, 0xffffffff);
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

    private void updateState() {
        if (this.applyButton == null || this.undoButton == null) return;
        boolean modified = hasPendingSettings();

        this.applyButton.active = modified;
        this.undoButton.visible = modified;
    }

    private void setOptionList(int i) {
        if (i < 0 || i >= this.pageContents.size()) {
            return;
        }
        this.currentListIdx = i;
        this.selectedPageId = this.pageContents.get(i).id();
        this.isSearchActive = false;

        this.searchField.setInput("");
        this.searchField.setFocused(false);

        this.pageContents.get(i).onSelected();

        this.buildPage();

        this.pageButtons.get(i).setSelected(true);
    }

    private void undo() {
        for (OptionPage page : this.optionPages) {
            page.resetToOriginalState();
            page.updateOptionStates();
        }

        buildPage();
        updateState();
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
            this.minecraft.resizeDisplay();
            this.updateState();
        } else {
            this.rebuildPagesFromCurrentOptions();
        }
    }

    private void rebuildPagesFromCurrentOptions() {
        this.isSearchActive = false;
        this.searchResultsPage = null;

        this.initOptionsPages();
        this.buildLayout();

        this.applyButton.active = false;
        this.undoButton.visible = false;
    }

    private boolean hasPendingSettings() {
        return pendingSettingsCount() > 0;
    }

    private int pendingSettingsCount() {
        int changed = 0;
        for (OptionPage page : this.optionPages) {
            for (OptionBlock block : page.optionBlocks) {
                for (Option<?> option : block.options()) {
                    if (option.isChanged()) {
                        changed++;
                    }
                }
            }
        }
        return changed;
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

    private int indexOfPage(String pageId) {
        if (pageId == null) {
            return -1;
        }
        for (int i = 0; i < pageContents.size(); i++) {
            if (pageId.equals(pageContents.get(i).id())) {
                return i;
            }
        }
        return -1;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (this.popup != null) {
            this.popup.keyPressed(keyCode);
            return this.afterPopup();
        }
        if (Screen.hasControlDown() && keyCode == GLFW.GLFW_KEY_L) {
            this.setFocused(searchField);
            searchField.setFocused(true);
            searchField.setSelected(true);

            return true;
        }

        if (keyCode == GLFW.GLFW_KEY_ESCAPE && this.isSearchActive) {
            this.isSearchActive = false;
            this.searchField.setInput("");
            this.searchField.setFocused(false);
            this.buildPage();
            this.pageButtons.get(this.currentListIdx).setSelected(true);
            return true;
        }


        if (!this.searchField.focused
                && keyCode == GLFW.GLFW_KEY_P
                && Screen.hasShiftDown()) {
            Minecraft.getInstance().setScreen(new VideoSettingsScreen(this, Minecraft.getInstance(), Minecraft.getInstance().options));

            return false;
        }

        return super.keyPressed(keyCode, scanCode, modifiers);
    }
}
