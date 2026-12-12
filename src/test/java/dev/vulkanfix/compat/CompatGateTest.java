package dev.vulkanfix.compat;

import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CompatGateTest {
    private static Predicate<String> loaded(String... modIds) {
        Set<String> ids = Set.of(modIds);
        return ids::contains;
    }

    @Test
    void skipsEverythingWhenVulkanModAbsent() {
        assertFalse(CompatGate.shouldApply("vivecraft.VRStateMixin", loaded("vivecraft")));
        assertFalse(CompatGate.shouldApply("misc.Anything", loaded()));
    }

    @Test
    void appliesVivecraftMixinWhenBothLoaded() {
        assertTrue(CompatGate.shouldApply("vivecraft.VRStateMixin", loaded("vulkanmod", "vivecraft")));
    }

    @Test
    void skipsVivecraftMixinWhenVivecraftAbsent() {
        assertFalse(CompatGate.shouldApply("vivecraft.VRStateMixin", loaded("vulkanmod")));
    }

    @Test
    void appliesImmediatelyFastMixinOnlyWhenImmediatelyFastLoaded() {
        assertTrue(CompatGate.shouldApply("immediatelyfast.WindowEarlyGlMixin", loaded("vulkanmod", "immediatelyfast")));
        assertFalse(CompatGate.shouldApply("immediatelyfast.WindowEarlyGlMixin", loaded("vulkanmod")));
    }

    @Test
    void appliesAaaParticlesMixinOnlyWhenAaaParticlesLoaded() {
        assertTrue(CompatGate.shouldApply("aaaparticles.NativeLibraryGuardMixin", loaded("vulkanmod", "aaa_particles")));
        assertFalse(CompatGate.shouldApply("aaaparticles.NativeLibraryGuardMixin", loaded("vulkanmod")));
        assertFalse(CompatGate.shouldApply("aaaparticles.NativeLibraryGuardMixin", loaded("aaa_particles")));
    }

    @Test
    void appliesFancyMenuMixinOnlyWhenFancyMenuLoaded() {
        assertTrue(CompatGate.shouldApply("fancymenu.SmoothImageRectFallbackMixin", loaded("vulkanmod", "fancymenu")));
        assertFalse(CompatGate.shouldApply("fancymenu.SmoothImageRectFallbackMixin", loaded("vulkanmod")));
    }

    @Test
    void mixinWithoutModPrefixNeedsOnlyVulkanMod() {
        assertTrue(CompatGate.shouldApply("misc.Anything", loaded("vulkanmod")));
    }

    // The shader constructor hooks per loader, and on Fabric no fix for a mod unchecked there (FABRIC_1.20.1_PLAN.md, Phase 5)
    @Test
    void loaderDecidesTheConstructorHooksAndUncheckedModFixes() {
        Predicate<String> all = id -> true;
        assertTrue(CompatGate.shouldApply("reforged.LegacyShaderRegisterMixin", all, "forge"));
        assertFalse(CompatGate.shouldApply("reforged.LegacyShaderRegisterVanillaMixin", all, "forge"));
        assertFalse(CompatGate.shouldApply("reforged.LegacyShaderRegisterMixin", all, "fabric"));
        assertFalse(CompatGate.shouldApply("reforged.ShaderInstancePathsMixin", all, "fabric"));
        assertTrue(CompatGate.shouldApply("reforged.LegacyShaderRegisterVanillaMixin", all, "fabric"));
        assertTrue(CompatGate.shouldApply("reforged.BufferUploaderDrawMixin", all, "fabric"));
        assertTrue(CompatGate.shouldApply("xaero.minimap.MinimapFramebufferLayoutMixin", all, "fabric"));
        assertTrue(CompatGate.shouldApply("xaero.worldmap.WorldMapFramebufferLayoutMixin", all, "fabric"));
        assertTrue(CompatGate.shouldApply("xaero.minimap.MinimapFramebufferLayoutMixin", all, "forge"));
        assertFalse(CompatGate.shouldApply("iceberg.CustomItemRendererMixin", all, "fabric"));
        assertFalse(CompatGate.shouldApply("gnetum.MainTargetHudMixin", all, "fabric"));
        assertTrue(CompatGate.shouldApply("aaaparticles.NativeLibraryGuardMixin", all, "fabric"));
        assertTrue(CompatGate.shouldApply("fancymenu.SmoothImageRectFallbackMixin", all, "fabric"));
        assertTrue(CompatGate.shouldApply("puffish.BufferUploaderEmitsMixin", all, "fabric"));
        assertTrue(CompatGate.shouldApply("prominent.TitleCardLayoutMixin", all, "fabric"));
        assertTrue(CompatGate.shouldApply("prominentsettings.VideoPageMixin", all, "fabric"));
        for (String fix : new String[]{"tclayer.GroupInfoFilterMixin", "ponder.ContraptionLightMixin", "fragmentum.DeferredValueMixin",
                "obe.BlockEntityTypeWarningMixin", "botania.WornItemsPerTickMixin", "resources.ModPackMissMixin",
                "resources.VanillaPackMissMixin"}) {
            assertTrue(CompatGate.shouldApply(fix, all, "fabric"), fix);
            assertFalse(CompatGate.shouldApply(fix, all, "forge"), fix + ": checked on Fabric only");
        }
        assertFalse(CompatGate.shouldApply("ponder.ContraptionLightMixin", id -> !id.equals("ponder"), "fabric"));
        assertFalse(CompatGate.shouldApply("prominentsettings.VideoPageMixin", id -> !id.equals("prominent_settings"), "fabric"));
        assertFalse(CompatGate.shouldApply("prominent.TitleCardLayoutMixin", id -> !id.equals("prominent"), "fabric"));
        //2026-12-12: the mod packs' lookups need Fabric API's resource loader, the game's own assets nothing more
        assertFalse(CompatGate.shouldApply("resources.ModPackMissMixin", id -> !id.equals("fabric-resource-loader-v0"), "fabric"));
        assertTrue(CompatGate.shouldApply("resources.VanillaPackMissMixin", id -> !id.equals("fabric-resource-loader-v0"), "fabric"));
    }
}
