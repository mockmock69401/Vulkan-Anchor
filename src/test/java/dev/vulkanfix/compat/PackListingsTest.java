package dev.vulkanfix.compat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 2026-12-12 (Prominence II, the airship stutter): PackListings answers as Files.exists does on a jar, without asking it per file. */
class PackListingsTest {
    private static final List<String> FILES = List.of(
            "pack.mcmeta",
            "fabric.mod.json",
            "assets/minecraft/atlases/blocks.json",
            "assets/minecraft/textures/entity/villager/villager.png",
            "assets/minecraft/textures/entity/villager/profession/farmer.png",
            "assets/mymod/textures/block/stone_bricks.png",
            "assets/mymod/models/block/stone_bricks.json",
            "data/mymod/recipes/a.json",
            "resourcepacks/extra/assets/minecraft/textures/entity/creeper/creeper.png",
            "com/example/Main.class");

    /** A jar as mods are packed: with explicit directory entries, or (implicit) only the files. */
    private static Path jar(Path dir, String name, boolean directoryEntries) throws IOException {
        Path jar = dir.resolve(name);
        Set<String> written = new LinkedHashSet<>();
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(jar))) {
            for (String file : FILES) {
                if (directoryEntries) {
                    for (int i = file.indexOf('/'); i >= 0; i = file.indexOf('/', i + 1)) {
                        String d = file.substring(0, i + 1);
                        if (written.add(d)) {
                            out.putNextEntry(new ZipEntry(d));
                            out.closeEntry();
                        }
                    }
                }
                out.putNextEntry(new ZipEntry(file));
                out.write(1);
                out.closeEntry();
            }
        }
        return jar;
    }

    /** Every directory and file of FILES, each with siblings that are not there and paths through a file. */
    private static List<String> questions() {
        Set<String> q = new LinkedHashSet<>();
        for (String file : FILES) {
            String[] parts = file.split("/");
            StringBuilder prefix = new StringBuilder();
            for (String part : parts) {
                if (prefix.length() > 0) prefix.append('/');
                prefix.append(part);
                String p = prefix.toString();
                q.add(p);
                q.add(p + "_e.png");
                q.add(p + "/optifine/random/entity/villager.properties");
                q.add(p.toUpperCase());
                q.add(p + "2");
            }
        }
        q.add("assets/minecraft/optifine/random/entity/villager/villager2.png");
        q.add("assets/minecraft/textures/entity/villager/villager_blink.png");
        q.add("assets/othermod/textures/x.png");
        q.add("nothing");
        return new ArrayList<>(q);
    }

    private static boolean throughAFile(Path root, String question) {
        for (int i = question.indexOf('/'); i >= 0; i = question.indexOf('/', i + 1)) {
            if (Files.isRegularFile(root.resolve(question.substring(0, i)))) return true;
        }
        return false;
    }

    @Test
    void aJarIsAnsweredAsFilesExistsAnswers(@TempDir Path dir) throws IOException {
        for (boolean directoryEntries : new boolean[]{true, false}) {
            try (FileSystem fs = FileSystems.newFileSystem(jar(dir, "mod" + directoryEntries + ".jar", directoryEntries), Map.of())) {
                for (Path root : List.of(fs.getPath("/"), fs.getPath("/resourcepacks/extra"))) {
                    PackListings listings = PackListings.of(root);
                    assertNotNull(listings);
                    int there = 0;
                    for (String question : questions()) {
                        boolean exists = Files.exists(root.resolve(question));
                        Boolean answer = listings.exists(question);
                        String where = root + " " + question + " (directory entries " + directoryEntries + ")";
                        if (throughAFile(root, question)) {
                            assertNull(answer, where + ": through a file, the file system is asked");
                        } else {
                            assertEquals(exists, answer, where);
                        }
                        if (exists) there++;
                    }
                    assertTrue(there >= 3, "the questions find something under " + root);
                }
            }
        }
    }

    @Test
    void namesItCannotTellGoToTheFileSystem(@TempDir Path dir) throws IOException {
        try (FileSystem fs = FileSystems.newFileSystem(jar(dir, "mod.jar", false), Map.of())) {
            PackListings listings = PackListings.of(fs.getPath("/"));
            for (String odd : new String[]{"", "/pack.mcmeta", "assets//minecraft", "assets/minecraft/", "./pack.mcmeta",
                    "assets/../pack.mcmeta", "assets/minecraft/..",
                    //2026-12-12 (review): after a missing name or a file the file system still normalises the rest and finds the file
                    "assets/nothere/../minecraft/atlases/blocks.json", "pack.mcmeta/../fabric.mod.json", "nothere/./x",
                    "assets/minecraft/atlases/blocks.json/", "nothere//x"}) {
                assertNull(listings.exists(odd), odd);
            }
            assertTrue(Files.exists(fs.getPath("/").resolve("assets/nothere/../minecraft/atlases/blocks.json")), "zipfs finds it");
            //a file on the way: the file system is asked (a malformed jar can hang entries under a file)
            assertNull(listings.exists("pack.mcmeta/below"));
            assertTrue(PackListings.plainSegments("assets/minecraft/x.png") && PackListings.plainSegments("..a/b..") && PackListings.plainSegments(".x"));
            //a root that is no directory cannot be listed
            assertNull(PackListings.of(fs.getPath("/pack.mcmeta")).exists("a"));
            assertNull(PackListings.of(fs.getPath("/missing")).exists("a"));
        }
    }

    @Test
    void onlyAFileMissingFromEveryRootIsAnsweredAndNeverOnTheDisk(@TempDir Path dir) throws IOException {
        //a directory on the disk can change while the game runs: asked as before
        assertNull(PackListings.of(dir));
        try (FileSystem fs = FileSystems.newFileSystem(jar(dir, "mod.jar", true), Map.of())) {
            PackListings[] two = PackListings.of(List.of(fs.getPath("/"), fs.getPath("/resourcepacks/extra")));
            assertTrue(PackListings.absentFromAll(two, "assets/minecraft/textures/entity/villager/villager_e.png"));
            assertFalse(PackListings.absentFromAll(two, "assets/minecraft/textures/entity/creeper/creeper.png"), "in the second root");
            assertFalse(PackListings.absentFromAll(two, "assets/minecraft/atlases/blocks.json"), "in the first root");
            assertFalse(PackListings.absentFromAll(two, "assets//x"), "cannot tell");
            PackListings[] withDisk = PackListings.of(List.of(fs.getPath("/"), dir));
            assertNull(withDisk[1]);
            assertFalse(PackListings.absentFromAll(withDisk, "assets/minecraft/textures/entity/villager/villager_e.png"));
            assertFalse(PackListings.absentFromAll(new PackListings[0], "x"));
        }
    }

    @Test
    void manyThreadsAgree(@TempDir Path dir) throws Exception {
        try (FileSystem fs = FileSystems.newFileSystem(jar(dir, "mod.jar", false), Map.of())) {
            Path root = fs.getPath("/");
            PackListings listings = PackListings.of(root);
            List<String> questions = questions();
            List<Thread> threads = new ArrayList<>();
            List<Throwable> failures = java.util.Collections.synchronizedList(new ArrayList<>());
            for (int t = 0; t < 8; t++) {
                int offset = t;
                Thread thread = new Thread(() -> {
                    try {
                        for (int i = 0; i < questions.size(); i++) {
                            String q = questions.get((i + offset * 7) % questions.size());
                            Boolean answer = listings.exists(q);
                            if (answer != null || !throughAFile(root, q)) assertEquals(Files.exists(root.resolve(q)), answer, q);
                        }
                    } catch (Throwable e) {
                        failures.add(e);
                    }
                });
                threads.add(thread);
                thread.start();
            }
            for (Thread thread : threads) thread.join();
            assertTrue(failures.isEmpty(), failures.toString());
        }
    }
}
