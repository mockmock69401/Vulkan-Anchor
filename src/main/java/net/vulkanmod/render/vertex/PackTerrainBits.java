package net.vulkanmod.render.vertex;

import org.lwjgl.system.MemoryUtil;

/**
 * 2026-12-07 (shader packs): what a shader pack's terrain programs read from the compressed terrain vertex besides vanilla's data,
 * written only while a pack draws the terrain (PackBlockIds.current); PackTerrainGlsl decodes it. The flags int (bytes 16..19, read
 * as two shorts):
 * <pre>
 *   bit   0      TerrainBufferBuilder's opaque flag
 *   bits  1..7   the quad normal's octahedral x, 7 bits biased by 64 (1..127; 0: no normal, up)
 *   bits  8..15  mc_midTexCoord.s - the vertex's s, a signed byte in units of 4/32768
 *   bits 16..22  the octahedral y, as x
 *   bits 23..31  the block's ID index (PackBlockIds; 0: none)
 * </pre>
 * and the colour's alpha (byte 11; the visuals' wind marks otherwise, which Vulkan Anchor's terrain shader reads and the pack's does
 * not) holds mc_midTexCoord.t - t the same way. The mid point is the quad's four UVs' mean, as Iris gives it.
 */
public final class PackTerrainBits {
    /** The mid offsets' unit, in the vertex's 1/32768 UV steps. */
    public static final int MID_UNIT = 4;
    static final int OCT_STEPS = 63;

    private PackTerrainBits() {
    }

    /** The flags int of a vertex with these flags, normal (TerrainBufferBuilder's packed bytes) and ID index; mid offsets zero. */
    public static int flags(int flags, int packedNormal, int index) {
        int oct = octahedral(packedNormal);
        return flags | (oct & 0x7F) << 1 | (oct >>> 7) << 16 | index << 23;
    }

    /**
     * The 14-bit octahedral code of a normal given as three signed bytes (x, y, z from the low byte up, any length): x in bits 0..6
     * and y in 7..13, each round(c * 63) + 64; 0 for no normal (all zero).
     */
    static int octahedral(int packedNormal) {
        float x = (byte) packedNormal, y = (byte) (packedNormal >> 8), z = (byte) (packedNormal >> 16);
        float sum = Math.abs(x) + Math.abs(y) + Math.abs(z);
        if (sum == 0) return 0;
        float u = x / sum, v = y / sum;
        if (z < 0) {
            float fu = (1 - Math.abs(v)) * Math.copySign(1, u), fv = (1 - Math.abs(u)) * Math.copySign(1, v);
            u = fu;
            v = fv;
        }
        return (Math.round(u * OCT_STEPS) + 64) | (Math.round(v * OCT_STEPS) + 64) << 7;
    }

    /** A vertex's offset to the mid point of a UV whose four vertices sum to sum4, in MID_UNIT steps, clamped to a signed byte. */
    static int midOffset(int sum4, int uv) {
        int q = Math.round((sum4 - 4 * uv) / (4f * MID_UNIT));
        return Math.max(-127, Math.min(127, q));
    }

    /**
     * Writes the mid offsets of the quad whose last vertex (of four, each stride bytes) starts at last: s into the flags' bits 8..15,
     * t into the colour's alpha.
     */
    public static void midOffsets(long last, int stride) {
        long first = last - 3L * stride;
        int sumU = 0, sumV = 0;
        for (int i = 0; i < 4; i++) {
            long v = first + (long) i * stride;
            sumU += MemoryUtil.memGetShort(v + 12) & 0xFFFF;
            sumV += MemoryUtil.memGetShort(v + 14) & 0xFFFF;
        }
        for (int i = 0; i < 4; i++) {
            long v = first + (long) i * stride;
            MemoryUtil.memPutByte(v + 17, (byte) midOffset(sumU, MemoryUtil.memGetShort(v + 12) & 0xFFFF));
            MemoryUtil.memPutByte(v + 11, (byte) midOffset(sumV, MemoryUtil.memGetShort(v + 14) & 0xFFFF));
        }
    }
}
