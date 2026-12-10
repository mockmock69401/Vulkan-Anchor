package net.vulkanmod.visuals.shaderpack;

import net.vulkanmod.visuals.VisualsLog;

import net.vulkanmod.visuals.vk.DeferredFree;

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
 * on several threads at once (Photon took 105 s on the render thread). 2026-12-08 (the user: "끊김현상 조사"): the pack's Vulkan
 * objects are made here too (PackPost.create): the driver turns each pipeline into GPU code in vkCreateGraphicsPipelines, ~1 s for
 * Complementary with option values it had not compiled before, which stalled the render thread at the swap. Vulkan's create calls
 * and VMA are safe from any thread; nothing made here is used by the GPU until the render thread swaps it in (PackRuntime.finish),
 * while Vulkan Anchor's own post-process (or the pack loaded before) runs until then.
 */
final class PackLoader {
    private static final String[] TERRAIN_FALLBACKS = {"gbuffers_terrain", "gbuffers_textured_lit", "gbuffers_textured", "gbuffers_basic"};
    private static final String[] ENTITY_FALLBACKS = {"gbuffers_entities", "gbuffers_textured_lit", "gbuffers_textured", "gbuffers_basic"};
    private static final String[] BLOCK_FALLBACKS = {"gbuffers_block", "gbuffers_terrain", "gbuffers_textured_lit", "gbuffers_textured", "gbuffers_basic"};
    private static final String[] HAND_FALLBACKS = {"gbuffers_hand", "gbuffers_textured_lit", "gbuffers_textured", "gbuffers_basic"};
    private static final String[] SKY_BASIC_FALLBACKS = {"gbuffers_skybasic", "gbuffers_basic"};
    private static final String[] SKY_TEXTURED_FALLBACKS = {"gbuffers_skytextured", "gbuffers_textured", "gbuffers_basic"};
    private static final String[] PARTICLE_FALLBACKS = {"gbuffers_textured_lit", "gbuffers_textured", "gbuffers_basic"};
    private static final String[] WEATHER_FALLBACKS = {"gbuffers_weather", "gbuffers_textured_lit", "gbuffers_textured", "gbuffers_basic"};
    private static final String[] CLOUD_FALLBACKS = {"gbuffers_clouds", "gbuffers_textured", "gbuffers_basic"};
    /** One thread runs loads one after another; the translating and compiling go wide on WORKERS. */
    private static final ExecutorService LOADS = Executors.newSingleThreadExecutor(threads("Vulkan Anchor shader pack loader", Thread.NORM_PRIORITY - 1));
    private static final ExecutorService WORKERS = Executors.newFixedThreadPool(Math.max(1, Runtime.getRuntime().availableProcessors() - 2),
            threads("Vulkan Anchor shader pack compiler", Thread.MIN_PRIORITY + 1));

    /** What the render thread needs to make the pack: the loader's results, with the compiled stages by source. */
    record Prepared(String key, String name, String dimension, String folder, ShaderPack pack, List<PackPrograms.Translated> translated,
                    PackPrograms.Translated shadow, PackPrograms.Translated terrain, PackPrograms.Translated water, PackBlockIds blockIds,
                    Map<String, String> settings, PackProperties properties, PackExpressions custom, boolean cloudsOff, List<String> notes,
                    long millis, long buildMillis, int misses) {
    }

    final String key;
    final int stamp;
    private final Future<Prepared> future;
    private final AtomicInteger done = new AtomicInteger();
    private volatile int total = 1;
    private volatile boolean cancelled;
    private final DeferredFree deferred;
    /** The pack's Vulkan objects once made, until the render thread takes them (take) or the load is cancelled; guarded by this. */
    private PackPost made;

    /**
     * 2026-12-10: whether DH's LODs are drawn (the key's "|dh", PackRuntime.key): the pack then gets Iris's DH macros and its
     * dh_terrain and dh_water programs are made.
     */
    private final boolean distantHorizons;

    private PackLoader(String key, int stamp, Path packFolder, DeferredFree deferred) {
        this.key = key;
        this.stamp = stamp;
        this.deferred = deferred;
        this.distantHorizons = key.endsWith(PackRuntime.DH_KEY);
        this.future = LOADS.submit(() -> this.prepare(packFolder));
    }

