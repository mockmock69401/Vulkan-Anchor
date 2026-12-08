package net.vulkanmod.visuals.shaderpack;

import net.vulkanmod.render.vertex.PackTerrainBits;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The compressed terrain vertex's shader pack bits (PackTerrainBits), read back the way PackTerrainGlsl's decode reads them: the
 * flags int as two sign-extended shorts and the colour's alpha as a byte.
 */
class PackTerrainBitsTest {
    private static int packed(int x, int y, int z) {
        return (x & 0xFF) | (y & 0xFF) << 8 | (z & 0xFF) << 16;
    }

    /** PackTerrainGlsl's normal decode. */
    private static float[] normal(int flags) {
        int lo = (short) flags, hi = flags >> 16;
        int ox = (lo >> 1) & 127, oy = hi & 127;
        if (ox == 0) return new float[]{0, 1, 0};
        float x = (ox - 64) / 63f, y = (oy - 64) / 63f, z = 1 - Math.abs(x) - Math.abs(y);
        float fold = Math.max(-z, 0);
        x += x >= 0 ? -fold : fold;
        y += y >= 0 ? -fold : fold;
        float l = (float) Math.sqrt(x * x + y * y + z * z);
        return new float[]{x / l, y / l, z / l};
    }

    private static int index(int flags) {
        return ((flags >> 16) >> 7) & 511;
    }

    @Test
    void axisNormalsComeBackExactly() {
        int[][] axes = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        for (int[] a : axes) {
            float[] n = normal(PackTerrainBits.flags(0, packed(a[0] * 127, a[1] * 127, a[2] * 127), 0));
            for (int i = 0; i < 3; i++) assertEquals(a[i], n[i], 1e-6, java.util.Arrays.toString(a));
        }
    }

    @Test
    void anyNormalComesBackWithinTwoDegrees() {
        java.util.Random random = new java.util.Random(7);
        for (int i = 0; i < 20000; i++) {
            int x = random.nextInt(255) - 127, y = random.nextInt(255) - 127, z = random.nextInt(255) - 127;
            if (x == 0 && y == 0 && z == 0) continue;
            float l = (float) Math.sqrt(x * x + y * y + z * z);
            float[] n = normal(PackTerrainBits.flags(0, packed(x, y, z), 0));
            float cos = (n[0] * x + n[1] * y + n[2] * z) / l;
            assertTrue(cos > Math.cos(Math.toRadians(2)), x + "," + y + "," + z + " came back at " + Math.toDegrees(Math.acos(cos)) + " degrees");
        }
    }

    @Test
    void noNormalReadsAsUp() {
        float[] n = normal(PackTerrainBits.flags(1, 0, 0));
        assertEquals(1, n[1], 0);
    }

    @Test
    void flagsAndIndexKeepTheirBits() {
        int flags = PackTerrainBits.flags(1, packed(0, 0, -127), 511);
        assertEquals(1, flags & 1, "the opaque flag, which terrain.vsh and the vanilla shadow read");
        assertEquals(511, index(flags));
        assertEquals(0, (byte) (flags >> 8), "the mid offset is left for the quad's last vertex");
        assertEquals(317, index(PackTerrainBits.flags(0, packed(90, 0, 90), 317)));
        assertEquals(0, index(PackTerrainBits.flags(1, packed(90, 0, 90), 0)));
    }

    @Test
    void midOffsetsPointEachVertexAtTheQuadsMeanUv() {
        int stride = 20;
        long quad = MemoryUtil.nmemCalloc(4, stride);
        try {
            // A slab side's sprite part: u 1000..1512, v 4000..4256; colour alpha and flags hold something to overwrite
            int[][] uv = {{1000, 4000}, {1000, 4256}, {1512, 4256}, {1512, 4000}};
            for (int i = 0; i < 4; i++) {
                long v = quad + (long) i * stride;
                MemoryUtil.memPutShort(v + 12, (short) uv[i][0]);
                MemoryUtil.memPutShort(v + 14, (short) uv[i][1]);
                MemoryUtil.memPutInt(v + 8, 0xFE336699);
                MemoryUtil.memPutInt(v + 16, PackTerrainBits.flags(1, packed(0, 0, 127), 9));
            }
            PackTerrainBits.midOffsets(quad + 3L * stride, stride);
            for (int i = 0; i < 4; i++) {
                long v = quad + (long) i * stride;
                int flags = MemoryUtil.memGetInt(v + 16);
                float midU = uv[i][0] + (byte) (flags >> 8) * PackTerrainBits.MID_UNIT;
                float midV = uv[i][1] + MemoryUtil.memGetByte(v + 11) * PackTerrainBits.MID_UNIT;
                assertEquals(1256, midU, 0);
                assertEquals(4128, midV, 0);
                assertEquals(9, index(flags), "the index stays");
                assertEquals(1, flags & 1, "the opaque flag stays");
                assertEquals(0x336699, MemoryUtil.memGetInt(v + 8) & 0xFFFFFF, "the colour stays");
            }
        } finally {
            MemoryUtil.nmemFree(quad);
        }
    }

