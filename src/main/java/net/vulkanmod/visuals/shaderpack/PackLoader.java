package net.vulkanmod.visuals.shaderpack;

import net.vulkanmod.visuals.VisualsLog;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 2026-12-08 (the user: "처음 적용하면 게임이 멈추는 경우, 백그라운드로 컴파일을 옮기고 나서, 기존 화면은 자체로딩 폴백을 보여줘야 해"): a
 * pack's load off the render thread. Everything that needs no Vulkan runs here: reading the pack with the player's option values,
 * shaders.properties, block IDs, translating every program and compiling every stage the render thread will make a module of,
 * on several threads at once (Photon took 105 s on the render thread). The render thread then makes the pack's Vulkan objects
 * from the compiled words (PackRuntime.finish), while Vulkan Anchor's own post-process runs until then.
 */
final class PackLoader {
    private static final String[] TERRAIN_FALLBACKS = {"gbuffers_terrain", "gbuffers_textured_lit", "gbuffers_textured", "gbuffers_basic"};
    /** One thread runs loads one after another; the translating and compiling go wide on WORKERS. */
    private static final ExecutorService LOADS = Executors.newSingleThreadExecutor(threads("Vulkan Anchor shader pack loader", Thread.NORM_PRIORITY - 1));
    private static final ExecutorService WORKERS = Executors.newFixedThreadPool(Math.max(1, Runtime.getRuntime().availableProcessors() - 2),
            threads("Vulkan Anchor shader pack compiler", Thread.MIN_PRIORITY + 1));

    /** What the render thread needs to make the pack: the loader's results, with the compiled stages by source. */
    record Prepared(String key, String name, String dimension, String folder, ShaderPack pack, List<PackPrograms.Translated> translated,
                    PackPrograms.Translated shadow, PackPrograms.Translated terrain, PackPrograms.Translated water, PackBlockIds blockIds,
                    Map<String, String> settings, PackProperties properties, PackExpressions custom, boolean cloudsOff, List<String> notes,
                    Map<String, Object> spirv, long millis) {
    }

    final String key;
    final int stamp;
    private final Future<Prepared> future;
    private final AtomicInteger done = new AtomicInteger();
    private volatile int total = 1;
    private volatile boolean cancelled;

    private PackLoader(String key, int stamp, Path packFolder) {
        this.key = key;
        this.stamp = stamp;
        this.future = LOADS.submit(() -> this.prepare(packFolder));
    }

    /** Starts loading the pack of key ("name|dimension") from packFolder with its option values as of stamp. */
    static PackLoader start(String key, int stamp, Path packFolder) {
        return new PackLoader(key, stamp, packFolder);
    }

    boolean done() {
        return this.future.isDone();
    }

    /** The finished load; throws what it failed with. Only once done(). */
    Prepared result() throws Exception {
        try {
            return this.future.get();
        } catch (java.util.concurrent.ExecutionException e) {
            throw e.getCause() instanceof Exception x ? x : e;
        }
    }

    /** Stops the load at its next step; its result is never used. */
    void cancel() {
        this.cancelled = true;
        this.future.cancel(false);
    }

    /** How far it has got, 0 to 1. */
    float progress() {
        return Math.min(1f, this.done.get() / (float) Math.max(1, this.total));
    }

