package net.vulkanmod.visuals.shaderpack;

import net.minecraft.client.Minecraft;
import net.minecraftforge.fml.loading.FMLPaths;
import net.vulkanmod.visuals.VisualsLog;
import net.vulkanmod.visuals.render.FrameFlags;
import net.vulkanmod.visuals.vk.DeferredFree;
import net.vulkanmod.visuals.vk.VkContext;
import net.vulkanmod.visuals.vk.VkFrames;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The shader pack the player picked, run in place of the built-in post-process. The pick is the file
 * {@code config/vulkananchor_shaderpack.txt}: the name of a zip or folder in {@code shaderpacks} on its first line; empty or
 * missing means none. A later line {@code debug=shadowmap} shows the pack's shadow map in the top-left corner, and
 * {@code debug=view:<pass>:<n>} stops after that pass ({@code gbuffers} for before the first) and shows colortex n as it is.
 * The pack loads when it is first needed for a dimension, again when the pick or the dimension changes; a pack that fails to
 * load is not tried again until the pick changes, and the built-in post-process runs instead.
 */
public final class PackRuntime {
    public static final String PICK_FILE = "vulkananchor_shaderpack.txt";
    private static final long PICK_CHECK_NANOS = 1_000_000_000L;

    private static final DeferredFree DEFERRED = new DeferredFree();
    private static final String[] TERRAIN_FALLBACKS = {"gbuffers_terrain", "gbuffers_textured_lit", "gbuffers_textured", "gbuffers_basic"};
    private static String pick;
    private static boolean debugShadowMap;
    private static String debugView;
    private static long pickCheckedAt;
    private static String loadedKey, failedKey;
    private static PackPost post;
    private static PackUniforms uniforms;
    private static Matrix4f projection, modelView;
    private static long capturedSerial = -1;
    private static boolean cloudsOff;

    private PackRuntime() {
    }

    /** Visuals.frame: the level's GL projection and view rotation of this frame. */
    public static void capture(Matrix4fc levelProjection, Matrix4fc levelModelView) {
        projection = new Matrix4f(levelProjection);
        modelView = new Matrix4f(levelModelView);
        capturedSerial = VkFrames.serial();
    }

    /** The picked pack's name, read again at most once a second. */
    static String pick() {
        long now = System.nanoTime();
        if (now - pickCheckedAt < PICK_CHECK_NANOS && pickCheckedAt != 0) return pick;
        pickCheckedAt = now;
        try {
            Path file = FMLPaths.CONFIGDIR.get().resolve(PICK_FILE);
            String[] lines = Files.exists(file) ? Files.readString(file).strip().split("\\R") : new String[]{""};
            String name = lines[0].strip();
            pick = name.isEmpty() ? null : name;
            boolean debug = false;
            String view = null;
            for (int i = 1; i < lines.length; i++) {
                String line = lines[i].strip();
                debug |= line.equals("debug=shadowmap");
                if (line.startsWith("debug=view:")) view = line.substring("debug=view:".length());
            }
            debugShadowMap = debug;
            debugView = view;
        } catch (java.io.IOException | RuntimeException e) {
            pick = null;
        }
        return pick;
    }

    /** Whether a pack is picked and loaded for the current dimension (the built-in post-process then stays off). */
    public static boolean active() {
        return post != null && loadedKey != null && loadedKey.equals(key());
    }

    /**
     * LevelRendererCloudsMixin: the loaded pack's shaders.properties says {@code clouds=off} (spec: the pack draws its own, or
     * none), or its gbuffers_clouds discards every fragment (BSL), so vanilla's cloud mesh is not drawn.
     */
    public static boolean hidesVanillaClouds() {
        return cloudsOff && active();
    }

    private static String key() {
        Minecraft mc = Minecraft.getInstance();
        String name = pick();
        if (name == null || mc.level == null) return null;
        return name + "|" + mc.level.dimension().location();
    }

    /**
     * GameRendererPostMixin, through Visuals.postProcess: runs the picked pack after the level and before the hand. Returns
     * false when no pack ran, so the built-in post-process runs instead.
     */
    public static boolean postProcess() {
        DEFERRED.tick(VkFrames.completedSerial());
        String key = key();
        if (key == null) {
            unload();
            return false;
        }
        if (key.equals(failedKey)) return false;
        if (!key.equals(loadedKey)) {
            unload();
            if (!load(key)) {
                failedKey = key;
                return false;
            }
        }
        if (!VkContext.recordingFrame() || projection == null || capturedSerial != VkFrames.serial()) return false;
        Minecraft mc = Minecraft.getInstance();
        VkContext.resumeMainPass();
        VkContext.MainTarget target = VkContext.captureMainTarget();
        if (target == null || target.width() <= 0 || target.height() <= 0) return false;
        uniforms.update(mc, projection, modelView, target.width(), target.height());
        VkContext.endMainPass();
        try {
            post.run(VkContext.frameCommands(), target, uniforms.values(), debugShadowMap, debugView);
        } catch (RuntimeException e) {
            VisualsLog.error("Shader pack failed while drawing; it stays off until it is picked again", e);
            failedKey = key;
            unload();
            VkContext.mainColourToAttachment(VkContext.frameCommands(), target);
            VkContext.resumeMainPass();
        }
        FrameFlags.resetForSkippedPost();
        return true;
    }

