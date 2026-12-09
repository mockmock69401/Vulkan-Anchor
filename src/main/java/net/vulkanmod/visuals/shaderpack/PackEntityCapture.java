package net.vulkanmod.visuals.shaderpack;

import net.vulkanmod.vulkan.shader.PipelineState;
import net.vulkanmod.vulkan.texture.VTextureSelector;
import net.vulkanmod.vulkan.texture.VulkanImage;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.Arrays;

import static org.lwjgl.vulkan.VK10.*;

/**
 * The entities and block entities of this frame, kept for a running pack's gbuffers_entities, gbuffers_block and shadow programs.
 * The level render opens the capture at its "entities" section and closes it at "destroyProgress" or its end (LevelRendererEntityShadowMixin):
 * while it is open VulkanMod's immediate draws in vanilla's entity vertex format (Drawer.draw) are copied here, with the texture
 * bound as Sampler0 and whether vanilla blends them, and the pack draws them instead of Vulkan Anchor's picture (Drawer leaves
 * them out of the main target; PackPost's merge would otherwise fight the pack's copy at the same depth).
 * <p>
 * Each vertex is kept in vanilla's 36-byte entity layout (float3 position, ubyte4 colour, float2 uv0, short2 overlay, short2
 * light, byte3 normal), its position and normal turned into camera-relative world space by the inverse of the camera's rotation
 * times the model-view it was drawn with, as EntityShadowCapture does; quads become two triangles.
 */
public final class PackEntityCapture {
    /** Bytes a kept vertex takes. */
    static final int STRIDE = 36;
    /** The most vertices a frame keeps (36 bytes each: 43 MB); a crowd beyond that is drawn in part. */
    static final int MAX_VERTICES = 1_200_000;
    /**
     * Kinds of batch: an entity's, a block entity's, the hand's (PackHand), PackSky's sky and sun and moon, the opaque particles
     * (drawn with the entities, before the deferred passes), the translucent ones, the rain and snow and vanilla's clouds (these three
     * after the water, as Iris draws them).
     */
    public static final int ENTITY = 0, BLOCK_ENTITY = 1, HAND = 2, SKY = 3, SKY_TEXTURED = 4, PARTICLES = 5, PARTICLES_LATE = 6, WEATHER = 7,
            CLOUDS = 8;

    /**
     * Where a kept vertex format holds each element, in bytes (-1: it has none): vanilla's entity format, the particles' and the
     * weather's (position, uv0, colour, light) and the clouds' (position, uv0, colour, normal).
     */
    public record Layout(int stride, int position, int colour, int uv0, int overlay, int light, int normal) {
    }

    public static final Layout ENTITY_LAYOUT = new Layout(36, 0, 12, 16, 24, 28, 32);
    public static final Layout PARTICLE_LAYOUT = new Layout(28, 0, 20, 12, -1, 24, -1);
    public static final Layout CLOUD_LAYOUT = new Layout(28, 0, 20, 12, -1, -1, 24);
    /** The phase of the level render being kept outside the entities' (PARTICLES, WEATHER, CLOUDS), -1 for none. */
    private static int phase = -1;
    /** How vanilla blends a batch: not, by source alpha, additively (eyes, beams). */
    static final int OPAQUE = 0, ALPHA = 1, ADDITIVE = 2;

    private static final Matrix4f INV_VIEW = new Matrix4f();
    private static final Matrix4f TO_WORLD = new Matrix4f();
    private static final Matrix3f NORMAL = new Matrix3f();
    private static ByteBuffer data;
    private static int vertices;
    private static int batches;
    private static int[] first = new int[256], count = new int[256], kind = new int[256], blend = new int[256];
    private static long[] view = new long[256], sampler = new long[256];
    private static boolean open, takes, takesBlock, blockEntities, hand;
    /** The hand's projection (PackHand: its own field of view, the depth scaled by MC_HAND_DEPTH). */
    private static final Matrix4f HAND_PROJECTION = new Matrix4f();
    private static long serial = Long.MIN_VALUE;
    /** This frame's entity-format draws: kept as entities, as block entities, without a texture, and while closed (diagnostics). */
    private static final int[] seen = new int[4], lastSeen = new int[4];

