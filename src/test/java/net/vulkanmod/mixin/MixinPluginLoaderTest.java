package net.vulkanmod.mixin;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** On Fabric the fixes for other mods stay off until checked there; Forge keeps them all (FABRIC_1.20.1_PLAN.md, Phase 5). */
class MixinPluginLoaderTest {
    @Test
    void otherModsFixesAreOffOnFabricOnly() {
        String witherStorm = "net.vulkanmod.mixin.compatibility.witherstorm.WitherStormRenderBuffererM";
        assertTrue(MixinPlugin.offForLoader(witherStorm, "fabric"));
        assertFalse(MixinPlugin.offForLoader(witherStorm, "forge"));
        assertFalse(MixinPlugin.offForLoader("net.vulkanmod.mixin.compatibility.continuity.ContinuityRedirectHandlerM", "fabric"));
        assertFalse(MixinPlugin.offForLoader("net.vulkanmod.mixin.compatibility.ftbchunks.FtbChunksTaskQueueMixin", "fabric"));
        assertFalse(MixinPlugin.offForLoader("net.vulkanmod.mixin.visuals.legacydh.GlRenderDefinitionMixin", "fabric"));
        assertFalse(MixinPlugin.offForLoader("net.vulkanmod.mixin.render.GameRendererMixin", "fabric"));
        assertFalse(MixinPlugin.offForLoader("net.vulkanmod.mixin.compatibility.flywheel.FlywheelBackendManagerMixin", "fabric"));
    }
}
