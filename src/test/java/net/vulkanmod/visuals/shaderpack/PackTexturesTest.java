package net.vulkanmod.visuals.shaderpack;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.vulkan.VK10.*;

/** Custom textures (spec 6.5): which sampler of which stage each key replaces, and raw data turned into Vulkan texels. */
class PackTexturesTest {
    private static PackTextures.Texture only(List<PackTextures.Texture> all, String stage, String sampler) {
        PackTextures.Texture found = null;
        for (PackTextures.Texture t : all) {
            if (t.stage().equals(stage) && t.sampler().equals(sampler)) {
                assertTrue(found == null, "two textures for " + stage + "." + sampler);
                found = t;
            }
        }
        assertNotNull(found, stage + "." + sampler + " in " + all);
        return found;
    }

    private static List<PackTextures.Texture> load(Map<String, byte[]> files, String properties) throws Exception {
        Map<String, String> text = new HashMap<>();
        files.forEach((k, v) -> text.put(k, new String(v, java.nio.charset.StandardCharsets.ISO_8859_1)));
        ShaderPack pack = ShaderPack.of("p", text);
        List<String> notes = new ArrayList<>();
        List<PackTextures.Texture> out = PackTextures.load(pack, PackProperties.parse(properties, Map.of()), path -> null, notes);
        assertTrue(notes.isEmpty(), notes.toString());
        return out;
    }

    @Test
    void keysNameTheStageAndTheSampler() throws Exception {
        byte[] r8 = {1, 2, 3, 4, 5, 6, 7, 8};
        List<PackTextures.Texture> all = load(Map.of("a.dat", r8, "b.dat", r8), String.join("\n",
                "texture.deferred.colortex6.1=a.dat TEXTURE_3D R8 2 2 2 RED UNSIGNED_BYTE",
                "texture.deferred.depthtex0=b.dat TEXTURE_3D R8 2 2 2 RED UNSIGNED_BYTE",
                "texture.gbuffers.gaux4=a.dat TEXTURE_2D R8 4 2 RED UNSIGNED_BYTE",
                "customTexture.cloudNoise=b.dat TEXTURE_3D R8 2 2 2 RED UNSIGNED_BYTE"));
        assertEquals(4, all.size());
        PackTextures.Texture worley = only(all, "deferred", "colortex6");
        assertTrue(worley.is3D());
        assertEquals(VK_FORMAT_R8_UNORM, worley.format());
        assertArrayEquals(r8, worley.texels());
        // raw data: linear and clamped unless a .mcmeta says otherwise
        assertTrue(worley.linear());
        assertTrue(worley.clamp());
        // a buffer's old name is its colortex name
        PackTextures.Texture gaux4 = only(all, "gbuffers", "colortex7");
        assertFalse(gaux4.is3D());
        assertEquals(4, gaux4.width());
        assertEquals(2, gaux4.height());
        only(all, PackTextures.EVERY_STAGE, "cloudNoise");
        only(all, "deferred", "depthtex0");
    }

    @Test
    void mcmetaSetsFiltering() throws Exception {
        byte[] r8 = {1, 2, 3, 4};
        List<PackTextures.Texture> all = load(Map.of("n.dat", r8,
                        "n.dat.mcmeta", "{\n\t\"texture\": {\n\t\t\"blur\": false,\n\t\t\"clamp\": false\n\t}\n}".getBytes()),
                "texture.composite.colortex0=n.dat TEXTURE_2D R8 2 2 RED UNSIGNED_BYTE");
        PackTextures.Texture t = only(all, "composite", "colortex0");
        assertFalse(t.linear());
        assertFalse(t.clamp());
    }

    @Test
    void threeChannelDataGetsAnAlphaOfOne() {
        // Photon's scattering LUT: RGB16F from RGB HALF_FLOAT, a format Vulkan need not sample; it becomes RGBA16F
        byte[] rgb = {0x00, 0x38, 0x00, 0x3C, 0x00, 0x40}; // 0.5, 1, 2
        PackTextures.Texture t = PackTextures.raw("s", "c", rgb, "s.dat TEXTURE_3D RGB16F 1 1 1 RGB HALF_FLOAT".split(" "), true, true);
        assertEquals(VK_FORMAT_R16G16B16A16_SFLOAT, t.format());
        assertArrayEquals(new byte[]{0x00, 0x38, 0x00, 0x3C, 0x00, 0x40, 0x00, 0x3C}, t.texels());

        PackTextures.Texture bytes = PackTextures.raw("s", "c", new byte[]{10, 20, 30}, "s.dat TEXTURE_2D RGB8 1 1 BGR UNSIGNED_BYTE".split(" "), true, true);
        assertEquals(VK_FORMAT_R8G8B8A8_UNORM, bytes.format());
        assertArrayEquals(new byte[]{30, 20, 10, (byte) 255}, bytes.texels());
    }

