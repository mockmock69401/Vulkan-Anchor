package net.vulkanmod.config.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.vulkanmod.config.gui.render.GuiRenderer;
import net.vulkanmod.config.gui.util.VTheme;
import net.vulkanmod.config.gui.widget.VAbstractWidget;
import net.vulkanmod.config.gui.widget.VButtonWidget;
import net.vulkanmod.config.option.Option;
import net.vulkanmod.config.option.OptionPage;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

/**
 * 2026-12-06 (the user: "셰이더 설정 버튼을 누르면 별도의 모달 창이 떠야 해. 모달 창 디자인은 클로드 코드 설정창과 유사하게 하되 마인크래프트 본래
 * 디자인과 통일감이 들도록"): a settings entry's pages (ModSettingsEntry.inModal) in a window over VOptionScreen, laid out as Claude Code's
 * settings: a title bar with the entry's icon and name and a close cross, the pages down a sidebar (the open one a lighter band with the
 * accent at its left) under the entry's on / off switch when it has one (OptionPage.getMasterSwitch), the page's list (with its header,
 * PageHeader, above it), and a footer with Undo, Apply and Done. The
 * window is framed as Minecraft's own (a black outline, a highlight inside its top and left) over a dimmed screen. VOptionScreen hands it
 * every event while it is open; its lists are the pages' own (VOptionScreen.buildLists sizes them to contentBox()).
 */
public class SettingsModal {
    /** The window's box, the sidebar's right edge, the footer's top, and the content's box (the page's header and its list). */
    public record Box(int x0, int y0, int x1, int y1, int sidebarRight, int footerTop, int contentX, int contentY, int contentWidth, int contentBottom) {
        /** The list's top and height under a header of headerHeight (0: none). */
        public int listTop(int headerHeight) {
            return this.contentY + (headerHeight > 0 ? headerHeight + VTheme.LG : 0);
        }
    }

    private static final int MAX_HEIGHT = 420, SCREEN_MARGIN = 14;
    private static final int TITLE_BAR = 22, FOOTER = 28, SIDEBAR = 104, NAV_ITEM = 18;
    /** 2026-12-06 (the user: "기존 탭 버튼보다 조금 더 높게"): the sidebar's on / off switch, taller than a page's item. */
    private static final int SWITCH_ITEM = 26;
    /** 2026-12-06 (the user: "각 세부항목의 상하 패딩을 조금 더 널널하게"): an option's row, in the window and on the video settings screen. */
    public static final int ROW_HEIGHT = 24;
    /** The room right of the list for its scrollbar. */
    private static final int SCROLLBAR_ROOM = 6;

    /** The window's box on a screen of width x height. */
    public static Box layout(int width, int height) {
        //2026-12-06 (the user: "모달 창 최대 너비를 기존 그래픽 옵션 창 너비와 동일하게"): as wide as the video settings' column
        int w = Math.min(VOptionScreen.columnWidth(width), width - 2 * SCREEN_MARGIN);
        int h = Math.min(MAX_HEIGHT, height - 2 * SCREEN_MARGIN);
        int x0 = (width - w) / 2, y0 = (height - h) / 2;
        int x1 = x0 + w, y1 = y0 + h;
        int sidebarRight = x0 + SIDEBAR;
        int footerTop = y1 - FOOTER;
        int contentX = sidebarRight + VTheme.XL;
        int contentY = y0 + TITLE_BAR + VTheme.LG;
        int contentWidth = x1 - VTheme.XL - SCROLLBAR_ROOM - contentX;
        int contentBottom = footerTop - VTheme.MD;
        return new Box(x0, y0, x1, y1, sidebarRight, footerTop, contentX, contentY, contentWidth, contentBottom);
    }

    /** What the window asks of the screen. */
    public interface Host {
        boolean modified();

        void apply();

        void undo();

        void close();

        /** 2026-12-07: the shader pack picked on the screen, for the window's "use another shader" view; null: no such view. */
        default ShaderPackChoice packChoice() {
            return null;
        }

