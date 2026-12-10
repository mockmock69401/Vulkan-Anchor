package net.vulkanmod.visuals.shaderpack;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 2026-12-10 (Noble's DH_TEXTURES): DH fragment stages calling Iris's dh_hasTexture get stubs (PackPrograms.withDhTextureStubs). */
class DhTextureStubsTest {
    @Test
    void stubsGoAfterTheVersionAndExtensionLines() {
        String in = "#version 460 core\n#extension GL_ARB_x : enable\n\nvoid main() { if (dh_hasTexture()) gl_FragColor = dh_sampleTexture(); }\n";
        String out = PackPrograms.withDhTextureStubs(in);
        assertTrue(out.startsWith("#version 460 core\n#extension GL_ARB_x : enable\n\nbool dh_hasTexture() { return false; }\n"), out);
        assertTrue(out.contains("vec4 dh_sampleTexture() { return vec4(1.0); }\nvoid main()"), out);
    }

    @Test
    void aStageThatDoesNotCallThemIsLeftAlone() {
        String in = "#version 460 core\nvoid main() {}\n";
        assertEquals(in, PackPrograms.withDhTextureStubs(in));
    }

    @Test
    void aStageThatDefinesThemIsLeftAlone() {
        String in = "#version 460 core\nbool dh_hasTexture() { return true; }\nvoid main() { dh_hasTexture(); }\n";
        assertEquals(in, PackPrograms.withDhTextureStubs(in));
    }
}
