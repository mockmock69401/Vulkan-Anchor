package net.vulkanmod.visuals.shaderpack;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The options a pack's stage and include files declare (spec 8.1), with their defaults:
 * <ul>
 * <li>value options, {@code #define NAME <default> // [v1 v2 ...] tooltip};</li>
 * <li>booleans, {@code #define NAME} (on) or {@code //#define NAME} (off), recognised only where some file of the pack tests
 *     them with {@code #ifdef}, {@code #ifndef} or {@code defined}: BSL defines them in one settings file and tests them in
 *     the programs that include it, which OptiFine (reading the expanded program) and Iris (every file) both accept.</li>
 * <li>2026-12-08: constants with a list, {@code const float NAME = <default>; // [v1 v2 ...]} (OptiFine's: Complementary's
 *     shadowDistance), which are never macros: their declaration is edited (applyTo).</li>
 * </ul>
 * An option declared with different defaults in different files is ambiguous; the first default seen is kept.
 */
public final class PackOptions {
    private static final Pattern VALUE = Pattern.compile("^\\s*#define\\s+(\\w+)\\s+([^\\s/]+)\\s*//\\s*\\[([^\\]]*)\\]");
    private static final Pattern CONST = Pattern.compile("^\\s*const\\s+(?:float|int)\\s+(\\w+)\\s*=\\s*([^;\\s]+)\\s*;\\s*//\\s*\\[([^\\]]*)\\]");
    private static final Pattern BOOL = Pattern.compile("^\\s*(//\\s*)?#define\\s+(\\w+)\\s*(//.*)?$");
    private static final Pattern TEST = Pattern.compile("^\\s*#\\s*(?:ifn?def\\s+(\\w+)|(?:if|elif)\\b)");
    private static final Pattern DEFINED = Pattern.compile("\\bdefined\\s*\\(?\\s*(\\w+)");

    /** An option: its default (a value, or "true"/"false" for a boolean), the values it may take, and whether it is a constant. */
    public record Option(String name, String defaultValue, List<String> values, boolean bool, boolean constant) {
        public Option(String name, String defaultValue, List<String> values, boolean bool) {
            this(name, defaultValue, values, bool, false);
        }
    }

    private final Map<String, Option> options;

    private PackOptions(Map<String, Option> options) {
        this.options = options;
    }

    public static PackOptions scan(ShaderPack pack) {
        Map<String, Option> found = new LinkedHashMap<>();
        List<String> texts = new ArrayList<>();
        for (String path : pack.allPaths()) {
            if (path.endsWith(".glsl") || path.endsWith(".vsh") || path.endsWith(".fsh") || path.endsWith(".gsh") || path.endsWith(".csh")
                    || path.endsWith(".inc")) texts.add(pack.read(path).orElse(""));
        }
        java.util.Set<String> tested = new java.util.HashSet<>();
        for (String text : texts) {
            for (String line : text.split("\\R")) {
                Matcher t = TEST.matcher(line);
                if (!t.find()) continue;
                if (t.group(1) != null) tested.add(t.group(1));
                else for (Matcher d = DEFINED.matcher(line); d.find(); ) tested.add(d.group(1));
            }
        }
        for (String text : texts) {
            for (String line : text.split("\\R")) {
                Matcher v = VALUE.matcher(line);
                if (v.find()) {
                    List<String> values = new ArrayList<>(List.of(v.group(3).trim().split("\\s+")));
                    if (!values.contains(v.group(2))) values.add(v.group(2));
                    found.putIfAbsent(v.group(1), new Option(v.group(1), v.group(2), values, false));
                    continue;
                }
                Matcher c = CONST.matcher(line);
                if (c.find()) {
                    List<String> values = new ArrayList<>(List.of(c.group(3).trim().split("\\s+")));
                    if (!values.contains(c.group(2))) values.add(c.group(2));
                    found.putIfAbsent(c.group(1), new Option(c.group(1), c.group(2), values, false, true));
                    continue;
                }
                Matcher b = BOOL.matcher(line);
                if (b.find() && tested.contains(b.group(2))) {
                    String value = b.group(1) == null ? "true" : "false";
                    found.putIfAbsent(b.group(2), new Option(b.group(2), value, List.of("true", "false"), true));
                }
            }
        }
        return new PackOptions(found);
    }

    public Map<String, Option> all() {
        return options;
    }

    /**
     * 2026-12-08: text with the chosen values written into the options' declarations, as OptiFine and Iris apply them (a pack's
     * own {@code #define} would override a macro given from outside): a value option's default becomes the chosen value, a
     * boolean's {@code #define} is commented out when off and uncommented when on. Lines declaring no option stay as they are.
     */
    public String applyTo(String text, Map<String, String> chosen) {
        if (chosen.isEmpty() || (text.indexOf("#define") < 0 && text.indexOf("const") < 0)) return text;
        String[] lines = text.split("\n", -1);
        boolean changed = false;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (line.indexOf("#define") < 0) {
                Matcher c = line.indexOf("const") < 0 ? null : CONST.matcher(line);
                if (c != null && c.find()) {
                    Option o = this.options.get(c.group(1));
                    String value = chosen.get(c.group(1));
                    if (o != null && o.constant && value != null && !value.equals(c.group(2))) {
                        lines[i] = line.substring(0, c.start(2)) + value + line.substring(c.end(2));
                        changed = true;
                    }
                }
                continue;
            }
            Matcher v = VALUE.matcher(line);
            if (v.find()) {
                Option o = this.options.get(v.group(1));
                String value = chosen.get(v.group(1));
                if (o != null && !o.bool && value != null && !value.equals(v.group(2))) {
                    lines[i] = line.substring(0, v.start(2)) + value + line.substring(v.end(2));
                    changed = true;
                }
                continue;
            }
            Matcher b = BOOL.matcher(line);
            if (!b.find()) continue;
            Option o = this.options.get(b.group(2));
            String value = chosen.get(b.group(2));
            if (o == null || !o.bool || value == null) continue;
            boolean on = value.equals("true"), commented = b.group(1) != null;
            if (on && commented) {
                lines[i] = line.substring(0, b.start(1)) + line.substring(b.end(1));
                changed = true;
            } else if (!on && !commented) {
                int hash = line.indexOf('#');
                lines[i] = line.substring(0, hash) + "//" + line.substring(hash);
                changed = true;
            }
        }
        return changed ? String.join("\n", lines) : text;
    }

    /** The option macros with these chosen values over the defaults: value options as their value, booleans defined when on. */
    public Map<String, String> macros(Map<String, String> chosen) {
        Map<String, String> m = new LinkedHashMap<>();
        for (Option o : options.values()) {
            if (o.constant) continue;
            String v = chosen.getOrDefault(o.name, o.defaultValue);
            if (o.bool) {
                if (v.equals("true")) m.put(o.name, "");
            } else {
                m.put(o.name, v);
            }
        }
        return m;
    }
}
