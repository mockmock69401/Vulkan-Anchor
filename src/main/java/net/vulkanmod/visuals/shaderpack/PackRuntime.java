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
 * The pack loads when it is first needed for a dimension, again when the pick, the dimension or its option values change; a pack
 * that fails to load is not tried again until the pick changes, and the built-in post-process runs instead. 2026-12-08: it loads
 * off the render thread (PackLoader); until it is ready the built-in post-process runs (or, after its options changed, the pack
 * as it was), and a toast tells how far it has got.
 */
public final class PackRuntime {
    public static final String PICK_FILE = "vulkananchor_shaderpack.txt";
    private static final long PICK_CHECK_NANOS = 1_000_000_000L;

    private static final DeferredFree DEFERRED = new DeferredFree();
    private static String pick;
    private static boolean debugShadowMap;
    private static String debugView;
    private static long pickCheckedAt;
    private static String loadedKey, failedKey;
    /** The load in flight, or null; the option values' version (optionsChanged) it loads, and the running pack's. */
    private static PackLoader loading;
    private static int optionsStamp, loadedStamp;
    private static long toastAt;
    private static PackPost post;
    private static PackUniforms uniforms;
    private static Matrix4f projection, modelView;
    private static long capturedSerial = -1;
    private static boolean cloudsOff;
    /** The last load's notes (what the pack has that does not run yet) and, after a failure, why; for the settings screen. */
    private static List<String> lastNotes = List.of();
    private static String lastError;

    private PackRuntime() {
    }

    /** How the picked pack is doing, for the settings screen (ShaderPackPanel). */
    public enum State {
        /** No pack is picked: Vulkan Anchor's own post-process runs. */
        NONE,
        /** Picked, not loaded yet (no world, or the next frame loads it). */
        WAITING,
        /** Loading off the render thread (Status.progress says how far); the built-in post-process, or the pack as it was, meanwhile. */
        LOADING,
        RUNNING,
        /** It failed to load or to draw; it is not tried again until it is picked again. */
        FAILED
    }

    /** The picked pack's state, the notes of its last load, when it failed why, and while it loads how far it has got (0 to 1). */
    public record Status(State state, List<String> notes, String error, float progress) {
        public Status(State state, List<String> notes, String error) {
            this(state, notes, error, 0);
        }
    }

    /** The game's shaderpacks folder. */
    public static Path packFolder() {
        return Minecraft.getInstance().gameDirectory.toPath().resolve("shaderpacks");
    }

    /** The packs in the shaderpacks folder, zips and folders, by name in alphabetical order. */
    public static List<String> availablePacks() {
        return listPacks(packFolder());
    }

    static List<String> listPacks(Path folder) {
        List<String> names = new ArrayList<>();
        if (!Files.isDirectory(folder)) return names;
        try (java.util.stream.Stream<Path> entries = Files.list(folder)) {
            entries.forEach(p -> {
                String name = p.getFileName().toString();
                if (name.startsWith(".")) return;
                if (Files.isDirectory(p) || name.toLowerCase(java.util.Locale.ROOT).endsWith(".zip")) names.add(name);
            });
        } catch (java.io.IOException e) {
            VisualsLog.error("Could not list the shader packs in " + folder, e);
        }
        names.sort(String.CASE_INSENSITIVE_ORDER);
        return names;
    }

    /** The picked pack's name as the pick file says now, or null for none. */
    public static String pickedPack() {
        pickCheckedAt = 0;
        return pick();
    }

    /**
     * Picks the pack named name (null: none, Vulkan Anchor's own post-process), keeping the pick file's debug lines. It loads on
     * the next frame; a pack that failed is tried again.
     */
    public static void choose(String name) {
        Path file = FMLPaths.CONFIGDIR.get().resolve(PICK_FILE);
        StringBuilder text = new StringBuilder(name == null ? "" : name).append('\n');
        try {
            if (Files.exists(file)) {
                String[] lines = Files.readString(file).split("\\R");
                for (int i = 1; i < lines.length; i++) if (lines[i].strip().startsWith("debug=")) text.append(lines[i].strip()).append('\n');
            }
            Files.writeString(file, text.toString());
        } catch (java.io.IOException e) {
            VisualsLog.error("Could not write " + file, e);
        }
        pickCheckedAt = 0;
        failedKey = null;
        lastError = null;
    }