        /** 2026-12-08: opens the options page of the shader pack given (a file name in the shaderpacks folder). */
        default void openPackSettings(String pack) {
        }
    }

    private final ModSettingsEntry entry;
    private final List<OptionPage> pages;
    private final Host host;
    private final Box box;
    private int pageIdx;
    private final List<VButtonWidget> nav = new ArrayList<>();
    /** The entry's on / off switch at the sidebar's top (the shaders' post-processing), or null. */
    private final Option<Boolean> master;
    private final VButtonWidget undoButton, applyButton, doneButton;
    /**
     * 2026-12-07 (the user: "셰이더 설정 내에서 다른 셰이더 사용하기 버튼을 추가해 UI를 만들어줘"): the sidebar's last item, under a hairline at its
     * foot, which shows the shader pack view (ShaderPackPanel) in place of a page; null when the host has no pack choice.
     */
    private final VButtonWidget packsButton;
    private ShaderPackPanel packs;
    private boolean packsOpen;
    /**
     * 2026-12-06 (the user: "모달 창 열고 닫는 트랜지션도 구현해봐줘"): when the window opened (0: shown at once, a rebuild) and when it began
     * to close (0: open). It fades in and rises OPEN_MS, and fades and sinks CLOSE_MS, with the dashboard's ease-out.
     */
    private final long openedAt;
    private long closingAt;
    private static final float OPEN_MS = 200, CLOSE_MS = 150, RISE = 10;

    public SettingsModal(ModSettingsEntry entry, int screenWidth, int screenHeight, int pageIdx, Host host, boolean fadeIn) {
        this.entry = entry;
        this.pages = entry.getPages();
        this.host = host;
        this.box = layout(screenWidth, screenHeight);
        this.pageIdx = Math.max(0, Math.min(pageIdx, this.pages.size() - 1));
        this.openedAt = fadeIn ? net.minecraft.Util.getMillis() : 0;

        Option<Boolean> master = null;
        for (OptionPage p : this.pages) if (master == null) master = p.getMasterSwitch();
        this.master = master;

        int y = this.box.y0() + TITLE_BAR + VTheme.MD;
        if (this.master != null) y += SWITCH_ITEM + 2 * VTheme.MD + 1;
        for (int i = 0; i < this.pages.size(); i++) {
            final int idx = i;
            //2026-12-08: a name wider than the sidebar (a shader pack's "Performance Settings") ends in an ellipsis
            String label = this.pages.get(i).name;
            Font nf = Minecraft.getInstance().font;
            int room = SIDEBAR - 2 * VTheme.SM - 10 - VTheme.SM;
            if (nf.width(label) > room) label = nf.plainSubstrByWidth(label, room - nf.width("…")).stripTrailing() + "…";
            VButtonWidget b = new VButtonWidget(this.box.x0() + VTheme.SM, y, SIDEBAR - 2 * VTheme.SM, NAV_ITEM,
                    Component.literal(label), w -> this.setPage(idx));
            b.setTextLayout(false, 10);
            b.setStyle(VButtonWidget.Style.NAV);
            this.nav.add(b);
            y += NAV_ITEM + 1;
        }

        Font font = Minecraft.getInstance().font;
        int bh = 18, by = this.box.footerTop() + (FOOTER - bh) / 2;
        int x = this.box.x1() - VTheme.LG;
        Component done = net.minecraft.network.chat.CommonComponents.GUI_DONE;
        Component apply = Component.translatable("vulkanmod.options.buttons.apply");
        Component undo = Component.translatable("vulkanmod.options.buttons.undo");
        int w = font.width(done) + 20;
        this.doneButton = new VButtonWidget(x - w, by, w, bh, done, b -> this.host.close());
        x -= w + VTheme.SM;
        w = font.width(apply) + 20;
        this.applyButton = new VButtonWidget(x - w, by, w, bh, apply, b -> this.host.apply()).setStyle(VButtonWidget.Style.PRIMARY);
        x -= w + VTheme.SM;
        w = font.width(undo) + 20;
        this.undoButton = new VButtonWidget(x - w, by, w, bh, undo, b -> this.host.undo());
        if (this.host.packChoice() != null) {
            Component label = Component.translatable("vulkanmod.options.packs.open");
            int bw = SIDEBAR - 2 * VTheme.SM;
            this.packsButton = new VButtonWidget(this.box.x0() + VTheme.SM, this.box.y1() - VTheme.SM - NAV_ITEM, bw, NAV_ITEM,
                    label, b -> this.showPacks());
            //the pages' margin, less when the label would run past the sidebar
            int tw = font.width(label);
            this.packsButton.setTextLayout(false, tw + 10 <= bw - 2 ? 10 : Math.max(2, bw - 2 - tw));
            this.packsButton.setStyle(VButtonWidget.Style.NAV);
        } else {
            this.packsButton = null;
        }
        this.updateButtons();
    }

