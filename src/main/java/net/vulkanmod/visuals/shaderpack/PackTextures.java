package net.vulkanmod.visuals.shaderpack;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.lwjgl.vulkan.VK10.*;

/**
 * A pack's custom textures (spec 6.5), read into texels ready to upload:
 * <ul>
 * <li>{@code texture.<stage>.<sampler>[.<digit>]=...} replaces what a sampler reads during a stage (gbuffers covers the shadow
 *     pass); the digit only keeps keys apart, so a 2D and a 3D texture can share a sampler name and the shader's sampler type
 *     picks one (Photon gives deferred's {@code depthtex0} a 3D LUT while its other programs read the depth there);</li>
 * <li>{@code customTexture.<name>=...} adds a sampler to every stage, and {@code texture.noise} is {@code noisetex}'s;</li>
 * <li>a value is a pack image (PNG, rows turned so row 0 is GL's bottom one), a {@code minecraft:} resource, or raw data:
 *     {@code <path> <TEXTURE_1D|2D|3D|RECTANGLE> <internalFormat> <sizes> <pixelFormat> <pixelType>}, tightly packed, GL's row
 *     order already.</li>
 * </ul>
 * Images filter nearest and repeat, raw data linear and clamped, unless a {@code <file>.mcmeta} says {@code blur}/{@code clamp}.
 * A buffer's old name ({@code gaux4}) becomes its colortex name. Three-channel formats, which Vulkan need not sample, get an
 * alpha of one.
 */
final class PackTextures {
    /** The stage of a {@code customTexture} or of the noise: every one. */
    static final String EVERY_STAGE = "*";
    private static final Set<String> STAGES = Set.of("gbuffers", "deferred", "composite", "prepare", "shadowcomp", "setup", "begin");
    private static final Pattern MCMETA = Pattern.compile("\"texture\"\\s*:\\s*\\{([^}]*)\\}");

    /**
     * Texels for one sampler of one stage; depth is 1 for a 2D texture. {@code game} is true for the live block atlas, which has no
     * texels here.
     */
    record Texture(String stage, String sampler, boolean is3D, int format, int width, int height, int depth, byte[] texels,
                   boolean linear, boolean clamp, boolean atlas) {
        @Override
        public String toString() {
            return stage + "." + sampler + (is3D ? " 3D " : " 2D ") + width + "x" + height + "x" + depth;
        }
    }

    private PackTextures() {
    }

    /**
     * Every custom texture of the properties. {@code game} reads a {@code minecraft:} resource (null where there is none); a
     * texture that cannot be read is left out with a note.
     */
    static List<Texture> load(ShaderPack pack, PackProperties properties, Function<String, byte[]> game, List<String> notes) {
        List<Texture> out = new ArrayList<>();
        // Arc gives the same 16 MB file to three stages: one read, one upload (PackPost keys images by texel array)
        Map<String, Texture> read = new java.util.HashMap<>();
        for (Map.Entry<String, String> e : properties.entries().entrySet()) {
            String key = e.getKey(), stage, sampler;
            if (key.equals("texture.noise")) {
                stage = EVERY_STAGE;
                sampler = "noisetex";
            } else if (key.startsWith("customTexture.")) {
                stage = EVERY_STAGE;
                sampler = key.substring("customTexture.".length());
            } else if (key.startsWith("texture.")) {
                String[] parts = key.split("\\.");
                if (parts.length < 3 || parts.length > 4 || !STAGES.contains(parts[1])) continue;
                if (parts.length == 4 && !parts[3].matches("\\d")) continue;
                stage = parts[1];
                sampler = parts[2];
            } else {
                continue;
            }
            int buffer = PackPost.bufferIndex(sampler);
            if (buffer >= 0) sampler = "colortex" + buffer;
            try {
                String value = e.getValue().strip();
                Texture t = read.get(value);
                if (t == null) read.put(value, t = read(pack, stage, sampler, value, game));
                out.add(new Texture(stage, sampler, t.is3D(), t.format(), t.width(), t.height(), t.depth(), t.texels(), t.linear(), t.clamp(), t.atlas()));
            } catch (IllegalArgumentException unreadable) {
                notes.add(key + ": " + unreadable.getMessage());
            }
        }
        return out;
    }

