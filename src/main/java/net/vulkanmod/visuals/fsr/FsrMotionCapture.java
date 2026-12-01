package net.vulkanmod.visuals.fsr;

import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.system.MemoryUtil;

import java.nio.FloatBuffer;
import java.util.Arrays;

/**
 * FSR upscaling (2026-12-02, phase 4): the entities' triangles of this frame and of the last, so FSR gets their own motion
 * (FsrEntityMotion). While FSR upscales, the level render's entity section (LevelRendererEntityShadowMixin, with the entity shadow
 * capture) gives every immediate draw in the entity vertex format here (Drawer.draw): its corners in camera-relative world space (the
 * inverse of the camera's rotation times the model-view they were drawn with, as EntityShadowCapture), quads split into two triangles,
 * one segment per draw.
 *
 * <p>Vanilla draws the entities in the same order each frame, so a segment of this frame and the last frame's segment at the same index
 * with as many corners hold the same points of the same entities a frame apart ({@link #pair}), as long as the same entities were
 * drawn in the same order: the level render reports each entity it draws ({@link #entity}, EntityRenderDispatcherShadowMixin) and a frame
 * pairs only when their ids, in order, and the number of draws match the last frame's. 2026-12-02 (review): pairing by index alone
 * matched a cow with its neighbour's last position (both in reach) whenever one before it left the view, since every later draw moved
 * up. Within a pairing frame a segment with another corner count, or a corner that moved more than MAX_MOVE blocks, is left out too;
 * so are segments that did not move (the camera's motion is right there). Render thread only.
 */
public final class FsrMotionCapture {
    /** The most corners one frame keeps (12 bytes each, two frames: 9.6 MB); a crowd beyond that keeps the camera's motion in part. */
    static final int MAX_VERTICES = 400_000;
    /** More than this (blocks, between two frames) is a mismatch, not a motion: an arrow flies about 3 blocks a tick (1 a frame at 60 fps). */
    static final float MAX_MOVE = 2.0f;
    /** Less than this (blocks) is no motion. */
    static final float MIN_MOVE = 1.0e-4f;

    private static final Matrix4f INV_VIEW = new Matrix4f();
    private static final Matrix4f TO_WORLD = new Matrix4f();
    private static FloatBuffer current, previous;
    private static int[] start = new int[64], count = new int[64], prevStart = new int[64], prevCount = new int[64];
    private static int segments, vertices, prevSegments;
    //The entities drawn, in order: their count and a hash of their ids, this frame and the last
    private static long entityHash, prevEntityHash;
    private static int entities, prevEntities;
    private static long serial = Long.MIN_VALUE, prevSerial = Long.MIN_VALUE;
    private static boolean wanted, open;

    private FsrMotionCapture() {
    }

    /**
     * VisualsRenderer.frame, before the entities: whether this frame captures and the camera's rotation (the chunks' model-view). The
     * capture of the frame right before this one becomes the previous; any other is dropped.
     */
    public static void beginFrame(long frameSerial, boolean capture, Matrix4fc modelView) {
        if (serial != Long.MIN_VALUE && serial == frameSerial - 1) {
            FloatBuffer b = previous;
            previous = current;
            current = b;
            int[] s = prevStart, c = prevCount;
            prevStart = start;
            prevCount = count;
            start = s;
            count = c;
            prevSegments = segments;
            prevSerial = serial;
            prevEntityHash = entityHash;
            prevEntities = entities;
        } else {
            prevSegments = 0;
            prevSerial = Long.MIN_VALUE;
        }
        segments = 0;
        vertices = 0;
        entityHash = 0;
        entities = 0;
        open = false;
        wanted = capture;
        serial = capture ? frameSerial : Long.MIN_VALUE;
        if (capture) INV_VIEW.set(modelView).invert();
    }

    /** The level render's entity section starts (opens the capture when this frame wants it). */
    public static void open() {
        open = wanted;
    }

    public static void close() {
        open = false;
    }

    public static boolean capturing() {
        return open;
    }

    /** EntityRenderDispatcher.render while capturing: the entity about to be drawn. */
    public static void entity(int id) {
        if (!open) return;
        entityHash = (entityHash ^ (id & 0xFFFFFFFFL)) * 0x9E3779B97F4A7C15L + 0x632BE59BD9B4E019L;
        entities++;
    }

    /** Drawer.draw while capturing: vertexCount vertices of stride bytes from address, as quads (else triangles), drawn with modelView. */
    public static void capture(long address, int stride, int vertexCount, boolean quads, Matrix4fc modelView) {
        if (!open || vertexCount <= 0) return;
        if (current == null) {
            current = MemoryUtil.memAllocFloat(MAX_VERTICES * 3);
            previous = MemoryUtil.memAllocFloat(MAX_VERTICES * 3);
        }
        TO_WORLD.set(INV_VIEW).mul(modelView);
        int before = vertices;
        vertices = append(current, vertices, address, stride, vertexCount, quads, TO_WORLD);
        if (vertices == before) return;
        if (segments == start.length) {
            start = Arrays.copyOf(start, segments * 2);
            count = Arrays.copyOf(count, segments * 2);
        }
        start[segments] = before;
        count[segments] = vertices - before;
        segments++;
    }

