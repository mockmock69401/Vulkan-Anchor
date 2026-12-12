package dev.vulkanfix.compat;

import java.util.Map;
import java.util.function.Predicate;

/** Decides which vulkanfix mixins apply, based on which mods are loaded and on the loader (Forge or Fabric). */
public final class CompatGate {
    public static final String VULKANMOD = "vulkanmod";

    /** Mixin sub-package prefix -> modId that must be loaded for it to apply. */
    private static final Map<String, String> REQUIRED_MOD_BY_PREFIX = Map.ofEntries(
            Map.entry("vivecraft.", "vivecraft"),
            Map.entry("immediatelyfast.", "immediatelyfast"),
            Map.entry("iceberg.", "iceberg"),
            Map.entry("xaero.minimap.", "xaerominimap"),
            Map.entry("xaero.worldmap.", "xaeroworldmap"),
            Map.entry("aaaparticles.", "aaa_particles"),
            Map.entry("gnetum.", "gnetum"),
            Map.entry("fancymenu.", "fancymenu"),
            Map.entry("vix.", "vix"),
            Map.entry("puffish.", "puffish_skills"),
            Map.entry("prominent.", "prominent"),
            Map.entry("prominentsettings.", "prominent_settings"),
            Map.entry("tclayer.", "tclayer"),
            Map.entry("ponder.", "ponder"),
            Map.entry("fragmentum.", "fragmentum"),
            Map.entry("obe.", "obe"),
            Map.entry("botania.", "botania"),
            Map.entry("resources.ModPack", "fabric-resource-loader-v0")
    );

    /** Forge only: hooks on Forge's ShaderInstance constructor, and fixes for Forge-only mods. */
    private static final java.util.List<String> FORGE_ONLY = java.util.List.of(
            "reforged.ShaderInstancePathsMixin", "reforged.LegacyShaderRegisterMixin", "gnetum.", "vix.");

    /**
     * Fabric only: the same hooks on vanilla's constructor, and fixes checked only against these mods' Fabric builds (2026-12-11,
     * Prominence II: TCLayer, Ponder in Create 6.0.8.1, fragmentum, OBE, Botania's Trinkets integration; 2026-12-12: the resource
     * lookups of Fabric API's mod packs and of the game's own assets, PackListings).
     */
    private static final java.util.List<String> FABRIC_ONLY = java.util.List.of("reforged.LegacyShaderRegisterVanillaMixin",
            "tclayer.", "ponder.", "fragmentum.", "obe.", "botania.", "resources.");

    /**
     * Not on Fabric until checked there (FABRIC_1.20.1_PLAN.md, Phase 5): fixes for mods whose Fabric builds may differ in the
     * classes and methods these name, where a missing target would stop the game (defaultRequire 1). Checked and on: aaaparticles
     * (2026-12-11, Prominence II: AAA Particles for Fabric has the same AAAParticlesClient.installNativeLibrary and NativePlatform, and
     * without the guard Effekseer's GL renderer killed the JVM at the resource load); fancymenu (FancyMenu 3.10.0 for Fabric has
     * the same SmoothImageRectangleRenderer.renderSmoothImageRectInternal); xaero (Xaero's Minimap 26.6.0 and World Map 1.47.0 for
     * Fabric have the same xaero.common/xaero.map.graphics.ImprovedFramebuffer, whose createBuffers is method_1231(IIZ)V); puffish (Pufferfish's Skills 0.17.3 for Fabric has the same
     * BuiltBufferAccess.getEmits, read in the same inject on BufferUploader._drawWithShader).
     */
    private static final java.util.List<String> FABRIC_UNCHECKED = java.util.List.of(
            "vivecraft.", "immediatelyfast.", "iceberg.");

    private CompatGate() {
    }

    /** As shouldApply(relativeMixinName, isModLoaded), for a loader ("forge" or "fabric", Loader.NAME). */
    public static boolean shouldApply(String relativeMixinName, Predicate<String> isModLoaded, String loader) {
        boolean fabric = "fabric".equals(loader);
        if (startsWithAny(relativeMixinName, fabric ? FORGE_ONLY : FABRIC_ONLY)) return false;
        if (fabric && startsWithAny(relativeMixinName, FABRIC_UNCHECKED)) return false;
        return shouldApply(relativeMixinName, isModLoaded);
    }

    private static boolean startsWithAny(String name, java.util.List<String> prefixes) {
        for (String prefix : prefixes) if (name.startsWith(prefix)) return true;
        return false;
    }

    /** For the Forge build (the tests): whether a mixin applies, by the mods loaded. */
    public static boolean shouldApply(String relativeMixinName, Predicate<String> isModLoaded) {
        if (!isModLoaded.test(VULKANMOD)) {
            return false;
        }
        for (Map.Entry<String, String> entry : REQUIRED_MOD_BY_PREFIX.entrySet()) {
            if (relativeMixinName.startsWith(entry.getKey())) {
                return isModLoaded.test(entry.getValue());
            }
        }
        return true;
    }
}
