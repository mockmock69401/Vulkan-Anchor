package net.vulkanmod.visuals.shaderpack;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What the runtime reads before it touches Vulkan: custom uniforms, pass order and, for a local Complementary, its settings. */
class PackRuntimeInputsTest {
    @Test
    void biomeCategoriesHaveIrisValues() {
        // packs compare biome_category with these numbers' names (Noble: CAT_DESERT, CAT_MESA, CAT_SAVANNA; Arc: CAT_SWAMP)
        assertEquals(19, PackUniforms.CATEGORIES.size());
        assertEquals(0, PackUniforms.CATEGORIES.indexOf("NONE"));
        assertEquals(3, PackUniforms.CATEGORIES.indexOf("JUNGLE"));
        assertEquals(4, PackUniforms.CATEGORIES.indexOf("MESA"));
        assertEquals(6, PackUniforms.CATEGORIES.indexOf("SAVANNA"));
        assertEquals(12, PackUniforms.CATEGORIES.indexOf("DESERT"));
        assertEquals(14, PackUniforms.CATEGORIES.indexOf("SWAMP"));
        assertEquals(18, PackUniforms.CATEGORIES.indexOf("UNDERGROUND"));
    }

    @Test
    void customUniformsEvaluate() {
        Map<String, String> props = new LinkedHashMap<>();
        props.put("uniform.float.framemod8", "frameCounter % 8");
        props.put("variable.float.difX", "cameraPosition.x - previousCameraPosition.x");
        props.put("uniform.float.moving", "if(abs(difX) > 0.0 && abs(difX) < 1.0, 1, 0)");
        props.put("uniform.float.eyeM", "smooth(4, eyeBrightness.y / 240.0, 5, 5)");
        props.put("uniform.vec3.v", "vec3(1, 2, sunAngle * 2)");
        props.put("uniform.bool.b", "!(rainStrength > 0.5) || false");
        List<String> notes = new ArrayList<>();
        PackExpressions e = PackExpressions.parse(props, notes);
        assertTrue(notes.isEmpty(), notes.toString());
        Map<String, double[]> values = new HashMap<>();
        values.put("frameCounter", new double[]{13});
        values.put("cameraPosition", new double[]{10.5, 64, 3});
        values.put("previousCameraPosition", new double[]{10.25, 64, 3});
        values.put("eyeBrightness", new double[]{0, 240});
        values.put("sunAngle", new double[]{0.25});
        values.put("rainStrength", new double[]{0.0});
        Map<String, double[]> out = e.evaluate(values::get, 1 / 60.0);
        assertEquals(5, out.get("framemod8")[0]);
        assertEquals(1, out.get("moving")[0]);
        assertEquals(1.0, out.get("eyeM")[0], 1e-9);
        assertEquals(0.5, out.get("v")[2], 1e-9);
        assertEquals(1, out.get("b")[0]);
        assertTrue(!out.containsKey("difX"), "variables are not uniforms");
    }

    @Test
    void customUniformsNamingUnknownBiomesAreNotCreated() {
        Map<String, String> props = new LinkedHashMap<>();
        props.put("uniform.float.inSwamp", "if(in(biome, BIOME_SWAMP), 1, 0)");
        props.put("uniform.float.inPaleGarden", "smooth(55, if(in(biome, BIOME_PALE_GARDEN), 1, 0), 15, 15)");
        props.put("uniform.float.fromPale", "inPaleGarden * 2");
        props.put("uniform.float.inDry", "if(in(biome_precipitation, PPT_NONE), 1, 0)");
        List<String> notes = new ArrayList<>();
        PackExpressions e = PackExpressions.parse(props, notes);
        assertTrue(notes.isEmpty(), notes.toString());
        // What PackUniforms gives in a swamp of a 1.20.1 registry (no Pale Garden there)
        Map<String, double[]> values = new HashMap<>();
        values.put("biome", new double[]{51});
        values.put("biome_precipitation", new double[]{1});
        values.put("BIOME_SWAMP", new double[]{51});
        values.put("PPT_NONE", new double[]{0});
        Map<String, double[]> out = e.evaluate(values::get, 1 / 60.0);
        assertEquals(1, out.get("inSwamp")[0]);
        assertEquals(0, out.get("inDry")[0]);
        assertTrue(!out.containsKey("inPaleGarden"), "BIOME_PALE_GARDEN is not a name in this game");
        assertTrue(!out.containsKey("fromPale"), "built from a uniform that was not created");
    }