    public ModSettingsEntry entry() {
        return this.entry;
    }

    public int pageIndex() {
        return this.pageIdx;
    }

    public OptionPage page() {
        return this.pages.get(this.pageIdx);
    }

    public VOptionList list() {
        return this.page().getOptionList();
    }

    public void setPage(int idx) {
        this.pageIdx = Math.max(0, Math.min(idx, this.pages.size() - 1));
        this.packsOpen = false;
    }

    /** Shows the shader pack view in place of the page (a click on the sidebar's last item); nothing when the host has none. */
    public void showPacks() {
        if (this.host.packChoice() == null) return;
        if (this.packs == null) this.packs = new ShaderPackPanel(this.host.packChoice(), this.box, this.host::openPackSettings);
        this.packsOpen = true;
    }

    /** Whether the shader pack view is shown. */
    public boolean packsOpen() {
        return this.packsOpen;
    }

    /** The shader pack view while it is shown, else null. */
    public ShaderPackPanel packs() {
        return this.packsOpen ? this.packs : null;
    }

    private void updateButtons() {
        boolean modified = this.host.modified();
        this.applyButton.active = modified;
        this.undoButton.visible = modified;
    }

    private List<VButtonWidget> buttons() {
        return List.of(this.undoButton, this.applyButton, this.doneButton);
    }

    // ---- the transition ----

    /** Starts closing (VOptionScreen drops the window once closed()). */
    public void startClose() {
        if (this.closingAt == 0) this.closingAt = Math.max(1, net.minecraft.Util.getMillis());
    }

    public boolean closing() {
        return this.closingAt != 0;
    }

    /** Whether the close has played out. */
    public boolean closed() {
        return this.closingAt != 0 && net.minecraft.Util.getMillis() - this.closingAt >= CLOSE_MS;
    }

    /** How far the window is shown: 0 hidden .. 1 open. */
    public float shown() {
        long now = net.minecraft.Util.getMillis();
        if (this.closingAt != 0) return 1 - VTheme.easeOut((now - this.closingAt) / CLOSE_MS);
        return this.openedAt == 0 ? 1 : VTheme.easeOut((now - this.openedAt) / OPEN_MS);
    }

    /** How far below its place the window is drawn now (it rises as it opens). */
    public float offsetY() {
        return (1 - this.shown()) * RISE;
    }

    /** The dim behind the window, as far as it is shown. */
    public void renderScrim(int screenWidth, int screenHeight) {
        GuiRenderer.fill(0, 0, screenWidth, screenHeight, VTheme.alpha(VTheme.SCRIM, this.shown()));
    }

    // ---- drawing ----

    private boolean overClose(double mx, double my) {
        int cx = this.box.x1() - TITLE_BAR;
        return mx >= cx && mx < this.box.x1() && my >= this.box.y0() && my < this.box.y0() + TITLE_BAR;
    }

