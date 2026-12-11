package net.vulkanmod.render.profiling;

import net.vulkanmod.visuals.Bytecode;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 2026-11-22: the overlay counts frames at the loader's render tick start (Forge's RenderTickEvent START), after the frame's fence and swapchain waits, as Anchor
 * FPS does; not at the top of Renderer.beginFrame, before them, where the VSync queue's waits counted as slow frames.
 */
class FpsOverlayPointTest {
    @Test
    void framesAreCountedAtTheRenderTickNotInBeginFrame() throws Exception {
        List<String> begin = Bytecode.calls("net/vulkanmod/vulkan/Renderer", "beginFrame");
        assertEquals(0, Bytecode.count(begin, "FpsOverlay.frame"), begin.toString());
        //install registers the GUI drawing and the frame count at the loader's render tick start
        List<String> install = Bytecode.calls("net/vulkanmod/render/profiling/FpsOverlay", "install");
        assertTrue(install.contains("ClientLoader.onHudRendered") && install.contains("ClientLoader.onRenderTickStart"), install.toString());
        List<String> tick = Bytecode.calls("net/vulkanmod/loader/ClientLoader", "lambda$onRenderTickStart$0");
        assertTrue(String.join(" ", Bytecode.read("net/vulkanmod/loader/ClientLoader").methods.stream()
                .filter(m -> m.name.startsWith("lambda$onRenderTickStart")).map(m -> m.desc).toList()).contains("TickEvent$RenderTickEvent"), tick.toString());
    }
}
