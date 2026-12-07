package net.vulkanmod.visuals.shaderpack;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A {@code .properties} file of a pack (spec 3.1): {@code key=value} lines, {@code \} continuations, and the GLSL
 * conditional directives evaluated with the standard and option macros (OptiFine's evaluation, see {@link #condition}); the
 * directives decide which lines are kept and never touch their text; option names written as values are then replaced by the
 * options' values (OQ-16).
 */
public final class PackProperties {
    private static final Pattern DIRECTIVE = Pattern.compile("^#\\s*(if|ifdef|ifndef|elif|else|endif)\\b(.*)");
    private static final Pattern DEFINED = Pattern.compile("\\bdefined\\s*(?:\\(\\s*(\\w+)\\s*\\)|(\\w+))");

    private final Map<String, String> entries;

    private PackProperties(Map<String, String> entries) {
        this.entries = entries;
    }

    public static PackProperties empty() {
        return new PackProperties(Map.of());
    }

    public static PackProperties parse(String text, Map<String, String> macros) throws PackPreprocessor.PackException {
        // The conditionals are decided line by line first, and the kept lines are joined at their '\' afterwards: a '\' line
        // just before an #else or #endif goes on with the first kept line after the block, as packs mean it (Bliss's
        // block.properties has one "block.56=... \" in each branch and the shared lines after #endif).
        List<String> lines = new ArrayList<>();
        StringBuilder joined = null;
        ArrayDeque<boolean[]> open = new ArrayDeque<>(); // per #if: {outer active, a branch was taken, this branch active}
        for (String raw : text.replace("\r\n", "\n").split("\n")) {
            String line = raw.strip();
            boolean active = open.isEmpty() || open.peek()[2];
            if (line.startsWith("#")) {
                Matcher d = DIRECTIVE.matcher(line);
                if (!d.matches()) continue;
                String word = d.group(1), rest = d.group(2).replaceFirst("//.*", "").strip();
                switch (word) {
                    case "if", "ifdef", "ifndef" -> {
                        boolean on = active && switch (word) {
                            case "ifdef" -> macros.containsKey(firstWord(rest));
                            case "ifndef" -> !macros.containsKey(firstWord(rest));
                            default -> condition(rest, macros);
                        };
                        open.push(new boolean[]{active, on, on});
                    }
                    case "elif" -> {
                        boolean[] f = open.peek();
                        if (f == null) continue;
                        f[2] = f[0] && !f[1] && condition(rest, macros);
                        f[1] |= f[2];
                    }
                    case "else" -> {
                        boolean[] f = open.peek();
                        if (f == null) continue;
                        f[2] = f[0] && !f[1];
                        f[1] = true;
                    }
                    default -> {
                        if (!open.isEmpty()) open.pop();
                    }
                }
                continue;
            }
            if (!active) continue;
            if (joined == null) joined = new StringBuilder();
            joined.append(line);
            if (line.endsWith("\\")) {
                joined.setLength(joined.length() - 1);
                continue;
            }
            lines.add(joined.toString());
            joined = null;
        }
        if (joined != null) lines.add(joined.toString());

        Map<String, String> entries = new LinkedHashMap<>();
        for (String line : lines) {
            int eq = line.indexOf('=');
            if (eq < 0) continue;
            String key = line.substring(0, eq).trim();
            String value = line.substring(eq + 1).trim();
            //2026-12-08: the settings screen's layout names options; with their values put in, Complementary's
            //"screen=... SHADER_STYLE <profile> RP_MODE" read "... 1 <profile> 1" and its options page lost them
            boolean layout = key.equals("screen") || key.startsWith("screen.") || key.equals("sliders") || key.startsWith("profile.");
            entries.put(key, layout ? value : substitute(value, macros));
        }
        return new PackProperties(entries);
    }

    private static String firstWord(String s) {
        int end = 0;
        while (end < s.length() && (Character.isLetterOrDigit(s.charAt(end)) || s.charAt(end) == '_')) end++;
        return s.substring(0, end);
    }

    /**
     * An #if or #elif condition as OptiFine evaluates it in a .properties file: numbers may be decimals ({@code BLOOM_QUALITY == 0.5}),
     * a macro reads as its value and a name that is not defined, or not a number, as 0. A condition that does not parse is false
     * (Glimmer writes {@code #if BLOOM_QUALITY 0.75}), where a strict C preprocessor would stop the whole file.
     */
    static boolean condition(String expression, Map<String, String> macros) {
        Matcher m = DEFINED.matcher(expression);
        StringBuilder s = new StringBuilder();
        while (m.find()) m.appendReplacement(s, macros.containsKey(m.group(1) != null ? m.group(1) : m.group(2)) ? "1" : "0");
        m.appendTail(s);
        try {
            return PackExpressions.truth(PackExpressions.constant(s.toString(), name -> new double[]{number(macros, name, 0)}));
        } catch (RuntimeException notAnExpression) {
            return false;
        }
    }

    private static double number(Map<String, String> macros, String name, int depth) {
        String v = macros.get(name);
        if (v == null || depth > 4) return 0;
        v = v.strip();
        if (v.endsWith("f") || v.endsWith("F")) v = v.substring(0, v.length() - 1);
        try {
            return Double.parseDouble(v);
        } catch (NumberFormatException notANumber) {
            return macros.containsKey(v) ? number(macros, v, depth + 1) : 0;
        }
    }

    private static String substitute(String value, Map<String, String> macros) {
        StringBuilder out = new StringBuilder();
        for (String word : value.split(" ", -1)) {
            String v = macros.get(word);
            if (!out.isEmpty()) out.append(' ');
            out.append(v != null && !v.isEmpty() ? v : word);
        }
        return out.toString();
    }

    public Map<String, String> entries() {
        return entries;
    }

    public String get(String key) {
        return entries.get(key);
    }

    /**
     * Whether {@code program.<folder>/<name>.enabled} (or {@code program.<name>.enabled}) leaves the program on (spec 3.3):
     * an expression of options ({@code FXAA && !RETRO_FILTER}, {@code (A || B) && QUALITY > 1}) where a boolean option reads as 1
     * when on and a value option as its value; an expression that does not parse leaves the program off.
     */
    public boolean programEnabled(String folder, String name, Map<String, String> macros) {
        String v = entries.get("program." + (folder.isEmpty() ? "" : folder + "/") + name + ".enabled");
        if (v == null) v = entries.get("program." + name + ".enabled");
        if (v == null) return true;
        try {
            return PackExpressions.truth(PackExpressions.constant(v.strip(), word -> new double[]{switch (word) {
                case "true" -> 1;
                case "false" -> 0;
                default -> {
                    String value = macros.get(word);
                    if (value == null) yield 0;
                    String s = value.strip();
                    yield s.isEmpty() || s.equals("true") ? 1 : s.equals("false") ? 0 : isNumber(s) ? number(macros, word, 0) : 1;
                }
            }}));
        } catch (RuntimeException notAnExpression) {
            return false;
        }
    }

    private static boolean isNumber(String s) {
        try {
            Double.parseDouble(s.strip().replaceAll("[fF]$", ""));
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }
}
