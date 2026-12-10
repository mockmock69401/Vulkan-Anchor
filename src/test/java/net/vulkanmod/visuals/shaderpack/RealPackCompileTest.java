package net.vulkanmod.visuals.shaderpack;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Every program of the local packs named in {@code VULKANANCHOR_TESTPACKS} or {@code vulkananchor.testpacks} (a ';'-separated list; by default the
 * Complementary pack of the test instance) translates and compiles to Vulkan SPIR-V in each dimension. Skipped where no
 * pack is on this machine: packs are not ours to commit. The translated text of each failure is written under
 * build/shaderpack-probe for reading.
 */
class RealPackCompileTest {
    static final String PACKS = System.getenv().getOrDefault("VULKANANCHOR_TESTPACKS", System.getProperty("vulkananchor.testpacks",
            "F:/minecraft/conquest-anchor/shaderpacks/ComplementaryReimagined_r5.9.3.zip"));

    @Test
    void everyProgramCompiles() throws Exception {
        List<Path> packs = new ArrayList<>();
        for (String p : PACKS.split(";")) if (Files.exists(Path.of(p))) packs.add(Path.of(p));
        Assumptions.assumeFalse(packs.isEmpty(), "no local pack in " + PACKS);
        Path probe = Path.of("build/shaderpack-probe");
        Files.createDirectories(probe);
        List<String> failures = Collections.synchronizedList(new ArrayList<>());
        int total = 0;
        for (Path packPath : packs) {
            ShaderPack pack = ShaderPack.open(packPath);
            java.util.Map<String, String> macros = PackPreprocessor.standardMacros();
            macros.putAll(PackOptions.scan(pack).macros(java.util.Map.of()));
            PackProperties properties = PackProperties.parse(pack.read("shaders.properties").orElse(""), macros);
            for (String dim : List.of("minecraft:overworld", "minecraft:the_nether", "minecraft:the_end")) {
                String folder = pack.dimensionFolder(dim);
                List<PackPrograms.Files> programs = PackPrograms.enabled(pack, folder, properties, macros);
                total += programs.size();
                programs.parallelStream().forEach(files -> {
                    String label = pack.name() + " " + folder + "/" + files.name();
                    PackGlslTranslator.Program translated = null;
                    try {
                        translated = PackPrograms.translate(pack, files, PackPreprocessor.standardMacros());
                        for (var e : translated.glsl().entrySet()) {
                            var spirv = PackPrograms.compile(files.name() + "." + e.getKey().extension, e.getValue(), e.getKey());
                            org.lwjgl.system.MemoryUtil.memFree(spirv);
                        }
                    } catch (Exception ex) {
                        String msg = ex.getMessage() == null ? ex.toString() : ex.getMessage();
                        failures.add(label + ": " + msg.lines().limit(4).reduce((a, b) -> a + " | " + b).orElse(""));
                        if (translated != null) {
                            for (var e : translated.glsl().entrySet()) {
                                try {
                                    Files.writeString(probe.resolve((folder.isEmpty() ? "base" : folder) + "_" + files.name() + "." + e.getKey().extension), e.getValue());
                                } catch (java.io.IOException ignored) {
                                }
                            }
                        }
                    }
                });
            }
        }
        Collections.sort(failures);
        Files.write(probe.resolve("failures.txt"), failures);
        System.out.println("programs=" + total + " failures=" + failures.size());
        failures.stream().limit(60).forEach(System.out::println);
        assertTrue(failures.isEmpty(), failures.size() + " of " + total + " programs failed; see build/shaderpack-probe/failures.txt");
    }

    /** The local packs the entity test reads by default: one of each family this machine has. */
    static final String ENTITY_PACKS = System.getenv().getOrDefault("VULKANANCHOR_TESTPACKS", String.join(";",
            "F:/minecraft/conquest-anchor/shaderpacks/ComplementaryReimagined_r5.9.3.zip",
            "F:/minecraft/maptest-sodium/shaderpacks/BSL_v8.4.zip",
            "F:/minecraft/maptest-sodium/shaderpacks/photon_v1.4.zip",
            "F:/minecraft/nightfall-anchor/shaderpacks/MakeUp-UltraFast-9.4c.zip",
            "F:/minecraft/maptest-sodium/shaderpacks/Solas-Shader-V3.9.zip"));

