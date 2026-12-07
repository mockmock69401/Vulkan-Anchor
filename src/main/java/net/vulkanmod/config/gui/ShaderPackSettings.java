package net.vulkanmod.config.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.vulkanmod.config.option.ButtonOption;
import net.vulkanmod.config.option.CyclingOption;
import net.vulkanmod.config.option.Option;
import net.vulkanmod.config.option.OptionPage;
import net.vulkanmod.config.option.RangeOption;
import net.vulkanmod.config.option.SwitchOption;
import net.vulkanmod.visuals.VisualsLog;
import net.vulkanmod.visuals.shaderpack.PackOptionFile;
import net.vulkanmod.visuals.shaderpack.PackOptions;
import net.vulkanmod.visuals.shaderpack.PackPreprocessor;
import net.vulkanmod.visuals.shaderpack.PackProperties;
import net.vulkanmod.visuals.shaderpack.PackRuntime;
import net.vulkanmod.visuals.shaderpack.PackScreens;
import net.vulkanmod.visuals.shaderpack.ShaderPack;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 2026-12-08 (the user: "옵션 페이지를 구현하되 되도록이면 기존 자체 셰이더 세팅화면과 유사하게 만들어줘"): a shader pack's own options as a
 * settings window like Vulkan Anchor's shader window (SettingsModal): its sidebar holds a "general" page (the main screen's own options and
 * its profile) and one page per sub-screen of the main screen; on a page each sub-screen is a block, and the screens under those fold
 * (accordions). A switch for an on / off option, a slider for one the pack names in {@code sliders}, else a choice; the pack's lang file
 * names them and its comments are the tooltips. Apply writes the values that differ from the pack's defaults to
 * {@code shaderpacks/<pack>.txt} and, when the pack is the one in use, loads it again with them (in the background, PackLoader).
 */
public final class ShaderPackSettings {
    private final String pack;
    private final Path file;
    private final PackOptions options;
    private final PackScreens screens;
    /** The values as applied (the option file's): only those that differ from a default are written. */
    private final Map<String, String> applied;
    private final Map<String, Option<?>> widgets = new LinkedHashMap<>();
    /** A picked profile's values for the options no page shows (OptiFine sets them too), written on Apply. */
    private final Map<String, String> unshown = new LinkedHashMap<>();
    private CyclingOption<String> profile;
    private boolean dirty, settingProfile;
    /** The pages last built (VisualsOptionScreenPilot's vm packopt finds their options by name). */
    private static ShaderPackSettings shown;

    private ShaderPackSettings(String pack, Path file, PackOptions options, PackScreens screens, Map<String, String> applied) {
        this.pack = pack;
        this.file = file;
        this.options = options;
        this.screens = screens;
        this.applied = applied;
    }

    /** The settings entry of pack (a file name in the shaderpacks folder), shown only as its own window; null when it cannot be read. */
    public static ModSettingsEntry entry(String pack) {
        Path folder = PackRuntime.packFolder();
        ShaderPackSettings[] current = new ShaderPackSettings[1];
        try {
            current[0] = read(folder, pack);
        } catch (Exception e) {
            VisualsLog.error("Could not read the options of shader pack " + pack, e);
            return null;
        }
        Component title = Component.literal(ShaderPackChoice.displayName(pack));
        return new ModSettingsEntry(title, () -> ModSettingsRegistry.ANCHOR_ICON, () -> {
            //read again on each build (after Apply), so the pages show the values as written
            try {
                current[0] = read(folder, pack);
            } catch (Exception e) {
                VisualsLog.error("Could not read the options of shader pack " + pack, e);
            }
            return current[0].pages();
        }, () -> current[0].save()).ownModal();
    }

    private static ShaderPackSettings read(Path folder, String pack) throws Exception {
        long start = System.nanoTime();
        ShaderPack shaderPack = ShaderPack.open(folder.resolve(pack));
        PackOptions options = PackOptions.scan(shaderPack);
        Path file = PackOptionFile.of(folder, pack);
        Map<String, String> applied = PackOptionFile.read(file);
        Map<String, String> macros = new LinkedHashMap<>(PackPreprocessor.standardMacros());
        macros.putAll(options.macros(applied));
        PackProperties properties = PackProperties.parse(shaderPack.withOptions(options, applied).read("shaders.properties").orElse(""), macros);
        String locale = Minecraft.getInstance().getLanguageManager().getSelected();
        PackScreens screens = PackScreens.read(shaderPack, options, properties, locale);
        VisualsLog.info("Shader pack " + pack + ": " + options.all().size() + " options, " + screens.profiles().size() + " profiles, read in "
                + (System.nanoTime() - start) / 1_000_000 + " ms");
        return new ShaderPackSettings(pack, file, options, screens, applied);
    }

