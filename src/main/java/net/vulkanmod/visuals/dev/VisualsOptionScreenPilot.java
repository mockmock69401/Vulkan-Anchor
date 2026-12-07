package net.vulkanmod.visuals.dev;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.vulkanmod.config.gui.ColourPickerPopup;
import net.vulkanmod.config.gui.OptionBlock;
import net.vulkanmod.config.gui.VOptionScreen;
import net.vulkanmod.config.gui.util.ColourPickerMath;
import net.vulkanmod.config.gui.widget.ColourOptionWidget;
import net.vulkanmod.config.option.ButtonOption;
import net.vulkanmod.config.option.ColourOption;
import net.vulkanmod.config.option.Option;
import net.vulkanmod.config.option.OptionPage;
import net.vulkanmod.visuals.VisualsLog;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;

import static net.vulkanmod.visuals.render.PostProcessSettings.KEY_PREFIX;

/**
 * VisualsPilot's "vm" lines: drive VulkanMod-Reforged's option screen as a player would, without input, to check the Shaders
 * entry (VisualsSettingsPage). Reaches the screen's private page list, page switch and apply by reflection.
 * <pre>
 * vm open PAGE         open VulkanMod's video settings on the Shaders page PAGE (image, fog, sky, weather, lighting, shadows, water, wind,
 *                      particles, colours, optimisation, experimental), in the shader window; atmosphere (the page split on 2026-12-06): sky
 *                      (2026-12-06: the Graphics page's button opens it); a PAGE of =NAME opens the sidebar page named NAME (그래픽)
 * vm modal close       close the shader window
 * vm switch            flip the shader window's sidebar switch (post-processing), as a click on it
 * vm packs             show the shader window's "use another shader" view (2026-12-07), as a click on the sidebar's last item
 * vm pack NAME|none    pick a shader pack in that view by its file or shown name, as a click on its row (vm apply applies it)
 * vm packstate         log the packs listed, the pick shown and applied, and the running pack's state
 * vm packopts          open the options of the pack picked in that view (2026-12-08), as a click on its settings button
 * vm packpage N|NAME   show the open window's page N (0 = the first) or the page named NAME
 * vm packopt NAME VALUE  change a pack option by its name in the pack (profile: the profile choice; custom) as a click would
 * vm fold KEY open|close  open or close an accordion of the list in front (KEY: its group key, meteors, or its whole key)
 * vm mouse X Y|off     draw the screen as if the mouse were at X Y (GUI pixels); vm click X Y: a left click there, as the mouse's
 * vm preview TAB       the colours page's preview on TAB (day, dusk, night, weather, particles)
 * vm previewhover C|off  the mouse over the preview's part that is colour C (ShaderColours key, colour_sunset); vm previewclick C: a
 *                      click on it (its picker opens)
 * vm opt KEY VALUE     change a shader option on the screen as a click would (KEY as in VisualsOptionLayout; true/false or a number)
 * vm state KEY         log a shader option's value, whether it can be changed (greyed out when not) and its tooltip
 * vm scroll PIXELS     scroll the open page's list (to shoot blocks below the first screen)
 * vm hover KEY|off     draw the screen as if the mouse were over that option (its tooltip popover); off: the real mouse
 * vm press KEY        press a shader button (reset_defaults)
 * vm apply             press Apply
 * vm close             close the screen
 * vm picker KEY        open a colour option's picker (session 8), as a click on its swatch
 * vm pick hex RRGGBB   type a hex into the open picker; pick hsv H S V (0..1) as the square and bar would; pick rgb C V (channel
 *                      0..2, 0..255) as a slider; pick reset (its default), pick done, pick cancel; pick state logs it
 * </pre>
 * A colour option's VALUE in vm opt may be #RRGGBB. 2026-12-01: a KEY of =TRANSLATION_KEY is any VulkanMod option by its full key
 * (=vulkanmod.options.windowMode, =options.fullscreen.resolution, =vulkanmod.options.refreshRate), and a cycling option's VALUE is
 * the value as displayed without spaces (EXCLUSIVE_FULLSCREEN, 1920x1080, 60).
 */
