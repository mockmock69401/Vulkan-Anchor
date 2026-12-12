package dev.vulkanfix.compat;

import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 2026-12-12 (Prominence II, the stutter flying toward the spawn's airships): whether a file exists under a pack's root, answered from
 * the listings of the directories on its way, each read once. Mod jars (Fabric API's ModNioResourcePack) and the game's own assets
 * (VanillaPackResources, a link file system over the client jar) find out that a file is missing with Files.exists, which on those
 * file systems throws and catches a NoSuchFileException whose stack trace is filled in from wherever the lookup came from. Entity
 * Texture Features looks for a few dozen variant, emissive and blinking textures the first time a mob is drawn
 * (ETFDirectory.findDirectoryOf, ETFTexture.setupBlinking), from deep in the frame, and every pack with the namespace is asked: frames
 * of 50 to 66 ms and 38 MB of garbage where villagers, NPCs and the like come into view.
 * <p>
 * A jar's contents do not change while the game runs; a directory on the disk can, so roots on the default file system are not listed.
 * -Dvulkanmod.packListings=false turns this off.
 */
public final class PackListings {
    static final boolean ENABLED = !"false".equals(System.getProperty("vulkanmod.packListings"));
    /** A directory that could not be listed: the file system is asked as before. */
    private static final Map<String, Boolean> UNREADABLE = Collections.unmodifiableMap(new HashMap<>());

    private final Path root;
    private final String separator;
    /** Directory ('/'-separated, "" for the root) -> its entries' names -> whether each is a directory. */
    private final ConcurrentHashMap<String, Map<String, Boolean>> listings = new ConcurrentHashMap<>();

    private PackListings(Path root) {
        this.root = root;
        this.separator = root.getFileSystem().getSeparator();
    }

    /** The listings of a pack's root, or null where the file system is asked as before (the default file system, or turned off). */
    @Nullable
    public static PackListings of(Path root) {
        if (!ENABLED || root.getFileSystem() == FileSystems.getDefault()) return null;
        return new PackListings(root);
    }

    /** One per root, in order (null where the file system is asked as before). */
    public static PackListings[] of(List<Path> roots) {
        PackListings[] listings = new PackListings[roots.size()];
        for (int i = 0; i < listings.length; i++) listings[i] = of(roots.get(i));
        return listings;
    }

    /**
     * Whether every root is known not to have the file (relative: '/'-separated). False when any root has it or cannot tell, and for
     * no roots at all: those lookups go on as before.
     */
    public static boolean absentFromAll(PackListings[] roots, String relative) {
        if (roots.length == 0) return false;
        for (PackListings listings : roots) {
            if (listings == null || !Boolean.FALSE.equals(listings.exists(relative))) return false;
        }
        return true;
    }

    /**
     * What Files.exists(root.resolve(relative)) answers (relative: '/'-separated; a directory exists too), or null where this cannot
     * tell: an empty, "." or ".." segment anywhere (the file system normalises those, so a missing name before a ".." does not make
     * the file missing; vanilla logs them as invalid), a file on the way (a malformed jar can hang entries under a file), or a
     * directory on the way that could not be listed.
     */
    @Nullable
    public Boolean exists(String relative) {
        if (!plainSegments(relative)) return null;
        String dir = "";
        int start = 0;
        while (true) {
            int slash = relative.indexOf('/', start);
            int end = slash < 0 ? relative.length() : slash;
            String name = relative.substring(start, end);
            Map<String, Boolean> entries = listing(dir);
            if (entries == UNREADABLE) return null;
            Boolean directory = entries.get(name);
            if (slash < 0) return directory != null;
            if (directory == null) return Boolean.FALSE;
            if (!directory) return null;
            dir = relative.substring(0, end);
            start = slash + 1;
        }
    }

    /** No empty, "." or ".." segment. */
    static boolean plainSegments(String relative) {
        int start = 0;
        while (true) {
            int slash = relative.indexOf('/', start);
            int end = slash < 0 ? relative.length() : slash;
            int length = end - start;
            if (length == 0) return false;
            if (relative.charAt(start) == '.' && (length == 1 || (length == 2 && relative.charAt(start + 1) == '.'))) return false;
            if (slash < 0) return true;
            start = slash + 1;
        }
    }

    private Map<String, Boolean> listing(String dir) {
        Map<String, Boolean> entries = listings.get(dir);
        if (entries == null) {
            entries = read(dir);
            Map<String, Boolean> raced = listings.putIfAbsent(dir, entries);
            if (raced != null) entries = raced;
        }
        return entries;
    }

    private Map<String, Boolean> read(String dir) {
        Path path = dir.isEmpty() ? root : root.resolve(dir.replace("/", separator));
        Map<String, Boolean> entries = new HashMap<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(path)) {
            for (Path child : stream) {
                Path fileName = child.getFileName();
                if (fileName == null) continue;
                String name = fileName.toString();
                //a zip file system's directory names may end in the separator (ModNioResourcePack.readNamespaces strips it too)
                while (name.endsWith(separator) && name.length() > separator.length()) {
                    name = name.substring(0, name.length() - separator.length());
                }
                entries.put(name, Files.isDirectory(child));
            }
        } catch (IOException | RuntimeException e) {
            return UNREADABLE;
        }
        return entries;
    }
}