    // ---- the values ----

    private String appliedValue(String option) {
        return this.applied.getOrDefault(option, this.options.all().get(option).defaultValue());
    }

    /** An option's value as shown (before Apply). */
    private String shownValue(String option) {
        Option<?> w = this.widgets.get(option);
        if (w == null || w instanceof ButtonOption) return this.appliedValue(option);
        Object v = w.getNewValue();
        if (w instanceof RangeOption) return this.choices(option).get((Integer) v);
        return String.valueOf(v);
    }

    private Map<String, String> shownValues() {
        Map<String, String> values = new LinkedHashMap<>();
        for (String o : this.options.all().keySet()) values.put(o, this.shownValue(o));
        return values;
    }

    /** The values an option may take, with the one applied among them. */
    private List<String> choices(String option) {
        PackOptions.Option o = this.options.all().get(option);
        List<String> values = new ArrayList<>(o.values());
        String now = this.applied.get(option);
        if (now != null && !values.contains(now)) values.add(now);
        return values;
    }

    /** Shows value on an option's widget (a profile's or the reset's pick); Apply writes it. */
    @SuppressWarnings("unchecked")
    private void show(String option, String value) {
        Option<?> w = this.widgets.get(option);
        if (w == null) return;
        if (w instanceof SwitchOption s) s.setNewValue(Boolean.parseBoolean(value));
        else if (w instanceof RangeOption r) {
            int i = indexOf(this.choices(option), value);
            if (i >= 0) r.setNewValue(i);
        } else if (w instanceof CyclingOption<?> c) {
            String match = null;
            for (String v : this.choices(option)) if (same(v, value)) match = v;
            if (match != null) ((CyclingOption<String>) c).setNewValue(match);
        }
    }

    private static int indexOf(List<String> values, String value) {
        for (int i = 0; i < values.size(); i++) if (same(values.get(i), value)) return i;
        return -1;
    }

    /** Whether two values are the same, 1.0 and 1 alike. */
    private static boolean same(String a, String b) {
        if (a.equals(b)) return true;
        try {
            return Double.parseDouble(a) == Double.parseDouble(b);
        } catch (NumberFormatException e) {
            return false;
        }
    }

    /** After an option changed: the profile choice shows the profile the values now match, or custom. */
    private void changed() {
        if (this.settingProfile || this.profile == null) return;
        String now = this.screens.profileOf(this.shownValues());
        this.settingProfile = true;
        this.profile.setNewValue(now == null ? "" : now);
        this.settingProfile = false;
    }

    private void pickProfile() {
        if (this.settingProfile) return;
        this.unshown.clear();
        Map<String, String> values = this.screens.profiles().get(this.profile.getNewValue());
        if (values == null) return;
        this.settingProfile = true;
        for (Map.Entry<String, String> v : values.entrySet()) {
            if (this.widgets.containsKey(v.getKey())) this.show(v.getKey(), v.getValue());
            else this.unshown.put(v.getKey(), v.getValue());
        }
        this.settingProfile = false;
    }

    private void set(String option, String value) {
        if (same(value, this.options.all().get(option).defaultValue())) this.applied.remove(option);
        else this.applied.put(option, value);
        this.dirty = true;
    }

    private void save() {
        for (Map.Entry<String, String> v : this.unshown.entrySet()) this.set(v.getKey(), v.getValue());
        this.unshown.clear();
        if (!this.dirty) return;
        this.dirty = false;
        try {
            PackOptionFile.write(this.file, this.options, this.applied);
            VisualsLog.info("Shader pack " + this.pack + ": options written, " + this.applied.size() + " differ from the defaults");
        } catch (Exception e) {
            VisualsLog.error("Could not write the options of shader pack " + this.pack, e);
            return;
        }
        if (this.pack.equals(PackRuntime.pickedPack())) PackRuntime.optionsChanged();
    }

