package net.vulkanmod.visuals.shaderpack;

import net.vulkanmod.visuals.VisualsLog;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 2026-12-08 (the user: "옵션 페이지를 구현하되"): the option values chosen for a pack, kept where OptiFine and Iris keep them:
 * {@code shaderpacks/<pack>.txt}, one {@code NAME=value} line per option that is not at its default (booleans as true or false).
 * Lines that are not of that shape, or start with '#', are skipped.
 */
public final class PackOptionFile {
    private PackOptionFile() {
    }

    /** The file of the pack named pack (a zip's or a folder's name) in the shaderpacks folder. */
    public static Path of(Path packFolder, String pack) {
        return packFolder.resolve(pack + ".txt");
    }

    /** The values in file, in its order; empty when it is missing or unreadable. */
    public static Map<String, String> read(Path file) {
        Map<String, String> out = new LinkedHashMap<>();
        if (!Files.isRegularFile(file)) return out;
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                String t = line.strip();
                if (t.isEmpty() || t.startsWith("#")) continue;
                int eq = t.indexOf('=');
                if (eq <= 0) continue;
                out.put(t.substring(0, eq).strip(), t.substring(eq + 1).strip());
            }
        } catch (IOException e) {
            VisualsLog.error("Could not read " + file, e);
        }
        return out;
    }

    /** Writes the values that differ from options' defaults (names options does not know are kept as they are). */
    public static void write(Path file, PackOptions options, Map<String, String> values) throws IOException {
        StringBuilder text = new StringBuilder();
        for (Map.Entry<String, String> e : values.entrySet()) {
            PackOptions.Option o = options.all().get(e.getKey());
            if (o != null && o.defaultValue().equals(e.getValue())) continue;
            text.append(e.getKey()).append('=').append(e.getValue()).append('\n');
        }
        if (text.isEmpty()) {
            Files.deleteIfExists(file);
            return;
        }
        Files.writeString(file, text.toString(), StandardCharsets.UTF_8);
    }
}