    @Test
    void shadowCameraLooksAlongTheLight() {
        for (float skyAngle : new float[]{0.0f, 0.1f, 0.2f, 0.4f, 0.6f, 0.9f}) {
            for (float pathRotation : new float[]{0, 25, -40}) {
                double sunAngle = skyAngle < 0.75f ? skyAngle + 0.25f : skyAngle - 0.75f;
                // The sun's direction as vanilla draws it (and PackUniforms.celestial), the moon's opposite it at night
                org.joml.Vector3f sun = new org.joml.Matrix4f().rotateY((float) Math.toRadians(-90)).rotateZ((float) Math.toRadians(pathRotation))
                        .rotateX((float) Math.toRadians(skyAngle * 360)).transformDirection(new org.joml.Vector3f(0, 1, 0));
                if (sunAngle > 0.5) sun.negate();
                org.joml.Matrix4f view = PackUniforms.shadowView(skyAngle, sunAngle, pathRotation, 0, 0, 0, 0);
                org.joml.Vector3f toLight = view.transformDirection(new org.joml.Vector3f(sun));
                assertEquals(1, toLight.z, 1e-4, "skyAngle " + skyAngle + " rotation " + pathRotation + ": " + toLight);
            }
        }
        // Snapped to a 2-block grid: the map does not move while the camera stays in one cell
        org.joml.Matrix4f a = PackUniforms.shadowView(0.1f, 0.35, 0, 2, 10.2, 64.5, -3.9);
        org.joml.Matrix4f b = PackUniforms.shadowView(0.1f, 0.35, 0, 2, 11.7, 65.1, -2.2);
        org.joml.Vector3f world = new org.joml.Vector3f(20, 70, 5);
        org.joml.Vector3f pa = a.transformPosition(new org.joml.Vector3f(world).sub(10.2f, 64.5f, -3.9f));
        org.joml.Vector3f pb = b.transformPosition(new org.joml.Vector3f(world).sub(11.7f, 65.1f, -2.2f));
        assertEquals(0, pa.distance(pb), 1e-3);
    }

    @Test
    void blendSettingsReadAsFactors() {
        assertTrue(java.util.Arrays.equals(new int[]{org.lwjgl.vulkan.VK10.VK_BLEND_FACTOR_SRC_ALPHA, org.lwjgl.vulkan.VK10.VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA,
                org.lwjgl.vulkan.VK10.VK_BLEND_FACTOR_ONE, org.lwjgl.vulkan.VK10.VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA},
                PackVk.blendFactors("SRC_ALPHA ONE_MINUS_SRC_ALPHA ONE ONE_MINUS_SRC_ALPHA")));
        assertEquals(null, PackVk.blendFactors("off"));
        assertEquals(null, PackVk.blendFactors(null));
    }

    @Test
    void continuationBeforeElseGoesOnAfterTheBlock() throws Exception {
        String text = String.join("\r\n",
                "#ifdef BOES",
                "block.56=oak_leaves \\",
                "#else",
                "block.56=birch_leaves \\",
                "#endif",
                " palm_leaves \\",
                " pine_leaves",
                "",
                "    ## a comment",
                "block.57=a \\",
                "",
                "block.58=b");
        PackProperties off = PackProperties.parse(text, Map.of());
        assertEquals("birch_leaves palm_leaves pine_leaves", off.entries().get("block.56"));
        assertEquals("a", off.entries().get("block.57"));
        assertEquals("b", off.entries().get("block.58"));
        PackProperties on = PackProperties.parse(text, Map.of("BOES", ""));
        assertEquals("oak_leaves palm_leaves pine_leaves", on.entries().get("block.56"));
    }

