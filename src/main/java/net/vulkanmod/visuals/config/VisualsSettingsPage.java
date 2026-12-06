package net.vulkanmod.visuals.config;

import net.vulkanmod.visuals.config.VisualsOptionLayout.Item;
import net.vulkanmod.visuals.dh.DhPresence;
import net.vulkanmod.visuals.fsr.FsrSettings;
import net.vulkanmod.visuals.fsr.FsrSupport;
import net.vulkanmod.visuals.render.PbrAtlas;
import net.vulkanmod.visuals.render.PostProcessSettings;
import net.vulkanmod.visuals.render.ShaderColours;
import net.vulkanmod.visuals.render.ShadingSettings;
import net.minecraft.network.chat.Component;
import net.vulkanmod.config.gui.ModSettingsEntry;
import net.vulkanmod.config.gui.ModSettingsRegistry;
import net.vulkanmod.config.gui.OptionBlock;
import net.vulkanmod.config.option.ButtonOption;
import net.vulkanmod.config.option.ColourOption;
import net.vulkanmod.config.option.CyclingOption;
import net.vulkanmod.config.option.Option;
import net.vulkanmod.config.option.OptionPage;
import net.vulkanmod.config.option.PerformanceImpact;
import net.vulkanmod.config.option.RangeOption;
import net.vulkanmod.config.option.SwitchOption;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static net.vulkanmod.visuals.render.PostProcessSettings.KEY_PREFIX;

/**
 * The visuals settings as a "Shaders" entry in the video settings screen (ModSettingsRegistry), laid out by VisualsOptionLayout.
 * The options write VisualsConfig.get() when the screen applies them (the renderer reads it every frame); the entry's apply
 * saves and logs it.
 */
public final class VisualsSettingsPage {
    private static final Logger LOGGER = LogManager.getLogger("VulkanMod");

    private VisualsSettingsPage() {
    }

    public static void register() {
        //2026-12-06 (the user: "셰이더 전체 메뉴를 그래픽 하위로 옮겨줘. 셰이더 설정 버튼을 누르면 별도의 모달 창이 떠야 해"): a button on the
        // Graphics page opens the pages in a window over the screen
        ModSettingsRegistry.INSTANCE.addModEntry(new ModSettingsEntry(Component.translatable(KEY_PREFIX + "title"),
                () -> ModSettingsRegistry.ANCHOR_ICON, VisualsSettingsPage::pages, VisualsSettingsPage::save)
                .inModal("vulkanmod.options.pages.graphics", Component.translatable("vulkanmod.options.modal.open", Component.translatable(KEY_PREFIX + "title"))));
        LOGGER.info("Shader settings added to the video settings screen's Graphics page");
    }

    /** The colours page (its preview, ColourPreview). */
    static final String COLOURS_PAGE = "colours";

    private static VisualsConfig config() {
        return VisualsConfig.get();
    }

    /**
     * A page's blocks as the screen shows them: the Distant Horizons block only when the fork draws DH's LODs (DhPresence, which names
     * no DH type); without DH, or with a DH that cannot draw through the fork, the screen is the fork's own. The settings stay in
     * the config either way.
     */
    static List<VisualsOptionLayout.Block> shownBlocks(VisualsOptionLayout.Page page, DhPresence.State dh) {
        if (DhPresence.drawsLods(dh)) return page.blocks();
        return page.blocks().stream().filter(b -> !b.key().equals(VisualsOptionLayout.DH_BLOCK)).toList();
    }