    /**
     * The programs that draw the captured entities (gbuffers_entities, gbuffers_block or their fallbacks, and shadow), the hand
     * (gbuffers_hand) and PackSky's sky (gbuffers_skybasic, gbuffers_skytextured) compile with their vertex stage reading vertices
     * in vanilla's entity layout.
     */
    @Test
    void entityProgramsCompileOverCapturedEntities() throws Exception {
        List<Path> packs = new ArrayList<>();
        for (String p : ENTITY_PACKS.split(";")) if (Files.exists(Path.of(p))) packs.add(Path.of(p));
        Assumptions.assumeFalse(packs.isEmpty(), "no local pack in " + ENTITY_PACKS);
        List<String> failures = new ArrayList<>();
        int compiled = 0, withEntityColor = 0;
        for (Path packPath : packs) {
            ShaderPack pack = ShaderPack.open(packPath);
            java.util.Map<String, String> macros = PackPreprocessor.standardMacros();
            macros.putAll(PackOptions.scan(pack).macros(java.util.Map.of()));
            PackProperties properties = PackProperties.parse(pack.read("shaders.properties").orElse(""), macros);
            List<PackPrograms.Files> programs = PackPrograms.enabled(pack, pack.dimensionFolder("minecraft:overworld"), properties, macros);
            for (String[] chain : new String[][]{{"gbuffers_entities", "gbuffers_textured_lit", "gbuffers_textured", "gbuffers_basic"},
                    {"gbuffers_block", "gbuffers_terrain", "gbuffers_textured_lit"}, {"shadow"},
                    {"gbuffers_hand", "gbuffers_textured_lit", "gbuffers_textured", "gbuffers_basic"},
                    {"gbuffers_skybasic", "gbuffers_basic"}, {"gbuffers_skytextured", "gbuffers_textured", "gbuffers_basic"}}) {
                PackPrograms.Files files = null;
                for (String name : chain) {
                    files = programs.stream().filter(f -> f.name().equals(name)).findFirst().orElse(null);
                    if (files != null) break;
                }
                if (files == null) continue;
                String label = pack.name() + " " + files.name();
                try {
                    PackGlslTranslator.Program p = PackPrograms.translate(pack, files, PackPreprocessor.standardMacros());
                    if (p.glsl().containsKey(PackGlslTranslator.Stage.GEOMETRY)) continue;
                    int entityColor = files.name().equals("shadow") ? -1 : PackTerrainGlsl.entityColorLocation(p);
                    if (entityColor >= 0) withEntityColor++;
                    String vertex = PackTerrainGlsl.entityVertex(p.glsl().get(PackGlslTranslator.Stage.VERTEX), entityColor);
                    assertTrue(vertex.contains("hz_entityDecode();"), label);
                    org.lwjgl.system.MemoryUtil.memFree(PackPrograms.compile(files.name() + ".entity.vsh", vertex, PackGlslTranslator.Stage.VERTEX));
                    String fragment = PackTerrainGlsl.entityFragment(p.glsl().get(PackGlslTranslator.Stage.FRAGMENT), entityColor);
                    org.lwjgl.system.MemoryUtil.memFree(PackPrograms.compile(files.name() + ".entity.fsh", fragment, PackGlslTranslator.Stage.FRAGMENT));
                    compiled++;
                } catch (Exception ex) {
                    String msg = ex.getMessage() == null ? ex.toString() : ex.getMessage();
                    failures.add(label + ": " + msg.lines().limit(4).reduce((a, b) -> a + " | " + b).orElse(""));
                }
            }
        }
        System.out.println("entity programs compiled=" + compiled + " with entityColor=" + withEntityColor + " failures=" + failures);
        assertTrue(failures.isEmpty(), failures.toString());
        assertTrue(compiled > 0);
    }

    /**
     * 2026-12-10: the packs' Distant Horizons programs (dh_terrain, dh_water, dh_shadow: Noble's and Bliss's), with Iris's DH macros and
     * dhMaterialId declared, compile with their vertex stage reading DH's LOD vertices (PackTerrainGlsl.dhVertex).
     */
    @Test
    void dhProgramsCompileOverLodVertices() throws Exception {
        List<Path> packs = new ArrayList<>();
        for (String p : (ENTITY_PACKS + ";F:/minecraft/nightfall-anchor/shaderpacks/ComplementaryReimagined_r5.7.1.zip"
                + ";F:/minecraft/ref-oculus/shaderpacks/Noble_v1.9.9.zip;F:/minecraft/maptest-sodium/shaderpacks/Bliss_v2.1.2_(Chocapic13_Shaders_edit).zip").split(";")) {
            if (Files.exists(Path.of(p))) packs.add(Path.of(p));
        }
        Assumptions.assumeFalse(packs.isEmpty(), "no local pack in " + ENTITY_PACKS);
        List<String> failures = new ArrayList<>();
        int compiled = 0, shadows = 0;
        for (Path packPath : packs) {
            ShaderPack pack = ShaderPack.open(packPath);
            java.util.Map<String, String> standard = PackPreprocessor.standardMacros();
            standard.putAll(PackPreprocessor.distantHorizonsMacros());
            java.util.Map<String, String> macros = new java.util.LinkedHashMap<>(standard);
            macros.putAll(PackOptions.scan(pack).macros(java.util.Map.of()));
            PackProperties properties = PackProperties.parse(pack.read("shaders.properties").orElse(""), macros);
            for (PackPrograms.Files files : PackPrograms.dhPrograms(pack, pack.dimensionFolder("minecraft:overworld"), properties, macros)) {
                String label = pack.name() + " " + files.name();
                try {
                    PackGlslTranslator.Program p = PackPrograms.translateWithSettings(pack, files, standard).program();
                    String vertex = PackTerrainGlsl.dhVertex(p.glsl().get(PackGlslTranslator.Stage.VERTEX));
                    assertTrue(vertex.contains("hz_dhDecode();"), label);
                    org.lwjgl.system.MemoryUtil.memFree(PackPrograms.compile(files.name() + ".dh.vsh", vertex, PackGlslTranslator.Stage.VERTEX));
                    String fragment = PackTerrainGlsl.fragment(p.glsl().get(PackGlslTranslator.Stage.FRAGMENT));
                    org.lwjgl.system.MemoryUtil.memFree(PackPrograms.compile(files.name() + ".fsh", fragment, PackGlslTranslator.Stage.FRAGMENT));
                    compiled++;
                    if (files.name().equals("dh_shadow")) shadows++;
                } catch (Exception ex) {
                    String msg = ex.getMessage() == null ? ex.toString() : ex.getMessage();
                    failures.add(label + ": " + msg.lines().limit(6).reduce((a, b) -> a + " | " + b).orElse(""));
                }
            }
        }
        System.out.println("DH programs compiled=" + compiled + " (" + shadows + " dh_shadow) failures=" + failures);
        assertTrue(failures.isEmpty(), failures.toString());
        assertTrue(compiled > 0);
    }
}