    @Test
    void midOffsetsFartherThanAByteHoldStopAtItsEnd() {
        int stride = 20;
        long quad = MemoryUtil.nmemCalloc(4, stride);
        try {
            int[] u = {0, 0, 4000, 4000};
            for (int i = 0; i < 4; i++) MemoryUtil.memPutShort(quad + (long) i * stride + 12, (short) u[i]);
            PackTerrainBits.midOffsets(quad + 3L * stride, stride);
            assertEquals(127, MemoryUtil.memGetByte(quad + 17));
            assertEquals(-127, MemoryUtil.memGetByte(quad + 3L * stride + 17));
        } finally {
            MemoryUtil.nmemFree(quad);
        }
    }

    /**
     * at_midBlock as PackTerrainGlsl decodes it from the light bits midBlockSides writes and the quad normal: each vertex moved by it
     * lands inside the block whose face the quad is (Complementary voxelizes that block).
     */
    @Test
    void midBlockSidesPointIntoTheBlock() {
        int stride = 20;
        // {normal x, y, z, then the four corners}: the six faces of block (1, 2, 3), a slab's top and a side of it
        float[][] quads = {
                {0, 0, -1, 1, 2, 3, 2, 2, 3, 2, 3, 3, 1, 3, 3},
                {0, 0, 1, 1, 2, 4, 1, 3, 4, 2, 3, 4, 2, 2, 4},
                {-1, 0, 0, 1, 2, 3, 1, 3, 3, 1, 3, 4, 1, 2, 4},
                {1, 0, 0, 2, 2, 3, 2, 2, 4, 2, 3, 4, 2, 3, 3},
                {0, -1, 0, 1, 2, 3, 1, 2, 4, 2, 2, 4, 2, 2, 3},
                {0, 1, 0, 1, 3, 3, 2, 3, 3, 2, 3, 4, 1, 3, 4},
                {0, 1, 0, 1, 2.5f, 3, 2, 2.5f, 3, 2, 2.5f, 4, 1, 2.5f, 4},
                {0, 0, -1, 1, 2, 3, 2, 2, 3, 2, 2.5f, 3, 1, 2.5f, 3},
        };
        long buffer = MemoryUtil.nmemCalloc(4, stride);
        try {
            for (float[] q : quads) {
                int normal = packed((int) q[0] * 127, (int) q[1] * 127, (int) q[2] * 127);
                for (int i = 0; i < 4; i++) {
                    long v = buffer + (long) i * stride;
                    for (int a = 0; a < 3; a++) MemoryUtil.memPutShort(v + 2L * a, (short) (q[3 + 3 * i + a] * 2048 - 8192));
                    // A light that is not a multiple of 2: its low bits are taken
                    MemoryUtil.memPutShort(v + 6, (short) 0x7B9D);
                    MemoryUtil.memPutInt(v + 16, PackTerrainBits.flags(0, normal, 0));
                }
                PackTerrainBits.midBlockSides(buffer + 3L * stride, stride, normal);
                for (int i = 0; i < 4; i++) {
                    long v = buffer + (long) i * stride;
                    int light = MemoryUtil.memGetShort(v + 6) & 0xFFFF;
                    assertEquals(0x7A9C, light & 0xFEFE, "the light otherwise kept");
                    float[] n = normal(MemoryUtil.memGetInt(v + 16));
                    float ax = Math.abs(n[0]), ay = Math.abs(n[1]), az = Math.abs(n[2]);
                    int d = ax > ay ? (ax > az ? 0 : 2) : (ay > az ? 1 : 2);
                    float[] side = new float[3];
                    side[d] = n[d] > 0 ? -0.49f : 0.49f;
                    side[d == 0 ? 1 : 0] = (light & 1) != 0 ? 0.49f : -0.49f;
                    side[d == 2 ? 1 : 2] = (light & 0x100) != 0 ? 0.49f : -0.49f;
                    int[] block = {1, 2, 3};
                    for (int a = 0; a < 3; a++) {
                        assertEquals(block[a], (int) Math.floor(q[3 + 3 * i + a] + side[a]), "quad " + java.util.Arrays.toString(q) + " vertex " + i + " axis " + a);
                    }
                }
            }
        } finally {
            MemoryUtil.nmemFree(buffer);
        }
    }
}