    /** Built each time the screen opens, from the current settings. */
    static List<OptionPage> pages() {
        DhPresence.State dh = DhPresence.current();
        //2026-11-29 (the user: "PBR 옵션은 PBR 리소스팩을 적용한 경우에만 활성화"): the materials block is greyed out without a pack
        // that has LabPBR maps, with a note saying so
        boolean pbrPack = PbrAtlas.packHasMaps();
        Map<String, Option<?>> byKey = new HashMap<>();
        //Session 8 follow-up: every widget of a key (a palette's look settings have two: their own page's and the colours page's)
        Map<String, List<Option<?>>> allByKey = new HashMap<>();
        Map<Option<?>, Item> items = new HashMap<>();
        List<OptionPage> pages = new ArrayList<>();
        //A reset to the defaults (which shows them, for Apply or Undo), in the first page's general block under the preset, as a button
        // (2026-10-31, the user: it was a switch that turned itself back off)
        ButtonOption reset = new ButtonOption(Component.translatable(KEY_PREFIX + VisualsOptionLayout.RESET));
        reset.setTooltip(Component.translatable(KEY_PREFIX + VisualsOptionLayout.RESET + ".tooltip"));
        //2026-11-10 (session 8): the colours page's own reset, first on it (every colour to its default: the look before the pickers)
        ButtonOption resetColours = new ButtonOption(Component.translatable(KEY_PREFIX + VisualsOptionLayout.RESET_COLOURS));
        resetColours.setTooltip(Component.translatable(KEY_PREFIX + VisualsOptionLayout.RESET_COLOURS + ".tooltip"));
        for (VisualsOptionLayout.Page page : VisualsOptionLayout.PAGES) {
            List<OptionBlock> blocks = new ArrayList<>();
            for (VisualsOptionLayout.Block block : shownBlocks(page, dh)) {
                List<Option<?>> list = new ArrayList<>();
                for (Item item : block.items()) {
                    Option<?> o = option(item);
                    byKey.putIfAbsent(item.key(), o);
                    allByKey.computeIfAbsent(item.key(), k -> new ArrayList<>()).add(o);
                    items.put(o, item);
                    list.add(o);
                }
                //2026-11-10 (session 4): the first page's general block is the preset; 2026-11-29 (the user): its reset is a button in the
                // preset's row, just left of its arrows (below), not a row of its own
                if (block.key().equals(VisualsOptionLayout.COLOURS_FIRST)) {
                    int at = Math.min(1, list.size());
                    list.add(at, resetColours);
                }
                Option<?>[] options = list.toArray(Option<?>[]::new);
                boolean noPbrPack = block.key().equals(VisualsOptionLayout.MATERIALS_BLOCK) && !pbrPack;
                String noteKey = KEY_PREFIX + "block." + block.key() + (noPbrPack ? ".note_no_pack" : ".note");
                String note = net.minecraft.locale.Language.getInstance().has(noteKey) ? Component.translatable(noteKey).getString() : null;
                String title = Component.translatable(KEY_PREFIX + "block." + block.key()).getString();
                OptionBlock.Fold[] folds = folds(page, block, list, items, title);
                //2026-12-06: a block in one accordion shows its title on the accordion's header only
                blocks.add(new OptionBlock(block.foldedWhole() ? null : title, options, note, folds));
            }
            pages.add(new OptionPage(Component.translatable(KEY_PREFIX + "page." + page.key()).getString(), blocks.toArray(OptionBlock[]::new)));
        }
        //2026-12-06 (the user: "색 기능에 프리뷰 기능을 만들어보고 싶어"): the colours page's preview, over the page's colour options
        Map<net.vulkanmod.visuals.render.ShaderColours.Colour, ColourOption> colourOptions = new java.util.EnumMap<>(net.vulkanmod.visuals.render.ShaderColours.Colour.class);
        for (var c : net.vulkanmod.visuals.render.ShaderColours.Colour.values()) {
            if (byKey.get(c.key()) instanceof ColourOption o) colourOptions.put(c, o);
        }
        for (int i = 0; i < VisualsOptionLayout.PAGES.size(); i++) {
            if (VisualsOptionLayout.PAGES.get(i).key().equals(COLOURS_PAGE)) pages.get(i).setHeader(new ColourPreview(colourOptions));
            //2026-12-06: a page's note (page.KEY.note: the Experimental page's) at its top
            String noteKey = KEY_PREFIX + "page." + VisualsOptionLayout.PAGES.get(i).key() + ".note";
            if (pages.get(i).getHeader() == null && net.minecraft.locale.Language.getInstance().has(noteKey))
                pages.get(i).setHeader(new net.vulkanmod.config.gui.PageNote(Component.translatable(noteKey).getString()));
        }
        //Everything but frame generation follows the post-process switch (VisualsOptionLayout.followsMasterSwitch), and an item its own
        // switch; a switch updates the others as it changes
        Option<?> enabled = byKey.get(VisualsOptionLayout.ENABLED);
        //2026-12-06 (the user: "셰이더 후처리를 없애고 왼쪽 탭에서 ON/OFF 토글을 만들어줘"): the post-process switch is the window's sidebar toggle
        if (enabled instanceof SwitchOption s && !pages.isEmpty()) pages.get(0).setMasterSwitch(s);
        for (VisualsOptionLayout.Page page : VisualsOptionLayout.PAGES) {
            for (VisualsOptionLayout.Block block : shownBlocks(page, dh)) {
                for (Item item : block.items()) {
                    if (item.key().equals(VisualsOptionLayout.ENABLED)) continue;
                    Option<?> requires = item.requires() == null ? null : byKey.get(item.requires());
                    boolean master = VisualsOptionLayout.followsMasterSwitch(item);
                    boolean needsPbrPack = block.key().equals(VisualsOptionLayout.MATERIALS_BLOCK);
                    //Session 8 follow-up: each widget of the key (a palette look setting has two)
                    for (Option<?> option : allByKey.get(item.key())) {
                        if (item.key().equals(VisualsOptionLayout.FSR_FRAME_GENERATION)) {
                            //greyed out with the reason as its tooltip when FSR cannot run here (FAILED is picked up the next time the page opens)
                            FsrSupport.Reason fsr = FsrSupport.current();
                            if (fsr != FsrSupport.Reason.OK) option.setTooltip(Component.translatable(FsrSettings.unavailableKey(fsr)));
                            option.setActivationFn(() -> fsr == FsrSupport.Reason.OK);
                            continue;
                        }
                        if (item.key().equals(VisualsOptionLayout.FSR_UPSCALING)) {
                            //2026-12-01 (FSR upscaling prototype): the same greying out, with upscaling's own verdict (no queues needed)
                            FsrSupport.Reason fsr = FsrSupport.currentForUpscaling();
                            if (fsr != FsrSupport.Reason.OK) option.setTooltip(Component.translatable(FsrSettings.unavailableKey(fsr)));
                            option.setActivationFn(() -> fsr == FsrSupport.Reason.OK);
                            continue;
                        }
                        option.setActivationFn(() -> (!master || on(enabled)) && (requires == null || on(requires)) && (!needsPbrPack || pbrPack));
                    }
                }
            }
        }
        //2026-12-06 (the user: "하위항목들 중 이름이 중복되는 항목 (예: 안개 > 안개 높이)을 빼줘. 안개 높이의 경우 \"높이\"로 보여야 해"): a
        // setting whose name repeats its block's or accordion's heading shows its short name (KEY.short) there; its second widget (a
        // palette look setting's on the colours page, under another heading) keeps the whole name
        for (var entry : allByKey.entrySet()) {
            String shortKey = KEY_PREFIX + entry.getKey() + ".short";
            if (net.minecraft.locale.Language.getInstance().has(shortKey)) entry.getValue().get(0).getWidget().setShortName(Component.translatable(shortKey));
        }
        Runnable refresh = () -> pages.forEach(OptionPage::updateOptionStates);
        for (Option<?> o : byKey.values()) {
            if (o instanceof SwitchOption || o instanceof CyclingOption) o.setOnChange(refresh);
        }
        //Session 11: the cloud style also moves the colour palette (Anime needs the anime clouds), so the preset's link runs the palette's too
        Runnable paletteFollow = linkColourPreset(byKey, allByKey);
        linkPreset(byKey, refresh, paletteFollow);
        //2026-11-17: the star type moves the colour palette too (Anime needs the anime stars); it is no performance setting
        //2026-11-23: and the End sky (the palettes pick it)
        for (String key : new String[]{ColourPresets.STAR_KEY, ColourPresets.END_SKY_KEY}) {
            Option<?> linked = byKey.get(key);
            if (linked != null) {
                linked.setOnChange(() -> {
                    paletteFollow.run();
                    refresh.run();
                });
            }
        }
        //Optical Flow and FSR frame generation exclude each other: turning one on shows the other off (FsrSettings.onToggle does the same in the config)
        excludeEachOther(byKey.get(VisualsOptionLayout.FRAME_GENERATION), byKey.get(VisualsOptionLayout.FSR_FRAME_GENERATION), refresh);
        excludeEachOther(byKey.get(VisualsOptionLayout.FSR_FRAME_GENERATION), byKey.get(VisualsOptionLayout.FRAME_GENERATION), refresh);
        reset.setOnPress(() -> {
            items.forEach(VisualsSettingsPage::showDefault);
            refresh.run();
        });
        Option<?> presetOption = byKey.get(VisualsOptionLayout.PRESET);
        if (presetOption != null) {
            presetOption.getWidget().setInlineButton(VisualsOptionLayout.RESET, Component.translatable(KEY_PREFIX + VisualsOptionLayout.RESET), reset::press);
        }
        //Session 8 follow-up: and the palette's look settings (the colours page shows them too), so it is the Default palette again
        resetColours.setOnPress(() -> {
            items.forEach((o, item) -> {
                if (item.kind() == VisualsOptionLayout.Kind.COLOUR || ColourPresets.isLookKey(item.key())) showDefault(o, item);
            });
            refresh.run();
        });
        return pages;
    }