    @Test
    void propertiesConditionsReadAsOptiFineDoes() throws Exception {
        String text = String.join("\n",
                "#if BLOOM_QUALITY 0.75",
                "size.a=0.75",
                "#elif BLOOM_QUALITY == 0.5",
                "size.a=0.5",
                "#elif BLOOM_QUALITY = 0.25",
                "size.a=0.25",
                "#endif",
                "#if defined(SHADOWS) && MC_VERSION >= 11300 // comment",
                "  #ifndef NOPE",
                "shadows=on",
                "  #endif",
                "#else",
                "shadows=off",
                "#endif");
        Map<String, String> macros = Map.of("BLOOM_QUALITY", "0.5", "SHADOWS", "", "MC_VERSION", "12001");
        PackProperties p = PackProperties.parse(text, macros);
        assertEquals("0.5", p.entries().get("size.a"));
        assertEquals("on", p.entries().get("shadows"));
        assertEquals("off", PackProperties.parse(text, Map.of("MC_VERSION", "12001")).entries().get("shadows"));
    }

    @Test
    void customUniformsReadMatrixElements() {
        Map<String, String> props = new LinkedHashMap<>();
        props.put("uniform.float.sunX", "m.0.0 * v.x + m.1.0 * v.y + m.2.0 * v.z");
        props.put("uniform.float.m31", "m.3.1");
        List<String> notes = new ArrayList<>();
        PackExpressions e = PackExpressions.parse(props, notes);
        assertTrue(notes.isEmpty(), notes.toString());
        double[] m = new double[16];
        for (int i = 0; i < 16; i++) m[i] = i; // column-major: column c, row r is c * 4 + r
        Map<String, double[]> values = Map.of("m", m, "v", new double[]{1, 2, 3});
        Map<String, double[]> out = e.evaluate(values::get, 1 / 60.0);
        assertEquals(0 * 1 + 4 * 2 + 8 * 3, out.get("sunX")[0]);
        assertEquals(13, out.get("m31")[0]);
    }

    @Test
    void booleanOptionsAreThoseAnyFileTests() {
        // BSL defines AO in lib/settings.glsl and tests it only in its programs: OptiFine and Iris still read it as an option
        ShaderPack pack = ShaderPack.of("p", Map.of(
                "lib/settings.glsl", "  #define AO\n//#define DOF\n  #define UNTESTED\n",
                "program/deferred1.glsl", "#ifdef AO\n#endif\n#ifndef DOF\n#endif\n"));
        Map<String, String> macros = PackOptions.scan(pack).macros(Map.of());
        assertEquals("", macros.get("AO"));
        assertFalse(macros.containsKey("DOF"));
        assertFalse(macros.containsKey("UNTESTED"));
    }

    @Test
    void cloudsProgramThatDiscardsEverythingHidesVanillaClouds() throws Exception {
        // BSL's gbuffers_clouds: vanilla's clouds only with CLOUDS 3, its own (drawn in deferred1) otherwise
        String fsh = "#version 120\n#define CLOUDS %d\nuniform sampler2D texture;\nvarying vec2 uv;\n"
                + "void main() {\n#if CLOUDS != 3\n    discard;\n#endif\n    gl_FragData[0] = texture2D(texture, uv);\n}\n";
        String vsh = "#version 120\nvarying vec2 uv;\nvoid main() { uv = gl_MultiTexCoord0.xy; gl_Position = ftransform(); }\n";
        for (int clouds : new int[]{2, 3}) {
            ShaderPack pack = ShaderPack.of("p", Map.of("world0/gbuffers_clouds.fsh", String.format(fsh, clouds),
                    "world0/gbuffers_clouds.vsh", vsh));
            List<PackPrograms.Files> enabled = PackPrograms.enabled(pack, "world0", PackProperties.parse("", Map.of()), Map.of());
            assertEquals(clouds != 3, PackPrograms.cloudsDiscarded(pack, enabled, PackPreprocessor.standardMacros()), "CLOUDS " + clouds);
        }
        assertFalse(PackPrograms.cloudsDiscarded(ShaderPack.of("p", Map.of()), List.of(), PackPreprocessor.standardMacros()));
    }