    private PackEntityCapture() {
    }

    /**
     * The level render's entity section starts: opens the capture when the running pack draws entities or casts their shadows,
     * with the camera's rotation of this frame (PackRuntime.capture). Clears the last frame's.
     */
    public static void open() {
        System.arraycopy(seen, 0, lastSeen, 0, 4);
        java.util.Arrays.fill(seen, 0);
        vertices = 0;
        batches = 0;
        blockEntities = false;
        hand = false;
        Matrix4fc modelView = PackRuntime.frameModelView();
        boolean draws = modelView != null && PackRuntime.drawsEntities();
        open = draws || modelView != null && PackRuntime.castsEntityShadows();
        takes = draws;
        takesBlock = draws && PackRuntime.drawsBlockEntities();
        if (open) {
            INV_VIEW.set(modelView).invert();
            serial = net.vulkanmod.visuals.vk.VkFrames.serial();
        }
    }

    /**
     * The block entities start (WorldRenderer.renderBlockEntities, after the entities' batches are flushed): what follows is drawn
     * with gbuffers_block.
     */
    public static void blockEntities() {
        blockEntities = true;
    }

    public static void close() {
        open = false;
        takes = false;
        takesBlock = false;
        hand = false;
    }

    /**
     * PackHand, before the pack runs: the hand's draws that follow are kept as HAND batches, in the hand's own view space (vanilla
     * draws it with an identity model-view after its bobbing), and every draw is left out of Vulkan Anchor's picture until close().
     * A frame whose entities were not kept starts its batches here.
     */
    static void openHand(Matrix4fc projection) {
        long now = net.vulkanmod.visuals.vk.VkFrames.serial();
        if (serial != now) {
            vertices = 0;
            batches = 0;
            serial = now;
        }
        INV_VIEW.identity();
        HAND_PROJECTION.set(projection);
        hand = true;
        open = true;
        takes = true;
        blockEntities = false;
    }

    /** The hand's projection of the last openHand. */
    static Matrix4fc handProjection() {
        return HAND_PROJECTION;
    }

    /** Drawer.draw: whether a draw that is not kept is left out of Vulkan Anchor's picture too (the hand's glint and maps). */
    public static boolean swallows() {
        return open && hand;
    }

    /** Drawer.draw: whether this draw is kept here (open and in the entity vertex format, as quads or triangles). */
    public static boolean capturing() {
        return open;
    }

    /** Drawer.draw: the layout a draw of this vertex format is kept in while capturing, null when it is not kept. */
    public static Layout layout(com.mojang.blaze3d.vertex.VertexFormat format) {
        if (format == com.mojang.blaze3d.vertex.DefaultVertexFormat.NEW_ENTITY) return ENTITY_LAYOUT;
        if (phase >= 0 && format == com.mojang.blaze3d.vertex.DefaultVertexFormat.PARTICLE) return PARTICLE_LAYOUT;
        return null;
    }

    /**
     * The particles (ParticleEngine.render), the rain and snow (renderSnowAndRain) or vanilla's clouds start: while the running
     * pack draws them (takes), their draws are kept as that kind and left out of Vulkan Anchor's picture. Needs this frame's camera
     * rotation (PackRuntime.capture); a frame whose entities were not kept starts its batches here.
     */
    public static void openPhase(int kind, boolean takes) {
        Matrix4fc modelView = PackRuntime.frameModelView();
        if (!takes || modelView == null) return;
        long now = net.vulkanmod.visuals.vk.VkFrames.serial();
        if (serial != now) {
            vertices = 0;
            batches = 0;
            serial = now;
        }
        INV_VIEW.set(modelView).invert();
        phase = kind;
        open = true;
        PackEntityCapture.takes = true;
        blockEntities = false;
        hand = false;
    }

    public static void closePhase() {
        if (phase < 0) return;
        phase = -1;
        close();
    }

    /** Drawer.draw, after capture: whether Vulkan Anchor's picture leaves the draw out, the pack drawing it instead. */
    public static boolean takes() {
        return blockEntities ? takesBlock : takes;
    }