    private static Texture read(ShaderPack pack, String stage, String sampler, String value, Function<String, byte[]> game) {
        String[] words = value.split("\\s+");
        String path = words[0];
        if (path.startsWith("minecraft:")) {
            if (words.length > 1) throw new IllegalArgumentException("raw data from " + path + " is not read");
            if (path.equals("minecraft:textures/atlas/blocks.png")) {
                return new Texture(stage, sampler, false, VK_FORMAT_R8G8B8A8_UNORM, 0, 0, 1, null, false, false, true);
            }
            byte[] bytes = game.apply(path);
            if (bytes == null) throw new IllegalArgumentException("cannot read " + path);
            return png(stage, sampler, bytes, false, false);
        }
        String file = path.startsWith("/") ? path.substring(1) : path;
        byte[] bytes = pack.readBytes(file);
        if (bytes == null) throw new IllegalArgumentException("no file " + file);
        boolean[] filter = words.length > 1 ? new boolean[]{true, true} : new boolean[]{false, false};
        byte[] meta = pack.readBytes(file + ".mcmeta");
        if (meta != null) {
            Matcher m = MCMETA.matcher(new String(meta, StandardCharsets.UTF_8));
            if (m.find()) {
                Matcher blur = Pattern.compile("\"blur\"\\s*:\\s*(true|false)").matcher(m.group(1));
                Matcher clamp = Pattern.compile("\"clamp\"\\s*:\\s*(true|false)").matcher(m.group(1));
                if (blur.find()) filter[0] = blur.group(1).equals("true");
                if (clamp.find()) filter[1] = clamp.group(1).equals("true");
            }
        }
        return words.length > 1 ? raw(stage, sampler, bytes, words, filter[0], filter[1]) : png(stage, sampler, bytes, filter[0], filter[1]);
    }

