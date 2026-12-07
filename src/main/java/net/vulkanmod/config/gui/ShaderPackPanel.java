package net.vulkanmod.config.gui;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.FormattedCharSequence;
import net.vulkanmod.config.gui.render.GuiRenderer;
import net.vulkanmod.config.gui.util.VTheme;
import net.vulkanmod.config.gui.widget.VButtonWidget;
import net.vulkanmod.visuals.VisualsLog;
import net.vulkanmod.visuals.shaderpack.PackRuntime;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

/**
 * 2026-12-07 (the user: "셰이더 설정 내에서 다른 셰이더 사용하기 버튼을 추가해 UI를 만들어줘"): the shader window's "use another shader"
 * view, in place of a page's list (SettingsModal.showPacks). A line on what it does, then the choices as rows: none (Vulkan Anchor's own
 * shaders) and every pack in the shaderpacks folder, a pixel radio at the left of each and its state at the right (in use, failed,
 * waiting for Apply). Under them the applied pack's state (what of it does not run yet, in its tooltip) and the buttons that open the
 * folder and read it again. The pick waits for Apply as the options do (ShaderPackChoice). Rows have no box but under the mouse
 * (settings-ui-design-rules).
 */
public final class ShaderPackPanel {
    private static final int ROW = SettingsModal.ROW_HEIGHT, BUTTON = 18, LINE = 10, NOTES_SHOWN = 16;

    private final ShaderPackChoice choice;
    private final SettingsModal.Box box;
    private List<String> packs;
    private double scroll;
    private final VButtonWidget folderButton, refreshButton, settingsButton;

    /** openSettings: opens the options page of the pack given (VOptionScreen.openPackSettings). */
    public ShaderPackPanel(ShaderPackChoice choice, SettingsModal.Box box, java.util.function.Consumer<String> openSettings) {
        this.choice = choice;
        this.box = box;
        this.packs = PackRuntime.availablePacks();
        Font font = Minecraft.getInstance().font;
        Component folder = Component.translatable("vulkanmod.options.packs.folder");
        Component refresh = Component.translatable("vulkanmod.options.packs.refresh");
        int y = box.contentBottom() - BUTTON;
        int x = box.contentX() + box.contentWidth();
        int w = font.width(refresh) + 20;
        this.refreshButton = new VButtonWidget(x - w, y, w, BUTTON, refresh, b -> this.refresh());
        x -= w + VTheme.SM;
        w = font.width(folder) + 20;
        this.folderButton = new VButtonWidget(x - w, y, w, BUTTON, folder, b -> this.openFolder());
        //2026-12-08 (the user: "옵션 페이지를 구현하되 되도록이면 기존 자체 셰이더 세팅화면과 유사하게 만들어줘"): the picked pack's own options, at the left
        Component settings = Component.translatable("vulkanmod.options.packs.settings");
        this.settingsButton = new VButtonWidget(box.contentX(), y, font.width(settings) + 20, BUTTON, settings,
                b -> { if (this.choice.selected() != null) openSettings.accept(this.choice.selected()); });
    }

    /** The packs in the folder, as listed when the view opened or was last refreshed. */
    public List<String> packs() {
        return this.packs;
    }

    public ShaderPackChoice choice() {
        return this.choice;
    }

    /** Reads the shaderpacks folder again; a selected pack that is gone falls back to none. */
    public void refresh() {
        this.packs = PackRuntime.availablePacks();
        if (this.choice.selected() != null && !this.packs.contains(this.choice.selected())) this.choice.select(this.choice.applied());
        this.scroll = Math.min(this.scroll, this.maxScroll());
        VisualsLog.info("Shader packs on the settings screen: " + this.packs);
    }

    private void openFolder() {
        try {
            java.nio.file.Files.createDirectories(PackRuntime.packFolder());
        } catch (java.io.IOException e) {
            VisualsLog.error("Could not create the shaderpacks folder", e);
        }
        net.minecraft.Util.getPlatform().openFile(PackRuntime.packFolder().toFile());
    }