    /**
     * VisualsOptionScreenPilot (vm packopt): shows value on the option named option (its name in the pack, or "profile" for the
     * profile choice) of the pack's pages last built, as a click would; returns the value as shown.
     */
    public static String pilotSet(String option, String value) {
        ShaderPackSettings s = shown;
        if (s == null) throw new IllegalStateException("no shader pack options open");
        if (option.equals("profile")) {
            if (s.profile == null) throw new IllegalArgumentException("the pack has no profiles");
            if (!value.equals("custom") && !s.screens.profiles().containsKey(value)) throw new IllegalArgumentException("no profile " + value);
            s.profile.setNewValue(value.equals("custom") ? "" : value);
            return s.profile.getDisplayedValue().getString();
        }
        Option<?> w = s.widgets.get(option);
        if (w == null) throw new IllegalArgumentException("no option " + option + " on the pages");
        s.show(option, value);
        return w.getDisplayedValue().getString() + ", profile " + (s.profile == null ? "none" : s.profile.getDisplayedValue().getString());
    }

    // ---- the pages ----

    private List<OptionPage> pages() {
        shown = this;
        this.widgets.clear();
        this.profile = null;
        List<OptionPage> pages = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        seen.add(PackScreens.MAIN);
        List<PackScreens.Item> main = this.screens.screen(PackScreens.MAIN);

        //the general page: the main screen's own options and its profile, then the reset
        List<Option<?>> general = new ArrayList<>();
        for (PackScreens.Item item : main) {
            if (item.kind() == PackScreens.Kind.PROFILE && this.profile == null && !this.screens.profiles().isEmpty()) general.add(0, this.profileOption());
            else if (item.kind() == PackScreens.Kind.OPTION) this.add(general, item.name());
        }
        ButtonOption reset = new ButtonOption(Component.translatable("vulkanmod.shaderpack.settings.reset"));
        reset.setTooltip(Component.translatable("vulkanmod.shaderpack.settings.reset.tooltip"));
        reset.setOnPress(() -> {
            for (Map.Entry<String, PackOptions.Option> o : this.options.all().entrySet()) this.show(o.getKey(), o.getValue().defaultValue());
        });
        List<OptionBlock> generalBlocks = new ArrayList<>();
        if (!general.isEmpty()) generalBlocks.add(new OptionBlock(ShaderPackChoice.displayName(this.pack), general.toArray(Option<?>[]::new)));
        generalBlocks.add(new OptionBlock(Component.translatable("vulkanmod.shaderpack.settings.defaults").getString(), new Option<?>[]{reset},
                Component.translatable("vulkanmod.shaderpack.settings.note", PackOptionFile.of(Path.of("shaderpacks"), this.pack).toString()).getString()));
        pages.add(new OptionPage(Component.translatable("vulkanmod.shaderpack.settings.general").getString(), generalBlocks.toArray(OptionBlock[]::new)));

        //a page per sub-screen of the main screen
        for (PackScreens.Item item : main) {
            if (item.kind() != PackScreens.Kind.SCREEN || !seen.add(item.name())) continue;
            List<OptionBlock> blocks = new ArrayList<>();
            List<Option<?>> own = new ArrayList<>();
            List<PackScreens.Item> subs = new ArrayList<>();
            for (PackScreens.Item i : this.screens.screen(item.name())) {
                if (i.kind() == PackScreens.Kind.OPTION) this.add(own, i.name());
                else if (i.kind() == PackScreens.Kind.SCREEN) subs.add(i);
            }
            String name = this.screens.screenName(item.name());
            if (!own.isEmpty()) blocks.add(new OptionBlock(name, own.toArray(Option<?>[]::new), this.screens.screenComment(item.name())));
            for (PackScreens.Item sub : subs) {
                if (!seen.add(sub.name())) continue;
                OptionBlock block = this.block(sub.name(), seen);
                if (block != null) blocks.add(block);
            }
            if (!blocks.isEmpty()) pages.add(new OptionPage(name, blocks.toArray(OptionBlock[]::new)));
        }
        return pages;
    }