    public void render(int mouseX, int mouseY, int screenWidth, int screenHeight) {
        this.updateButtons();
        Box b = this.box;
        Font font = Minecraft.getInstance().font;
        GuiRenderer.frame(b.x0(), b.y0(), b.x1(), b.y1(), VTheme.GROUND);
        //the title bar, the sidebar and the footer: the darker band
        GuiRenderer.fill(b.x0() + 1, b.y0() + 1, b.x1(), b.y0() + TITLE_BAR, VTheme.GROUND_DEEP);
        GuiRenderer.fill(b.x0() + 1, b.y0() + TITLE_BAR, b.sidebarRight(), b.y1(), VTheme.GROUND_DEEP);
        GuiRenderer.fill(b.sidebarRight(), b.footerTop(), b.x1(), b.y1(), VTheme.GROUND_DEEP);
        GuiRenderer.fill(b.x0() + 1, b.y0() + TITLE_BAR, b.x1(), b.y0() + TITLE_BAR + 1, VTheme.BORDER_LINE);
        GuiRenderer.fill(b.sidebarRight(), b.y0() + TITLE_BAR + 1, b.sidebarRight() + 1, b.y1(), VTheme.BORDER_LINE);
        GuiRenderer.fill(b.sidebarRight() + 1, b.footerTop(), b.x1(), b.footerTop() + 1, VTheme.BORDER_LINE);

        //title: the entry's icon and name, the close cross
        int iconSize = 14;
        GuiRenderer.guiGraphics.blit(this.entry.getIcon(), b.x0() + VTheme.MD, b.y0() + (TITLE_BAR - iconSize) / 2, 0f, 0f, iconSize, iconSize, iconSize, iconSize);
        Component title = Component.translatable("vulkanmod.options.modal.title", this.entry.modName.getString())
                .withStyle(net.minecraft.ChatFormatting.BOLD);
        GuiRenderer.drawString(font, title, b.x0() + VTheme.MD + iconSize + VTheme.MD, b.y0() + (TITLE_BAR - 8) / 2, VTheme.FG);
        boolean overClose = this.overClose(mouseX, mouseY);
        int cx = b.x1() - TITLE_BAR;
        if (overClose) GuiRenderer.fill(cx + 3, b.y0() + 3, b.x1() - 3, b.y0() + TITLE_BAR - 3, VTheme.SELECTED);
        GuiRenderer.cross(cx + (TITLE_BAR - 7) / 2, b.y0() + (TITLE_BAR - 7) / 2, 7, overClose ? VTheme.FG : VTheme.FG_MUTED);

        //the sidebar: the switch, a hairline, the pages
        if (this.master != null) this.renderSwitch(mouseX, mouseY);
        for (int i = 0; i < this.nav.size(); i++) {
            VButtonWidget n = this.nav.get(i);
            n.setSelected(!this.packsOpen && i == this.pageIdx);
            n.updateState(mouseX, mouseY);
            n.render(mouseX, mouseY);
        }
        if (this.packsButton != null) this.renderPacksButton(mouseX, mouseY);

        if (this.packsOpen) {
            this.packs.render(mouseX, mouseY);
        } else {
            //the page: its header, its list (2026-12-06, the user: "최상단 텍스트 (화면, 대기, 조명 등)은 따로 텍스트를 넣지 말고": the sidebar names it)
            OptionPage page = this.page();
            PageHeader header = page.getHeader();
            if (header != null) header.render(b.contentX(), b.contentY(), b.contentWidth(), mouseX, mouseY);
            VOptionList list = page.getOptionList();
            list.updateState(mouseX, mouseY);
            list.renderWidget(mouseX, mouseY);
        }

        //the footer: whether anything waits for Apply, and the buttons
        if (this.host.modified()) {
            int fy = b.footerTop() + (FOOTER - 8) / 2;
            GuiRenderer.fill(b.sidebarRight() + VTheme.XL, fy + 2, b.sidebarRight() + VTheme.XL + 4, fy + 6, VTheme.WARN);
            GuiRenderer.drawString(font, Component.translatable("vulkanmod.options.modal.pending"), b.sidebarRight() + VTheme.XL + 8, fy, VTheme.FG_MUTED);
        }
        for (VButtonWidget button : this.buttons()) {
            button.updateState(mouseX, mouseY);
            button.render(mouseX, mouseY);
        }
    }

