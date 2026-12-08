package net.vulkanmod.visuals.shaderpack;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A pack written the way old packs are (GLSL 120, compatibility built-ins, directive comments) loads into Vulkan SPIR-V. */
class PackGlslTranslatorTest {
    private static final Map<String, String> FILES = Map.of(
            "shaders.properties", """
                    #if SHADOWS == 0
                    program.world0/composite1.enabled=false
                    #endif
                    """,
            "lib/settings.glsl", """
                    #define SHADOWS 0 // [0 1 2] Shadow quality
                    #define BLOOM // Bloom on
                    #ifdef BLOOM
                    #endif
                    uniform sampler2D texture;
                    uniform float viewWidth, viewHeight;
                    uniform vec3 sunPosition;
                    uniform bool isEyeInWater = false;
                    """,
            "world0/gbuffers_terrain.vsh", """
                    #version 120
                    #include "/lib/settings.glsl"
                    attribute vec4 mc_Entity;
                    varying vec2 texcoord;
                    varying vec4 glcolor;
                    varying float blockId;
                    void main() {
                        gl_Position = ftransform();
                        texcoord = (gl_TextureMatrix[0] * gl_MultiTexCoord0).xy;
                        glcolor = gl_Color;
                        blockId = mc_Entity.x + sunPosition.x * 0.0;
                    }
                    """,
            "world0/gbuffers_terrain.fsh", """
                    #version 120
                    #include "/lib/settings.glsl"
                    varying vec2 texcoord;
                    varying vec4 glcolor;
                    varying float blockId;
                    vec3 sunVec = normalize(sunPosition);
                    float tanh(float x) { return x; }
                    void main() {
                        vec4 albedo = texture2D(texture, texcoord) * glcolor;
                        /* DRAWBUFFERS:02 */
                        gl_FragData[0] = albedo;
                        gl_FragData[1] = vec4(tanh(blockId), sunVec);
                    }
                    """,
            "world0/composite1.fsh", """
                    #version 130
                    void main() { gl_FragColor = vec4(1.0); }
                    """,
            "world0/final.vsh", """
                    #version 130
                    out vec2 uv;
                    void main() { gl_Position = ftransform(); uv = gl_MultiTexCoord0.xy; }
                    """,
            "world0/final.fsh", """
                    #version 130
                    #include "../lib/settings.glsl"
                    uniform sampler2D colortex0;
                    in vec2 uv;
                    void main() { gl_FragColor = texture2D(colortex0, uv) * (isEyeInWater ? 0.5 : 1.0) * viewWidth / viewHeight; }
                    """);

    @Test
    void oldStylePackCompiles() throws Exception {
        ShaderPack pack = ShaderPack.of("test", FILES);
        Map<String, String> macros = PackPreprocessor.standardMacros();
        PackOptions options = PackOptions.scan(pack);
        assertEquals("0", options.all().get("SHADOWS").defaultValue());
        assertEquals("true", options.all().get("BLOOM").defaultValue());
        macros.putAll(options.macros(Map.of()));
        PackProperties properties = PackProperties.parse(pack.read("shaders.properties").orElseThrow(), macros);

        String folder = pack.dimensionFolder("minecraft:overworld");
        assertEquals("world0", folder);
        var programs = PackPrograms.enabled(pack, folder, properties, macros);
        assertEquals(java.util.List.of("final", "gbuffers_terrain"), programs.stream().map(PackPrograms.Files::name).toList(),
                "composite1 is off while SHADOWS is 0");

        for (PackPrograms.Files files : programs) {
            PackPrograms.Compiled c = PackPrograms.load(pack, files, PackPreprocessor.standardMacros());
            c.spirv().values().forEach(org.lwjgl.system.MemoryUtil::memFree);
            if (files.name().equals("gbuffers_terrain")) {
                assertArrayEquals(new int[]{0, 2}, c.program().renderTargets());
                assertEquals(6, c.program().attributes().get("mc_Entity"));
                assertEquals("vec4", c.program().attributeTypes().get("mc_Entity"));
                assertTrue(c.program().opaques().stream().anyMatch(o -> o.name().equals("hz_texture")));
                String frag = c.program().glsl().get(PackGlslTranslator.Stage.FRAGMENT);
                assertFalse(frag.contains("gl_FragData"));
                assertTrue(frag.contains("hz_fn_tanh"));
                // std140 offsets over the program: matrices first, then the pack's uniforms
                var offsets = new java.util.HashMap<String, Integer>();
                c.program().uniforms().forEach(u -> offsets.put(u.name(), u.offset()));
                assertEquals(0, offsets.get("hz_TextureMatrix") % 16);
                assertEquals(0, offsets.get("sunPosition") % 16);
            }
        }
    }

    /** A fragment stage that reads gl_FragDepth without writing it (Noble's gbuffers_water) still compiles: it starts as the fragment's depth. */
    @Test
    void readingGlFragDepthCompiles() throws Exception {
        ShaderPack pack = ShaderPack.of("depth", Map.of(
                "gbuffers_water.vsh", """
                        #version 120
                        void main() { gl_Position = ftransform(); }
                        """,
                "gbuffers_water.fsh", """
                        #version 120
                        float shade(float depth) { return depth * 0.5; }
                        void main() { gl_FragData[0] = vec4(shade(gl_FragDepth)); }
                        """));
        Map<String, String> macros = PackPreprocessor.standardMacros();
        String folder = pack.dimensionFolder("minecraft:overworld");
        PackPrograms.Files files = PackPrograms.enabled(pack, folder, PackProperties.parse("", macros), macros).stream()
                .filter(f -> f.name().equals("gbuffers_water")).findFirst().orElseThrow();
        PackPrograms.Compiled c = PackPrograms.load(pack, files, PackPreprocessor.standardMacros());
        c.spirv().values().forEach(org.lwjgl.system.MemoryUtil::memFree);
        String frag = c.program().glsl().get(PackGlslTranslator.Stage.FRAGMENT);
        assertTrue(frag.contains("gl_FragDepth = gl_FragCoord.z;"), frag);
        // And the terrain draw's alpha-test wrapper keeps it
        org.lwjgl.system.MemoryUtil.memFree(PackPrograms.compile("depth.fsh", PackTerrainGlsl.fragment(frag), PackGlslTranslator.Stage.FRAGMENT));
    }
}