    /** A block for screen: its own options, then each screen under it as a fold over its options (and theirs, flattened). */
    private OptionBlock block(String screen, Set<String> seen) {
        List<Option<?>> opts = new ArrayList<>();
        List<OptionBlock.Fold> folds = new ArrayList<>();
        List<String> deeper = new ArrayList<>();
        for (PackScreens.Item i : this.screens.screen(screen)) {
            if (i.kind() == PackScreens.Kind.OPTION) this.add(opts, i.name());
            else if (i.kind() == PackScreens.Kind.SCREEN && seen.add(i.name())) deeper.add(i.name());
        }
        for (String d : deeper) {
            int start = opts.size();
            this.flatten(d, seen, opts);
            if (opts.size() > start) {
                folds.add(new OptionBlock.Fold("pack:" + this.pack + ":" + d, this.screens.screenName(d), start, opts.size() - start, false));
            }
        }
        if (opts.isEmpty()) return null;
        return new OptionBlock(this.screens.screenName(screen), opts.toArray(Option<?>[]::new), this.screens.screenComment(screen),
                folds.isEmpty() ? null : folds.toArray(OptionBlock.Fold[]::new));
    }

    private void flatten(String screen, Set<String> seen, List<Option<?>> into) {
        for (PackScreens.Item i : this.screens.screen(screen)) {
            if (i.kind() == PackScreens.Kind.OPTION) this.add(into, i.name());
            else if (i.kind() == PackScreens.Kind.SCREEN && seen.add(i.name())) this.flatten(i.name(), seen, into);
        }
    }

    private CyclingOption<String> profileOption() {
        List<String> names = new ArrayList<>(this.screens.profiles().keySet());
        names.add("");
        String now = this.screens.profileOf(this.shownValues());
        CyclingOption<String> p = new CyclingOption<>(Component.literal(this.screens.profileLabel()), names.toArray(String[]::new),
                v -> {
                }, () -> now == null ? "" : now);
        p.setTranslator(v -> v.isEmpty() ? Component.translatable("vulkanmod.shaderpack.settings.custom") : Component.literal(this.screens.profileName(v)));
        String comment = this.screens.profileComment();
        p.setTooltip(comment == null ? Component.translatable("vulkanmod.shaderpack.settings.profile.tooltip") : Component.literal(comment));
        p.setOnChange(this::pickProfile);
        this.profile = p;
        return p;
    }

    /** Adds option name's widget to into, unless a screen shown before holds it (a widget is drawn in one place). */
    private void add(List<Option<?>> into, String name) {
        if (!this.widgets.containsKey(name)) into.add(this.option(name));
    }

    private Option<?> option(String name) {
        PackOptions.Option o = this.options.all().get(name);
        Component label = Component.literal(this.screens.optionName(name));
        Option<?> w;
        String comment = this.screens.optionComment(name);
        if (!o.bool() && this.choices(name).size() < 2) {
            //one value: a line of text the pack shows for its tooltip (Complementary's "Information" page), nothing to change
            ButtonOption info = new ButtonOption(label);
            if (comment != null) info.setTooltip(Component.literal(comment));
            this.widgets.put(name, info);
            return info;
        }
        if (o.bool()) {
            w = new SwitchOption(label, v -> this.set(name, v.toString()), () -> Boolean.parseBoolean(this.appliedValue(name)));
        } else {
            List<String> values = this.choices(name);
            if (this.screens.slider(name) && values.size() > 1) {
                int at = Math.max(0, indexOf(values, this.appliedValue(name)));
                w = new RangeOption(label, 0, values.size() - 1, 1, i -> Component.literal(this.screens.valueName(name, values.get(i))),
                        i -> this.set(name, values.get(i)), () -> at);
            } else {
                String at = values.get(Math.max(0, indexOf(values, this.appliedValue(name))));
                CyclingOption<String> c = new CyclingOption<>(label, values.toArray(String[]::new), v -> this.set(name, v), () -> at);
                c.setTranslator(v -> Component.literal(this.screens.valueName(name, v)));
                w = c;
            }
        }
        Component shownDefault = o.bool() ? (Boolean.parseBoolean(o.defaultValue()) ? net.minecraft.network.chat.CommonComponents.OPTION_ON
                : net.minecraft.network.chat.CommonComponents.OPTION_OFF) : Component.literal(this.screens.valueName(name, o.defaultValue()));
        Component tip = Component.translatable("vulkanmod.shaderpack.settings.default", shownDefault);
        w.setTooltip(comment == null ? tip : Component.literal(comment + "\n\n").append(tip));
        w.setOnChange(this::changed);
        this.widgets.put(name, w);
        return w;
    }
}