    /** An image file as RGBA8, row 0 GL's bottom row. */
    static Texture png(String stage, String sampler, byte[] bytes, boolean linear, boolean clamp) {
        java.awt.image.BufferedImage image;
        try {
            image = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(bytes));
        } catch (java.io.IOException | RuntimeException e) {
            image = null;
        }
        if (image == null) throw new IllegalArgumentException("not an image");
        int w = image.getWidth(), h = image.getHeight();
        byte[] texels = new byte[w * h * 4];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int argb = image.getRGB(x, y);
                int at = ((h - 1 - y) * w + x) * 4;
                texels[at] = (byte) (argb >> 16);
                texels[at + 1] = (byte) (argb >> 8);
                texels[at + 2] = (byte) argb;
                texels[at + 3] = (byte) (argb >>> 24);
            }
        }
        return new Texture(stage, sampler, false, VK_FORMAT_R8G8B8A8_UNORM, w, h, 1, texels, linear, clamp, false);
    }

    /** The component encodings a texel may hold. */
    private enum Kind {
        UNORM8(1), SNORM8(1), UNORM16(2), SNORM16(2), UNORM32(4), SNORM32(4), F16(2), F32(4);
        final int bytes;

        Kind(int bytes) {
            this.bytes = bytes;
        }
    }

    /** A Vulkan format the internal format becomes: its component encoding and channel count (three become four). */
    private record Target(int format, Kind kind, int channels) {
    }

    private static Target target(String internal) {
        return switch (internal.toUpperCase(Locale.ROOT)) {
            case "R8" -> new Target(VK_FORMAT_R8_UNORM, Kind.UNORM8, 1);
            case "RG8" -> new Target(VK_FORMAT_R8G8_UNORM, Kind.UNORM8, 2);
            case "RGB8", "RGBA8" -> new Target(VK_FORMAT_R8G8B8A8_UNORM, Kind.UNORM8, 4);
            case "R8_SNORM" -> new Target(VK_FORMAT_R8_SNORM, Kind.SNORM8, 1);
            case "RG8_SNORM" -> new Target(VK_FORMAT_R8G8_SNORM, Kind.SNORM8, 2);
            case "RGB8_SNORM", "RGBA8_SNORM" -> new Target(VK_FORMAT_R8G8B8A8_SNORM, Kind.SNORM8, 4);
            case "R16" -> new Target(VK_FORMAT_R16_UNORM, Kind.UNORM16, 1);
            case "RG16" -> new Target(VK_FORMAT_R16G16_UNORM, Kind.UNORM16, 2);
            case "RGB16", "RGBA16" -> new Target(VK_FORMAT_R16G16B16A16_UNORM, Kind.UNORM16, 4);
            case "R16_SNORM" -> new Target(VK_FORMAT_R16_SNORM, Kind.SNORM16, 1);
            case "RG16_SNORM" -> new Target(VK_FORMAT_R16G16_SNORM, Kind.SNORM16, 2);
            case "RGB16_SNORM", "RGBA16_SNORM" -> new Target(VK_FORMAT_R16G16B16A16_SNORM, Kind.SNORM16, 4);
            case "R16F" -> new Target(VK_FORMAT_R16_SFLOAT, Kind.F16, 1);
            case "RG16F" -> new Target(VK_FORMAT_R16G16_SFLOAT, Kind.F16, 2);
            case "RGB16F", "RGBA16F" -> new Target(VK_FORMAT_R16G16B16A16_SFLOAT, Kind.F16, 4);
            case "R32F" -> new Target(VK_FORMAT_R32_SFLOAT, Kind.F32, 1);
            case "RG32F" -> new Target(VK_FORMAT_R32G32_SFLOAT, Kind.F32, 2);
            case "RGB32F", "RGBA32F" -> new Target(VK_FORMAT_R32G32B32A32_SFLOAT, Kind.F32, 4);
            default -> throw new IllegalArgumentException("internal format " + internal + " is not read");
        };
    }

    private static Kind source(String pixelType) {
        return switch (pixelType.toUpperCase(Locale.ROOT)) {
            case "UNSIGNED_BYTE" -> Kind.UNORM8;
            case "BYTE" -> Kind.SNORM8;
            case "UNSIGNED_SHORT" -> Kind.UNORM16;
            case "SHORT" -> Kind.SNORM16;
            case "UNSIGNED_INT" -> Kind.UNORM32;
            case "INT" -> Kind.SNORM32;
            case "HALF_FLOAT" -> Kind.F16;
            case "FLOAT" -> Kind.F32;
            default -> throw new IllegalArgumentException("pixel type " + pixelType + " is not read");
        };
    }

    /**
     * Raw data: {@code words} is the whole value. The data's channels go to the target's in order (BGR/BGRA swapped), missing
     * colour channels read 0 and a missing alpha 1; components of another encoding are converted as GL would (integers
     * normalised).
     */
    static Texture raw(String stage, String sampler, byte[] data, String[] words, boolean linear, boolean clamp) {
        if (words.length < 5) throw new IllegalArgumentException("raw texture needs a type, a format, sizes, a pixel format and type");
        String type = words[1].toUpperCase(Locale.ROOT);
        int dims = switch (type) {
            case "TEXTURE_1D" -> 1;
            case "TEXTURE_2D", "TEXTURE_RECTANGLE" -> 2;
            case "TEXTURE_3D" -> 3;
            default -> throw new IllegalArgumentException("texture type " + words[1] + " is not read");
        };
        if (words.length != 3 + dims + 2) throw new IllegalArgumentException(type + " needs " + dims + " sizes");
        Target target = target(words[2]);
        int[] size = {1, 1, 1};
        for (int i = 0; i < dims; i++) {
            try {
                size[i] = Integer.parseInt(words[3 + i]);
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("size " + words[3 + i] + " is not a number");
            }
            if (size[i] < 1) throw new IllegalArgumentException("size " + size[i]);
        }
        String pixelFormat = words[3 + dims].toUpperCase(Locale.ROOT).replace("_INTEGER", "");
        int channels = switch (pixelFormat) {
            case "RED" -> 1;
            case "RG" -> 2;
            case "RGB", "BGR" -> 3;
            case "RGBA", "BGRA" -> 4;
            default -> throw new IllegalArgumentException("pixel format " + words[3 + dims] + " is not read");
        };
        boolean swap = pixelFormat.startsWith("BGR");
        Kind from = source(words[4 + dims]);
        long texelCount = (long) size[0] * size[1] * size[2];
        long need = texelCount * channels * from.bytes;
        if (data.length < need) throw new IllegalArgumentException(words[0] + " holds " + data.length + " bytes, " + need + " needed");
        if (texelCount * target.channels * target.kind.bytes > Integer.MAX_VALUE) throw new IllegalArgumentException("too large");

        byte[] out;
        if (from == target.kind && channels == target.channels && !swap) {
            out = java.util.Arrays.copyOf(data, (int) need);
        } else {
            out = new byte[(int) (texelCount * target.channels * target.kind.bytes)];
            ByteBuffer in = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
            ByteBuffer o = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN);
            int[] order = swap ? new int[]{2, 1, 0, 3} : new int[]{0, 1, 2, 3};
            for (long t = 0; t < texelCount; t++) {
                int base = (int) (t * channels * from.bytes);
                for (int c = 0; c < target.channels; c++) {
                    int at = (int) ((t * target.channels + c) * target.kind.bytes);
                    int src = order[c];
                    if (src >= channels) {
                        write(o, at, target.kind, c == 3 ? 1.0 : 0.0);
                    } else if (from == target.kind) {
                        for (int b = 0; b < from.bytes; b++) out[at + b] = data[base + src * from.bytes + b];
                    } else {
                        write(o, at, target.kind, read(in, base + src * from.bytes, from));
                    }
                }
            }
        }
        return new Texture(stage, sampler, dims == 3, target.format, size[0], size[1], size[2], out, linear, clamp, false);
    }

    private static double read(ByteBuffer b, int at, Kind kind) {
        return switch (kind) {
            case UNORM8 -> (b.get(at) & 0xFF) / 255.0;
            case SNORM8 -> Math.max(-1, b.get(at) / 127.0);
            case UNORM16 -> (b.getShort(at) & 0xFFFF) / 65535.0;
            case SNORM16 -> Math.max(-1, b.getShort(at) / 32767.0);
            case UNORM32 -> (b.getInt(at) & 0xFFFFFFFFL) / 4294967295.0;
            case SNORM32 -> Math.max(-1, b.getInt(at) / 2147483647.0);
            case F16 -> halfToFloat(b.getShort(at));
            case F32 -> b.getFloat(at);
        };
    }

    private static void write(ByteBuffer b, int at, Kind kind, double v) {
        switch (kind) {
            case UNORM8 -> b.put(at, (byte) Math.round(Math.min(1, Math.max(0, v)) * 255));
            case SNORM8 -> b.put(at, (byte) Math.round(Math.min(1, Math.max(-1, v)) * 127));
            case UNORM16 -> b.putShort(at, (short) Math.round(Math.min(1, Math.max(0, v)) * 65535));
            case SNORM16 -> b.putShort(at, (short) Math.round(Math.min(1, Math.max(-1, v)) * 32767));
            case F16 -> b.putShort(at, floatToHalf((float) v));
            case F32 -> b.putFloat(at, (float) v);
            default -> throw new IllegalArgumentException("no texture holds " + kind);
        }
    }

    static float halfToFloat(short h) {
        int bits = h & 0xFFFF, sign = (bits & 0x8000) << 16, exp = (bits >> 10) & 0x1F, mant = bits & 0x3FF;
        if (exp == 0) return (sign != 0 ? -1 : 1) * mant * 0x1p-24f;
        if (exp == 31) return Float.intBitsToFloat(sign | 0x7F800000 | mant << 13);
        return Float.intBitsToFloat(sign | (exp + 112) << 23 | mant << 13);
    }

    static short floatToHalf(float f) {
        int bits = Float.floatToIntBits(f), sign = (bits >>> 16) & 0x8000, exp = ((bits >>> 23) & 0xFF) - 112, mant = bits & 0x7FFFFF;
        if (((bits >>> 23) & 0xFF) == 0xFF) return (short) (sign | 0x7C00 | (mant != 0 ? 0x200 : 0));
        if (exp >= 31) return (short) (sign | 0x7C00);
        if (exp <= 0) {
            if (exp < -10) return (short) sign;
            mant |= 0x800000;
            int shift = 14 - exp;
            int half = mant >> shift;
            if (((mant >> (shift - 1)) & 1) != 0) half++;
            return (short) (sign | half);
        }
        int half = sign | exp << 10 | mant >> 13;
        if ((mant & 0x1000) != 0) half++;
        return (short) half;
    }
}
