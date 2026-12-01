package net.vulkanmod.visuals.fsr;

import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;

import java.nio.FloatBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** FSR upscaling's entity motion (2026-12-02, phase 4): which segments pair with the last frame's, and what each corner carries. */
class FsrMotionCaptureTest {
    private static final Matrix4f IDENTITY = new Matrix4f();
    private static final float[] NO_SHIFT = {0, 0, 0};

    private static FloatBuffer corners(float... xyz) {
        FloatBuffer b = MemoryUtil.memAllocFloat(xyz.length);
        b.put(xyz).flip();
        return b;
    }

    private static int pair(FloatBuffer cur, int[] curCount, FloatBuffer prev, int[] prevCount, float[] shift, FloatBuffer out) {
        int[] curStart = starts(curCount), prevStart = starts(prevCount);
        return FsrMotionCapture.pair(cur, curStart, curCount, curCount.length, prev, prevStart, prevCount, prevCount.length, IDENTITY, IDENTITY,
                shift, out);
    }

    private static int[] starts(int[] counts) {
        int[] s = new int[counts.length];
        for (int i = 1; i < counts.length; i++) s[i] = s[i - 1] + counts[i - 1];
        return s;
    }

    @Test
    void aMovedSegmentCarriesBothPositions() {
        FloatBuffer prev = corners(0, 0, -5, 1, 0, -5, 0, 1, -5);
        FloatBuffer cur = corners(0.1f, 0, -5, 1.1f, 0, -5, 0.1f, 1, -5);
        FloatBuffer out = MemoryUtil.memAllocFloat(3 * 8);
        try {
            assertEquals(3, pair(cur, new int[]{3}, prev, new int[]{3}, NO_SHIFT, out));
            //now, then a frame ago, each as a clip position (w 1 through the identity)
            assertEquals(0.1f, out.get(0), 1e-6f);
            assertEquals(1f, out.get(3), 1e-6f);
            assertEquals(0f, out.get(4), 1e-6f);
            assertEquals(1.1f, out.get(8), 1e-6f);
            assertEquals(1f, out.get(12), 1e-6f);
        } finally {
            MemoryUtil.memFree(prev);
            MemoryUtil.memFree(cur);
            MemoryUtil.memFree(out);
        }
    }

    @Test
    void stillSegmentsAndOtherCountsAreLeftOut() {
        //segment 0 did not move, segment 1 has another corner count than a frame ago, segment 2 moved
        FloatBuffer prev = corners(0, 0, -5, 1, 0, -5, 0, 1, -5,
                2, 0, -5, 3, 0, -5, 2, 1, -5, 2, 2, -5, 3, 2, -5, 2, 3, -5,
                4, 0, -5, 5, 0, -5, 4, 1, -5);
        FloatBuffer cur = corners(0, 0, -5, 1, 0, -5, 0, 1, -5,
                2, 0, -5, 3, 0, -5, 2, 1, -5,
                4.2f, 0, -5, 5.2f, 0, -5, 4.2f, 1, -5);
        FloatBuffer out = MemoryUtil.memAllocFloat(9 * 8);
        try {
            assertEquals(3, pair(cur, new int[]{3, 3, 3}, prev, new int[]{3, 6, 3}, NO_SHIFT, out));
            assertEquals(4.2f, out.get(0), 1e-6f);
            assertEquals(4f, out.get(4), 1e-6f);
        } finally {
            MemoryUtil.memFree(prev);
            MemoryUtil.memFree(cur);
            MemoryUtil.memFree(out);
        }
    }

    @Test
    void aJumpIsAMismatchNotAMotion() {
        //two entities swapped in the draw order: the corners jump by more than MAX_MOVE
        FloatBuffer prev = corners(0, 0, -5, 1, 0, -5, 0, 1, -5);
        FloatBuffer cur = corners(10, 0, -5, 11, 0, -5, 10, 1, -5);
        FloatBuffer out = MemoryUtil.memAllocFloat(3 * 8);
        try {
            assertEquals(0, pair(cur, new int[]{3}, prev, new int[]{3}, NO_SHIFT, out));
        } finally {
            MemoryUtil.memFree(prev);
            MemoryUtil.memFree(cur);
            MemoryUtil.memFree(out);
        }
    }