    /**
     * 2026-12-06 (the user: "각 셰이더 하위메뉴들을 아코디언 형태로 묶어봐줘"): the block's groups as the screen's accordions over the options
     * shown (options, which may hold a button the layout does not); null without groups. A fold's key is unique on the screen.
     */
    private static OptionBlock.Fold[] folds(VisualsOptionLayout.Page page, VisualsOptionLayout.Block block, List<Option<?>> options,
                                            Map<Option<?>, Item> items, String blockTitle) {
        if (block.groups().isEmpty()) return null;
        List<OptionBlock.Fold> folds = new ArrayList<>();
        for (VisualsOptionLayout.Group g : block.groups()) {
            int start = -1;
            for (int i = 0; i < options.size(); i++) {
                Item item = items.get(options.get(i));
                if (item != null && item.key().equals(g.first())) {
                    start = i;
                    break;
                }
            }
            if (start < 0) continue;
            String title = block.foldedWhole() ? blockTitle : g.led() ? null : Component.translatable(KEY_PREFIX + "group." + g.key()).getString();
            folds.add(new OptionBlock.Fold("visuals." + page.key() + "." + block.key() + "." + g.key(), title, start, g.size(), g.led()));
        }
        return folds.toArray(OptionBlock.Fold[]::new);
    }