    private Prepared prepare(Path packFolder) throws Exception {
        long start = System.nanoTime();
        String name = this.key.substring(0, this.key.indexOf('|'));
        String dimension = this.key.substring(this.key.indexOf('|') + 1);
        List<String> notes = new ArrayList<>();
        ShaderPack original = ShaderPack.open(packFolder.resolve(name));
        PackOptions options = PackOptions.scan(original);
        Map<String, String> chosen = PackOptionFile.read(PackOptionFile.of(packFolder, name));
        ShaderPack pack = original.withOptions(options, chosen);
        Map<String, String> standard = PackPreprocessor.standardMacros();
        Map<String, String> macros = new LinkedHashMap<>(standard);
        macros.putAll(options.macros(chosen));
        PackProperties properties = PackProperties.parse(pack.read("shaders.properties").orElse(""), macros);
        String folder = pack.dimensionFolder(dimension);
        List<PackPrograms.Files> enabled = PackPrograms.enabled(pack, folder, properties, macros);

        // The terrain's program, or the one OptiFine falls back to (spec 2.3); the water's; then the shadow and the post passes
        PackPrograms.Files terrainFiles = null;
        for (String fallback : TERRAIN_FALLBACKS) {
            terrainFiles = enabled.stream().filter(f -> f.name().equals(fallback)).findFirst().orElse(null);
            if (terrainFiles != null) break;
        }
        PackPrograms.Files waterFiles = enabled.stream().filter(f -> f.name().equals("gbuffers_water")).findFirst().orElse(null);
        List<PackPrograms.Files> rest = new ArrayList<>();
        for (PackPrograms.Files f : enabled) {
            if (f.name().equals("shadow") || PackPost.order(f.name()) != Integer.MAX_VALUE) rest.add(f);
        }
        List<PackPrograms.Files> all = new ArrayList<>();
        if (terrainFiles != null) all.add(terrainFiles);
        if (waterFiles != null) all.add(waterFiles);
        all.addAll(rest);
        // Translating is a step each, compiling two (a vertex and a fragment stage) for a guess until the sources are known
        this.total = all.size() * 3;

        List<Callable<PackPrograms.Translated>> translations = new ArrayList<>();
        for (PackPrograms.Files f : all) {
            translations.add(() -> {
                if (this.cancelled) throw new java.util.concurrent.CancellationException();
                try {
                    return PackPrograms.translateWithSettings(pack, f, standard);
                } finally {
                    this.done.incrementAndGet();
                }
            });
        }
        List<PackPrograms.Translated> results = new ArrayList<>();
        for (Future<PackPrograms.Translated> f : WORKERS.invokeAll(translations)) results.add(unwrap(f));
        if (this.cancelled) throw new java.util.concurrent.CancellationException();

        // As the render-thread load did, in order: the terrain's settings first, then the water's, then each other program's
        Map<String, String> settings = new LinkedHashMap<>();
        int i = 0;
        PackPrograms.Translated terrain = null, water = null, shadow = null;
        if (terrainFiles != null) terrain = results.get(i++);
        if (waterFiles != null) water = results.get(i++);
        if (terrain != null) terrain.settings().forEach(settings::putIfAbsent);
        if (water != null) water.settings().forEach(settings::putIfAbsent);
        PackBlockIds blockIds = PackBlockIds.load(pack, macros, notes);
        List<PackPrograms.Translated> translated = new ArrayList<>();
        for (PackPrograms.Files f : rest) {
            PackPrograms.Translated t = results.get(i++);
            t.settings().forEach(settings::putIfAbsent);
            if (f.name().equals("shadow")) {
                shadow = t;
                continue;
            }
            t.program().notes().forEach(n -> notes.add(f.name() + ": " + n));
            translated.add(t);
        }

        // Every stage the render thread will make a module of, compiled now
        record Source(String name, String text, PackGlslTranslator.Stage stage) {
        }
        List<Source> sources = new ArrayList<>();
        for (PackPrograms.Translated t : translated) {
            PackGlslTranslator.Program p = t.program();
            if (PackPost.unsupported(p) != null) continue;
            sources.add(new Source(p.name() + ".vsh", p.glsl().get(PackGlslTranslator.Stage.VERTEX), PackGlslTranslator.Stage.VERTEX));
            sources.add(new Source(p.name() + ".fsh", p.glsl().get(PackGlslTranslator.Stage.FRAGMENT), PackGlslTranslator.Stage.FRAGMENT));
        }
        int[] ids = blockIds.idTable();
        for (PackPrograms.Translated t : new PackPrograms.Translated[]{terrain, water, shadow}) {
            if (t == null) continue;
            PackGlslTranslator.Program p = t.program();
            String vs = p.glsl().get(PackGlslTranslator.Stage.VERTEX), fs = p.glsl().get(PackGlslTranslator.Stage.FRAGMENT);
            if (vs == null || fs == null || p.glsl().containsKey(PackGlslTranslator.Stage.GEOMETRY)) continue;
            String base = t == shadow ? "shadow" : p.name();
            try {
                sources.add(new Source(base + ".vsh", PackTerrainGlsl.vertex(vs, ids), PackGlslTranslator.Stage.VERTEX));
            } catch (PackPreprocessor.PackException e) {
                // The render thread meets it again and leaves the program out with a note
            }
            sources.add(new Source(base + ".fsh", PackTerrainGlsl.fragment(fs), PackGlslTranslator.Stage.FRAGMENT));
        }
        this.total = all.size() + sources.size();
        Map<String, Object> spirv = new ConcurrentHashMap<>();
        List<Callable<Void>> compiles = new ArrayList<>();
        for (Source s : sources) {
            compiles.add(() -> {
                if (this.cancelled) throw new java.util.concurrent.CancellationException();
                try {
                    PackPrograms.precompile(spirv, s.name(), s.text(), s.stage());
                } finally {
                    this.done.incrementAndGet();
                }
                return null;
            });
        }
        for (Future<Void> f : WORKERS.invokeAll(compiles)) unwrap(f);
        if (this.cancelled) throw new java.util.concurrent.CancellationException();

        PackExpressions custom = PackExpressions.parse(properties.entries(), notes);
        boolean cloudsOff = "off".equalsIgnoreCase(String.valueOf(properties.get("clouds")).strip())
                || PackPrograms.cloudsDiscarded(pack, enabled, standard);
        long millis = (System.nanoTime() - start) / 1_000_000;
        VisualsLog.info("Shader pack " + name + " prepared off the render thread in " + millis + " ms (" + all.size() + " programs, "
                + sources.size() + " stages on " + Math.max(1, Runtime.getRuntime().availableProcessors() - 2) + " threads)");
        return new Prepared(this.key, name, dimension, folder, pack, translated, shadow, terrain, water, blockIds, settings, properties, custom,
                cloudsOff, notes, spirv, millis);
    }

    private static <T> T unwrap(Future<T> f) throws Exception {
        try {
            return f.get();
        } catch (java.util.concurrent.ExecutionException e) {
            throw e.getCause() instanceof Exception x ? x : e;
        }
    }

    private static ThreadFactory threads(String name, int priority) {
        AtomicInteger n = new AtomicInteger();
        return r -> {
            Thread t = new Thread(r, name + " " + n.incrementAndGet());
            t.setDaemon(true);
            t.setPriority(priority);
            return t;
        };
    }
}
