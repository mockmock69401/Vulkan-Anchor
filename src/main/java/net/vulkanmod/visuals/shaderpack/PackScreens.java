package net.vulkanmod.visuals.shaderpack;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 2026-12-08 (the user: "옵션 페이지를 구현하되 되도록이면 기존 자체 셰이더 세팅화면과 유사하게 만들어줘"): how a pack lays out its options for
 * a settings screen (spec 8.2, OptiFine's shaders.properties):
 * <ul>
 * <li>{@code screen} lists the main screen's items, {@code screen.NAME} a sub-screen's: an option's name, {@code [NAME]} a
 *     sub-screen, {@code <profile>} the profile choice, {@code <empty>} a gap, {@code *} every option no screen names. Without
 *     {@code screen} the main screen holds every option.</li>
 * <li>{@code sliders} names the options shown as sliders.</li>
 * <li>{@code profile.NAME} sets options together: {@code OPT=value} (or {@code OPT:value}), {@code OPT} on, {@code !OPT} off,
 *     {@code profile.OTHER} another profile's settings first.</li>
 * <li>{@code lang/<locale>.lang} (over {@code lang/en_us.lang}) names them: {@code option.NAME}, {@code option.NAME.comment},
 *     {@code value.NAME.VALUE}, {@code prefix.NAME}, {@code suffix.NAME}, {@code screen.NAME}, {@code screen.NAME.comment},
 *     {@code profile}, {@code profile.NAME}, {@code profile.comment}. Formatting codes are dropped.</li>
 * </ul>
 */
public final class PackScreens {
    public enum Kind {OPTION, SCREEN, PROFILE}

    /** An item of a screen: an option, a sub-screen or the profile choice. */
    public record Item(Kind kind, String name) {
    }

    /** The main screen's name. */
    public static final String MAIN = "";

    private final Map<String, List<Item>> screens = new LinkedHashMap<>();
    private final Set<String> sliders = new HashSet<>();
    private final Map<String, Map<String, String>> profiles = new LinkedHashMap<>();
    private final Map<String, String> lang;
    private final PackOptions options;

    private PackScreens(PackOptions options, Map<String, String> lang) {
        this.options = options;
        this.lang = lang;
    }

    /** The layout of pack's options as properties lays them out, named in the language locale (as Minecraft's: ko_kr). */
    public static PackScreens read(ShaderPack pack, PackOptions options, PackProperties properties, String locale) {
        Map<String, String> lang = new LinkedHashMap<>(readLang(pack, "en_us"));
        if (!locale.equalsIgnoreCase("en_us")) lang.putAll(readLang(pack, locale));
        PackScreens s = new PackScreens(options, lang);
        Map<String, String> entries = properties.entries();
        Set<String> named = new HashSet<>();
        for (Map.Entry<String, String> e : entries.entrySet()) {
            String key = e.getKey();
            if (key.equals("screen") || key.startsWith("screen.") && !key.endsWith(".columns") && !key.equals("screen.columns")) {
                String screen = key.equals("screen") ? MAIN : key.substring("screen.".length());
                List<Item> items = new ArrayList<>();
                for (String word : words(e.getValue())) {
                    if (word.equals("<empty>")) continue;
                    if (word.equals("<profile>")) items.add(new Item(Kind.PROFILE, ""));
                    else if (word.startsWith("[") && word.endsWith("]")) items.add(new Item(Kind.SCREEN, word.substring(1, word.length() - 1)));
                    else if (word.equals("*")) items.add(new Item(Kind.OPTION, "*"));
                    else if (options.all().containsKey(word)) {
                        items.add(new Item(Kind.OPTION, word));
                        named.add(word);
                    }
                }
                s.screens.put(screen, items);
            } else if (key.equals("sliders")) {
                s.sliders.addAll(words(e.getValue()));
            }
        }
        // * stands for the options no screen names
        List<String> rest = new ArrayList<>();
        for (String o : options.all().keySet()) if (!named.contains(o)) rest.add(o);
        if (!s.screens.containsKey(MAIN)) {
            List<Item> all = new ArrayList<>();
            if (entries.keySet().stream().anyMatch(k -> k.startsWith("profile."))) all.add(new Item(Kind.PROFILE, ""));
            for (String o : rest) all.add(new Item(Kind.OPTION, o));
            s.screens.put(MAIN, all);
        } else {
            for (Map.Entry<String, List<Item>> e : s.screens.entrySet()) {
                List<Item> expanded = new ArrayList<>();
                for (Item i : e.getValue()) {
                    if (i.kind() == Kind.OPTION && i.name().equals("*")) {
                        for (String o : rest) expanded.add(new Item(Kind.OPTION, o));
                    } else expanded.add(i);
                }
                e.setValue(expanded);
            }
        }
        // Profiles, each with the profiles it takes in resolved first
        Map<String, String> raw = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : entries.entrySet()) {
            if (e.getKey().startsWith("profile.")) raw.put(e.getKey().substring("profile.".length()), e.getValue());
        }
        for (String p : raw.keySet()) s.profiles.put(p, s.resolve(p, raw, new LinkedHashSet<>()));
        return s;
    }

    private Map<String, String> resolve(String profile, Map<String, String> raw, Set<String> seen) {
        Map<String, String> values = new LinkedHashMap<>();
        if (!seen.add(profile) || !raw.containsKey(profile)) return values;
        for (String word : words(raw.get(profile))) {
            if (word.startsWith("profile.")) {
                values.putAll(this.resolve(word.substring("profile.".length()), raw, seen));
                continue;
            }
            boolean off = word.startsWith("!");
            String w = off ? word.substring(1) : word;
            int sep = w.indexOf('=') >= 0 ? w.indexOf('=') : w.indexOf(':');
            String name = sep >= 0 ? w.substring(0, sep) : w;
            PackOptions.Option o = this.options.all().get(name);
            if (o == null) continue;
            values.put(name, sep >= 0 ? w.substring(sep + 1) : o.bool() ? (off ? "false" : "true") : o.defaultValue());
        }
        return values;
    }

    private static List<String> words(String value) {
        List<String> out = new ArrayList<>();
        for (String w : value.strip().split("\\s+")) if (!w.isEmpty()) out.add(w);
        return out;
    }

    /** The pack's lang file for locale (any case of its name), as key to text; empty when it has none. */
    static Map<String, String> readLang(ShaderPack pack, String locale) {
        Map<String, String> out = new LinkedHashMap<>();
        String file = null;
        for (String f : pack.list("lang")) if (f.equalsIgnoreCase(locale + ".lang")) file = f;
        if (file == null) return out;
        for (String line : pack.read("lang/" + file).orElse("").split("\\R")) {
            String t = line.strip();
            if (t.isEmpty() || t.startsWith("#")) continue;
            int eq = t.indexOf('=');
            if (eq <= 0) continue;
            out.put(t.substring(0, eq).strip(), t.substring(eq + 1).strip());
        }
        return out;
    }

    /** A screen's items (MAIN for the main screen); empty for one the pack does not lay out. */
    public List<Item> screen(String name) {
        return this.screens.getOrDefault(name, List.of());
    }

    public boolean slider(String option) {
        return this.sliders.contains(option);
    }

    /** The profiles in the pack's order, each as the option values it sets. */
    public Map<String, Map<String, String>> profiles() {
        return this.profiles;
    }

    /** The profile values matches (every option it sets at its value), or null. */
    public String profileOf(Map<String, String> values) {
        for (Map.Entry<String, Map<String, String>> p : this.profiles.entrySet()) {
            boolean all = !p.getValue().isEmpty();
            for (Map.Entry<String, String> v : p.getValue().entrySet()) {
                PackOptions.Option o = this.options.all().get(v.getKey());
                String now = values.getOrDefault(v.getKey(), o == null ? null : o.defaultValue());
                if (!v.getValue().equals(now) && !(isNumber(now) && isNumber(v.getValue()) && Double.parseDouble(now) == Double.parseDouble(v.getValue()))) {
                    all = false;
                    break;
                }
            }
            if (all) return p.getKey();
        }
        return null;
    }

    private static boolean isNumber(String s) {
        if (s == null) return false;
        try {
            Double.parseDouble(s);
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private String text(String key) {
        String v = this.lang.get(key);
        return v == null ? null : plain(v);
    }

    /** Text without formatting codes. */
    public static String plain(String s) {
        return s.replaceAll("§.", "").strip();
    }

    public String optionName(String option) {
        String t = this.text("option." + option);
        return t != null && !t.isEmpty() ? t : option;
    }

    /** An option's description, or null. */
    public String optionComment(String option) {
        return this.text("option." + option + ".comment");
    }

    /** How a value of an option reads: its own name, else the value between the option's prefix and suffix. */
    public String valueName(String option, String value) {
        String own = this.text("value." + option + "." + value);
        if (own != null) return own;
        PackOptions.Option o = this.options.all().get(option);
        if (o != null && o.bool()) return value;
        String prefix = this.text("prefix." + option), suffix = this.text("suffix." + option);
        return (prefix == null ? "" : prefix) + value + (suffix == null ? "" : suffix);
    }

    public String screenName(String screen) {
        String t = this.text("screen." + screen);
        return t != null && !t.isEmpty() ? t : screen;
    }

    public String screenComment(String screen) {
        return this.text("screen." + screen + ".comment");
    }

    public String profileLabel() {
        String t = this.text("profile");
        return t != null && !t.isEmpty() ? t : "Profile";
    }

    public String profileName(String profile) {
        String t = this.text("profile." + profile);
        return t != null && !t.isEmpty() ? t : profile.toLowerCase(Locale.ROOT);
    }

    public String profileComment() {
        return this.text("profile.comment");
    }
}