    /**
     * 2026-11-10 (session 4): choosing a preset level shows its values on every preset setting the page has (Apply writes them, and
     * the preset's own apply sets the hidden ones, VisualsPresets.apply); changing any preset setting shows the level they now all
     * match, or Custom (VisualsPresets.detect; a setting the page hides is not compared).
     */
    @SuppressWarnings("unchecked")
    private static void linkPreset(Map<String, Option<?>> byKey, Runnable refresh, Runnable paletteFollow) {
        Option<Integer> preset = (Option<Integer>) byKey.get(VisualsOptionLayout.PRESET);
        if (preset == null) return;
        boolean[] linking = {false};
        preset.setOnChange(() -> {
            int level = preset.getNewValue();
            if (!linking[0] && VisualsPresets.isLevel(level)) {
                linking[0] = true;
                try {
                    for (String key : VisualsPresets.VALUES.keySet()) {
                        Option<?> o = byKey.get(key);
                        //Session 11: the anime clouds are a look the levels keep, 2026-11-16: and Realistic's or Cinematic's realistic clouds (VisualsPresets.keepsLook)
                        if (o != null && !VisualsPresets.keepsLook(key, intValue(o), k -> byKey.containsKey(k) ? intValue(byKey.get(k)) : Integer.MIN_VALUE)) show(o, VisualsOptionLayout.item(key), VisualsPresets.value(key, level));
                    }
                } finally {
                    linking[0] = false;
                }
            }
            refresh.run();
        });
        Runnable follow = () -> {
            if (linking[0]) return;
            int shown = VisualsPresets.detect(key -> byKey.containsKey(key) ? intValue(byKey.get(key)) : Integer.MIN_VALUE);
            if (preset.getNewValue() == shown) return;
            linking[0] = true;
            try {
                preset.setNewValue(shown);
            } finally {
                linking[0] = false;
            }
        };
        for (String key : VisualsPresets.VALUES.keySet()) {
            Option<?> o = byKey.get(key);
            if (o == null) continue;
            boolean refreshes = o instanceof SwitchOption || o instanceof CyclingOption;
            boolean palette = key.equals(ColourPresets.CLOUD_KEY) || key.equals(ColourPresets.AURORA_KEY);
            o.setOnChange(() -> {
                follow.run();
                if (palette) paletteFollow.run();
                if (refreshes) refresh.run();
            });
        }
    }