    /** The options page applied new option values (PackOptionFile): the picked pack loads again with them. */
    public static void optionsChanged() {
        optionsStamp++;
        failedKey = null;
        lastError = null;
    }

    /** The picked pack's status. */
    public static Status status() {
        if (pick() == null) return new Status(State.NONE, List.of(), null);
        String key = key();
        if (key != null && key.equals(failedKey)) return new Status(State.FAILED, lastNotes, lastError);
        PackLoader l = loading;
        if (l != null && l.key.equals(key)) return new Status(State.LOADING, lastNotes, null, l.progress());
        if (active()) return new Status(State.RUNNING, lastNotes, null);
        return new Status(State.WAITING, List.of(), null);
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
            boolean debug = false, iris = true;
            String view = null;
            for (int i = 1; i < lines.length; i++) {
                String line = lines[i].strip();
                debug |= line.equals("debug=shadowmap");
                if (line.equals("iris=false")) iris = false;
                if (line.startsWith("debug=view:")) view = line.substring("debug=view:".length());
            }
            debugShadowMap = debug;
            PackPreprocessor.irisMode = iris;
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
        // 2026-12-10: "|dh" while DH's LODs are drawn: the pack is loaded again with its DH programs when the LODs are turned on or off
        return name + "|" + mc.level.dimension().location() + (distantHorizons() ? DH_KEY : "");
    }

    /** The key suffix of a pack loaded with its Distant Horizons programs (PackLoader). */
    static final String DH_KEY = "|dh";

    /** Whether DH's LODs are drawn (DH present with its render API, the LOD setting on). */
    private static boolean distantHorizons() {
        try {
            return net.vulkanmod.visuals.dh.DhPresence.drawsLods() && net.vulkanmod.visuals.config.VisualsConfig.get().dhLods;
        } catch (RuntimeException | LinkageError e) {
            return false;
        }
    }

    /**
     * GameRendererPostMixin, through Visuals.postProcess: runs the picked pack after the level and before the hand. Returns
     * false when no pack ran, so the built-in post-process runs instead.
     */
    public static boolean postProcess() {
        DEFERRED.tick(VkFrames.completedSerial());
        String key = key();
        if (key == null) {
            stopLoading();
            unload();
            return false;
        }
        // Another pack or dimension: the old one goes at once, the built-in post-process runs while the new one loads
        if (loadedKey != null && !loadedKey.equals(key)) unload();
        if (key.equals(failedKey)) {
            stopLoading();
            return false;
        }
        if (!key.equals(loadedKey) || loadedStamp != optionsStamp) {
            if (loading == null || !loading.key.equals(key) || loading.stamp != optionsStamp) {
                stopLoading();
                loading = PackLoader.start(key, optionsStamp, packFolder(), DEFERRED);
                toastAt = 0;
            } else if (loading.done()) {
                PackLoader l = loading;
                loading = null;
                finish(l);
            }
            if (loading != null) toast(Toast.LOADING, displayName(key), loading.progress());
        }
        if (!active()) return false;
        if (!VkContext.recordingFrame() || projection == null || capturedSerial != VkFrames.serial()) return false;
        Minecraft mc = Minecraft.getInstance();
        VkContext.resumeMainPass();
        VkContext.MainTarget target = VkContext.captureMainTarget();
        if (target == null || target.width() <= 0 || target.height() <= 0) return false;
        uniforms.update(mc, projection, modelView, target.width(), target.height());
        // The hand, drawn now into the capture for gbuffers_hand (renderItemInHand then leaves its own out)
        if (post.drawsHand()) PackHand.render();
        VkContext.endMainPass();
        try {
            post.run(VkContext.frameCommands(), target, uniforms.values(), debugShadowMap, debugView);
        } catch (RuntimeException e) {
            VisualsLog.error("Shader pack failed while drawing; it stays off until it is picked again", e);
            failedKey = key;
            lastError = reason(e);
            unload();
            VkContext.mainColourToAttachment(VkContext.frameCommands(), target);
            VkContext.resumeMainPass();
        }
        FrameFlags.resetForSkippedPost();
        return true;
    }