    private static boolean load(String key) {
        String name = key.substring(0, key.indexOf('|'));
        String dimension = key.substring(key.indexOf('|') + 1);
        Path path = Minecraft.getInstance().gameDirectory.toPath().resolve("shaderpacks").resolve(name);
        long start = System.nanoTime();
        List<String> notes = new ArrayList<>();
        try {
            ShaderPack pack = ShaderPack.open(path);
            Map<String, String> standard = PackPreprocessor.standardMacros();
            Map<String, String> macros = new LinkedHashMap<>(standard);
            macros.putAll(PackOptions.scan(pack).macros(Map.of()));
            PackProperties properties = PackProperties.parse(pack.read("shaders.properties").orElse(""), macros);
            String folder = pack.dimensionFolder(dimension);
            List<PackPrograms.Translated> translated = new ArrayList<>();
            Map<String, String> settings = new LinkedHashMap<>();
            PackPrograms.Translated shadow = null;
            List<PackPrograms.Files> enabled = PackPrograms.enabled(pack, folder, properties, macros);
            // The terrain's program, or the one OptiFine falls back to (spec 2.3)
            PackPrograms.Translated terrain = null;
            for (String fallback : TERRAIN_FALLBACKS) {
                PackPrograms.Files files = enabled.stream().filter(f -> f.name().equals(fallback)).findFirst().orElse(null);
                if (files == null) continue;
                terrain = PackPrograms.translateWithSettings(pack, files, standard);
                terrain.settings().forEach(settings::putIfAbsent);
                break;
            }
            PackPrograms.Files waterFiles = enabled.stream().filter(f -> f.name().equals("gbuffers_water")).findFirst().orElse(null);
            PackPrograms.Translated water = null;
            if (waterFiles != null) {
                water = PackPrograms.translateWithSettings(pack, waterFiles, standard);
                water.settings().forEach(settings::putIfAbsent);
            }
            int waterId = blockId(pack, macros, "water");
            for (PackPrograms.Files files : enabled) {
                if (files.name().equals("shadow")) {
                    shadow = PackPrograms.translateWithSettings(pack, files, standard);
                    shadow.settings().forEach(settings::putIfAbsent);
                    continue;
                }
                if (PackPost.order(files.name()) == Integer.MAX_VALUE) continue;
                PackPrograms.Translated t = PackPrograms.translateWithSettings(pack, files, standard);
                t.settings().forEach(settings::putIfAbsent);
                t.program().notes().forEach(n -> notes.add(files.name() + ": " + n));
                translated.add(t);
            }
            PackExpressions custom = PackExpressions.parse(properties.entries(), notes);
            post = PackPost.create(pack, translated, shadow, terrain, water, waterId, settings, properties, DEFERRED, notes);
            uniforms = new PackUniforms(custom, settings);
            cloudsOff = "off".equalsIgnoreCase(String.valueOf(properties.get("clouds")).strip())
                    || PackPrograms.cloudsDiscarded(pack, enabled, standard);
            loadedKey = key;
            VisualsLog.info("Shader pack " + name + " loaded for " + dimension + " (folder '" + folder + "') in "
                    + (System.nanoTime() - start) / 1_000_000 + " ms");
            for (String n : notes) VisualsLog.info("Shader pack note: " + n);
            return true;
        } catch (Exception e) {
            VisualsLog.error("Shader pack " + name + " could not load for " + dimension, e);
            return false;
        }
    }

    /**
     * The ID the pack's block.properties (spec 7.1: {@code block.<id>=<blocks>}, preprocessed like shaders.properties) gives a
     * vanilla block, matched by its name alone (any namespace "minecraft:" and block states aside), or -1.
     */
    static int blockId(ShaderPack pack, Map<String, String> macros, String block) throws PackPreprocessor.PackException {
        String text = pack.read("block.properties").orElse(null);
        if (text == null) return -1;
        PackProperties blocks = PackProperties.parse(text, macros);
        for (Map.Entry<String, String> e : blocks.entries().entrySet()) {
            if (!e.getKey().startsWith("block.")) continue;
            for (String entry : e.getValue().trim().split("\\s+")) {
                String name = entry.startsWith("minecraft:") ? entry.substring("minecraft:".length()) : entry;
                int state = name.indexOf(':');
                if (state >= 0) name = name.substring(0, state);
                if (!name.equals(block)) continue;
                try {
                    return Integer.parseInt(e.getKey().substring("block.".length()));
                } catch (NumberFormatException notAnId) {
                    break;
                }
            }
        }
        return -1;
    }

    /**
     * WorldRenderer.renderSectionLayer: a pack whose gbuffers_water draws the translucent terrain is running, so Vulkan Anchor's
     * picture leaves it out.
     */
    public static boolean drawsTranslucentTerrain() {
        return post != null && post.drawsWater() && active();
    }

    /**
     * SectionGraph: whether the running pack's shadow map draws the section at block (x, y, z), so it is built though the camera
     * has not seen it.
     */
    public static boolean castsShadow(int x, int y, int z) {
        PackPost p = post;
        return p != null && p.castsShadow(x, y, z);
    }

    /** ShadowSectionBuilds: how far from (camX, camZ), horizontally, castsShadow can say yes; 0 when it cannot. */
    public static double shadowReach(double camX, double camZ) {
        PackPost p = post;
        return p == null || !active() ? 0 : p.shadowReach(camX, camZ);
    }

    /** SectionGraph: whether a running pack draws a shadow map (castsShadow can say yes). */
    public static boolean drawsShadowMap() {
        return post != null && post.drawsShadowMap() && active();
    }

    private static void unload() {
        if (post != null) post.free();
        post = null;
        uniforms = null;
        loadedKey = null;
        cloudsOff = false;
    }
}