    /**
     * 2026-11-10 (session 8): choosing a colour palette shows its colours on every colour option (Apply writes them); changing any colour
     * shows the palette they are all on now, or Custom (ColourPresets.detect). As linkPreset, for the colours. Session 8 follow-up: the same
     * for the palette's look settings (ColourPresets.LOOK_KEYS), whose two widgets (their page's and the colours page's) show one value.
     */
    @SuppressWarnings("unchecked")
    private static Runnable linkColourPreset(Map<String, Option<?>> byKey, Map<String, List<Option<?>>> allByKey) {
        Option<Integer> preset = (Option<Integer>) byKey.get(VisualsOptionLayout.COLOUR_PRESET);
        if (preset == null) return () -> {
        };
        //2026-12-06: the theme has a widget on the image page and one on the colours page; the first runs the theme, the others show its
        // value and hand theirs to it
        List<Option<Integer>> mirrors = new java.util.ArrayList<>();
        for (Option<?> o : allByKey.getOrDefault(VisualsOptionLayout.COLOUR_PRESET, List.of())) if (o != preset) mirrors.add((Option<Integer>) o);
        for (Option<Integer> m : mirrors) {
            m.setOnChange(() -> {
                if (!m.getNewValue().equals(preset.getNewValue())) preset.setNewValue(m.getNewValue());
            });
        }
        boolean[] linking = {false};
        preset.setOnChange(() -> {
            int level = preset.getNewValue();
            for (Option<Integer> m : mirrors) if (!m.getNewValue().equals(level)) m.setNewValue(level);
            if (linking[0] || !ColourPresets.isLevel(level)) return;
            linking[0] = true;
            try {
                for (ShaderColours.Colour c : ShaderColours.Colour.values()) {
                    if (byKey.get(c.key()) instanceof ColourOption o) o.setNewValue(ColourPresets.value(c, level));
                }
                for (String key : ColourPresets.LOOK_KEYS) {
                    for (Option<?> o : allByKey.getOrDefault(key, List.of())) show(o, VisualsOptionLayout.item(key), ColourPresets.look(key, level));
                }
                //Session 11: Anime shows the anime clouds; 2026-11-16: Realistic and Cinematic the realistic ones, Default and Horror leave them
                Option<?> clouds = byKey.get(ColourPresets.CLOUD_KEY);
                Option<?> performance = byKey.get(VisualsOptionLayout.PRESET);
                if (clouds != null) {
                    int style = ColourPresets.cloudStyle(level, intValue(clouds));
                    if (style != intValue(clouds)) show(clouds, VisualsOptionLayout.item(ColourPresets.CLOUD_KEY), style);
                }
                //2026-11-17: Anime shows the anime stars; every other palette leaves the star type
                Option<?> stars = byKey.get(ColourPresets.STAR_KEY);
                if (stars != null) {
                    int type = ColourPresets.starType(level, intValue(stars));
                    if (type != intValue(stars)) show(stars, VisualsOptionLayout.item(ColourPresets.STAR_KEY), type);
                }
                //2026-11-23: Anime shows its painted End sky, Default, Realistic and Cinematic the space one; Horror leaves it
                Option<?> endSky = byKey.get(ColourPresets.END_SKY_KEY);
                if (endSky != null) {
                    int style = ColourPresets.endSky(level, intValue(endSky));
                    if (style != intValue(endSky)) show(endSky, VisualsOptionLayout.item(ColourPresets.END_SKY_KEY), style);
                }
                //2026-11-14: Horror shows the auroras off; another palette takes them back to the performance preset's mode
                Option<?> aurora = byKey.get(ColourPresets.AURORA_KEY);
                if (aurora != null) {
                    int mode = ColourPresets.aurora(level, intValue(aurora), performance == null ? VisualsPresets.CUSTOM : intValue(performance));
                    if (mode != intValue(aurora)) show(aurora, VisualsOptionLayout.item(ColourPresets.AURORA_KEY), mode);
                }
            } finally {
                linking[0] = false;
            }
        });
        Runnable follow = () -> {
            if (linking[0]) return;
            int shown = ColourPresets.detect(c -> byKey.get(c.key()) instanceof ColourOption o ? o.getNewValue() : c.defaultRgb(),
                    key -> byKey.containsKey(key) ? intValue(byKey.get(key)) : VisualsOptionLayout.defaultValue(VisualsOptionLayout.item(key)));
            if (preset.getNewValue() == shown) return;
            linking[0] = true;
            try {
                preset.setNewValue(shown);
            } finally {
                linking[0] = false;
            }
        };
        for (ShaderColours.Colour c : ShaderColours.Colour.values()) {
            if (byKey.get(c.key()) instanceof ColourOption o) o.setOnChange(follow);
        }
        for (String key : ColourPresets.LOOK_KEYS) {
            List<Option<?>> widgets = allByKey.getOrDefault(key, List.of());
            Item item = VisualsOptionLayout.item(key);
            for (Option<?> o : widgets) {
                o.setOnChange(() -> {
                    //the other widget of this setting shows the same value (its own onChange then finds them equal and stops)
                    int v = intValue(o);
                    for (Option<?> other : widgets) if (other != o && intValue(other) != v) show(other, item, v);
                    follow.run();
                });
            }
        }
        return follow;
    }