final class VisualsOptionScreenPilot {
    private VisualsOptionScreenPilot() {
    }

    static void run(Minecraft mc, String arg) throws ReflectiveOperationException {
        String[] a = arg.split("\\s+");
        switch (a[0]) {
            case "open" -> {
                VOptionScreen screen = mc.screen instanceof VOptionScreen open ? open : new VOptionScreen(Component.literal("Video Setting"), null);
                if (mc.screen != screen) mc.setScreen(screen);
                //=NAME: a sidebar page by its name or its translation key (=vulkanmod.options.pages.graphics)
                if (a[1].equals("atmosphere")) a[1] = "sky";
                String name = a[1].startsWith("=") ? Component.translatable(a[1].substring(1)).getString() : Component.translatable(KEY_PREFIX + "page." + a[1]).getString();
                List<OptionPage> pages = pages(screen);
                //from the end: the Shaders pages follow VulkanMod's own, and in Korean "image" and VulkanMod's video page are both 화면
                for (int i = a[1].startsWith("=") ? 0 : pages.size() - 1; a[1].startsWith("=") ? i < pages.size() : i >= 0; i += a[1].startsWith("=") ? 1 : -1) {
                    if (pages.get(i).name.equals(name)) {
                        screen.showPage(pages.get(i));
                        VisualsLog.info("Visuals pilot: VulkanMod page " + name + " (" + i + " of " + pages.size() + ")");
                        return;
                    }
                }
                throw new IllegalArgumentException("no VulkanMod page " + name);
            }
            case "opt" -> {
                Option<?> o = find(screen(mc), a[1]);
                setNewValue(o, a[2]);
                VisualsLog.info("Visuals pilot: VulkanMod option " + a[1] + " = " + o.getNewValue() + " (" + o.getDisplayedValue().getString() + ")");
            }
            case "state" -> {
                Option<?> o = find(screen(mc), a[1]);
                o.getWidget();
                o.updateActiveState();
                Component tooltip = o.getTooltip();
                VisualsLog.info("Visuals pilot: VulkanMod option " + a[1] + " = " + o.getNewValue() + ", active " + o.getWidget().active
                        + ", tooltip " + (tooltip == null ? "none" : tooltip.getString()));
            }
            case "scroll" -> {
                //the open page's list scrolled to PIXELS (clamped), to shoot blocks below the first screen
                screen(mc).currentList().setScrollAmount(Double.parseDouble(a[1]));
                VisualsLog.info("Visuals pilot: VulkanMod scroll " + screen(mc).currentList().getScrollAmount());
            }
            case "press" -> {
                //2026-11-29: or a button inside a row (the reset in the preset's row)
                var inline = inlineButton(screen(mc), a[1]);
                if (inline != null) inline.pressInline();
                else if (find(screen(mc), a[1]) instanceof ButtonOption b) b.press();
                else throw new IllegalArgumentException("not a button: " + a[1]);
                VisualsLog.info("Visuals pilot: VulkanMod button " + a[1] + " pressed");
            }
            //2026-11-29: show an option's tooltip popover as the mouse over it would (vm hover off: the real mouse again)
            case "hover" -> {
                VOptionScreen screen = screen(mc);
                var widget = a[1].equals("off") ? null : find(screen, a[1]).getWidget();
                screen.setPilotHover(widget);
                VisualsLog.info("Visuals pilot: VulkanMod hover " + a[1] + (widget == null ? "" : " at " + widget.x + "," + widget.y + " "
                        + widget.getWidth() + "x" + widget.getHeight() + ", screen " + screen.width + "x" + screen.height));
            }
            case "apply" -> {
                call(screen(mc), "applyOptions", new Class<?>[0]);
                VisualsLog.info("Visuals pilot: VulkanMod applied, scroll " + screen(mc).currentList().getScrollAmount()
                        + (screen(mc).modal() != null ? ", window on page " + screen(mc).modal().page().name : ""));
            }
            case "mouse" -> {
                screen(mc).setPilotMouse(a[1].equals("off") ? null : new int[]{Integer.parseInt(a[1]), Integer.parseInt(a[2])});
                VisualsLog.info("Visuals pilot: VulkanMod mouse " + a[1]);
            }
            case "click" -> {
                VOptionScreen screen = screen(mc);
                double x = Double.parseDouble(a[1]), y = Double.parseDouble(a[2]);
                screen.mouseClicked(x, y, 0);
                screen.mouseReleased(x, y, 0);
                VisualsLog.info("Visuals pilot: VulkanMod click " + a[1] + " " + a[2] + (screen.modal() != null ? ", window on " + screen.modal().page().name : "")
                        + (screen.popup() != null ? ", picker " + screen.popup().option().getName().getString() : ""));
            }
            case "preview" -> {
                net.vulkanmod.visuals.config.ColourPreview.showTab(a[1]);
                VisualsLog.info("Visuals pilot: VulkanMod colour preview tab " + a[1]);
            }
            case "previewhover", "previewclick" -> {
                VOptionScreen screen = screen(mc);
                if (a[0].equals("previewhover") && a[1].equals("off")) {
                    screen.setPilotMouse(null);
                    return;
                }
                if (screen.modal() == null || !(screen.modal().page().getHeader() instanceof net.vulkanmod.visuals.config.ColourPreview preview))
                    throw new IllegalStateException("the colours page is not open");
                var colour = java.util.Arrays.stream(net.vulkanmod.visuals.render.ShaderColours.Colour.values())
                        .filter(c -> c.key().equals(a[1])).findFirst().orElseThrow(() -> new IllegalArgumentException("no colour " + a[1]));
                int[] at = preview.pointOf(colour);
                if (at == null) throw new IllegalStateException(a[1] + " is not drawn on this tab (" + preview.shownColours() + ")");
                if (a[0].equals("previewhover")) {
                    screen.setPilotMouse(at);
                } else {
                    screen.mouseClicked(at[0], at[1], 0);
                    screen.mouseReleased(at[0], at[1], 0);
                }
                VisualsLog.info("Visuals pilot: VulkanMod colour preview " + a[0] + " " + a[1] + " at " + at[0] + "," + at[1]
                        + (screen.popup() != null ? ", picker " + screen.popup().option().getName().getString() : ""));
            }
            case "changed" -> VisualsLog.info("Visuals pilot: VulkanMod changed options " + screen(mc).changedOptions());
            case "modal" -> {
                //vm modal close: as the close button (the window plays its close); vm modal shut: at once
                if (a.length > 1 && a[1].equals("shut")) screen(mc).closeModalNow();
                else screen(mc).closeModal();
                VisualsLog.info("Visuals pilot: VulkanMod shader window closed");
            }
            case "switch" -> {
                var modal = screen(mc).modal();
                if (modal == null) throw new IllegalStateException("no shader window open");
                modal.toggleSwitch();
                VisualsLog.info("Visuals pilot: VulkanMod shader window switch flipped, changed " + screen(mc).changedOptions());
            }
            case "fold" -> {
                String key = a[1];
                boolean open = a.length < 3 || a[2].equals("open");
                boolean found = screen(mc).currentList().setFoldOpen(key, open);
                if (!found) throw new IllegalArgumentException("no accordion " + key + " on this page");
                VisualsLog.info("Visuals pilot: VulkanMod accordion " + key + (open ? " opened" : " closed"));
            }
            case "packs" -> {
                var modal = screen(mc).modal();
                if (modal == null) throw new IllegalStateException("no shader window open");
                modal.showPacks();
                VisualsLog.info("Visuals pilot: VulkanMod shader packs view, packs " + modal.packs().packs());
            }
            case "pack" -> {
                var modal = screen(mc).modal();
                if (modal == null || modal.packs() == null) throw new IllegalStateException("the shader packs view is not open");
                modal.packs().select(arg.substring(arg.indexOf(' ') + 1).strip());
                VisualsLog.info("Visuals pilot: VulkanMod shader pack picked " + modal.packs().choice().selected() + ", changed " + screen(mc).changedOptions());
            }
            case "packstate" -> {
                //also with the screen closed (a pack loading in the game)
                var modal = mc.screen instanceof VOptionScreen open ? open.modal() : null;
                var choice = modal != null && modal.packs() != null ? modal.packs().choice() : null;
                var status = net.vulkanmod.visuals.shaderpack.PackRuntime.status();
                VisualsLog.info("Visuals pilot: VulkanMod shader packs " + net.vulkanmod.visuals.shaderpack.PackRuntime.availablePacks()
                        + (choice == null ? "" : ", shown " + choice.selected() + ", applied " + choice.applied())
                        + ", picked " + net.vulkanmod.visuals.shaderpack.PackRuntime.pickedPack() + ", state " + status.state()
                        + (status.state() == net.vulkanmod.visuals.shaderpack.PackRuntime.State.LOADING ? " " + Math.round(status.progress() * 100) + "%" : "")
                        + ", notes " + status.notes().size() + (status.error() == null ? "" : ", error " + status.error()));
            }
            case "packopts" -> {
                var modal = screen(mc).modal();
                if (modal == null || modal.packs() == null) throw new IllegalStateException("the shader packs view is not open");
                String pack = modal.packs().choice().selected();
                if (pack == null) throw new IllegalStateException("no shader pack picked");
                screen(mc).openPackSettings(pack);
                var open = screen(mc).modal();
                VisualsLog.info("Visuals pilot: VulkanMod shader pack options of " + pack + ", pages "
                        + (open == null ? "none" : open.entry().getPages().stream().map(p -> p.name).toList()));
            }
            case "packpage" -> {
                var modal = screen(mc).modal();
                if (modal == null) throw new IllegalStateException("no settings window open");
                String want = arg.substring(arg.indexOf(' ') + 1).strip();
                var pages = modal.entry().getPages();
                int at = want.matches("[0-9]+") ? Integer.parseInt(want) : -1;
                for (int i = 0; at < 0 && i < pages.size(); i++) if (pages.get(i).name.equalsIgnoreCase(want)) at = i;
                if (at < 0 || at >= pages.size()) throw new IllegalArgumentException("no page " + want + " in " + pages.stream().map(p -> p.name).toList());
                modal.setPage(at);
                VisualsLog.info("Visuals pilot: VulkanMod window page " + pages.get(at).name);
            }
            case "packopt" -> VisualsLog.info("Visuals pilot: VulkanMod shader pack option " + a[1] + " = "
                    + net.vulkanmod.config.gui.ShaderPackSettings.pilotSet(a[1], a[2]) + ", changed " + screen(mc).changedOptions());
            case "close" -> mc.setScreen(null);
            case "picker" -> {
                if (!(find(screen(mc), a[1]) instanceof ColourOption o)) throw new IllegalArgumentException("not a colour: " + a[1]);
                ((ColourOptionWidget) o.getWidget()).openPicker();
                VisualsLog.info("Visuals pilot: VulkanMod colour picker " + a[1] + " opened at " + ColourOption.hex(o.getNewValue()));
            }
            case "pick" -> {
                ColourPickerPopup p = screen(mc).popup();
                if (p == null) throw new IllegalStateException("no colour picker open");
                switch (a[1]) {
                    case "hex" -> p.type(a[2]);
                    case "hsv" -> p.setHsv(Float.parseFloat(a[2]), Float.parseFloat(a[3]), Float.parseFloat(a[4]));
                    case "rgb" -> p.setRgb(ColourPickerMath.withChannel(p.rgb(), Integer.parseInt(a[2]), Integer.parseInt(a[3])));
                    case "reset" -> p.reset();
                    case "done" -> p.close(true);
                    case "cancel" -> p.close(false);
                    case "state" -> {
                    }
                    default -> throw new IllegalArgumentException("vm pick " + a[1]);
                }
                VisualsLog.info("Visuals pilot: VulkanMod colour picker " + a[1] + ": " + ColourOption.hex(p.rgb()) + ", option "
                        + ColourOption.hex(p.option().getNewValue()) + (p.closed() ? " (closed)" : ""));
                if (p.closed()) screen(mc).openPopup(null);
            }
            default -> throw new IllegalArgumentException("vm " + arg);
        }
    }