    /** The sidebar's last item: a hairline above it, and a small dot in its top right corner while a pack is in use. */
    private void renderPacksButton(int mouseX, int mouseY) {
        VButtonWidget p = this.packsButton;
        GuiRenderer.fill(p.x + 2, p.y - VTheme.SM - 1, p.x + p.getWidth() - 2, p.y - VTheme.SM, VTheme.BORDER_LINE);
        p.setSelected(this.packsOpen);
        p.updateState(mouseX, mouseY);
        p.render(mouseX, mouseY);
        if (this.host.packChoice().applied() != null) {
            int dx = p.x + p.getWidth() - 5, dy = p.y + 2;
            GuiRenderer.fill(dx, dy, dx + 3, dy + 3, VTheme.OK);
        }
    }

    /** The switch's box: x0, y0, x1, y1. */
    private int[] switchBox() {
        int x0 = this.box.x0() + VTheme.SM, y0 = this.box.y0() + TITLE_BAR + VTheme.MD;
        return new int[]{x0, y0, this.box.x0() + SIDEBAR - VTheme.SM, y0 + SWITCH_ITEM};
    }

    private boolean overSwitch(double mx, double my) {
        if (this.master == null) return false;
        int[] s = this.switchBox();
        return mx >= s[0] && mx < s[2] && my >= s[1] && my < s[3];
    }

    /** The switch: its name left, a pixel toggle right (the accent when on), a band under the mouse; a hairline under it. */
    private void renderSwitch(int mouseX, int mouseY) {
        Font font = Minecraft.getInstance().font;
        int[] s = this.switchBox();
        boolean over = this.overSwitch(mouseX, mouseY);
        boolean on = Boolean.TRUE.equals(this.master.getNewValue());
        if (over) GuiRenderer.fill(s[0], s[1], s[2], s[3], VTheme.HOVER);
        int ty = s[1] + (SWITCH_ITEM - 8) / 2;
        Component name = this.master.getName().copy().withStyle(net.minecraft.ChatFormatting.BOLD);
        GuiRenderer.drawString(font, name, s[0] + 6, ty, VTheme.FG);
        //changed and not yet applied: a dot after the name, as the rows' (OptionWidget)
        if (this.master.isChanged()) {
            int nx = s[0] + 6 + font.width(name) + 4;
            GuiRenderer.fill(nx, ty + 3, nx + 3, ty + 6, VTheme.WARN);
        }
        int tw = 22, th = 10, x1 = s[2] - 6, x0 = x1 - tw, y0 = s[1] + (SWITCH_ITEM - th) / 2, y1 = y0 + th;
        GuiRenderer.fill(x0, y0, x1, y1, on ? (over ? VTheme.CONTROL_HOVER : VTheme.CONTROL) : (over ? VTheme.FG_DISABLED : VTheme.TRACK));
        GuiRenderer.renderBorder(x0 - 1, y0 - 1, x1 + 1, y1 + 1, 1, 0x66000000);
        int knobX = on ? x1 - 9 : x0 + 1;
        GuiRenderer.fill(knobX, y0 + 1, knobX + 8, y1 - 1, on ? VTheme.GROUND_DEEP : VTheme.KNOB);
        GuiRenderer.fill(knobX, y1 - 2, knobX + 8, y1 - 1, 0x40000000);
        int ly = s[3] + VTheme.MD;
        GuiRenderer.fill(s[0] + 2, ly, s[2] - 2, ly + 1, VTheme.BORDER_LINE);
    }

    /** The switch flipped, as a click on it does (VisualsOptionScreenPilot: vm switch). */
    public void toggleSwitch() {
        if (this.master == null) return;
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
        this.master.setNewValue(!Boolean.TRUE.equals(this.master.getNewValue()));
    }

    /** The option or button under the mouse (its tooltip), or null. */
    public VAbstractWidget hoveredWidget(double mouseX, double mouseY) {
        for (VButtonWidget button : this.buttons()) if (button.isVisible() && button.isMouseOver(mouseX, mouseY)) return null;
        if (this.packsOpen) return null;
        return this.list().getHoveredWidget(mouseX, mouseY);
    }

