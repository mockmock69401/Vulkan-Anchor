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
}