    // ---- layout ----

    private List<FormattedCharSequence> intro() {
        return Minecraft.getInstance().font.split(Component.translatable("vulkanmod.options.packs.intro"), this.box.contentWidth());
    }

    private int listTop() {
        return this.box.contentY() + this.intro().size() * LINE + VTheme.LG;
    }

    /** The bottom of the rows' area: above the state line and the buttons. */
    private int listBottom() {
        return this.box.contentBottom() - BUTTON - VTheme.MD - LINE - VTheme.LG;
    }

    private int rows() {
        return 1 + this.packs.size();
    }

    private double maxScroll() {
        return Math.max(0, this.rows() * ROW - (this.listBottom() - this.listTop()));
    }

    /** The pack of row i: null for the first (none). */
    private String packOf(int row) {
        return row == 0 ? null : this.packs.get(row - 1);
    }

    /** The row under the mouse, or -1. */
    private int rowAt(double mx, double my) {
        if (mx < this.box.contentX() || mx >= this.box.contentX() + this.box.contentWidth()) return -1;
        if (my < this.listTop() || my >= this.listBottom()) return -1;
        int row = (int) ((my - this.listTop() + this.scroll) / ROW);
        return row < this.rows() ? row : -1;
    }

    // ---- drawing ----

    public void render(int mouseX, int mouseY) {
        Font font = Minecraft.getInstance().font;
        int x0 = this.box.contentX(), x1 = x0 + this.box.contentWidth();
        int y = this.box.contentY();
        for (FormattedCharSequence line : this.intro()) {
            GuiRenderer.drawString(font, line, x0, y, VTheme.FG_MUTED);
            y += LINE;
        }

        int top = this.listTop(), bottom = this.listBottom();
        PackRuntime.Status status = PackRuntime.status();
        int hovered = this.rowAt(mouseX, mouseY);
        GuiRenderer.enableScissor(x0, top, x1 + 4, bottom);
        for (int r = 0; r < this.rows(); r++) {
            int ry = top + r * ROW - (int) this.scroll;
            if (ry + ROW <= top || ry >= bottom) continue;
            this.renderRow(font, r, x0, ry, x1, r == hovered, status);
        }
        if (this.packs.isEmpty()) {
            int ey = top + ROW + VTheme.MD;
            for (FormattedCharSequence line : font.split(Component.translatable("vulkanmod.options.packs.empty"), this.box.contentWidth())) {
                GuiRenderer.drawString(font, line, x0, ey, VTheme.FG_MUTED);
                ey += LINE;
            }
        }
        GuiRenderer.disableScissor();
        //the scrollbar, as the lists' (a thumb at the right edge) when the rows do not fit
        double max = this.maxScroll();
        if (max > 0) {
            int h = bottom - top, thumb = Math.max(12, (int) ((long) h * h / (this.rows() * ROW)));
            int ty = top + (int) ((h - thumb) * (this.scroll / max));
            GuiRenderer.fill(x1 + 2, ty, x1 + 4, ty + thumb, VTheme.THUMB);
        }

        //the applied pack's state
        Component line = this.stateLine(status);
        if (line != null) {
            int sy = bottom + VTheme.LG;
            int colour = status.state() == PackRuntime.State.FAILED ? VTheme.BAD : VTheme.FG_MUTED;
            GuiRenderer.drawString(font, ellipsis(font, line.getString(), this.box.contentWidth()), x0, sy, colour);
        }
        this.settingsButton.setActive(this.choice.selected() != null);
        for (VButtonWidget b : List.of(this.settingsButton, this.folderButton, this.refreshButton)) {
            b.updateState(mouseX, mouseY);
            b.render(mouseX, mouseY);
        }
    }