    @Test
    void theCameraMoveIsNotTheEntitys() {
        //camera-relative corners: the camera moved 0.5 along x and the entity stayed, so a frame ago it was 0.5 further along x
        FloatBuffer prev = corners(0.5f, 0, -5, 1.5f, 0, -5, 0.5f, 1, -5);
        FloatBuffer cur = corners(0, 0, -5, 1, 0, -5, 0, 1, -5);
        FloatBuffer out = MemoryUtil.memAllocFloat(3 * 8);
        try {
            assertEquals(0, pair(cur, new int[]{3}, prev, new int[]{3}, new float[]{-0.5f, 0, 0}, out));
            assertEquals(3, pair(cur, new int[]{3}, prev, new int[]{3}, NO_SHIFT, out));
        } finally {
            MemoryUtil.memFree(prev);
            MemoryUtil.memFree(cur);
            MemoryUtil.memFree(out);
        }
    }

    /** Three corners (one triangle) at x, y = 0 / 1, z = -5, as vertex data with stride 12 (positions only). */
    private static long triangle(float x) {
        long a = MemoryUtil.nmemAlloc(36);
        float[] v = {x, 0, -5, x + 1, 0, -5, x, 1, -5};
        for (int i = 0; i < v.length; i++) MemoryUtil.memPutFloat(a + i * 4L, v[i]);
        return a;
    }

    /** Frame serial: the level draws the entities ids, each as one triangle at its x. */
    private static void frame(long serial, int[] ids, float[] xs) {
        FsrMotionCapture.beginFrame(serial, true, IDENTITY);
        FsrMotionCapture.open();
        for (int i = 0; i < ids.length; i++) {
            FsrMotionCapture.entity(ids[i]);
            long a = triangle(xs[i]);
            try {
                FsrMotionCapture.capture(a, 12, 3, false, IDENTITY);
            } finally {
                MemoryUtil.nmemFree(a);
            }
        }
        FsrMotionCapture.close();
    }

    @Test
    void consecutiveFramesOfTheSameEntitiesPair() {
        FloatBuffer out = MemoryUtil.memAllocFloat(6 * 8);
        try {
            frame(10, new int[]{7, 8}, new float[]{0, 4});
            frame(11, new int[]{7, 8}, new float[]{0.2f, 4});
            //entity 7 moved (its triangle), entity 8 did not
            assertEquals(3, FsrMotionCapture.pair(11, IDENTITY, IDENTITY, NO_SHIFT, out));
            assertEquals(0.2f, out.get(0), 1e-6f);
            assertEquals(0f, out.get(4), 1e-6f);
            //frame 13 follows no captured frame
            frame(13, new int[]{7, 8}, new float[]{0.4f, 4});
            assertEquals(0, FsrMotionCapture.pair(13, IDENTITY, IDENTITY, NO_SHIFT, out));
        } finally {
            MemoryUtil.memFree(out);
            FsrMotionCapture.beginFrame(100, false, IDENTITY);
        }
    }

    @Test
    void anotherEntityListDoesNotPair() {
        FloatBuffer out = MemoryUtil.memAllocFloat(6 * 8);
        try {
            //entity 6, drawn first, left the view: 8 now sits where 7's draw was and would pair with it by index
            frame(20, new int[]{6, 7, 8}, new float[]{-4, 0, 1});
            frame(21, new int[]{7, 8}, new float[]{0.2f, 1});
            assertEquals(0, FsrMotionCapture.pair(21, IDENTITY, IDENTITY, NO_SHIFT, out));
            //the same entities in another order do not pair either
            frame(22, new int[]{8, 7}, new float[]{1, 0.4f});
            assertEquals(0, FsrMotionCapture.pair(22, IDENTITY, IDENTITY, NO_SHIFT, out));
        } finally {
            MemoryUtil.memFree(out);
            FsrMotionCapture.beginFrame(200, false, IDENTITY);
        }
    }
}
