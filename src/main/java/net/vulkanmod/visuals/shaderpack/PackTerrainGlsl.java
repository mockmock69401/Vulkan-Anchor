package net.vulkanmod.visuals.shaderpack;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A translated program made to draw VulkanMod's compiled terrain (the shadow pass). VulkanMod keeps terrain in its 20-byte
 * compressed vertex: short4 position (xyz in 1/2048 blocks from the section's corner, w the packed light), ubyte4 colour (alpha
 * holds the visuals' wind marks), ushort2 uv0 in 1/32768, short2 flags. The section's block offset inside its chunk area is the
 * instance index; the area's origin + 4 - the camera comes in a push constant, as VulkanMod's own terrain.vsh has it.
 * <p>
 * Every vertex input of the translated stage becomes a plain global, filled from the decoded vertex before the pack's main runs:
 * positions are camera-relative (chunkOffset is zero), so gl_ModelViewMatrix is the shadow view alone. Inputs VulkanMod has no
 * data for get OptiFine's defaults: mc_Entity is -1 (not in block.properties), but water's quads (TerrainBufferBuilder's water
 * flag) get the ID the pack's block.properties gives water. The normal is the quad's, which TerrainBufferBuilder
 * keeps in the flags' upper bytes (up where it has none: liquids).
 * <p>
 * The fragment stage discards what the layer's alpha cutout would (OptiFine's fixed alpha test in the shadow pass): the push
 * constant's w, 0 for the solid layer.
 */
final class PackTerrainGlsl {
    /** The push constant both stages read: the area offset (xyz) and the layer's alpha cutout (w). */
    static final int PUSH_BYTES = 16;
    private static final String PUSH = "layout(push_constant) uniform HzTerrainPush { vec4 hz_terrainArea; };\n";
    private static final Pattern INPUT = Pattern.compile(
            "^[ \\t]*(?:layout\\s*\\([^)]*\\)\\s*)?(?:\\w+\\s+)*?in\\s+(?:(?:highp|mediump|lowp)\\s+)?(\\w+)\\s+(\\w+)\\s*(\\[[^\\]]*\\])?\\s*;[ \\t]*$",
            Pattern.MULTILINE);
    private static final String WRAPPER = "void main() {\n    hz_main();";
    private static final Pattern MAIN = Pattern.compile("\\bvoid\\s+main\\s*\\(\\s*(?:void)?\\s*\\)");
    private static final Pattern OUTPUT_0 = Pattern.compile("layout\\s*\\(\\s*location\\s*=\\s*0\\s*\\)\\s*out\\s+vec4\\s+(\\w+)\\s*;");

    private PackTerrainGlsl() {
    }

    /** As {@link #vertex(String, int)} for a pack that gives water no ID. */
    static String vertex(String glsl) throws PackPreprocessor.PackException {
        return vertex(glsl, -1);
    }

    /** The translated vertex stage reading VulkanMod's compressed terrain at locations 0 to 3; waterId is water's mc_Entity. */
    static String vertex(String glsl, int waterId) throws PackPreprocessor.PackException {
        int wrapper = glsl.lastIndexOf(WRAPPER);
        if (wrapper < 0) throw new PackPreprocessor.PackException("the vertex stage has no translated main");
        Map<String, String> inputs = new LinkedHashMap<>();
        StringBuilder out = new StringBuilder();
        Matcher m = INPUT.matcher(glsl.substring(0, wrapper));
        int last = 0;
        while (m.find()) {
            out.append(glsl, last, m.start());
            String type = m.group(1), name = m.group(2), array = m.group(3);
            out.append(type).append(' ').append(name).append(array == null ? "" : array).append(';');
            if (array == null) inputs.put(name, type);
            last = m.end();
        }
        out.append(glsl, last, wrapper);
        out.append("""
                layout(location = 0) in ivec4 hz_raw_Position;
                layout(location = 1) in vec4 hz_raw_Color;
                layout(location = 2) in uvec2 hz_raw_UV0;
                layout(location = 3) in ivec2 hz_raw_Flags;
                """).append(PUSH);
        out.append("void hz_terrainDecode() {\n");
        out.append("    ivec3 hz_section = bitfieldExtract(ivec3(gl_InstanceIndex) >> ivec3(0, 16, 8), 0, 8);\n");
        out.append("    vec3 hz_pos = fma(vec3(hz_raw_Position.xyz), vec3(1.0 / 2048.0), hz_terrainArea.xyz + vec3(hz_section));\n");
        out.append("    uint hz_light = uint(hz_raw_Position.w) & 0xFFFFu;\n");
        out.append("    vec2 hz_lm = vec2(float(hz_light & 0xFFu), float(hz_light >> 8u));\n");
        out.append("    vec2 hz_uv = vec2(hz_raw_UV0) * (1.0 / 32768.0);\n");
        out.append("    vec3 hz_n = vec3(bitfieldExtract(hz_raw_Flags.x, 8, 8), bitfieldExtract(hz_raw_Flags.y, 0, 8), bitfieldExtract(hz_raw_Flags.y, 8, 8));\n");
        out.append("    hz_n = dot(hz_n, hz_n) > 0.0 ? normalize(hz_n) : vec3(0.0, 1.0, 0.0);\n");
        for (Map.Entry<String, String> e : inputs.entrySet()) {
            String value = switch (e.getKey()) {
                case "hz_in_Position", "vaPosition" -> "vec4(hz_pos, 1.0)";
                case "hz_in_Color", "vaColor" -> "vec4(hz_raw_Color.rgb, 1.0)";
                case "hz_in_UV0", "vaUV0", "mc_midTexCoord" -> "vec4(hz_uv, 0.0, 1.0)";
                case "hz_in_UV1", "vaUV1" -> "vec4(0.0, 10.0, 0.0, 1.0)";
                case "hz_in_UV2", "vaUV2" -> "vec4(hz_lm, 0.0, 1.0)";
                case "hz_in_Normal", "vaNormal" -> "vec4(hz_n, 0.0)";
                case "mc_Entity" -> "((hz_raw_Flags.x & 2) != 0 ? vec4(" + waterId + ".0, 0.0, 0.0, 0.0) : vec4(-1.0, 0.0, 0.0, 0.0))";
                case "at_tangent" -> "vec4(1.0, 0.0, 0.0, 1.0)";
                default -> "vec4(0.0)";
            };
            out.append("    ").append(e.getKey()).append(" = ").append(convert(e.getValue(), value)).append(";\n");
        }
        out.append("}\n");
        out.append("void main() {\n    hz_terrainDecode();\n    hz_main();");
        out.append(glsl, wrapper + WRAPPER.length(), glsl.length());
        return out.toString();
    }

    /** A vec4 expression as a value of type. */
    private static String convert(String type, String vec4) {
        return switch (type) {
            case "vec4" -> vec4;
            case "float", "int", "uint", "bool" -> type + "((" + vec4 + ").x)";
            default -> type + "(" + vec4 + ")";
        };
    }

    /** The translated fragment stage, discarding below the layer's alpha cutout what it writes to location 0. */
    static String fragment(String glsl) {
        Matcher output = OUTPUT_0.matcher(glsl);
        if (!output.find()) return glsl + "\n" + PUSH;
        Matcher main = MAIN.matcher(glsl);
        if (!main.find()) return glsl;
        return main.replaceFirst("void hz_fragmentMain()") + "\n" + PUSH
                + "void main() {\n    hz_fragmentMain();\n    if (" + output.group(1) + ".a < hz_terrainArea.w) discard;\n}\n";
    }
}
