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
 * </ul>
 * An option declared with different defaults in different files is ambiguous; the first default seen is kept.
 */
public final class PackOptions {
    private static final Pattern VALUE = Pattern.compile("^\\s*#define\\s+(\\w+)\\s+([^\\s/]+)\\s*//\\s*\\[([^\\]]*)\\]");
    private static final Pattern BOOL = Pattern.compile("^\\s*(//\\s*)?#define\\s+(\\w+)\\s*(//.*)?$");
    private static final Pattern TEST = Pattern.compile("^\\s*#\\s*(?:ifn?def\\s+(\\w+)|(?:if|elif)\\b)");
    private static final Pattern DEFINED = Pattern.compile("\\bdefined\\s*\\(?\\s*(\\w+)");

    /** An option: its default (a value, or "true"/"false" for a boolean) and the values it may take. */
    public record Option(String name, String defaultValue, List<String> values, boolean bool) {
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

    /** The option macros with these chosen values over the defaults: value options as their value, booleans defined when on. */
    public Map<String, String> macros(Map<String, String> chosen) {
        Map<String, String> m = new LinkedHashMap<>();
        for (Option o : options.values()) {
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