    private void renderRow(Font font, int row, int x0, int y, int x1, boolean hovered, PackRuntime.Status status) {
        String pack = this.packOf(row);
        boolean chosen = java.util.Objects.equals(pack, this.choice.selected());
        boolean applied = java.util.Objects.equals(pack, this.choice.applied());
        if (hovered) GuiRenderer.fill(x0, y, x1, y + ROW, VTheme.HOVER);
        if (row < this.rows() - 1) GuiRenderer.fill(x0, y + ROW - 1, x1, y + ROW, VTheme.ROW_LINE);
        //while the applied pack loads, its hairline fills as it goes
        if (applied && status.state() == PackRuntime.State.LOADING) {
            GuiRenderer.fill(x0, y + ROW - 1, x0 + Math.round((x1 - x0) * status.progress()), y + ROW, VTheme.CONTROL);
        }
        //the radio: a square ring, filled when chosen
        int rs = 9, rx = x0 + VTheme.MD, ry = y + (ROW - rs) / 2;
        GuiRenderer.renderBorder(rx, ry, rx + rs, ry + rs, 1, chosen ? VTheme.CONTROL : (hovered ? VTheme.FG_MUTED : VTheme.TRACK));
        if (chosen) GuiRenderer.fill(rx + 2, ry + 2, rx + rs - 2, ry + rs - 2, hovered ? VTheme.CONTROL_HOVER : VTheme.CONTROL);

        //its state at the right: waiting for Apply, else in use / failed for the applied one
        Component tag = null;
        int tagColour = VTheme.FG_MUTED;
        if (chosen && this.choice.changed()) {
            tag = Component.translatable("vulkanmod.options.packs.state.pending");
            tagColour = VTheme.WARN;
        } else if (applied) {
            switch (status.state()) {
                case FAILED -> {
                    tag = Component.translatable("vulkanmod.options.packs.state.failed");
                    tagColour = VTheme.BAD;
                }
                case RUNNING, NONE -> {
                    tag = Component.translatable("vulkanmod.options.packs.state.inUse");
                    tagColour = VTheme.OK;
                }
                case WAITING -> tag = Component.translatable("vulkanmod.options.packs.state.waiting");
                case LOADING -> {
                    tag = Component.translatable("vulkanmod.options.packs.state.loading", Math.round(status.progress() * 100));
                    tagColour = VTheme.WARN;
                }
            }
        }
        int tagWidth = tag == null ? 0 : font.width(tag);
        int ty = y + (ROW - 8) / 2;
        if (tag != null) GuiRenderer.drawString(font, tag, x1 - VTheme.MD - tagWidth, ty, tagColour);

        Component name = pack == null ? Component.translatable("vulkanmod.options.packs.none")
                : Component.literal(ShaderPackChoice.displayName(pack));
        int nx = rx + rs + VTheme.LG, room = x1 - VTheme.MD - tagWidth - VTheme.LG - nx;
        GuiRenderer.drawString(font, ellipsis(font, name.getString(), room), nx, ty, VTheme.FG);
    }

    /** The applied pack's state for the line under the rows, or null. */
    private Component stateLine(PackRuntime.Status status) {
        String applied = this.choice.applied();
        String name = applied == null ? null : ShaderPackChoice.displayName(applied);
        return switch (status.state()) {
            case NONE -> Component.translatable("vulkanmod.options.packs.line.none");
            case WAITING -> Component.translatable("vulkanmod.options.packs.line.waiting", name);
            case LOADING -> Component.translatable("vulkanmod.options.packs.line.loading", name, Math.round(status.progress() * 100));
            case FAILED -> Component.translatable("vulkanmod.options.packs.line.failed", name, status.error() == null ? "" : status.error());
            case RUNNING -> status.notes().isEmpty() ? Component.translatable("vulkanmod.options.packs.line.running", name)
                    : Component.translatable("vulkanmod.options.packs.line.partial", name, status.notes().size());
        };
    }

