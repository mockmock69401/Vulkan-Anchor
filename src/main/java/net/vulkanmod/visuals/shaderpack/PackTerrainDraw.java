package net.vulkanmod.visuals.shaderpack;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.vulkanmod.gl.GlTexture;
import net.vulkanmod.render.PipelineManager;
import net.vulkanmod.render.chunk.ChunkArea;
import net.vulkanmod.render.chunk.ChunkStatusMap;
import net.vulkanmod.render.chunk.RenderSection;
import net.vulkanmod.render.chunk.SectionGrid;
import net.vulkanmod.render.chunk.WorldRenderer;
import net.vulkanmod.render.chunk.buffer.AreaBuffer;
import net.vulkanmod.render.chunk.buffer.DrawBuffers;
import net.vulkanmod.render.vertex.CustomVertexFormat;
import net.vulkanmod.render.vertex.TerrainRenderType;
import net.vulkanmod.vulkan.Renderer;
import net.vulkanmod.vulkan.memory.IndexBuffer;
import net.vulkanmod.vulkan.texture.VulkanImage;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3i;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkCommandBuffer;

import java.nio.FloatBuffer;
import java.util.Map;

import static org.lwjgl.vulkan.VK10.*;

/**
 * VulkanMod's compiled terrain drawn through a pack's program (the shadow pass, gbuffers_terrain): the sections a test keeps,
 * every layer but the translucent one, with the push constant {@link PackTerrainGlsl} reads. The pipeline and its sets are
 * bound by the caller, inside its render pass.
 */
final class PackTerrainDraw {
    /** VulkanMod's DrawBuffers.POS_OFFSET: the area origin it pushes is 4 blocks past the origin. */
    private static final float POS_OFFSET = 4;

    /** Whether a section, its lowest corner this far from the camera (blocks), is drawn. */
    interface SectionTest {
        boolean keep(float x, float y, float z);
    }

    private PackTerrainDraw() {
    }

    /** Why VulkanMod's terrain cannot be drawn through a pack, or null. */
    static String unsupported() {
        if (PipelineManager.TERRAIN_VERTEX_FORMAT != CustomVertexFormat.COMPRESSED_TERRAIN || PipelineManager.TERRAIN_VERTEX_FORMAT.getVertexSize() != 20) {
            return "VulkanMod's terrain is not in its 20-byte compressed format";
        }
        return null;
    }

