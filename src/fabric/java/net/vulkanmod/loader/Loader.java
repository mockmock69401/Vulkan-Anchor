package net.vulkanmod.loader;

import net.fabricmc.api.EnvType;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.metadata.ModDependency;
import net.fabricmc.loader.api.metadata.ModEnvironment;
import net.fabricmc.loader.api.metadata.ModOrigin;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.biome.Biome;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

/**
 * What the shared code needs from the mod loader, the Fabric build's side (FABRIC_1.20.1_PLAN.md, 4.2): the same class and methods as the
 * Forge build's. Safe on a dedicated server: the client's events are only named in methods the client calls.
 */
public final class Loader {
    /** "forge" or "fabric". */
    public static final String NAME = "fabric";

    /** The loader's tag namespace for its common tags (Fabric's conventional tags). */
    public static final String TAG_NAMESPACE = "c";

    private Loader() {
    }

    public static boolean isClient() {
        return FabricLoader.getInstance().getEnvironmentType() == EnvType.CLIENT;
    }

    public static Path gameDir() {
        return FabricLoader.getInstance().getGameDir();
    }

    public static Path configDir() {
        return FabricLoader.getInstance().getConfigDir();
    }

    /** Fabric Loader's own mods folder (its fabric.addMods property aside). */
    public static Path modsDir() {
        return gameDir().resolve("mods");
    }

    // The running game's mods (Fabric Loader has them from the start)

    public static boolean isModLoaded(String modId) {
        return FabricLoader.getInstance().isModLoaded(modId);
    }

    public static Optional<String> modVersion(String modId) {
        return FabricLoader.getInstance().getModContainer(modId).map(c -> c.getMetadata().getVersion().getFriendlyString());
    }

    public static List<String> modIds() {
        List<String> ids = new ArrayList<>();
        for (ModContainer mod : FabricLoader.getInstance().getAllMods()) ids.add(mod.getMetadata().getId());
        return ids;
    }

    // The mod files found, before any mod or mixin runs (mixin plugins)

    /** A mod file found at startup: its version and whether it holds an entry (a path such as com/example/Foo.class). */
    public record EarlyMod(String version, Predicate<String> hasEntry) {
    }

    /** A mod file found at startup: its jar, its mods' ids, the mods they cannot load without, and those they need on the client only. */
    public record ModFile(Path path, Set<String> modIds, Set<String> requiredIds, Set<String> clientRequiredIds) {
    }

    public static boolean earlyModListReady() {
        return true;
    }

    public static Optional<EarlyMod> earlyMod(String modId) {
        return FabricLoader.getInstance().getModContainer(modId).map(c -> new EarlyMod(
                c.getMetadata().getVersion().getFriendlyString(), entry -> c.findPath(entry).isPresent()));
    }

    /**
     * The jars in the mods folder, one per jar: the mods in it (a mod nested in another counts with the outer jar), what they depend on,
     * and, for a client-only mod, the same as needed on the client only.
     */
    public static List<ModFile> earlyModFiles() {
        List<ModFile> files = new ArrayList<>();
        for (ModContainer mod : FabricLoader.getInstance().getAllMods()) {
            ModContainer outer = mod;
            while (outer.getOrigin().getKind() == ModOrigin.Kind.NESTED) {
                outer = FabricLoader.getInstance().getModContainer(outer.getOrigin().getParentModId()).orElse(null);
                if (outer == null) break;
            }
            if (outer == null || outer.getOrigin().getKind() != ModOrigin.Kind.PATH || outer.getOrigin().getPaths().size() != 1) continue;
            Path path = outer.getOrigin().getPaths().get(0);
            ModFile file = null;
            for (ModFile f : files) if (f.path().equals(path)) file = f;
            if (file == null) {
                file = new ModFile(path, new HashSet<>(), new HashSet<>(), new HashSet<>());
                files.add(file);
            }
            file.modIds().add(mod.getMetadata().getId());
            for (ModDependency dependency : mod.getMetadata().getDependencies()) {
                if (dependency.getKind() != ModDependency.Kind.DEPENDS) continue;
                file.requiredIds().add(dependency.getModId());
                if (mod.getMetadata().getEnvironment() == ModEnvironment.CLIENT) file.clientRequiredIds().add(dependency.getModId());
            }
        }
        return files;
    }

    // Ticks

    public static void onClientTickStart(Runnable action) {
        ClientTickEvents.START_CLIENT_TICK.register(client -> action.run());
    }

    public static void onClientTickEnd(Runnable action) {
        ClientTickEvents.END_CLIENT_TICK.register(client -> action.run());
    }

    public static void onServerTickEnd(Runnable action) {
        ServerTickEvents.END_SERVER_TICK.register(server -> action.run());
    }

    // Data the loader changes

    /** A biome's downfall (vanilla's climate: Fabric's biome modifications rebuild the biome itself). */
    public static float biomeDownfall(Biome biome) {
        return biome.climateSettings.downfall();
    }

    /** One of the loader's common biome tags: Forge's forge:<forgePath>, Fabric's c:<fabricPath>. */
    public static TagKey<Biome> biomeTag(String forgePath, String fabricPath) {
        return TagKey.create(Registries.BIOME, new ResourceLocation(TAG_NAMESPACE, fabricPath));
    }
}