    @Test
    void programEnabledReadsExpressionsOfOptions() throws Exception {
        PackProperties p = PackProperties.parse(String.join("\n",
                "program.world0/deferred.enabled=AO",
                "program.world0/composite6.enabled=FXAA && !RETRO_FILTER",
                "program.world0/composite1.enabled=(LIGHT_SHAFT || DOF) && QUALITY > 1",
                "program.world0/composite2.enabled=MOTION_BLUR",
                "program.composite3.enabled=false"), Map.of());
        Map<String, String> macros = Map.of("AO", "", "FXAA", "", "LIGHT_SHAFT", "", "QUALITY", "2");
        assertTrue(p.programEnabled("world0", "deferred", macros));
        assertTrue(p.programEnabled("world0", "composite6", macros));
        assertTrue(p.programEnabled("world0", "composite1", macros));
        assertFalse(p.programEnabled("world0", "composite2", macros));
        assertFalse(p.programEnabled("world0", "composite3", macros));
        assertTrue(p.programEnabled("world0", "composite4", macros));
        assertFalse(p.programEnabled("world0", "composite6", Map.of("FXAA", "", "RETRO_FILTER", "")));
        assertFalse(p.programEnabled("world0", "composite1", Map.of("LIGHT_SHAFT", "", "QUALITY", "1")));
    }

    @Test
    void passOrderIsNumeric() {
        List<String> names = new ArrayList<>(List.of("final", "composite10", "composite", "deferred1", "prepare", "composite2"));
        names.sort(java.util.Comparator.comparingInt(PackPost::order));
        assertEquals(List.of("prepare", "deferred1", "composite", "composite2", "composite10", "final"), names);
    }

    @Test
    void complementaryPostProgramsLoad() throws Exception {
        Path path = Path.of("F:/minecraft/conquest-anchor/shaderpacks/ComplementaryReimagined_r5.9.3.zip");
        Assumptions.assumeTrue(Files.exists(path));
        ShaderPack pack = ShaderPack.open(path);
        Map<String, String> standard = PackPreprocessor.standardMacros();
        Map<String, String> macros = new LinkedHashMap<>(standard);
        macros.putAll(PackOptions.scan(pack).macros(Map.of()));
        PackProperties properties = PackProperties.parse(pack.read("shaders.properties").orElseThrow(), macros);
        List<String> notes = new ArrayList<>();
        PackExpressions custom = PackExpressions.parse(properties.entries(), notes);
        assertTrue(notes.isEmpty(), notes.toString());
        assertTrue(custom.definitions().size() > 20);
        Map<String, String> settings = new LinkedHashMap<>();
        List<String> post = new ArrayList<>();
        for (PackPrograms.Files f : PackPrograms.enabled(pack, "world0", properties, macros)) {
            if (PackPost.order(f.name()) == Integer.MAX_VALUE) continue;
            post.add(f.name());
            PackPrograms.translateWithSettings(pack, f, standard).settings().forEach(settings::putIfAbsent);
        }
        System.out.println("post programs " + post);
        System.out.println("settings " + settings);
        assertTrue(post.contains("final") && post.contains("composite1") && post.contains("deferred1"));
        assertTrue(properties.get("texture.noise") != null);
        assertEquals("off", properties.get("clouds"));
    }

    @Test
    void thePackListHasZipsAndFolders(@org.junit.jupiter.api.io.TempDir Path folder) throws Exception {
        Files.createDirectories(folder.resolve("MyPack/shaders"));
        Files.writeString(folder.resolve("b_pack.ZIP"), "");
        Files.writeString(folder.resolve("A_pack.zip"), "");
        Files.writeString(folder.resolve("A_pack.zip.txt"), "");
        Files.writeString(folder.resolve(".hidden.zip"), "");
        assertEquals(List.of("A_pack.zip", "b_pack.ZIP", "MyPack"), PackRuntime.listPacks(folder));
        assertEquals(List.of(), PackRuntime.listPacks(folder.resolve("missing")));
    }