    /** Makes the Vulkan objects of a finished load on the render thread (its stages compiled already) and runs it from now. */
    private static void finish(PackLoader l) {
        String name = l.key.substring(0, l.key.indexOf('|'));
        List<String> notes = new ArrayList<>();
        try {
            PackLoader.Prepared p = l.result();
            notes.addAll(p.notes());
            long start = System.nanoTime();
            // Made on the loader's thread (PackLoader): only the swap happens here
            PackPost made = l.take();
            if (made == null) throw new java.util.concurrent.CancellationException();
            unload(false);
            post = made;
            uniforms = new PackUniforms(p.custom(), p.settings());
            cloudsOff = p.cloudsOff();
            loadedKey = p.key();
            loadedStamp = l.stamp;
            // The sections carry the pack's block IDs while its programs draw them (rebuilt now), wind marks otherwise
            PackBlockIds.use(post.drawsTerrain() ? p.blockIds() : null);
            VisualsLog.info("Shader pack " + name + " loaded for " + p.dimension() + " (folder '" + p.folder() + "'): prepared in " + p.millis()
                    + " ms (its Vulkan objects " + p.buildMillis() + " ms, " + p.misses() + " stages compiled then), swapped in on the render thread in "
                    + (System.nanoTime() - start) / 1_000_000 + " ms");
            for (String n : notes) VisualsLog.info("Shader pack note: " + n);
            lastNotes = List.copyOf(notes);
            lastError = null;
            toast(Toast.LOADED, displayName(l.key), 1);
        } catch (java.util.concurrent.CancellationException cancelled) {
            // Picked away from while it loaded
        } catch (Exception e) {
            VisualsLog.error("Shader pack " + name + " could not load for " + l.key.substring(l.key.indexOf('|') + 1).replace(DH_KEY, ""), e);
            unload();
            failedKey = l.key;
            lastNotes = List.copyOf(notes);
            lastError = reason(e);
            toast(Toast.FAILED, displayName(l.key), 0);
        }
    }

    private static void stopLoading() {
        if (loading != null) loading.cancel();
        loading = null;
    }

    private enum Toast {LOADING, LOADED, FAILED}

    /**
     * The corner notice while a pack loads (its percent, at most four times a second), once it runs, or when it failed: the
     * settings screen may be closed by then, and the picture only changes once the pack is ready.
     */
    private static void toast(Toast kind, String pack, float progress) {
        long now = System.nanoTime();
        if (kind == Toast.LOADING && toastAt != 0 && now - toastAt < 250_000_000L) return;
        toastAt = now;
        Minecraft mc = Minecraft.getInstance();
        net.minecraft.network.chat.Component title = switch (kind) {
            case LOADING -> net.minecraft.network.chat.Component.translatable("vulkanmod.shaderpack.toast.loading", pack);
            case LOADED -> net.minecraft.network.chat.Component.translatable("vulkanmod.shaderpack.toast.loaded", pack);
            case FAILED -> net.minecraft.network.chat.Component.translatable("vulkanmod.shaderpack.toast.failed", pack);
        };
        net.minecraft.network.chat.Component message = switch (kind) {
            case LOADING -> net.minecraft.network.chat.Component.translatable("vulkanmod.shaderpack.toast.progress", Math.round(progress * 100));
            case LOADED -> null;
            case FAILED -> lastError == null ? null : net.minecraft.network.chat.Component.literal(lastError.length() > 60 ? lastError.substring(0, 60) + "…" : lastError);
        };
        net.minecraft.client.gui.components.toasts.SystemToast.addOrUpdate(mc.getToasts(),
                net.minecraft.client.gui.components.toasts.SystemToast.SystemToastIds.PERIODIC_NOTIFICATION, title, message);
    }