    /**
     * Records the draws of the sections within reach blocks of the camera (horizontally) that test keeps; returns how many.
     * Only compiled sections exist: VulkanMod builds a section once the camera has seen it.
     */
    static int draw(VkCommandBuffer cmd, long layout, SectionTest test, double camX, double camY, double camZ, double reach) {
        WorldRenderer world = WorldRenderer.getInstance();
        SectionGrid grid = world == null ? null : world.getSectionGrid();
        if (grid == null || grid.sections == null) return 0;
        IndexBuffer quads = Renderer.getDrawer().getQuadsIndexBuffer().getIndexBuffer();
        long quadIndices = (quads.getBufferSize() - quads.getOffset()) / quads.indexType.size;
        vkCmdBindIndexBuffer(cmd, quads.getId(), quads.getOffset(), quads.indexType.type);
        ChunkStatusMap ready = ChunkStatusMap.INSTANCE;
        int draws = 0;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            FloatBuffer push = stack.mallocFloat(4);
            var vertexBuffer = stack.mallocLong(1);
            var vertexOffset = stack.longs(0);
            for (RenderSection s : grid.sections) {
                if (s == null || !s.isCompiled() || s.isCompletelyEmpty()) continue;
                float x = (float) (s.xOffset() - camX), y = (float) (s.yOffset() - camY), z = (float) (s.zOffset() - camZ);
                if (Math.abs(x + 8) > reach || Math.abs(z + 8) > reach) continue;
                if (!test.keep(x, y, z)) continue;
                if (ready != null && !ready.chunkRenderReady(s.xOffset() >> 4, s.zOffset() >> 4)) continue;
                ChunkArea area = s.getChunkArea();
                DrawBuffers buffers = area == null ? null : area.getDrawBuffers();
                if (buffers == null || !buffers.isAllocated()) continue;
                Vector3i origin = area.getPosition();
                for (TerrainRenderType type : TerrainRenderType.VALUES) {
                    if (type == TerrainRenderType.TRANSLUCENT) continue;
                    DrawBuffers.DrawParameters p = s.getDrawParameters(type);
                    int count = p.indexCount();
                    if (count <= 0) continue;
                    AreaBuffer vertices = buffers.getAreaBuffer(type);
                    if (vertices == null || vertices.getId() == 0) continue;
                    int first = p.firstIndex() == -1 ? 0 : p.firstIndex();
                    //Past the shared quad indices VulkanMod has made so far the GPU would read beyond the buffer
                    if ((long) first + count > quadIndices) continue;
                    push.put(0, (float) (origin.x + POS_OFFSET - camX)).put(1, (float) (origin.y + POS_OFFSET - camY))
                            .put(2, (float) (origin.z + POS_OFFSET - camZ)).put(3, stageAndCutout(type));
                    vkCmdPushConstants(cmd, layout, VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT, 0, push);
                    vertexBuffer.put(0, vertices.getId());
                    vkCmdBindVertexBuffers(cmd, 0, vertexBuffer, vertexOffset);
                    vkCmdDrawIndexed(cmd, count, 1, first, p.vertexOffset(), p.baseInstance());
                    draws++;
                }
            }
        }
        return draws;
    }

    /**
     * The push constant's w for a layer: its Iris render stage (MC_RENDER_STAGE_TERRAIN_*, PackPreprocessor.RENDER_STAGES) plus its
     * alpha cutout, below 1; the terrain programs read renderStage from the whole part and discard below the fraction.
     */
    static float stageAndCutout(TerrainRenderType type) {
        int stage = switch (type) {
            case SOLID -> 8;
            case CUTOUT_MIPPED -> 9;
            case CUTOUT -> 10;
            case TRANSLUCENT -> 17;
            case TRIPWIRE -> 18;
        };
        return stage + type.alphaCutout;
    }

    /**
     * Records the translucent layer's draws of the sections within reach that test keeps, farthest first (blending needs it), each
     * with its chunk area's index buffer, which VulkanMod keeps sorted back to front for the camera; returns how many.
     */
    static int drawTranslucent(VkCommandBuffer cmd, long layout, SectionTest test, double camX, double camY, double camZ, double reach) {
        WorldRenderer world = WorldRenderer.getInstance();
        SectionGrid grid = world == null ? null : world.getSectionGrid();
        if (grid == null || grid.sections == null) return 0;
        ChunkStatusMap ready = ChunkStatusMap.INSTANCE;
        java.util.List<RenderSection> visible = new java.util.ArrayList<>();
        for (RenderSection s : grid.sections) {
            if (s == null || !s.isCompiled() || s.isCompletelyEmpty()) continue;
            if (s.getDrawParameters(TerrainRenderType.TRANSLUCENT).indexCount() <= 0) continue;
            float x = (float) (s.xOffset() - camX), y = (float) (s.yOffset() - camY), z = (float) (s.zOffset() - camZ);
            if (Math.abs(x + 8) > reach || Math.abs(z + 8) > reach) continue;
            if (!test.keep(x, y, z)) continue;
            if (ready != null && !ready.chunkRenderReady(s.xOffset() >> 4, s.zOffset() >> 4)) continue;
            visible.add(s);
        }
        visible.sort(java.util.Comparator.comparingDouble((RenderSection s) -> {
            double dx = s.xOffset() + 8 - camX, dy = s.yOffset() + 8 - camY, dz = s.zOffset() + 8 - camZ;
            return dx * dx + dy * dy + dz * dz;
        }).reversed());
        int draws = 0;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            FloatBuffer push = stack.mallocFloat(4);
            var buffer = stack.mallocLong(1);
            var offset = stack.longs(0);
            for (RenderSection s : visible) {
                ChunkArea area = s.getChunkArea();
                DrawBuffers buffers = area == null ? null : area.getDrawBuffers();
                if (buffers == null || !buffers.isAllocated()) continue;
                AreaBuffer vertices = buffers.getAreaBuffer(TerrainRenderType.TRANSLUCENT);
                AreaBuffer indices = buffers.getIndexBuffer();
                if (vertices == null || vertices.getId() == 0 || indices == null || indices.getId() == 0) continue;
                DrawBuffers.DrawParameters p = s.getDrawParameters(TerrainRenderType.TRANSLUCENT);
                Vector3i origin = area.getPosition();
                push.put(0, (float) (origin.x + POS_OFFSET - camX)).put(1, (float) (origin.y + POS_OFFSET - camY))
                        .put(2, (float) (origin.z + POS_OFFSET - camZ)).put(3, stageAndCutout(TerrainRenderType.TRANSLUCENT));
                vkCmdPushConstants(cmd, layout, VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT, 0, push);
                buffer.put(0, vertices.getId());
                vkCmdBindVertexBuffers(cmd, 0, buffer, offset);
                vkCmdBindIndexBuffer(cmd, indices.getId(), 0, VK_INDEX_TYPE_UINT16);
                vkCmdDrawIndexed(cmd, p.indexCount(), 1, p.firstIndex() == -1 ? 0 : p.firstIndex(), p.vertexOffset(), p.baseInstance());
                draws++;
            }
        }
        return draws;
    }

    /** The block atlas's view (VulkanMod keeps sampled textures in the read layout), 0 when it has none yet. */
    static long atlasView() {
        int id = Minecraft.getInstance().getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS).getId();
        GlTexture texture = GlTexture.getTexture(id);
        VulkanImage image = texture == null ? null : texture.getVulkanImage();
        return image == null ? 0 : image.getImageView();
    }

    /** Whether a sampler of a terrain program reads the block atlas. */
    static boolean isAtlas(String name) {
        return name.equals("tex") || name.equals("gtexture") || name.equals("hz_texture") || name.equals("texture");
    }

    /**
     * The compatibility and core matrices of a program drawing camera-relative terrain with this view and projection (chunkOffset
     * zero), and OptiFine's texture matrices: identity for the texture, the lightmap's (light levels 0..240 to texel centres) for
     * unit 1.
     */
    static void cameraMatrices(Map<String, double[]> v, Matrix4f view, Matrix4f projection) {
        Matrix4f mvp = new Matrix4f(projection).mul(view);
        Matrix3f normal = new Matrix3f(view).invert().transpose();
        double[] normal9 = new double[9];
        float[] n = new float[9];
        normal.get(n);
        for (int i = 0; i < 9; i++) normal9[i] = n[i];
        v.put("hz_ModelViewMatrix", PackUniforms.matrix(view));
        v.put("hz_ModelViewMatrixInverse", PackUniforms.matrix(new Matrix4f(view).invert()));
        v.put("hz_ModelViewMatrixTranspose", PackUniforms.matrix(new Matrix4f(view).transpose()));
        v.put("hz_ModelViewMatrixInverseTranspose", PackUniforms.matrix(new Matrix4f(view).invert().transpose()));
        v.put("hz_ProjectionMatrix", PackUniforms.matrix(projection));
        v.put("hz_ProjectionMatrixInverse", PackUniforms.matrix(new Matrix4f(projection).invert()));
        v.put("hz_ModelViewProjectionMatrix", PackUniforms.matrix(mvp));
        v.put("hz_ModelViewProjectionMatrixInverse", PackUniforms.matrix(new Matrix4f(mvp).invert()));
        v.put("hz_NormalMatrix", normal9);
        v.put("modelViewMatrix", PackUniforms.matrix(view));
        v.put("modelViewMatrixInverse", PackUniforms.matrix(new Matrix4f(view).invert()));
        v.put("projectionMatrix", PackUniforms.matrix(projection));
        v.put("projectionMatrixInverse", PackUniforms.matrix(new Matrix4f(projection).invert()));
        v.put("normalMatrix", normal9);
        v.put("chunkOffset", new double[]{0, 0, 0});
        double[] tex = new double[48];
        for (int m = 0; m < 3; m++) for (int c = 0; c < 4; c++) tex[m * 16 + c * 4 + c] = 1;
        double scale = 1 / 256.0, offset = 8 / 256.0;
        tex[16] = scale;
        tex[16 + 5] = scale;
        tex[16 + 10] = scale;
        tex[16 + 12] = offset;
        tex[16 + 13] = offset;
        tex[16 + 14] = offset;
        v.put("hz_TextureMatrix", tex);
    }
}