    @Test
    void bufferSettingsInABlockCommentAreRead() throws Exception {
        // Photon keeps every buffer setting in a block comment of include/buffers.glsl, which OptiFine still reads: without
        // colortex12Clear = false its clouds' history was cleared each frame and the sky went black
        ShaderPack pack = ShaderPack.of("comment", Map.of(
                "final.fsh", """
                        #version 330
                        /*
                        const int colortex12Format = RGB16F;
                        const bool colortex12Clear = false;
                        const vec4 colortex3ClearColor = vec4(0.0, 0.5, 0.0, 1.0);
                        const bool colortex11MipmapEnabled = true;
                        */
                        out vec4 c;
                        void main() { c = vec4(1.0); }
                        """,
                "final.vsh", "#version 330\nvoid main() { gl_Position = vec4(0.0); }\n"));
        Map<String, String> standard = PackPreprocessor.standardMacros();
        PackPrograms.Files files = PackPrograms.enabled(pack, "", PackProperties.parse("", standard), standard).stream()
                .filter(f -> f.name().equals("final")).findFirst().orElseThrow();
        Map<String, String> settings = PackPrograms.translateWithSettings(pack, files, standard).settings();
        assertEquals("RGB16F", settings.get("colortex12Format"));
        assertEquals("false", settings.get("colortex12Clear"));
        // The preprocessor drops the spaces
        assertEquals("vec4(0.0,0.5,0.0,1.0)", settings.get("colortex3ClearColor"));
        assertEquals("true", settings.get("colortex11MipmapEnabled"));
    }

    @Test
    void complementaryTerrainProgramsDrawVulkanModTerrain() throws Exception {
        Path path = Path.of("F:/minecraft/conquest-anchor/shaderpacks/ComplementaryReimagined_r5.9.3.zip");
        Assumptions.assumeTrue(Files.exists(path));
        ShaderPack pack = ShaderPack.open(path);
        Map<String, String> standard = PackPreprocessor.standardMacros();
        Map<String, String> macros = new LinkedHashMap<>(standard);
        macros.putAll(PackOptions.scan(pack).macros(Map.of()));
        PackProperties properties = PackProperties.parse(pack.read("shaders.properties").orElseThrow(), macros);
        List<PackPrograms.Files> enabled = PackPrograms.enabled(pack, "world0", properties, macros);
        Files.createDirectories(Path.of("build/shaderpack-probe"));
        List<PackBlockIds.Rule> rules = PackBlockIds.parse(pack.read("block.properties").orElseThrow(), macros);
        assertTrue(rules.stream().anyMatch(r -> r.id() == 32000 && r.name().equals("water")));
        assertTrue(rules.stream().anyMatch(r -> r.id() == 10005 && r.name().equals("grass")));
        List<String> notes = new ArrayList<>();
        int[] ids = PackBlockIds.table(PackBlockIds.numbering(rules, notes));
        assertTrue(notes.isEmpty(), notes.toString());
        assertTrue(ids.length > 300 && ids.length <= PackBlockIds.MAX_IDS + 1, "ids " + ids.length);
        for (String name : List.of("shadow", "gbuffers_terrain", "gbuffers_water")) {
            PackPrograms.Files files = enabled.stream().filter(f -> f.name().equals(name)).findFirst().orElseThrow();
            PackPrograms.Translated t = PackPrograms.translateWithSettings(pack, files, standard);
            PackGlslTranslator.Program p = t.program();
            System.out.println(name + " attributes " + p.attributeTypes() + " targets " + java.util.Arrays.toString(p.renderTargets())
                    + " samplers " + p.opaques().stream().map(o -> o.name() + ":" + o.type()).toList() + " stages " + p.glsl().keySet());
            String vertex = PackTerrainGlsl.vertex(p.glsl().get(PackGlslTranslator.Stage.VERTEX), ids);
            assertTrue(vertex.contains(", 32000.0") && vertex.contains("vec4(hz_id,") && vertex.contains("vec4(hz_mid,"));
            String fragment = PackTerrainGlsl.fragment(p.glsl().get(PackGlslTranslator.Stage.FRAGMENT));
            assertTrue(vertex.contains("hz_terrainDecode();") && !vertex.matches("(?s).*\bin\s+vec4\s+mc_Entity\b.*"));
            assertTrue(fragment.contains("discard;"));
            Files.writeString(Path.of("build/shaderpack-probe/" + name + ".vsh.glsl"), vertex);
            Files.writeString(Path.of("build/shaderpack-probe/" + name + ".fsh.glsl"), fragment);
            org.lwjgl.system.MemoryUtil.memFree(PackPrograms.compile(name + ".vsh", vertex, PackGlslTranslator.Stage.VERTEX));
            org.lwjgl.system.MemoryUtil.memFree(PackPrograms.compile(name + ".fsh", fragment, PackGlslTranslator.Stage.FRAGMENT));
        }
    }