    /**
     * The corners of vertexCount vertices of stride bytes from address (positions first: three floats) appended to out from corner
     * count on, transformed by toWorld; quads (4 corners each) become two triangles (0 1 2, 2 3 0). Stops at MAX_VERTICES.
     */
    static int append(FloatBuffer out, int count, long address, int stride, int vertexCount, boolean quads, Matrix4fc toWorld) {
        int per = quads ? 4 : 3;
        int emit = quads ? 6 : 3;
        float[] p = new float[12];
        Vector3f v = new Vector3f();
        for (int first = 0; first + per <= vertexCount; first += per) {
            if (count + emit > MAX_VERTICES) break;
            for (int k = 0; k < per; k++) {
                long a = address + (long) (first + k) * stride;
                v.set(MemoryUtil.memGetFloat(a), MemoryUtil.memGetFloat(a + 4), MemoryUtil.memGetFloat(a + 8));
                toWorld.transformPosition(v);
                p[k * 3] = v.x;
                p[k * 3 + 1] = v.y;
                p[k * 3 + 2] = v.z;
            }
            int base = count * 3;
            put(out, base, p, 0);
            put(out, base + 3, p, 1);
            put(out, base + 6, p, 2);
            if (quads) {
                put(out, base + 9, p, 2);
                put(out, base + 12, p, 3);
                put(out, base + 15, p, 0);
            }
            count += emit;
        }
        return count;
    }

    private static void put(FloatBuffer out, int at, float[] p, int corner) {
        out.put(at, p[corner * 3]).put(at + 1, p[corner * 3 + 1]).put(at + 2, p[corner * 3 + 2]);
    }

    /** The entities the last finished capture reported (F3: whether EntityRenderDispatcher.render's hook applies). */
    static int lastEntities() {
        return prevEntities;
    }

    /** The corners this frame (frameSerial) kept; 0 for another frame. */
    static int vertexCount(long frameSerial) {
        return frameSerial == serial ? vertices : 0;
    }

    /**
     * Writes the corners of this frame's moved segments into out from offset 0, eight floats each: the clip position of the corner now
     * (viewProj, camera-relative world) and of the same corner a frame ago (prevViewProj, relative to the previous camera). cameraShift
     * is the previous camera position minus this one (blocks). Returns the corners written; 0 unless this frame (frameSerial) and the one
     * right before it were captured. out must hold vertexCount(frameSerial) x 8 floats.
     */
    static int pair(long frameSerial, Matrix4fc viewProj, Matrix4fc prevViewProj, float[] cameraShift, FloatBuffer out) {
        if (frameSerial != serial || prevSerial != frameSerial - 1 || current == null) return 0;
        //other entities, or the same in another order, or another number of draws: the draws at one index need not be the same
        if (entities != prevEntities || entityHash != prevEntityHash || segments != prevSegments) return 0;
        return pair(current, start, count, segments, previous, prevStart, prevCount, prevSegments, viewProj, prevViewProj, cameraShift, out);
    }

    /** {@link #pair} over explicit segments (the unit tests call it). */
    static int pair(FloatBuffer cur, int[] curStart, int[] curCount, int curSegments, FloatBuffer prev, int[] prevStarts, int[] prevCounts,
                    int prevSegs, Matrix4fc viewProj, Matrix4fc prevViewProj, float[] cameraShift, FloatBuffer out) {
        int written = 0;
        int n = Math.min(curSegments, prevSegs);
        Vector4f c = new Vector4f(), p = new Vector4f();
        float max2 = MAX_MOVE * MAX_MOVE, min2 = MIN_MOVE * MIN_MOVE;
        for (int s = 0; s < n; s++) {
            int corners = curCount[s];
            if (corners != prevCounts[s]) continue;
            int a = curStart[s] * 3, b = prevStarts[s] * 3;
            boolean moved = false, mismatch = false;
            for (int k = 0; k < corners * 3; k += 3) {
                float dx = cur.get(a + k) - (prev.get(b + k) + cameraShift[0]);
                float dy = cur.get(a + k + 1) - (prev.get(b + k + 1) + cameraShift[1]);
                float dz = cur.get(a + k + 2) - (prev.get(b + k + 2) + cameraShift[2]);
                float d2 = dx * dx + dy * dy + dz * dz;
                if (d2 > max2) {
                    mismatch = true;
                    break;
                }
                if (d2 > min2) moved = true;
            }
            if (mismatch || !moved) continue;
            for (int k = 0; k < corners * 3; k += 3) {
                viewProj.transform(c.set(cur.get(a + k), cur.get(a + k + 1), cur.get(a + k + 2), 1f));
                prevViewProj.transform(p.set(prev.get(b + k), prev.get(b + k + 1), prev.get(b + k + 2), 1f));
                int o = written * 8;
                out.put(o, c.x).put(o + 1, c.y).put(o + 2, c.z).put(o + 3, c.w);
                out.put(o + 4, p.x).put(o + 5, p.y).put(o + 6, p.z).put(o + 7, p.w);
                written++;
            }
        }
        return written;
    }
}