    /** A pack's name from a key ("name|dimension") as a player reads it: no formatting codes, no ".zip". */
    private static String displayName(String key) {
        String name = key.substring(0, key.indexOf('|')).replaceAll("\u00a7.", "");
        return name.toLowerCase(java.util.Locale.ROOT).endsWith(".zip") ? name.substring(0, name.length() - 4) : name;
    }

    /** A failure's message for the settings screen: its first line, or its type when it has none. */
    private static String reason(Throwable e) {
        String m = e.getMessage();
        if (m == null || m.isBlank()) return e.getClass().getSimpleName();
        m = m.strip();
        int line = m.indexOf('\n');
        return line < 0 ? m : m.substring(0, line).strip();
    }

    /**
     * WorldRenderer.renderSectionLayer: a pack whose gbuffers_water draws the translucent terrain is running, so Vulkan Anchor's
     * picture leaves it out.
     */
    public static boolean drawsTranslucentTerrain() {
        return post != null && post.drawsWater() && active();
    }

    /**
     * WorldRenderer.renderSectionLayer: a pack whose gbuffers_terrain draws the terrain but the translucent layer is running, so
     * Vulkan Anchor's picture leaves it out (PackPost's merge takes the picture wherever it is nearer than the pack's terrain).
     */
    public static boolean drawsOpaqueTerrain() {
        return post != null && post.drawsTerrain() && active();
    }

    /**
     * DhExtension: a pack whose dh_terrain draws Distant Horizons' LODs is running (DhExtension keeps DH's frames for it instead of
     * drawing them into Vulkan Anchor's picture).
     */
    public static boolean drawsLodTerrain() {
        return post != null && post.drawsLodTerrain() && active();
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

    /** PackEntityCapture: whether a running pack draws the entities (gbuffers_entities or its fallback). */
    static boolean drawsEntities() {
        return post != null && post.drawsEntities() && active();
    }

    /** PackEntityCapture: whether a running pack draws the block entities (gbuffers_block or its fallback). */
    static boolean drawsBlockEntities() {
        return post != null && post.drawsBlockEntities() && active();
    }

    /** PackSky: whether a running pack draws the sky (gbuffers_skybasic or its fallback). */
    static boolean drawsSky() {
        return post != null && post.drawsSky() && active();
    }

    /** PackSky: the running pack's sunPathRotation in degrees (shaders' const float sunPathRotation), 0 without one. */
    static float sunPathRotation() {
        PackUniforms u = uniforms;
        return u == null ? 0 : u.sunPathRotation();
    }

    /** ParticleEnginePackMixin: whether a running pack draws the particles (gbuffers_textured_lit or its fallback). */
    public static boolean drawsParticles() {
        return post != null && post.drawsParticles() && active();
    }

    /** LevelRendererWeatherMixin: whether a running pack draws the rain and snow (gbuffers_weather or its fallback). */
    public static boolean drawsWeather() {
        return post != null && post.drawsWeather() && active();
    }

    /** PackClouds: whether a running pack draws vanilla's clouds (gbuffers_clouds or its fallback). */
    public static boolean drawsClouds() {
        return post != null && post.drawsClouds() && active();
    }

    /** PackEntityCapture: whether a running pack's shadow map takes the entities' shadows. */
    static boolean castsEntityShadows() {
        return post != null && post.castsEntityShadows() && active();
    }

    /** The camera's rotation this frame (Visuals.frame, before the entities), or null when it has not been given this frame. */
    static Matrix4fc frameModelView() {
        return modelView != null && capturedSerial == VkFrames.serial() ? modelView : null;
    }

    /** SectionGraph: whether a running pack draws a shadow map (castsShadow can say yes). */
    public static boolean drawsShadowMap() {
        return post != null && post.drawsShadowMap() && active();
    }

    private static void unload() {
        unload(true);
    }

    /** Drops the running pack; dropIds: its block IDs too (not when another pack's go in at once, PackBlockIds.use). */
    private static void unload(boolean dropIds) {
        if (post != null) post.free();
        post = null;
        if (dropIds) PackBlockIds.use(null);
        uniforms = null;
        loadedKey = null;
        cloudsOff = false;
        PackHand.reset();
    }
}
