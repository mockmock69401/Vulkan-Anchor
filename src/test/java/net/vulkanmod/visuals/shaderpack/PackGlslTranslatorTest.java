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
    void extensionKeywordsAreNotRenamed() {
        String plain = "#version 120\nvarying float writeonly;\n";
        assertTrue(PackGlslTranslator.renameReserved(plain, 120).contains("hz_writeonly"));
        String ext = "#version 120\n#extension GL_ARB_shader_image_load_store : enable\nlayout(r16ui) uniform writeonly uimage3D voxel_img;\n";
        assertTrue(PackGlslTranslator.renameReserved(ext, 120).contains("uniform writeonly uimage3D"));
    }

    @Test
    void imagesNothingReadsAreDropped() throws Exception {
        String csh = """
                #version 450 core
                layout (local_size_x = 1) in;
                layout(r32ui) uniform restrict readonly uimage2D imgSceneLights;
                layout(r32ui) uniform uimage2D imgUsed;
                uint unused() { return imageLoad(imgSceneLights, ivec2(0)).r; }
                void main() { imageStore(imgUsed, ivec2(0), uvec4(1u)); }
                """;
        PackGlslTranslator.Program p = PackGlslTranslator.translate("begin_a.csh", Map.of(PackGlslTranslator.Stage.COMPUTE, csh));
        assertEquals(1, p.opaques().size());
        assertEquals("imgUsed", p.opaques().get(0).name());
    }

    @Test
    void geometryStageMovesDepthAtEachEmittedVertex() throws Exception {
        // Arc's shadow program: the vertex stage hands a view position on, the geometry stage projects it
        String vsh = """
                #version 430 compatibility
                out vec3 vPos;
                void main() { vPos = gl_Vertex.xyz; gl_Position = gl_ModelViewMatrix * gl_Vertex; }
                """;
        String gsh = """
                #version 430 compatibility
                layout(triangles) in;
                layout(triangle_strip, max_vertices = 3) out;
                in vec3 vPos[3];
                out vec3 gPos;
                uniform mat4 shadowProjection;
                void main() {
                    for (int v = 0; v < 3; v++) { gPos = vPos[v]; gl_Position = shadowProjection * gl_in[v].gl_Position; EmitVertex(); }
                    EndPrimitive();
                }
                """;
        String fsh = """
                #version 430 compatibility
                in vec3 gPos;
                void main() { gl_FragData[0] = vec4(gPos, 1.0); }
                """;
        PackGlslTranslator.Program p = PackGlslTranslator.translate("shadow", Map.of(PackGlslTranslator.Stage.VERTEX, vsh,
                PackGlslTranslator.Stage.GEOMETRY, gsh, PackGlslTranslator.Stage.FRAGMENT, fsh));
        String v = p.glsl().get(PackGlslTranslator.Stage.VERTEX), g = p.glsl().get(PackGlslTranslator.Stage.GEOMETRY);
        assertFalse(v.contains("gl_Position.z = (gl_Position.z + gl_Position.w) * 0.5"), v);
        assertTrue(g.contains("hz_EmitVertex();") && g.contains("void hz_EmitVertex()"), g);
        for (var e : p.glsl().entrySet()) org.lwjgl.system.MemoryUtil.memFree(PackPrograms.compile("shadow." + e.getKey().extension, e.getValue(), e.getKey()));
    }

    @Test
    void gbuffersGeometryStageCarriesEntityColor() throws Exception {
        // A gbuffers program with a geometry stage between its vertex and fragment ones, reading entityColor in the fragment stage
        String vsh = """
                #version 430 compatibility
                out vec2 vUv;
                out vec4 vColor;
                void main() { vUv = gl_MultiTexCoord0.xy; vColor = gl_Color; gl_Position = ftransform(); }
                """;
        String gsh = """
                #version 430 compatibility
                layout(triangles) in;
                layout(triangle_strip, max_vertices = 3) out;
                in vec2 vUv[3];
                in vec4 vColor[3];
                out vec2 uv;
                out vec4 color;
                void main() {
                    for (int v = 0; v < 3; v++) { uv = vUv[v]; color = vColor[v]; gl_Position = gl_in[v].gl_Position; EmitVertex(); }
                    EndPrimitive();
                }
                """;
        String fsh = """
                #version 430 compatibility
                uniform sampler2D gtexture;
                uniform vec4 entityColor;
                in vec2 uv;
                in vec4 color;
                void main() { vec4 c = texture(gtexture, uv) * color; gl_FragData[0] = vec4(mix(c.rgb, entityColor.rgb, entityColor.a), c.a); }
                """;
        PackGlslTranslator.Program p = PackGlslTranslator.translate("gbuffers_entities", Map.of(PackGlslTranslator.Stage.VERTEX, vsh,
                PackGlslTranslator.Stage.GEOMETRY, gsh, PackGlslTranslator.Stage.FRAGMENT, fsh));
        int location = PackTerrainGlsl.entityColorLocation(p);
        assertTrue(location >= 2, "past the vertex and geometry outputs: " + location);
        String v = PackTerrainGlsl.entityVertex(p.glsl().get(PackGlslTranslator.Stage.VERTEX), location);
        String g = PackTerrainGlsl.entityGeometry(p.glsl().get(PackGlslTranslator.Stage.GEOMETRY), location);
        String f = PackTerrainGlsl.entityFragment(p.glsl().get(PackGlslTranslator.Stage.FRAGMENT), location);
        assertTrue(g.contains("layout(location = " + location + ") flat in vec4 hz_entityColorG[];")
                && g.contains("layout(location = " + location + ") flat out vec4 hz_entityColorV;"), g);
        assertTrue(g.contains("hz_entityColorV = hz_entityColorG[0];\n    gl_Position.z"), "set before each emitted vertex: " + g);
        org.lwjgl.system.MemoryUtil.memFree(PackPrograms.compile("e.vsh", v, PackGlslTranslator.Stage.VERTEX));
        org.lwjgl.system.MemoryUtil.memFree(PackPrograms.compile("e.gsh", g, PackGlslTranslator.Stage.GEOMETRY));
        org.lwjgl.system.MemoryUtil.memFree(PackPrograms.compile("e.fsh", f, PackGlslTranslator.Stage.FRAGMENT));
        // The terrain's stages
        org.lwjgl.system.MemoryUtil.memFree(PackPrograms.compile("t.vsh", PackTerrainGlsl.vertex(p.glsl().get(PackGlslTranslator.Stage.VERTEX), new int[]{0}),
                PackGlslTranslator.Stage.VERTEX));
        org.lwjgl.system.MemoryUtil.memFree(PackPrograms.compile("t.gsh", PackTerrainGlsl.geometry(p.glsl().get(PackGlslTranslator.Stage.GEOMETRY)),
                PackGlslTranslator.Stage.GEOMETRY));
        org.lwjgl.system.MemoryUtil.memFree(PackPrograms.compile("t.fsh", PackTerrainGlsl.fragment(p.glsl().get(PackGlslTranslator.Stage.FRAGMENT)),
                PackGlslTranslator.Stage.FRAGMENT));
    }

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

    /** A function nothing calls is dropped before compiling, with what only it called: Arc keeps one that reads an undeclared name. */
    @Test
    void uncalledFunctionsAreDropped() throws Exception {
        ShaderPack pack = ShaderPack.of("dead", Map.of(
                "composite.vsh", "#version 330 compatibility\nout vec2 uv;\nvoid main() { gl_Position = ftransform(); uv = gl_MultiTexCoord0.xy; }\n",
                "composite.fsh", """
                        #version 330 compatibility
                        in vec2 uv;
                        float helper(float x);
                        float helper(float x) { return x * lightPos.x; }
                        float broken(vec3 p) { return helper(length(p)); }
                        float used(float x) { return x * 2.0; }
                        void main() { gl_FragData[0] = vec4(used(uv.x)); }
                        """));
        Map<String, String> macros = PackPreprocessor.standardMacros();
        String folder = pack.dimensionFolder("minecraft:overworld");
        PackPrograms.Files files = PackPrograms.enabled(pack, folder, PackProperties.parse("", macros), macros).stream()
                .filter(f -> f.name().equals("composite")).findFirst().orElseThrow();
        PackPrograms.Compiled c = PackPrograms.load(pack, files, PackPreprocessor.standardMacros());
        c.spirv().values().forEach(org.lwjgl.system.MemoryUtil::memFree);
        String frag = c.program().glsl().get(PackGlslTranslator.Stage.FRAGMENT);
        assertTrue(frag.contains("used(") && !frag.contains("broken") && !frag.contains("helper"), frag);
    }

    /**
     * Iris's storage blocks move to set 2 at their binding (the uniform block holds set 0 binding 0), and a custom image and its
     * sampler bind in set 1: a setup compute program writing both and a composite reading them compile.
     */
    @Test
    void storageBlocksAndCustomImagesCompile() throws Exception {
        String common = """
                layout(std430, binding = 0) buffer environmentData { vec4 skyColour; float exposure; };
                layout(std430, binding = 3) restrict buffer lights { uint count; uint ids[]; } lightList;
                """;
        ShaderPack pack = ShaderPack.of("storage", Map.of(
                "setup.csh", "#version 430\nlayout(local_size_x = 8, local_size_y = 8) in;\nconst ivec3 workGroups = ivec3(4, 4, 1);\n" + common + """
                        layout(rgba16f) uniform image2D skyViewLUT;
                        void main() {
                            imageStore(skyViewLUT, ivec2(gl_GlobalInvocationID.xy), vec4(1.0));
                            exposure = 1.0;
                            atomicAdd(lightList.count, 1u);
                        }
                        """,
                "composite.vsh", "#version 330 compatibility\nout vec2 uv;\nvoid main() { gl_Position = ftransform(); uv = gl_MultiTexCoord0.xy; }\n",
                "composite.fsh", "#version 430 compatibility\nin vec2 uv;\nuniform sampler2D skyViewLUTTex;\n" + common + """
                        void main() { gl_FragData[0] = texture(skyViewLUTTex, uv) * exposure + skyColour; }
                        """));
        Map<String, String> macros = PackPreprocessor.standardMacros();
        String folder = pack.dimensionFolder("minecraft:overworld");
        PackProperties properties = PackProperties.parse("image.skyViewLUT = skyViewLUTTex RGBA RGBA16F HALF_FLOAT false false 200 200\n"
                + "bufferObject.0 = 32\nbufferObject.3 = 4096\n", macros);
        for (PackPrograms.Files files : PackPrograms.enabled(pack, folder, properties, macros)) {
            PackPrograms.Compiled c = PackPrograms.load(pack, files, PackPreprocessor.standardMacros());
            c.spirv().values().forEach(org.lwjgl.system.MemoryUtil::memFree);
            PackGlslTranslator.Program p = c.program();
            assertEquals(java.util.List.of(0, 3), java.util.Arrays.stream(p.buffers()).boxed().toList(), files.name());
            for (String glsl : p.glsl().values()) {
                if (glsl.contains("environmentData")) assertTrue(glsl.contains("layout(std430, binding = 0, set = 2)"), glsl);
                if (glsl.contains("lights {")) assertTrue(glsl.contains("layout(std430, binding = 3, set = 2)"), glsl);
            }
            assertEquals(null, PackPost.unsupported(p, n -> properties.get("image." + n) != null), files.name());
        }
        assertEquals("debug is a image2D", PackPost.unsupported(new PackGlslTranslator.Program("composite", Map.of(
                PackGlslTranslator.Stage.VERTEX, "", PackGlslTranslator.Stage.FRAGMENT, ""), java.util.List.of(),
                java.util.List.of(new PackGlslTranslator.Opaque("debug", "image2D", 0)), new int[0], Map.of(), Map.of(), java.util.List.of())));
    }
}