    @Test
    void dataOfAnotherTypeIsConverted() {
        byte[] floats = java.nio.ByteBuffer.allocate(8).order(java.nio.ByteOrder.LITTLE_ENDIAN).putFloat(0.5f).putFloat(-2f).array();
        PackTextures.Texture t = PackTextures.raw("s", "c", floats, "f.dat TEXTURE_2D R16F 2 1 RED FLOAT".split(" "), true, true);
        assertEquals(VK_FORMAT_R16_SFLOAT, t.format());
        assertArrayEquals(new byte[]{0x00, 0x38, 0x00, (byte) 0xC0}, t.texels());

        PackTextures.Texture u = PackTextures.raw("s", "c", new byte[]{(byte) 255, 0}, "u.dat TEXTURE_2D R16F 2 1 RED UNSIGNED_BYTE".split(" "), true, true);
        assertArrayEquals(new byte[]{0x00, 0x3C, 0x00, 0x00}, u.texels());
    }

    @Test
    void shortDataIsRefused() {
        try {
            PackTextures.raw("s", "c", new byte[3], "a.dat TEXTURE_2D R8 2 2 RED UNSIGNED_BYTE".split(" "), true, true);
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("4"), expected.getMessage());
            return;
        }
        throw new AssertionError("3 bytes for 2x2 R8 were taken");
    }

    @Test
    void realPacksTexturesLoad() throws Exception {
        for (String zip : new String[]{"F:/minecraft/conquest-anchor/shaderpacks/photon_v1.4.zip", "F:/minecraft/ref-oculus/shaderpacks/Arc_v0.15.2.zip",
                "F:/minecraft/ref-oculus/shaderpacks/Noble_v1.9.9.zip", "F:/minecraft/conquest-anchor/shaderpacks/ComplementaryReimagined_r5.9.3.zip"}) {
            Path path = Path.of(zip);
            if (!Files.exists(path)) continue;
            ShaderPack pack = ShaderPack.open(path);
            Map<String, String> macros = new java.util.LinkedHashMap<>(PackPreprocessor.standardMacros());
            macros.putAll(PackOptions.scan(pack).macros(Map.of()));
            PackProperties properties = PackProperties.parse(pack.read("shaders.properties").orElse(""), macros);
            List<String> notes = new ArrayList<>();
            List<PackTextures.Texture> all = PackTextures.load(pack, properties, p -> null, notes);
            // minecraft: paths need the game (the test passes none)
            notes.removeIf(n -> n.contains("minecraft:"));
            assertTrue(notes.isEmpty(), zip + ": " + notes);
            assertFalse(all.isEmpty(), zip);
            for (PackTextures.Texture t : all) {
                System.out.println(pack.name() + " " + t.stage() + "." + t.sampler() + " " + (t.is3D() ? "3D " : "2D ") + t.width() + "x" + t.height() + "x" + t.depth()
                        + " format " + t.format() + (t.linear() ? " linear" : " nearest") + (t.clamp() ? " clamp" : " repeat"));
            }
        }
        Assumptions.assumeTrue(Files.exists(Path.of("F:/minecraft/conquest-anchor/shaderpacks/photon_v1.4.zip")));
    }

    @Test
    void bufferSizesAreFractionsOrPixels() {
        // Photon: size.buffer.colortex9 = 0.25 0.25 (clouds at a quarter), colortex4 = 192 108 (the sky map)
        assertEquals(640, PackPost.sized(new String[]{"0.25", "0.25"}, 0, 2560));
        assertEquals(353, PackPost.sized(new String[]{"0.25", "0.25"}, 1, 1415));
        assertEquals(192, PackPost.sized(new String[]{"192", "108"}, 0, 2560));
        assertEquals(108, PackPost.sized(new String[]{"192", "108"}, 1, 1415));
        assertEquals(2560, PackPost.sized(new String[]{"1.0", "1.0"}, 0, 2560));
        assertEquals(2560, PackPost.sized(null, 0, 2560));
    }

    @Test
    void integerBuffersReadThroughIntegerSamplers() {
        // Arc: colortex0Format = RGBA32UI read as usampler2D; Noble: colortex1 the same
        assertEquals(VK_FORMAT_R32G32B32A32_UINT, PackVk.format("RGBA32UI"));
        assertEquals(PackVk.UINT, PackVk.numeric(PackVk.format("RGBA32UI")));
        assertEquals(PackVk.SINT, PackVk.numeric(PackVk.format("RG16I")));
        assertEquals(PackVk.FLOAT, PackVk.numeric(PackVk.format("RGBA16F")));
        assertEquals(PackVk.UINT, PackVk.numeric("usampler2D"));
        assertEquals(PackVk.SINT, PackVk.numeric("isampler2D"));
        assertEquals(PackVk.FLOAT, PackVk.numeric("sampler2DShadow"));
        assertTrue(PackPost.sampledType("usampler2D"));
        assertTrue(PackPost.sampledType("isampler2D"));
        assertFalse(PackPost.sampledType("image2D"));
    }
}