    /**
     * Drawer.draw while capturing: vertexCount vertices of vanilla's entity format (stride bytes, 36) from address, as quads (else
     * triangles), drawn with the model-view modelView.
     */
    public static void capture(long address, int stride, int vertexCount, boolean quads, Matrix4fc modelView) {
        capture(address, stride, vertexCount, quads, modelView, ENTITY_LAYOUT, null);
    }

    /**
     * As above, for vertices of this layout, their colours multiplied by colour (vanilla's shader colour, the clouds' tint) when
     * given; an element the layout lacks takes vanilla's neutral value (no overlay, full light, a normal pointing up).
     */
    public static void capture(long address, int stride, int vertexCount, boolean quads, Matrix4fc modelView, Layout layout, float[] colour) {
        if (!open || vertexCount <= 0 || stride < layout.stride()) return;
        VulkanImage texture = VTextureSelector.getBoundTexture(0);
        if (texture == null || texture.getImageView() == 0) {
            seen[2]++;
            return;
        }
        if (!hand && phase < 0) seen[blockEntities ? 1 : 0]++;
        if (data == null) data = MemoryUtil.memAlloc(64 * 1024);
        TO_WORLD.set(INV_VIEW).mul(modelView);
        TO_WORLD.get3x3(NORMAL);
        int per = quads ? 4 : 3, emit = quads ? 6 : 3;
        int primitives = vertexCount / per;
        int room = (MAX_VERTICES - vertices) / emit;
        if (room <= 0) return;
        primitives = Math.min(primitives, room);
        if (primitives == 0) return;
        ensure((vertices + primitives * emit) * STRIDE);

        int start = vertices;
        Vector3f v = new Vector3f();
        long base = MemoryUtil.memAddress(data);
        int[] order = quads ? new int[]{0, 1, 2, 2, 3, 0} : new int[]{0, 1, 2};
        boolean entity = layout == ENTITY_LAYOUT;
        for (int p = 0; p < primitives; p++) {
            for (int corner : order) {
                long src = address + (long) (p * per + corner) * stride;
                long dst = base + (long) vertices * STRIDE;
                if (entity) MemoryUtil.memCopy(src, dst, STRIDE);
                else convert(src, dst, layout, colour);
                v.set(MemoryUtil.memGetFloat(src), MemoryUtil.memGetFloat(src + 4), MemoryUtil.memGetFloat(src + 8));
                TO_WORLD.transformPosition(v);
                MemoryUtil.memPutFloat(dst, v.x);
                MemoryUtil.memPutFloat(dst + 4, v.y);
                MemoryUtil.memPutFloat(dst + 8, v.z);
                v.set(MemoryUtil.memGetByte(dst + 32), MemoryUtil.memGetByte(dst + 33), MemoryUtil.memGetByte(dst + 34));
                NORMAL.transform(v);
                float length = v.length();
                if (length > 1e-4f) v.mul(127f / length);
                MemoryUtil.memPutByte(dst + 32, (byte) Math.round(v.x));
                MemoryUtil.memPutByte(dst + 33, (byte) Math.round(v.y));
                MemoryUtil.memPutByte(dst + 34, (byte) Math.round(v.z));
                MemoryUtil.memPutByte(dst + 35, (byte) 0);
                vertices++;
            }
        }

        int b = blendOf(PipelineState.blendInfo);
        // Iris's mixed particle order: the opaque ones with the entities, the blended ones after the water
        int k = phase == PARTICLES ? (b == OPAQUE ? PARTICLES : PARTICLES_LATE) : phase >= 0 ? phase
                : hand ? HAND : blockEntities ? BLOCK_ENTITY : ENTITY;
        long imageView = texture.getImageView(), imageSampler = texture.getSampler();
        // The same texture, kind and blending as the last batch: one draw
        if (batches > 0 && kind[batches - 1] == k && blend[batches - 1] == b && view[batches - 1] == imageView
                && sampler[batches - 1] == imageSampler && first[batches - 1] + count[batches - 1] == start) {
            count[batches - 1] += vertices - start;
            return;
        }
        if (batches == first.length) {
            int n = batches * 2;
            first = Arrays.copyOf(first, n);
            count = Arrays.copyOf(count, n);
            kind = Arrays.copyOf(kind, n);
            blend = Arrays.copyOf(blend, n);
            view = Arrays.copyOf(view, n);
            sampler = Arrays.copyOf(sampler, n);
        }
        first[batches] = start;
        count[batches] = vertices - start;
        kind[batches] = k;
        blend[batches] = b;
        view[batches] = imageView;
        sampler[batches] = imageSampler;
        batches++;
    }

