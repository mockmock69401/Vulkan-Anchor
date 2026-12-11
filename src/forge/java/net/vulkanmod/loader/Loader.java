package net.vulkanmod.loader;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.biome.Biome;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.loading.FMLLoader;
import net.minecraftforge.fml.loading.FMLPaths;
import net.minecraftforge.fml.loading.LoadingModList;
import net.minecraftforge.fml.loading.moddiscovery.ModFileInfo;
import net.minecraftforge.forgespi.language.IModInfo;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

/**
 * What the shared code needs from the mod loader, the Forge build's side (FABRIC_1.20.1_PLAN.md, 4.2). The Fabric build has a class of
 * the same name and methods in src/fabric. Safe on a dedicated server: it names no client type; the client's hooks are ClientLoader's.
 */
public final class Loader {
    /** "forge" or "fabric". */
    public static final String NAME = "forge";

    /** The folder in a mod jar that holds the jars nested in it (Forge's jar-in-jar). */
    public static final String NESTED_JARS = "META-INF/jarjar/";

    /** The loader's tag namespace for its own common tags ("forge"; Fabric's conventional tags are "c"). */
    public static final String TAG_NAMESPACE = "forge";

    private Loader() {
    }

    public static boolean isClient() {
        return FMLLoader.getDist().isClient();
    }

    public static Path gameDir() {
        return FMLPaths.GAMEDIR.get();
    }

    public static Path configDir() {
        return FMLPaths.CONFIGDIR.get();
    }

    public static Path modsDir() {
        return FMLPaths.MODSDIR.get();
    }

    // The running game's mods, once the loader has constructed them

    /** Whether a mod is loaded; false before the loader has its mod list. */
    public static boolean isModLoaded(String modId) {
        ModList list = ModList.get();
        return list != null && list.isLoaded(modId);
    }

    public static Optional<String> modVersion(String modId) {
        ModList list = ModList.get();
        if (list == null) return Optional.empty();
        return list.getModContainerById(modId).map(c -> c.getModInfo().getVersion().toString());
    }

    /** Every loaded mod's id; null before the loader has its mod list. */
    public static List<String> modIds() {
        ModList list = ModList.get();
        if (list == null) return null;
        List<String> ids = new ArrayList<>();
        for (IModInfo mod : list.getMods()) ids.add(mod.getModId());
        return ids;
    }

    // The mod files found, before any mod or mixin runs (mixin plugins)

    /** A mod file found at startup: its version and whether it holds an entry (a path such as com/example/Foo.class). */
    public record EarlyMod(String version, Predicate<String> hasEntry) {
    }

    /** A mod file found at startup: its jar, its mods' ids, the mods they cannot load without, and those they need on the client only. */
    public record ModFile(Path path, Set<String> modIds, Set<String> requiredIds, Set<String> clientRequiredIds) {
    }

    /** Whether the loader has found the mod files yet. */
    public static boolean earlyModListReady() {
        return LoadingModList.get() != null;
    }

    /** The mod file that holds a mod id; empty when there is none (or the list is not ready). */
    public static Optional<EarlyMod> earlyMod(String modId) {
        LoadingModList list = LoadingModList.get();
        if (list == null) return Optional.empty();
        ModFileInfo file = list.getModFileById(modId);
        if (file == null) return Optional.empty();
        String version = file.getMods().isEmpty() ? "?" : String.valueOf(file.getMods().get(0).getVersion());
        return Optional.of(new EarlyMod(version, entry -> Files.exists(file.getFile().findResource(entry.split("/")))));
    }

    public static List<ModFile> earlyModFiles() {
        List<ModFile> files = new ArrayList<>();
        for (ModFileInfo file : LoadingModList.get().getModFiles()) {
            Set<String> modIds = new HashSet<>();
            Set<String> requiredIds = new HashSet<>();
            Set<String> clientRequiredIds = new HashSet<>();
            for (IModInfo mod : file.getMods()) {
                modIds.add(mod.getModId());
                for (IModInfo.ModVersion dependency : mod.getDependencies()) {
                    if (!dependency.isMandatory()) continue;
                    requiredIds.add(dependency.getModId());
                    if (dependency.getSide() == IModInfo.DependencySide.CLIENT) clientRequiredIds.add(dependency.getModId());
                }
            }
            files.add(new ModFile(file.getFile().getFilePath(), modIds, requiredIds, clientRequiredIds));
        }
        return files;
    }

    // Ticks

    public static void onClientTickStart(Runnable action) {
        MinecraftForge.EVENT_BUS.addListener((TickEvent.ClientTickEvent e) -> {
            if (e.phase == TickEvent.Phase.START) action.run();
        });
    }

    public static void onClientTickEnd(Runnable action) {
        MinecraftForge.EVENT_BUS.addListener((TickEvent.ClientTickEvent e) -> {
            if (e.phase == TickEvent.Phase.END) action.run();
        });
    }

    public static void onServerTickEnd(Runnable action) {
        MinecraftForge.EVENT_BUS.addListener((TickEvent.ServerTickEvent e) -> {
            if (e.phase == TickEvent.Phase.END) action.run();
        });
    }

    // Data the loader changes

    /** A biome's downfall after the loader's biome modifiers (Forge's modified climate). */
    public static float biomeDownfall(Biome biome) {
        return biome.getModifiedClimateSettings().downfall();
    }

    /** One of the loader's common biome tags: Forge's forge:<forgePath>, Fabric's c:<fabricPath>. */
    public static TagKey<Biome> biomeTag(String forgePath, String fabricPath) {
        return TagKey.create(net.minecraft.core.registries.Registries.BIOME, new ResourceLocation(TAG_NAMESPACE, forgePath));
    }
}
