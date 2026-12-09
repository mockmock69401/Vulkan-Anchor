package net.vulkanmod.visuals.shaderpack;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.vulkanmod.vulkan.VRenderSystem;
import net.vulkanmod.vulkan.shader.PipelineState;
import org.joml.Matrix4fc;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;

/**
 * 2026-12-09: vanilla's clouds for a running pack's gbuffers_clouds. LevelRenderer builds the cloud mesh only when it changes and
 * draws it from a vertex buffer, never through Drawer: its vertices are kept here as they are uploaded, and each colour draw of the
 * mesh (fancy clouds first draw depth alone) becomes a CLOUDS batch of PackEntityCapture, with vanilla's cloud tint, in place of
 * the draw into Vulkan Anchor's picture.
 */
public final class PackClouds {
    private static ByteBuffer mesh;
    private static int vertices;
    private static boolean quads;

    private PackClouds() {
    }

    /** LevelRenderer.renderClouds, as it uploads a new mesh. */
    public static void keep(BufferBuilder.RenderedBuffer rendered) {
        BufferBuilder.DrawState state = rendered.drawState();
        if (state.format() != DefaultVertexFormat.POSITION_TEX_COLOR_NORMAL
                || state.mode() != VertexFormat.Mode.QUADS && state.mode() != VertexFormat.Mode.TRIANGLES) {
            vertices = 0;
            return;
        }
        ByteBuffer src = rendered.vertexBuffer();
        int bytes = src.remaining();
        if (mesh == null || mesh.capacity() < bytes) {
            if (mesh != null) MemoryUtil.memFree(mesh);
            mesh = MemoryUtil.memAlloc(bytes);
        }
        MemoryUtil.memCopy(MemoryUtil.memAddress(src), MemoryUtil.memAddress(mesh), bytes);
        vertices = state.vertexCount();
        quads = state.mode() == VertexFormat.Mode.QUADS;
    }

    /**
     * LevelRenderer.renderClouds, in place of the mesh's draw: whether the running pack draws it instead (the draw is then left
     * out). Only the colour draw is kept; fancy clouds' depth-only draw is dropped with it.
     */
    public static boolean draw(Matrix4fc modelView) {
        if (vertices == 0 || mesh == null || !PackRuntime.drawsClouds()) return false;
        if (VRenderSystem.getColorMask() == PipelineState.ColorMask.getColorMask(false, false, false, false)) return true;
        // The mesh's texture: the clouds' alpha is where there are clouds (VulkanMod binds the draw's textures only inside it)
        net.vulkanmod.gl.GlTexture texture = net.vulkanmod.gl.GlTexture.getTexture(RenderSystem.getShaderTexture(0));
        if (texture == null || texture.getVulkanImage() == null) return true;
        net.vulkanmod.vulkan.texture.VTextureSelector.bindTexture(0, texture.getVulkanImage());
        PackEntityCapture.openPhase(PackEntityCapture.CLOUDS, true);
        try {
            PackEntityCapture.capture(MemoryUtil.memAddress(mesh), PackEntityCapture.CLOUD_LAYOUT.stride(), vertices, quads, modelView,
                    PackEntityCapture.CLOUD_LAYOUT, RenderSystem.getShaderColor());
        } finally {
            PackEntityCapture.closePhase();
        }
        return true;
    }
}