    /**
     * Vanilla puts the view bobbing in the level's projection (P T Rz Rx); packs read gbufferProjection as a plain perspective
     * (Complementary's ScreenToView takes its inverse's diagonal), so the bobbing moves into the model-view, as Iris does.
     */
    @Test
    void theBobbingMovesFromTheProjectionToTheModelView() {
        org.joml.Matrix4f plain = new org.joml.Matrix4f().setPerspective((float) Math.toRadians(70), 16f / 9f, 0.05f, 384f);
        org.joml.Matrix4f bob = new org.joml.Matrix4f().translate(0.031f, -0.052f, 0).rotateZ(0.021f).rotateX(0.034f);
        org.joml.Matrix4f level = new org.joml.Matrix4f(plain).mul(bob);
        org.joml.Matrix4f[] split = PackUniforms.withoutBobbing(level);
        float[] got = new float[16], want = new float[16];
        split[0].get(got);
        plain.get(want);
        for (int i = 0; i < 16; i++) assertEquals(want[i], got[i], 1e-4f * Math.max(1, Math.abs(want[i])), "projection " + i);
        split[1].get(got);
        bob.get(want);
        for (int i = 0; i < 16; i++) assertEquals(want[i], got[i], 1e-4f, "bobbing " + i);
        // Standing still there is none
        org.joml.Matrix4f[] still = PackUniforms.withoutBobbing(plain);
        still[1].get(got);
        new org.joml.Matrix4f().get(want);
        for (int i = 0; i < 16; i++) assertEquals(want[i], got[i], 1e-5f, "still " + i);
    }

    @Test
    void packsGetVanillasFiniteFarPlane() {
        // VulkanMod's level projection has an infinite far plane (GameRenderer.getDepthFar overwritten); a pack reconstructing the
        // sky (depth 1) divides by 1/far, which rounding then made negative (Noble's sky looked down, grey)
        org.joml.Matrix4f infinite = new org.joml.Matrix4f().setPerspective((float) Math.toRadians(70), 16f / 9f, 0.05f, Float.POSITIVE_INFINITY);
        org.joml.Matrix4f finite = PackUniforms.withFar(infinite, 1024f);
        org.joml.Matrix4f vanilla = new org.joml.Matrix4f().setPerspective((float) Math.toRadians(70), 16f / 9f, 0.05f, 1024f);
        float[] got = new float[16], want = new float[16];
        finite.get(got);
        vanilla.get(want);
        for (int i = 0; i < 16; i++) assertEquals(want[i], got[i], 1e-5f * Math.max(1, Math.abs(want[i])), "projection " + i);
        org.joml.Matrix4f inverse = new org.joml.Matrix4f(finite).invert();
        // screenToView's w at the far plane (ndc z 1): 1 / far, positive
        assertEquals(1 / 1024f, inverse.m23() + inverse.m33(), 2e-5f);
        // The game's depth (window, infinite far) times this is the pack's at the same distance
        float k = PackUniforms.depthScale(infinite, finite);
        for (float d : new float[]{0.5f, 3f, 40f, 300f}) {
            org.joml.Vector4f a = infinite.transform(new org.joml.Vector4f(0, 0, -d, 1)), b = finite.transform(new org.joml.Vector4f(0, 0, -d, 1));
            float game = (a.z / a.w + 1) / 2, pack = (b.z / b.w + 1) / 2;
            assertEquals(pack, game * k, 1e-6f, "depth at " + d);
        }
        // A finite projection is left as it is
        assertEquals(1f, PackUniforms.depthScale(vanilla, PackUniforms.withFar(vanilla, 1024f)), 1e-6f);
    }
}