    /**
     * Starts loading the pack of key ("name|dimension") from packFolder with its option values as of stamp; what it makes retires
     * its Vulkan objects to deferred.
     */
    static PackLoader start(String key, int stamp, Path packFolder, DeferredFree deferred) {
        return new PackLoader(key, stamp, packFolder, deferred);
    }

    /** The finished load's Vulkan objects, now the caller's; null when taken already or cancelled. */
    synchronized PackPost take() {
        PackPost p = this.made;
        this.made = null;
        return p;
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
        synchronized (this) {
            this.cancelled = true;
            if (this.made != null) this.made.free();
            this.made = null;
        }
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
        if (this.distantHorizons) dimension = dimension.substring(0, dimension.length() - PackRuntime.DH_KEY.length());
        List<String> notes = new ArrayList<>();
        ShaderPack original = ShaderPack.open(packFolder.resolve(name));
        PackOptions options = PackOptions.scan(original);
        Map<String, String> chosen = PackOptionFile.read(PackOptionFile.of(packFolder, name));
        ShaderPack pack = original.withOptions(options, chosen);
        Map<String, String> standard = PackPreprocessor.standardMacros();
        if (this.distantHorizons) standard.putAll(PackPreprocessor.distantHorizonsMacros());
        Map<String, String> macros = new LinkedHashMap<>(standard);
        macros.putAll(options.macros(chosen));
        PackProperties properties = PackProperties.parse(pack.read("shaders.properties").orElse(""), macros);
        String folder = pack.dimensionFolder(dimension);
        List<PackPrograms.Files> enabled = PackPrograms.enabled(pack, folder, properties, macros);

        // The terrain's, the entities' and the block entities' programs, or the ones OptiFine falls back to (spec 2.3); the
        // water's; then the shadow and the post passes
        PackPrograms.Files terrainFiles = first(enabled, TERRAIN_FALLBACKS);
        PackPrograms.Files entityFiles = first(enabled, ENTITY_FALLBACKS);
        PackPrograms.Files blockFiles = first(enabled, BLOCK_FALLBACKS);
        PackPrograms.Files handFiles = first(enabled, HAND_FALLBACKS);
        PackPrograms.Files skyFiles = first(enabled, SKY_BASIC_FALLBACKS);
        PackPrograms.Files skyTexturedFiles = first(enabled, SKY_TEXTURED_FALLBACKS);
        PackPrograms.Files particleFiles = first(enabled, PARTICLE_FALLBACKS);
        PackPrograms.Files weatherFiles = first(enabled, WEATHER_FALLBACKS);
        PackPrograms.Files cloudFiles = first(enabled, CLOUD_FALLBACKS);
        PackPrograms.Files waterFiles = enabled.stream().filter(f -> f.name().equals("gbuffers_water")).findFirst().orElse(null);
        // Iris's DH programs (no fallbacks: without dh_terrain the LODs are left out)
        List<PackPrograms.Files> dhPrograms = this.distantHorizons ? PackPrograms.dhPrograms(pack, folder, properties, macros) : List.of();
        PackPrograms.Files dhTerrainFiles = dhPrograms.stream().filter(f -> f.name().equals("dh_terrain")).findFirst().orElse(null);
        PackPrograms.Files dhWaterFiles = dhTerrainFiles == null ? null
                : dhPrograms.stream().filter(f -> f.name().equals("dh_water")).findFirst().orElse(null);
        // Iris's dhShadow.enabled (on unless false): the LODs cast into the pack's shadow map with its dh_shadow
        PackPrograms.Files dhShadowFiles = dhTerrainFiles == null || "false".equalsIgnoreCase(String.valueOf(properties.get("dhShadow.enabled")).strip())
                ? null : dhPrograms.stream().filter(f -> f.name().equals("dh_shadow")).findFirst().orElse(null);
        List<PackPrograms.Files> rest = new ArrayList<>();
        for (PackPrograms.Files f : enabled) {
            if (f.name().equals("shadow") || PackPost.order(f.name()) != Integer.MAX_VALUE) rest.add(f);
        }
        // The geometry programs first, each once (gbuffers_block may fall back to the terrain's)
        List<PackPrograms.Files> geometry = new ArrayList<>();
        for (PackPrograms.Files f : new PackPrograms.Files[]{terrainFiles, waterFiles, entityFiles, blockFiles, handFiles, skyFiles, skyTexturedFiles,
                particleFiles, weatherFiles, cloudFiles, dhTerrainFiles, dhWaterFiles, dhShadowFiles}) {
            if (f != null && geometry.stream().noneMatch(g -> g.name().equals(f.name()))) geometry.add(f);
        }
        List<PackPrograms.Files> all = new ArrayList<>(geometry);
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
        Map<String, PackPrograms.Translated> byName = new LinkedHashMap<>();
        for (PackPrograms.Files f : geometry) byName.put(f.name(), results.get(i++));
        PackPrograms.Translated terrain = terrainFiles == null ? null : byName.get(terrainFiles.name());
        PackPrograms.Translated water = waterFiles == null ? null : byName.get(waterFiles.name());
        PackPrograms.Translated entities = entityFiles == null ? null : byName.get(entityFiles.name());
        PackPrograms.Translated block = blockFiles == null ? null : byName.get(blockFiles.name());
        PackPrograms.Translated hand = handFiles == null ? null : byName.get(handFiles.name());
        PackPrograms.Translated skyBasic = skyFiles == null ? null : byName.get(skyFiles.name());
        PackPrograms.Translated skyTextured = skyTexturedFiles == null ? null : byName.get(skyTexturedFiles.name());
        PackPrograms.Translated particles = particleFiles == null ? null : byName.get(particleFiles.name());
        PackPrograms.Translated weather = weatherFiles == null ? null : byName.get(weatherFiles.name());
        PackPrograms.Translated clouds = cloudFiles == null ? null : byName.get(cloudFiles.name());
        PackPrograms.Translated dhTerrain = dhTerrainFiles == null ? null : byName.get(dhTerrainFiles.name());
        PackPrograms.Translated dhWater = dhWaterFiles == null ? null : byName.get(dhWaterFiles.name());
        PackPrograms.Translated dhShadow = dhShadowFiles == null ? null : byName.get(dhShadowFiles.name());
        PackPrograms.Translated shadow = null;
        for (PackPrograms.Translated t : byName.values()) t.settings().forEach(settings::putIfAbsent);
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
            if (PackPost.unsupported(p, n -> properties.get("image." + n) != null) != null) continue;
            if (p.glsl().containsKey(PackGlslTranslator.Stage.COMPUTE)) {
                sources.add(new Source(p.name(), p.glsl().get(PackGlslTranslator.Stage.COMPUTE), PackGlslTranslator.Stage.COMPUTE));
                continue;
            }
            sources.add(new Source(p.name() + ".vsh", p.glsl().get(PackGlslTranslator.Stage.VERTEX), PackGlslTranslator.Stage.VERTEX));
            sources.add(new Source(p.name() + ".fsh", p.glsl().get(PackGlslTranslator.Stage.FRAGMENT), PackGlslTranslator.Stage.FRAGMENT));
        }
        int[] ids = blockIds.idTable();
        for (PackPrograms.Translated t : new PackPrograms.Translated[]{terrain, water, shadow}) {
            if (t == null) continue;
            PackGlslTranslator.Program p = t.program();
            String vs = p.glsl().get(PackGlslTranslator.Stage.VERTEX), fs = p.glsl().get(PackGlslTranslator.Stage.FRAGMENT);
            String gs = p.glsl().get(PackGlslTranslator.Stage.GEOMETRY);
            if (vs == null || fs == null) continue;
            String base = t == shadow ? "shadow" : p.name();
            try {
                sources.add(new Source(base + ".vsh", PackTerrainGlsl.vertex(vs, ids), PackGlslTranslator.Stage.VERTEX));
            } catch (PackPreprocessor.PackException e) {
                // The render thread meets it again and leaves the program out with a note
            }
            sources.add(new Source(base + ".fsh", PackTerrainGlsl.fragment(fs), PackGlslTranslator.Stage.FRAGMENT));
            if (gs != null) sources.add(new Source(base + ".gsh", PackTerrainGlsl.geometry(gs), PackGlslTranslator.Stage.GEOMETRY));
        }
        // The DH programs' vertex stages read DH's LOD vertices
        for (PackPrograms.Translated t : new PackPrograms.Translated[]{dhTerrain, dhWater, dhShadow}) {
            if (t == null) continue;
            PackGlslTranslator.Program p = t.program();
            String vs = p.glsl().get(PackGlslTranslator.Stage.VERTEX), fs = p.glsl().get(PackGlslTranslator.Stage.FRAGMENT);
            if (vs == null || fs == null) continue;
            try {
                sources.add(new Source(p.name() + ".dh.vsh", PackTerrainGlsl.dhVertex(vs), PackGlslTranslator.Stage.VERTEX));
            } catch (PackPreprocessor.PackException e) {
                // As above
            }
            sources.add(new Source(p.name() + ".fsh", PackTerrainGlsl.fragment(fs), PackGlslTranslator.Stage.FRAGMENT));
        }
        // The entity programs' vertex stages read the captured entity vertices instead (and the shadow's, for entity shadows)
        java.util.Set<String> entityStages = new java.util.HashSet<>();
        for (PackPrograms.Translated t : new PackPrograms.Translated[]{entities, block, hand, skyBasic, skyTextured, particles, weather, clouds, shadow}) {
            if (t == null) continue;
            PackGlslTranslator.Program p = t.program();
            String vs = p.glsl().get(PackGlslTranslator.Stage.VERTEX), fs = p.glsl().get(PackGlslTranslator.Stage.FRAGMENT);
            String gs = p.glsl().get(PackGlslTranslator.Stage.GEOMETRY);
            if (vs == null || fs == null) continue;
            String base = t == shadow ? "shadow" : p.name();
            if (!entityStages.add(base)) continue;
            int entityColor = t == shadow ? -1 : PackTerrainGlsl.entityColorLocation(p);
            try {
                sources.add(new Source(base + ".entity.vsh", PackTerrainGlsl.entityVertex(vs, entityColor), PackGlslTranslator.Stage.VERTEX));
            } catch (PackPreprocessor.PackException e) {
                // As above
            }
            if (t != shadow) sources.add(new Source(base + ".entity.fsh", PackTerrainGlsl.entityFragment(fs, entityColor), PackGlslTranslator.Stage.FRAGMENT));
            if (t != shadow && gs != null) {
                sources.add(new Source(base + ".entity.gsh", PackTerrainGlsl.entityGeometry(gs, entityColor), PackGlslTranslator.Stage.GEOMETRY));
            }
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

        // The Vulkan objects, from the compiled stages; the driver's pipeline compiles happen here, not on the render thread
        long buildStart = System.nanoTime();
        int[] misses = new int[1];
        PackPrograms.Translated shadowT = shadow;
        PackPost.Geometry programs = new PackPost.Geometry(terrain, water, entities, block, hand, skyBasic, skyTextured, particles, weather, clouds,
                dhTerrain, dhWater, dhShadow);
        PackPost post = PackPrograms.withCache(spirv, () -> PackPost.create(pack, translated, shadowT, programs, blockIds.idTable(),
                settings, properties, this.deferred, notes), misses);
        long buildMillis = (System.nanoTime() - buildStart) / 1_000_000;
        synchronized (this) {
            if (this.cancelled) {
                post.free();
                throw new java.util.concurrent.CancellationException();
            }
            this.made = post;
        }

        PackExpressions custom = PackExpressions.parse(properties.entries(), notes);
        boolean cloudsOff = "off".equalsIgnoreCase(String.valueOf(properties.get("clouds")).strip())
                || PackPrograms.cloudsDiscarded(pack, enabled, standard);
        long millis = (System.nanoTime() - start) / 1_000_000;
        VisualsLog.info("Shader pack " + name + " prepared off the render thread in " + millis + " ms (" + all.size() + " programs, "
                + sources.size() + " stages on " + Math.max(1, Runtime.getRuntime().availableProcessors() - 2) + " threads; its Vulkan objects in "
                + buildMillis + " ms, " + misses[0] + " stages compiled then)");
        return new Prepared(this.key, name, dimension, folder, pack, translated, shadow, terrain, water, blockIds, settings, properties, custom,
                cloudsOff, notes, millis, buildMillis, misses[0]);
    }

    /** The first of these programs the pack has enabled, or null. */
    private static PackPrograms.Files first(List<PackPrograms.Files> enabled, String[] names) {
        for (String name : names) {
            for (PackPrograms.Files f : enabled) if (f.name().equals(name)) return f;
        }
        return null;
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
