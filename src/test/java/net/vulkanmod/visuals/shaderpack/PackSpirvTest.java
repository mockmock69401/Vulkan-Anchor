package net.vulkanmod.visuals.shaderpack;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Values a pack reads without writing come out zero (Arc's water emission), and the module stays valid. */
class PackSpirvTest {
    @Test
    void undefinedReadsAreZero() throws Exception {
        String fsh = """
                #version 450
                struct Material { vec3 albedo; float emission; };
                layout(location = 0) in vec3 colour;
                layout(location = 1) flat in int index;
                layout(location = 0) out vec4 outColour;
                void main() {
                    Material m;
                    m.albedo = colour;
                    float table[8];
                    table[0] = 1.0;
                    outColour = vec4(m.albedo * m.emission * 20000.0 + table[index], 1.0);
                }
                """;
        ByteBuffer spirv = PackPrograms.compile("undefined.fsh", fsh, PackGlslTranslator.Stage.FRAGMENT);
        int[] words = new int[spirv.remaining() / 4];
        spirv.order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(words);
        org.lwjgl.system.MemoryUtil.memFree(spirv);
        int undef = 0, nulls = 0, uninitialized = 0;
        for (int i = 5; i < words.length; i += words[i] >>> 16) {
            int op = words[i] & 0xffff;
            if (op == 1) undef++;
            if (op == 46) nulls++;
            if (op == 59 && words[i] >>> 16 == 4 && words[i + 3] == 7) uninitialized++;
        }
        assertEquals(0, undef, "OpUndef left");
        assertEquals(0, uninitialized, "function variables without an initializer left");
        assertTrue(nulls > 0, "no null constant made");
        assertEquals(words, PackSpirv.zeroUndefined(words), "a module with nothing undefined is returned as it is");
        validate(words);
    }

    /** spirv-val over the words, where the Vulkan SDK's is on this machine. */
    static void validate(int[] words) throws Exception {
        String sdk = System.getenv("VULKAN_SDK");
        Path val = sdk == null ? null : Path.of(sdk, "Bin", "spirv-val.exe");
        if (val == null || !Files.exists(val)) return;
        Path file = Files.createTempFile("pack", ".spv");
        try {
            ByteBuffer b = ByteBuffer.allocate(words.length * 4).order(ByteOrder.LITTLE_ENDIAN);
            b.asIntBuffer().put(words);
            Files.write(file, b.array());
            Process p = new ProcessBuilder(val.toString(), "--target-env", "vulkan1.2", file.toString()).redirectErrorStream(true).start();
            String out = new String(p.getInputStream().readAllBytes());
            assertEquals(0, p.waitFor(), out);
        } finally {
            Files.deleteIfExists(file);
        }
    }
}