    /** The page header's tooltip for the mouse, or null. */
    public List<Component> headerTooltip(double mouseX, double mouseY) {
        if (this.overSwitch(mouseX, mouseY)) {
            Component tip = this.master.getTooltip();
            return tip == null ? null : List.of(this.master.getName().copy().withStyle(net.minecraft.ChatFormatting.BOLD), tip);
        }
        if (this.packsButton != null && this.packsButton.isMouseOver(mouseX, mouseY)) {
            return List.of(Component.translatable("vulkanmod.options.packs.open").withStyle(net.minecraft.ChatFormatting.BOLD),
                    Component.translatable("vulkanmod.options.packs.open.tooltip"));
        }
        if (this.packsOpen) return this.packs.overButton(mouseX, mouseY) ? null : this.packs.tooltip(mouseX, mouseY);
        PageHeader header = this.page().getHeader();
        if (header == null) return null;
        return header.tooltip(this.box.contentX(), this.box.contentY(), this.box.contentWidth(), mouseX, mouseY);
    }

    /** Whether the tooltip for the mouse is the page header's and shows at once (the colour preview's). */
    public boolean headerTooltipAtOnce(double mouseX, double mouseY) {
        if (this.packsOpen) return false;
        PageHeader header = this.page().getHeader();
        return header != null && header.tooltipAtOnce() && !this.overSwitch(mouseX, mouseY);
    }

    /** The open page's header's box (x0, y0, x1, y1), or null when it has none. */
    public int[] headerBox() {
        if (this.packsOpen) return null;
        PageHeader header = this.page().getHeader();
        if (header == null) return null;
        int y = this.box.contentY();
        return new int[]{this.box.contentX() - 1, y - 1, this.box.contentX() + this.box.contentWidth() + 1, y + header.height(this.box.contentWidth()) + 1};
    }

    public boolean isInside(double mx, double my) {
        return mx >= this.box.x0() && my >= this.box.y0() && mx < this.box.x1() && my < this.box.y1();
    }

    // ---- input ----

    public boolean mouseClicked(double mx, double my, int button) {
        if (this.closingAt != 0) return true;
        if (!this.isInside(mx, my)) {
            //a click on the dimmed screen closes the window, as Claude's settings
            if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT) this.host.close();
            return true;
        }
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT && this.overClose(mx, my)) {
            Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
            this.host.close();
            return true;
        }
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT && this.overSwitch(mx, my)) {
            this.toggleSwitch();
            return true;
        }
        for (VButtonWidget n : this.nav) if (n.mouseClicked(mx, my, button)) return true;
        if (this.packsButton != null && this.packsButton.mouseClicked(mx, my, button)) return true;
        for (VButtonWidget b : this.buttons()) if (b.isVisible() && b.mouseClicked(mx, my, button)) return true;
        if (this.packsOpen) {
            this.packs.mouseClicked(mx, my, button);
            return true;
        }
        PageHeader header = this.page().getHeader();
        if (header != null && header.mouseClicked(this.box.contentX(), this.box.contentY(), this.box.contentWidth(), mx, my, button)) return true;
        this.list().mouseClicked(mx, my, button);
        return true;
    }

    public void mouseReleased(double mx, double my, int button) {
        if (!this.packsOpen) this.list().mouseReleased(mx, my, button);
    }

    public void mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (!this.packsOpen) this.list().mouseDragged(mx, my, button, dx, dy);
    }

    public void mouseScrolled(double mx, double my, double amount) {
        if (mx >= this.box.x0() && mx < this.box.sidebarRight()) {
            return;
        }
        if (this.packsOpen) {
            this.packs.mouseScrolled(amount);
            return;
        }
        this.list().mouseScrolled(mx, my, amount);
    }

    /** A key: Escape closes the window; Page Up / Down (or Ctrl + Tab) go through its pages. */
    public boolean keyPressed(int keyCode) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            this.host.close();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_PAGE_DOWN) this.setPage(this.pageIdx + 1);
        if (keyCode == GLFW.GLFW_KEY_PAGE_UP) this.setPage(this.pageIdx - 1);
        return true;
    }
}