    /** One vertex of another layout written in the entity layout at dst. */
    private static void convert(long src, long dst, Layout layout, float[] colour) {
        MemoryUtil.memCopy(src + layout.position(), dst, 12);
        int rgba = MemoryUtil.memGetInt(src + layout.colour());
        if (colour != null) {
            int r = Math.round((rgba & 0xff) * colour[0]), g = Math.round((rgba >>> 8 & 0xff) * colour[1]);
            int bl = Math.round((rgba >>> 16 & 0xff) * colour[2]), a = Math.round((rgba >>> 24 & 0xff) * colour[3]);
            rgba = Math.min(r, 255) | Math.min(g, 255) << 8 | Math.min(bl, 255) << 16 | Math.min(a, 255) << 24;
        }
        MemoryUtil.memPutInt(dst + 12, rgba);
        MemoryUtil.memCopy(src + layout.uv0(), dst + 16, 8);
        // vanilla's OverlayTexture.NO_OVERLAY (0, 10)
        MemoryUtil.memPutShort(dst + 24, (short) 0);
        MemoryUtil.memPutShort(dst + 26, (short) 10);
        if (layout.light() >= 0) MemoryUtil.memCopy(src + layout.light(), dst + 28, 4);
        else {
            MemoryUtil.memPutShort(dst + 28, (short) 240);
            MemoryUtil.memPutShort(dst + 30, (short) 240);
        }
        if (layout.normal() >= 0) MemoryUtil.memCopy(src + layout.normal(), dst + 32, 3);
        else {
            MemoryUtil.memPutByte(dst + 32, (byte) 0);
            MemoryUtil.memPutByte(dst + 33, (byte) 127);
            MemoryUtil.memPutByte(dst + 34, (byte) 0);
        }
    }

    private static int blendOf(PipelineState.BlendInfo info) {
        if (info == null || !info.enabled) return OPAQUE;
        return info.dstRgbFactor == VK_BLEND_FACTOR_ONE ? ADDITIVE : ALPHA;
    }

    private static void ensure(int bytes) {
        if (data.capacity() >= bytes) return;
        ByteBuffer bigger = MemoryUtil.memAlloc(Math.max(bytes, data.capacity() * 2));
        MemoryUtil.memCopy(MemoryUtil.memAddress(data), MemoryUtil.memAddress(bigger), (long) vertices * STRIDE);
        MemoryUtil.memFree(data);
        data = bigger;
    }

    /** Drawer.draw: an entity-format draw while the capture is closed (diagnostics). */
    public static void missed() {
        seen[3]++;
    }

    /** Last frame's entity-format draws: kept as entities, as block entities, without a texture, outside the capture. */
    static String lastCounts() {
        return lastSeen[0] + " entity, " + lastSeen[1] + " block entity, " + lastSeen[2] + " untextured, " + lastSeen[3] + " outside";
    }

    /** What this frame (serial) kept; empty for another frame's. */
    static Frame frame(long frameSerial) {
        if (frameSerial != serial || vertices == 0 || data == null) return Frame.EMPTY;
        return new Frame(MemoryUtil.memAddress(data), vertices, batches, first, count, kind, blend, view, sampler);
    }

    /** One frame's vertices (at address, vertices x STRIDE bytes) and its batches, valid until the next open(). */
    record Frame(long address, int vertices, int batches, int[] first, int[] count, int[] kind, int[] blend, long[] view, long[] sampler) {
        static final Frame EMPTY = new Frame(0, 0, 0, new int[0], new int[0], new int[0], new int[0], new long[0], new long[0]);

        boolean has(int k) {
            for (int i = 0; i < this.batches; i++) if (this.kind[i] == k) return true;
            return false;
        }
    }
}