    private static Component ellipsis(Font font, String text, int width) {
        if (width <= 0) return Component.empty();
        if (font.width(text) <= width) return Component.literal(text);
        return Component.literal(font.plainSubstrByWidth(text, Math.max(0, width - font.width("…"))) + "…");
    }

    /** The tooltip for the mouse: the state line's (what of the pack does not run yet, or why it failed), a row's full name; or null. */
    public List<Component> tooltip(double mx, double my) {
        int sy = this.listBottom() + VTheme.LG;
        if (my >= sy - 1 && my < sy + LINE && mx >= this.box.contentX() && mx < this.box.contentX() + this.box.contentWidth()) {
            PackRuntime.Status status = PackRuntime.status();
            List<Component> lines = new ArrayList<>();
            if (status.state() == PackRuntime.State.FAILED && status.error() != null) {
                lines.add(Component.translatable("vulkanmod.options.packs.tip.failed").withStyle(ChatFormatting.BOLD));
                lines.add(Component.literal(status.error()));
            } else if (status.state() == PackRuntime.State.RUNNING && !status.notes().isEmpty()) {
                lines.add(Component.translatable("vulkanmod.options.packs.tip.notes").withStyle(ChatFormatting.BOLD));
                for (int i = 0; i < Math.min(NOTES_SHOWN, status.notes().size()); i++) lines.add(Component.literal("· " + status.notes().get(i)));
                if (status.notes().size() > NOTES_SHOWN) {
                    lines.add(Component.translatable("vulkanmod.options.packs.tip.more", status.notes().size() - NOTES_SHOWN));
                }
            } else if (status.state() == PackRuntime.State.LOADING) {
                lines.add(Component.translatable("vulkanmod.options.packs.tip.loading"));
            } else if (status.state() == PackRuntime.State.NONE || status.state() == PackRuntime.State.WAITING) {
                lines.add(Component.translatable("vulkanmod.options.packs.tip.load"));
            }
            return lines.isEmpty() ? null : lines;
        }
        int row = this.rowAt(mx, my);
        if (row > 0) {
            String pack = this.packOf(row);
            return List.of(Component.literal(ShaderPackChoice.displayName(pack)).withStyle(ChatFormatting.BOLD),
                    Component.translatable("vulkanmod.options.packs.tip.file", pack));
        }
        return null;
    }

    /** Whether a button of the view is under the mouse (no option tooltip then). */
    public boolean overButton(double mx, double my) {
        return this.folderButton.isMouseOver(mx, my) || this.refreshButton.isMouseOver(mx, my) || this.settingsButton.isMouseOver(mx, my);
    }

    // ---- input ----

    public boolean mouseClicked(double mx, double my, int button) {
        if (this.folderButton.mouseClicked(mx, my, button) || this.refreshButton.mouseClicked(mx, my, button)) return true;
        if (this.settingsButton.isActive() && this.settingsButton.mouseClicked(mx, my, button)) return true;
        if (button != GLFW.GLFW_MOUSE_BUTTON_LEFT) return false;
        int row = this.rowAt(mx, my);
        if (row < 0) return false;
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
        this.choice.select(this.packOf(row));
        return true;
    }

    public void mouseScrolled(double amount) {
        this.scroll = Math.max(0, Math.min(this.maxScroll(), this.scroll - amount * ROW));
    }

    /** VisualsOptionScreenPilot: picks the pack whose file or shown name is name (none / off: none), as a click on its row. */
    public void select(String name) {
        if (name.equalsIgnoreCase("none") || name.equalsIgnoreCase("off")) {
            this.choice.select(null);
            return;
        }
        for (String p : this.packs) {
            if (p.equals(name) || ShaderPackChoice.displayName(p).equalsIgnoreCase(name)) {
                this.choice.select(p);
                return;
            }
        }
        throw new IllegalArgumentException("no shader pack " + name + " in " + this.packs);
    }
}