    private static VOptionScreen screen(Minecraft mc) {
        if (mc.screen instanceof VOptionScreen s) return s;
        throw new IllegalStateException("VulkanMod's screen is not open");
    }

    @SuppressWarnings("unchecked")
    private static List<OptionPage> pages(VOptionScreen screen) throws ReflectiveOperationException {
        Field f = VOptionScreen.class.getDeclaredField("optionPages");
        f.setAccessible(true);
        return (List<OptionPage>) f.get(screen);
    }

    private static void call(VOptionScreen screen, String method, Class<?>[] types, Object... args) throws ReflectiveOperationException {
        Method m = VOptionScreen.class.getDeclaredMethod(method, types);
        m.setAccessible(true);
        m.invoke(screen, args);
    }

    /** 2026-11-10 (session 4): an option's own name (a range option's getName() is a literal with its value, which hid every slider). */
    private static final Field NAME;

    static {
        try {
            NAME = Option.class.getDeclaredField("name");
            NAME.setAccessible(true);
        } catch (NoSuchFieldException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    /** key@N: the Nth widget of the key, from 1 (session 8 follow-up: a palette's look settings are on their page and on the colours page). */
    /** The widget holding the inline button key (OptionWidget.setInlineButton), or null. */
    private static net.vulkanmod.config.gui.widget.OptionWidget<?> inlineButton(VOptionScreen screen, String key) throws ReflectiveOperationException {
        for (OptionPage page : pages(screen)) {
            for (OptionBlock block : page.optionBlocks) {
                for (Option<?> o : block.options()) {
                    if (key.equals(o.getWidget().inlineKey())) return o.getWidget();
                }
            }
        }
        return null;
    }

    private static Option<?> find(VOptionScreen screen, String key) throws ReflectiveOperationException {
        int at = key.indexOf('@');
        int skip = at < 0 ? 0 : Integer.parseInt(key.substring(at + 1)) - 1;
        String name = at < 0 ? key : key.substring(0, at);
        String fullKey = name.startsWith("=") ? name.substring(1) : KEY_PREFIX + name;
        for (OptionPage page : pages(screen)) {
            for (OptionBlock block : page.optionBlocks) {
                for (Option<?> o : block.options()) {
                    if (NAME.get(o) instanceof Component c && c.getContents() instanceof TranslatableContents t && t.getKey().equals(fullKey)
                            && skip-- == 0) return o;
                }
            }
        }
        throw new IllegalArgumentException("no shader option " + key);
    }

    @SuppressWarnings("unchecked")
    private static void setNewValue(Option<?> o, String value) {
        //2026-12-01: a cycling video option (window mode, resolution, refresh rate) by its value as displayed, without spaces
        if (o instanceof net.vulkanmod.config.option.CyclingOption<?> c && !(c.getNewValue() instanceof Integer)) {
            List<String> names = new java.util.ArrayList<>();
            for (Object e : c.getValues()) {
                String n = String.valueOf(e).replace(" ", "");
                if (n.equalsIgnoreCase(value)) {
                    ((net.vulkanmod.config.option.CyclingOption<Object>) c).setNewValue(e);
                    return;
                }
                names.add(n);
            }
            throw new IllegalArgumentException("no value " + value + " in " + names);
        }
        Object current = o.getNewValue();
        Object v = current instanceof Boolean ? (Object) Boolean.parseBoolean(value)
                : value.startsWith("#") ? (Object) ColourPickerMath.parseHex(value) : (Object) Integer.parseInt(value);
        ((Option<Object>) o).setNewValue(v);
    }
}
