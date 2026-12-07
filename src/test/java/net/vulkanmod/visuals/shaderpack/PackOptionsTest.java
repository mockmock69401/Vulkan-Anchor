package net.vulkanmod.visuals.shaderpack;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A pack's options as its settings page and its loader use them: declarations rewritten, the option file, the screens and profiles. */
class PackOptionsTest {
    private static final String SETTINGS = """
            #define SHADOW_QUALITY 2 // [1 2 3 4]
            #define BLOOM
            //#define DOF
            const float sunPathRotation = -40.0; // [-60.0 -40.0 -20.0 0.0]
            #ifdef BLOOM
            #endif
            #ifdef DOF
            #endif
            #define NOT_AN_OPTION
            """;

    private static ShaderPack pack(Map<String, String> extra) {
        Map<String, String> files = new LinkedHashMap<>();
        files.put("lib/settings.glsl", SETTINGS);
        files.putAll(extra);
        return ShaderPack.of("test", files);
    }

    @Test
    void scanFindsValuesBooleansAndConstants() {
        PackOptions o = PackOptions.scan(pack(Map.of()));
        assertEquals(List.of("SHADOW_QUALITY", "BLOOM", "DOF", "sunPathRotation"), List.copyOf(o.all().keySet()),
                "a #define no #ifdef tests is not an option");
        assertEquals("true", o.all().get("BLOOM").defaultValue());
        assertEquals("false", o.all().get("DOF").defaultValue());
        assertTrue(o.all().get("sunPathRotation").constant());
        assertFalse(o.macros(Map.of()).containsKey("sunPathRotation"), "a constant is never a macro");
    }

    @Test
    void applyToRewritesTheDeclarations() {
        PackOptions o = PackOptions.scan(pack(Map.of()));
        String out = o.applyTo(SETTINGS, Map.of("SHADOW_QUALITY", "4", "BLOOM", "false", "DOF", "true", "sunPathRotation", "-20.0"));
        assertTrue(out.contains("#define SHADOW_QUALITY 4 // [1 2 3 4]"), out);
        assertTrue(out.contains("//#define BLOOM"), out);
        assertTrue(out.lines().anyMatch(l -> l.equals("#define DOF")), out);
        assertTrue(out.contains("const float sunPathRotation = -20.0; // [-60.0 -40.0 -20.0 0.0]"), out);
        assertTrue(out.contains("\n#define NOT_AN_OPTION"), "lines declaring no option stay");
        assertSame(SETTINGS, o.applyTo(SETTINGS, Map.of("SHADOW_QUALITY", "2", "BLOOM", "true")), "nothing to change: the same text");
    }

    @Test
    void withOptionsAppliesToEveryShaderFile() {
        ShaderPack p = pack(Map.of("composite.fsh", "#define BLOOM\n#ifdef BLOOM\n#endif\n", "lang/en_us.lang", "#define BLOOM"));
        PackOptions o = PackOptions.scan(p);
        ShaderPack changed = p.withOptions(o, Map.of("BLOOM", "false"));
        assertTrue(changed.read("composite.fsh").orElseThrow().startsWith("//#define BLOOM"));
        assertEquals("#define BLOOM", changed.read("lang/en_us.lang").orElseThrow(), "only shader files change");
        assertSame(p, p.withOptions(o, Map.of()));
    }

    @Test
    void optionFileKeepsOnlyChangedValues(@TempDir Path dir) throws Exception {
        PackOptions o = PackOptions.scan(pack(Map.of()));
        Path file = PackOptionFile.of(dir, "Some Pack.zip");
        assertEquals(dir.resolve("Some Pack.zip.txt"), file);
        assertTrue(PackOptionFile.read(file).isEmpty(), "no file: no values");
        Map<String, String> values = new LinkedHashMap<>();
        values.put("SHADOW_QUALITY", "2");
        values.put("BLOOM", "false");
        values.put("GONE", "1");
        PackOptionFile.write(file, o, values);
        assertEquals(Map.of("BLOOM", "false", "GONE", "1"), PackOptionFile.read(file), "defaults are left out, unknown names kept");
        PackOptionFile.write(file, o, Map.of("BLOOM", "true"));
        assertFalse(Files.exists(file), "nothing changed: no file");
    }

    @Test
    void screensProfilesAndLang() throws Exception {
        String properties = """
                screen=<profile> <empty> SHADOW_QUALITY [EFFECTS]
                screen.EFFECTS=BLOOM [MORE]
                screen.MORE=*
                screen.columns=2
                sliders=SHADOW_QUALITY sunPathRotation
                profile.LOW=SHADOW_QUALITY=1 !BLOOM
                profile.HIGH=profile.LOW SHADOW_QUALITY:4 BLOOM
                """;
        ShaderPack p = pack(Map.of(
                "shaders.properties", properties,
                "lang/en_US.lang", "option.BLOOM=§6Bloom\noption.BLOOM.comment=Glow around bright things\nvalue.SHADOW_QUALITY.1=Low\n"
                        + "suffix.sunPathRotation=°\nscreen.EFFECTS=Effects\nprofile.LOW=Fast\n",
                "lang/ko_kr.lang", "option.BLOOM=블룸\n"));
        PackOptions o = PackOptions.scan(p);
        PackScreens s = PackScreens.read(p, o, PackProperties.parse(p.read("shaders.properties").orElseThrow(), o.macros(Map.of())), "ko_kr");

        assertEquals(List.of(new PackScreens.Item(PackScreens.Kind.PROFILE, ""), new PackScreens.Item(PackScreens.Kind.OPTION, "SHADOW_QUALITY"),
                new PackScreens.Item(PackScreens.Kind.SCREEN, "EFFECTS")), s.screen(PackScreens.MAIN));
        assertEquals(List.of("DOF", "sunPathRotation"), s.screen("MORE").stream().map(PackScreens.Item::name).toList(),
                "* stands for the options no screen names");
        assertTrue(s.slider("SHADOW_QUALITY"));

        assertEquals(Map.of("SHADOW_QUALITY", "1", "BLOOM", "false"), s.profiles().get("LOW"));
        assertEquals(Map.of("SHADOW_QUALITY", "4", "BLOOM", "true"), s.profiles().get("HIGH"), "a profile's own values win over those it takes in");
        assertEquals("LOW", s.profileOf(Map.of("SHADOW_QUALITY", "1", "BLOOM", "false")));
        assertNull(s.profileOf(Map.of("SHADOW_QUALITY", "3")));

        assertEquals("블룸", s.optionName("BLOOM"), "the player's language over English");
        assertEquals("Glow around bright things", s.optionComment("BLOOM"), "English where the language has none, any case of the file name");
        assertEquals("Low", s.valueName("SHADOW_QUALITY", "1"));
        assertEquals("-20.0°", s.valueName("sunPathRotation", "-20.0"));
        assertEquals("Effects", s.screenName("EFFECTS"));
        assertEquals("MORE", s.screenName("MORE"));
        assertEquals("Fast", s.profileName("LOW"));
        assertEquals("high", s.profileName("HIGH"));
    }

    @Test
    void withoutScreensTheMainScreenHoldsEveryOption() throws Exception {
        ShaderPack p = pack(Map.of());
        PackOptions o = PackOptions.scan(p);
        PackScreens s = PackScreens.read(p, o, PackProperties.empty(), "en_us");
        assertEquals(List.of("SHADOW_QUALITY", "BLOOM", "DOF", "sunPathRotation"), s.screen(PackScreens.MAIN).stream().map(PackScreens.Item::name).toList());
        assertTrue(s.profiles().isEmpty());
    }
}
