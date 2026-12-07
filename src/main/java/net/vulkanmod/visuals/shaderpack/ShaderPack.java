package net.vulkanmod.visuals.shaderpack;

import java.io.Closeable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * An OptiFine-format shader pack (a folder or a zip from {@code shaderpacks}), read through its {@code shaders} folder.
 * Paths are pack paths: relative to that folder, with '/' separators and no leading slash ({@code world0/composite.fsh},
 * {@code lib/common.glsl}). The archive root may hold other folders and decoy files; only the folder named
 * {@code shaders} counts. Every file is read into memory when the pack opens: packs are a few megabytes of text.
 */
public final class ShaderPack implements Closeable {
    private final String name;
    private final Map<String, byte[]> files;

    private ShaderPack(String name, Map<String, byte[]> files) {
        this.name = name;
        this.files = files;
    }

    public static ShaderPack open(Path path) throws IOException {
        String name = path.getFileName().toString();
        return Files.isDirectory(path) ? new ShaderPack(name, readFolder(path)) : new ShaderPack(name, readZip(path));
    }

    /**
     * 2026-12-08: this pack with the chosen option values written into its program files (PackOptions.applyTo), as OptiFine runs
     * a pack with the player's settings; itself when none differ.
     */
    public ShaderPack withOptions(PackOptions options, Map<String, String> chosen) {
        if (chosen.isEmpty()) return this;
        Map<String, byte[]> edited = new TreeMap<>(this.files);
        boolean any = false;
        for (Map.Entry<String, byte[]> e : this.files.entrySet()) {
            String path = e.getKey();
            if (!(path.endsWith(".glsl") || path.endsWith(".vsh") || path.endsWith(".fsh") || path.endsWith(".gsh") || path.endsWith(".csh")
                    || path.endsWith(".inc"))) continue;
            String text = new String(e.getValue(), StandardCharsets.UTF_8);
            String applied = options.applyTo(text, chosen);
            if (applied != text) {
                edited.put(path, applied.getBytes(StandardCharsets.UTF_8));
                any = true;
            }
        }
        return any ? new ShaderPack(this.name, edited) : this;
    }

    /** A pack held in memory (tests). */
    public static ShaderPack of(String name, Map<String, String> files) {
        Map<String, byte[]> bytes = new TreeMap<>();
        files.forEach((k, v) -> bytes.put(normalise(k), v.getBytes(StandardCharsets.UTF_8)));
        return new ShaderPack(name, bytes);
    }

    private static Map<String, byte[]> readFolder(Path root) throws IOException {
        Path shaders = root.resolve("shaders");
        if (!Files.isDirectory(shaders)) throw new IOException("no shaders folder in " + root);
        Map<String, byte[]> out = new TreeMap<>();
        try (Stream<Path> walk = Files.walk(shaders)) {
            for (Path p : (Iterable<Path>) walk.filter(Files::isRegularFile)::iterator) {
                out.put(shaders.relativize(p).toString().replace('\\', '/'), Files.readAllBytes(p));
            }
        }
        return out;
    }

    private static Map<String, byte[]> readZip(Path zip) throws IOException {
        try (ZipFile file = openZip(zip)) {
            String prefix = null;
            for (Enumeration<? extends ZipEntry> e = file.entries(); e.hasMoreElements(); ) {
                String n = e.nextElement().getName();
                String candidate;
                if (n.startsWith("shaders/")) {
                    candidate = "shaders/";
                } else {
                    int at = n.indexOf("/shaders/");
                    if (at < 0) continue;
                    candidate = n.substring(0, at + "/shaders/".length());
                }
                if (prefix == null || candidate.length() < prefix.length()) prefix = candidate;
            }
            if (prefix == null) throw new IOException("no shaders folder in " + zip);
            Map<String, byte[]> out = new TreeMap<>();
            for (Enumeration<? extends ZipEntry> e = file.entries(); e.hasMoreElements(); ) {
                ZipEntry entry = e.nextElement();
                if (entry.isDirectory() || !entry.getName().startsWith(prefix)) continue;
                try (var in = file.getInputStream(entry)) {
                    out.put(entry.getName().substring(prefix.length()), in.readAllBytes());
                }
            }
            return out;
        }
    }

    /** Packs zipped on Windows often carry names in the system code page rather than UTF-8. */
    private static ZipFile openZip(Path zip) throws IOException {
        try {
            ZipFile f = new ZipFile(zip.toFile(), StandardCharsets.UTF_8);
            f.stream().count();
            return f;
        } catch (IllegalArgumentException | java.util.zip.ZipException badName) {
            return new ZipFile(zip.toFile(), java.nio.charset.Charset.forName("windows-1252"));
        }
    }

    public String name() {
        return name;
    }

    /** Collapses "./", "../" and duplicate slashes, and drops a leading slash. */
    public static String normalise(String path) {
        List<String> parts = new ArrayList<>();
        for (String part : path.replace('\\', '/').split("/")) {
            if (part.isEmpty() || part.equals(".")) continue;
            if (part.equals("..")) {
                if (!parts.isEmpty()) parts.remove(parts.size() - 1);
            } else {
                parts.add(part);
            }
        }
        return String.join("/", parts);
    }

    public boolean exists(String path) {
        return files.containsKey(normalise(path));
    }

    /** A file's bytes (a texture), or null. */
    public byte[] readBytes(String path) {
        return files.get(normalise(path));
    }

    public Optional<String> read(String path) {
        byte[] b = files.get(normalise(path));
        if (b == null) return Optional.empty();
        String s = new String(b, StandardCharsets.UTF_8);
        return Optional.of(s.startsWith("﻿") ? s.substring(1) : s);
    }

    /** Every file of the pack, by pack path. */
    public java.util.Set<String> allPaths() {
        return files.keySet();
    }

    /** The files directly in a folder ("" for the shaders folder itself), by name. */
    public List<String> list(String folder) {
        String prefix = folder.isEmpty() ? "" : normalise(folder) + "/";
        List<String> out = new ArrayList<>();
        for (String k : files.keySet()) {
            if (k.startsWith(prefix) && k.indexOf('/', prefix.length()) < 0) out.add(k.substring(prefix.length()));
        }
        return out;
    }

    /**
     * The folder a dimension's programs load from (spec 1.2): {@code dimension.properties} when the pack has it, else
     * the legacy {@code world0}, {@code world-1} and {@code world1} folders, else the shaders folder itself ("").
     */
    public String dimensionFolder(String dimensionId) {
        Optional<String> props = read("dimension.properties");
        if (props.isPresent()) {
            Map<String, String> mapped = new LinkedHashMap<>();
            String star = null;
            for (String line : props.get().split("\\R")) {
                String l = line.trim();
                if (!l.startsWith("dimension.")) continue;
                int eq = l.indexOf('=');
                if (eq < 0) continue;
                String folder = l.substring("dimension.".length(), eq).trim();
                for (String id : l.substring(eq + 1).trim().split("\\s+")) {
                    if (id.equals("*")) star = folder;
                    else mapped.putIfAbsent(id, folder);
                }
            }
            String folder = mapped.get(dimensionId);
            if (folder == null) folder = star;
            if (folder != null) return folder;
        }
        String legacy = switch (dimensionId) {
            case "minecraft:overworld" -> "world0";
            case "minecraft:the_nether" -> "world-1";
            case "minecraft:the_end" -> "world1";
            default -> null;
        };
        if (legacy != null && !list(legacy).isEmpty()) return legacy;
        return "";
    }

    @Override
    public void close() {
    }
}