    private static int intValue(Option<?> o) {
        Object v = o.getNewValue();
        return v instanceof Boolean b ? (b ? 1 : 0) : (Integer) v;
    }

    @SuppressWarnings("unchecked")
    private static void show(Option<?> o, Item item, int v) {
        if (item.kind() == VisualsOptionLayout.Kind.SWITCH) {
            ((Option<Boolean>) o).setNewValue(v != 0);
        } else {
            ((Option<Integer>) o).setNewValue(v);
        }
    }

    private static void showDefault(Option<?> o, Item item) {
        show(o, item, VisualsOptionLayout.defaultValue(item));
    }

    @SuppressWarnings("unchecked")
    private static void excludeEachOther(Option<?> one, Option<?> other, Runnable refresh) {
        one.setOnChange(() -> {
            if (on(one) && on(other)) ((Option<Boolean>) other).setNewValue(false);
            refresh.run();
        });
    }

    //2026-11-09 (session 3): a choice counts as on when it is not its first entry (the cloud style: the realistic clouds)
    private static boolean on(Option<?> o) {
        Object v = o.getNewValue();
        return Boolean.TRUE.equals(v) || v instanceof Integer i && i != 0;
    }

    private static Option<?> option(Item item) {
        Component name = Component.translatable(KEY_PREFIX + item.key());
        Option<?> o = switch (item.kind()) {
            //2026-10-29 (the user): turning a generator on no longer sets the frame limit to 60
            case SWITCH -> new SwitchOption(name, v -> VisualsOptionLayout.set(config(), item, v ? 1 : 0),
                    () -> VisualsOptionLayout.get(config(), item) != 0);
            case PERCENT -> new RangeOption(name, item.min(), item.max(), 1, v -> Component.literal(v + "%"),
                    v -> VisualsOptionLayout.set(config(), item, v), () -> VisualsOptionLayout.get(config(), item));
            case BLOCKS -> new RangeOption(name, item.min(), item.max(), 1, v -> Component.literal(Integer.toString(v)),
                    v -> VisualsOptionLayout.set(config(), item, v), () -> VisualsOptionLayout.get(config(), item));
            case CHUNKS -> new RangeOption(name, item.min(), item.max(), 1, v -> Component.translatable("options.chunks", v),
                    v -> VisualsOptionLayout.set(config(), item, v), () -> VisualsOptionLayout.get(config(), item));
            case CHOICE -> new CyclingOption<>(name, IntStream.rangeClosed(item.min(), item.max()).boxed().toArray(Integer[]::new),
                    v -> VisualsOptionLayout.set(config(), item, v), () -> VisualsOptionLayout.get(config(), item))
                    .setTranslator(v -> Component.translatable(KEY_PREFIX + item.key() + "." + v));
            //2026-11-10 (session 8): a shader colour, its swatch and hex; the picker (ColourPickerPopup) with a reset to its default
            case COLOUR -> new ColourOption(name, VisualsOptionLayout.defaultValue(item), v -> VisualsOptionLayout.set(config(), item, v),
                    () -> VisualsOptionLayout.get(config(), item));
        };
        o.setTooltip(Component.translatable(KEY_PREFIX + item.key() + ".tooltip"));
        PerformanceImpact impact = switch (item.impact()) {
            case NONE -> null;
            case LOW -> PerformanceImpact.LOW;
            case MEDIUM -> PerformanceImpact.MEDIUM;
            case HIGH -> PerformanceImpact.HIGH;
        };
        if (impact != null) o.setImpact(impact);
        return o;
    }

    /** The screen's apply (after the changed options wrote VisualsConfig.get()): save and log. */
    private static void save() {
        VisualsConfig c = config();
        c.revision = VisualsConfig.currentRevision();
        c.save();
        LOGGER.info("Shader settings: " + PostProcessSettings.from(c).describe() + ", " + ShadingSettings.from(c).describe());
    }
}
