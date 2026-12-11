package net.vulkanmod.gl;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL30;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 2026-12-11 (Prominence II on Fabric): a mod's depth texture in GL_DEPTH_COMPONENT32 fell to RGBA8, and the framebuffer that took it
 * as its depth attachment made a render pass with a colour image as depth, until the GPU lost the device. Every depth component
 * format is the default depth format.
 */
class GlDepthFormatTest {
    @Test
    void everyDepthComponentFormatIsADepthFormat() {
        int depth = GlUtil.vulkanFormat(GL30.GL_DEPTH_COMPONENT24, GL11.GL_FLOAT);
        assertEquals(depth, GlUtil.vulkanFormat(GL14.GL_DEPTH_COMPONENT32, GL11.GL_FLOAT));
        assertEquals(depth, GlUtil.vulkanFormat(GL14.GL_DEPTH_COMPONENT32));
        assertEquals(GlUtil.vulkanFormat(GL30.GL_DEPTH_COMPONENT32F), GlUtil.vulkanFormat(GL14.GL_DEPTH_COMPONENT32));
    }
}
