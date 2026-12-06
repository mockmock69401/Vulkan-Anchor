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
import net.vulkanmod.config.option.OptionPage;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

/**
 * 2026-12-06 (the user: "셰이더 설정 버튼을 누르면 별도의 모달 창이 떠야 해. 모달 창 디자인은 클로드 코드 설정창과 유사하게 하되 마인크래프트 본래
 * 디자인과 통일감이 들도록"): a settings entry's pages (ModSettingsEntry.inModal) in a window over VOptionScreen, laid out as Claude Code's
 * settings: a title bar with the entry's icon and name and a close cross, the pages down a sidebar (the open one a lighter band with the
 * accent at its left), the page's name and its list (with its header, PageHeader, above it), and a footer with Undo, Apply and Done. The
 * window is framed as Minecraft's own (a black outline, a highlight inside its top and left) over a dimmed screen. VOptionScreen hands it
 * every event while it is open; its lists are the pages' own (VOptionScreen.buildLists sizes them to contentBox()).
 */
public class SettingsModal {
    /** The window's box, the sidebar's right edge, the footer's top, and the content's box (the page's name, its header, its list). */
    public record Box(int x0, int y0, int x1, int y1, int sidebarRight, int footerTop, int contentX, int contentY, int contentWidth, int contentBottom) {
        /** The list's top and height under a header of headerHeight (0: none). */
        public int listTop(int headerHeight) {
            return this.contentY + HEADING + (headerHeight > 0 ? headerHeight + VTheme.LG : 0);
        }
    }

    private static final int MAX_WIDTH = 620, MAX_HEIGHT = 420, SCREEN_MARGIN = 14;
    private static final int TITLE_BAR = 22, FOOTER = 28, SIDEBAR = 104, NAV_ITEM = 18;
    /** The page's name above its list. */
    static final int HEADING = 18;
    /** The room right of the list for its scrollbar. */
    private static final int SCROLLBAR_ROOM = 6;

    /** The window's box on a screen of width x height. */
    public static Box layout(int width, int height) {
        int w = Math.min(MAX_WIDTH, width - 2 * SCREEN_MARGIN);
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
    }

    private final ModSettingsEntry entry;
    private final List<OptionPage> pages;
    private final Host host;
    private final Box box;
    private int pageIdx;
    private final List<VButtonWidget> nav = new ArrayList<>();
    private final VButtonWidget undoButton, applyButton, doneButton;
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

        int y = this.box.y0() + TITLE_BAR + VTheme.MD;
        for (int i = 0; i < this.pages.size(); i++) {
            final int idx = i;
            VButtonWidget b = new VButtonWidget(this.box.x0() + VTheme.SM, y, SIDEBAR - 2 * VTheme.SM, NAV_ITEM,
                    Component.literal(this.pages.get(i).name), w -> this.setPage(idx));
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

        //the sidebar
        for (int i = 0; i < this.nav.size(); i++) {
            VButtonWidget n = this.nav.get(i);
            n.setSelected(i == this.pageIdx);
            n.updateState(mouseX, mouseY);
            n.render(mouseX, mouseY);
        }

        //the page: its name, its header, its list
        OptionPage page = this.page();
        GuiRenderer.drawString(font, Component.literal(page.name).withStyle(net.minecraft.ChatFormatting.BOLD), b.contentX() + 2, b.contentY() + 2, VTheme.FG);
        PageHeader header = page.getHeader();
        if (header != null) header.render(b.contentX(), b.contentY() + HEADING, b.contentWidth(), mouseX, mouseY);
        VOptionList list = page.getOptionList();
        list.updateState(mouseX, mouseY);
        list.renderWidget(mouseX, mouseY);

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

    /** The option or button under the mouse (its tooltip), or null. */
    public VAbstractWidget hoveredWidget(double mouseX, double mouseY) {
        for (VButtonWidget button : this.buttons()) if (button.isVisible() && button.isMouseOver(mouseX, mouseY)) return null;
        return this.list().getHoveredWidget(mouseX, mouseY);
    }

    /** The page header's tooltip for the mouse, or null. */
    public List<Component> headerTooltip(double mouseX, double mouseY) {
        PageHeader header = this.page().getHeader();
        if (header == null) return null;
        return header.tooltip(this.box.contentX(), this.box.contentY() + HEADING, this.box.contentWidth(), mouseX, mouseY);
    }

    /** The open page's header's box (x0, y0, x1, y1), or null when it has none. */
    public int[] headerBox() {
        PageHeader header = this.page().getHeader();
        if (header == null) return null;
        int y = this.box.contentY() + HEADING;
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
        for (VButtonWidget n : this.nav) if (n.mouseClicked(mx, my, button)) return true;
        for (VButtonWidget b : this.buttons()) if (b.isVisible() && b.mouseClicked(mx, my, button)) return true;
        PageHeader header = this.page().getHeader();
        if (header != null && header.mouseClicked(this.box.contentX(), this.box.contentY() + HEADING, this.box.contentWidth(), mx, my, button)) return true;
        this.list().mouseClicked(mx, my, button);
        return true;
    }

    public void mouseReleased(double mx, double my, int button) {
        this.list().mouseReleased(mx, my, button);
    }

    public void mouseDragged(double mx, double my, int button, double dx, double dy) {
        this.list().mouseDragged(mx, my, button, dx, dy);
    }

    public void mouseScrolled(double mx, double my, double amount) {
        if (mx >= this.box.x0() && mx < this.box.sidebarRight()) {
            return;
        }
        this.list().mouseScrolled(mx, my, 0, amount);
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
