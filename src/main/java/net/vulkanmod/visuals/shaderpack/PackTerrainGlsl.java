package net.vulkanmod.visuals.shaderpack;

import net.vulkanmod.render.vertex.PackTerrainBits;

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
 * data for get OptiFine's defaults. What a pack reads besides vanilla's data rides in the flags' upper bits and the colour's alpha
 * (PackTerrainBits, written while a pack draws the terrain): mc_Entity.x is the ID the pack's block.properties gives the block (its
 * index into the pack's table, which this stage holds; -1 for none), the normal is the quad's (up where it has none: liquids), and
 * mc_midTexCoord is the quad's UV mid point.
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

    /**
     * The translated vertex stage reading VulkanMod's compressed terrain at locations 0 to 3; ids are the pack's block IDs by vertex
     * index (PackBlockIds.idTable, -1 at 0).
     */
    static String vertex(String glsl, int[] ids) throws PackPreprocessor.PackException {
        int wrapper = glsl.lastIndexOf(WRAPPER);
        if (wrapper < 0) throw new PackPreprocessor.PackException("the vertex stage has no translated main");
        Map<String, String> inputs = new LinkedHashMap<>();
        StringBuilder out = globals(glsl, wrapper, inputs);
        String pushed = pushAfterUniforms(out.toString());
        if (pushed != null) out = new StringBuilder(pushed);
        out.append("""
                layout(location = 0) in ivec4 hz_raw_Position;
                layout(location = 1) in vec4 hz_raw_Color;
                layout(location = 2) in uvec2 hz_raw_UV0;
                layout(location = 3) in ivec2 hz_raw_Flags;
                """);
        if (pushed == null) out.append(PUSH);
        out.append("const float hz_blockIds[").append(ids.length).append("] = float[](");
        for (int i = 0; i < ids.length; i++) out.append(i == 0 ? "" : ", ").append(ids[i]).append(".0");
        out.append(");\n");
        out.append("void hz_terrainDecode() {\n");
        out.append("    ivec3 hz_section = bitfieldExtract(ivec3(gl_InstanceIndex) >> ivec3(0, 16, 8), 0, 8);\n");
        out.append("    vec3 hz_pos = fma(vec3(hz_raw_Position.xyz), vec3(1.0 / 2048.0), hz_terrainArea.xyz + vec3(hz_section));\n");
        // The light bytes' lowest bits are the block centre's sides (PackTerrainBits.midBlockSides), not light
        out.append("    uint hz_lightRaw = uint(hz_raw_Position.w) & 0xFFFFu, hz_light = hz_lightRaw & 0xFEFEu;\n");
        out.append("    vec2 hz_lm = vec2(float(hz_light & 0xFFu), float(hz_light >> 8u));\n");
        out.append("    vec2 hz_uv = vec2(hz_raw_UV0) * (1.0 / 32768.0);\n");
        // PackTerrainBits: the octahedral normal (0: none, up), the mid offsets and the block's ID index
        out.append("    int hz_ox = (hz_raw_Flags.x >> 1) & 127, hz_oy = hz_raw_Flags.y & 127;\n");
        out.append("    vec3 hz_n = vec3(0.0, 1.0, 0.0);\n");
        out.append("    if (hz_ox != 0) {\n");
        out.append("        vec2 hz_o = vec2(hz_ox - 64, hz_oy - 64) * (1.0 / 63.0);\n");
        out.append("        hz_n = vec3(hz_o, 1.0 - abs(hz_o.x) - abs(hz_o.y));\n");
        out.append("        float hz_fold = max(-hz_n.z, 0.0);\n");
        out.append("        hz_n.xy += mix(vec2(hz_fold), vec2(-hz_fold), greaterThanEqual(hz_n.xy, vec2(0.0)));\n");
        out.append("        hz_n = normalize(hz_n);\n");
        out.append("    }\n");
        out.append("    vec2 hz_mid = hz_uv + vec2(bitfieldExtract(hz_raw_Flags.x, 8, 8), bitfieldExtract(int(hz_raw_Color.a * 255.0 + 0.5), 0, 8))\n");
        out.append("            * (").append(PackTerrainBits.MID_UNIT).append(".0 / 32768.0);\n");
        out.append("    float hz_id = hz_blockIds[min((hz_raw_Flags.y >> 7) & 511,").append(ids.length - 1).append(")];\n");
        // at_midBlock: towards the block's inside, 0.49 blocks along each axis (enough to land in the block, which is what
        // voxelization reads): behind the face along its normal's main axis, the light bits' side along the other two
        out.append("    vec3 hz_na = abs(hz_n);\n");
        out.append("    int hz_d = hz_na.x > hz_na.y ? (hz_na.x > hz_na.z ? 0 : 2) : (hz_na.y > hz_na.z ? 1 : 2);\n");
        out.append("    vec3 hz_side;\n");
        out.append("    hz_side[hz_d] = hz_n[hz_d] > 0.0 ? -0.49 : 0.49;\n");
        out.append("    hz_side[hz_d == 0 ? 1 : 0] = (hz_lightRaw & 1u) != 0u ? 0.49 : -0.49;\n");
        out.append("    hz_side[hz_d == 2 ? 1 : 2] = (hz_lightRaw & 0x100u) != 0u ? 0.49 : -0.49;\n");
        for (Map.Entry<String, String> e : inputs.entrySet()) {
            String value = switch (e.getKey()) {
                case "hz_in_Position", "vaPosition" -> "vec4(hz_pos, 1.0)";
                case "hz_in_Color", "vaColor" -> "vec4(hz_raw_Color.rgb, 1.0)";
                case "hz_in_UV0", "vaUV0" -> "vec4(hz_uv, 0.0, 1.0)";
                case "mc_midTexCoord" -> "vec4(hz_mid, 0.0, 1.0)";
                case "hz_in_UV1", "vaUV1" -> "vec4(0.0, 10.0, 0.0, 1.0)";
                case "hz_in_UV2", "vaUV2" -> "vec4(hz_lm, 0.0, 1.0)";
                case "hz_in_Normal", "vaNormal" -> "vec4(hz_n, 0.0)";
                case "mc_Entity" -> "vec4(hz_id, 0.0, 0.0, 0.0)";
                case "at_tangent" -> "vec4(1.0, 0.0, 0.0, 1.0)";
                // Iris: the offset to the block's centre in 1/64 blocks
                case "at_midBlock" -> "vec4(hz_side * 64.0, 0.0)";
                default -> "vec4(0.0)";
            };
            out.append("    ").append(e.getKey()).append(" = ").append(convert(e.getValue(), value)).append(";\n");
        }
        out.append("}\n");
        out.append("void main() {\n    hz_terrainDecode();\n    hz_main();");
        out.append(glsl, wrapper + WRAPPER.length(), glsl.length());
        return quadVertexIndex(out.toString());
    }

    /**
     * 2026-12-10: the translated vertex stage of a pack's dh_terrain or dh_water, reading Distant Horizons' 16-byte LOD vertex
     * (DhVertexFormat) at locations 0 to 2, the container's corner minus the camera in the push constant's xyz: the position with
     * DH's micro offset (as its own terrain.vert closes the seams between quads), DH's colour, the light as vanilla's lightmap
     * coordinate (0..240), the face's normal and dhMaterialId (DH's block material), as Iris hands them to these programs. There
     * is no texture coordinate (DH draws colours).
     */
    static String dhVertex(String glsl) throws PackPreprocessor.PackException {
        int wrapper = glsl.lastIndexOf(WRAPPER);
        if (wrapper < 0) throw new PackPreprocessor.PackException("the vertex stage has no translated main");
        Map<String, String> inputs = new LinkedHashMap<>();
        StringBuilder out = globals(glsl, wrapper, inputs);
        String pushed = pushAfterUniforms(out.toString());
        if (pushed != null) out = new StringBuilder(pushed);
        out.append("""
                layout(location = 0) in uvec4 hz_dhPosition;
                layout(location = 1) in vec4 hz_dhColour;
                layout(location = 2) in uvec2 hz_dhFace;
                """);
        if (pushed == null) out.append(PUSH);
        out.append("void hz_dhDecode() {\n");
        out.append("    uint hz_meta = hz_dhPosition.w;\n");
        out.append("    vec3 hz_pos = vec3(hz_dhPosition.xyz) + hz_terrainArea.xyz;\n");
        out.append("    uint hz_micro = (hz_meta >> 8u) & 0x3Fu;\n");
        out.append("    float hz_mx = (hz_micro & 1u) != 0u ? ").append(net.vulkanmod.visuals.dh.DhVertexFormat.MICRO_OFFSET).append(" : 0.0;\n");
        out.append("    float hz_mz = (hz_micro & 16u) != 0u ? ").append(net.vulkanmod.visuals.dh.DhVertexFormat.MICRO_OFFSET).append(" : 0.0;\n");
        out.append("    hz_pos.x += (hz_micro & 2u) != 0u ? -hz_mx : hz_mx;\n");
        out.append("    hz_pos.z += (hz_micro & 32u) != 0u ? -hz_mz : hz_mz;\n");
        // The meta's low byte: sky light in the low nibble, block light in the high one
        out.append("    uint hz_lights = hz_meta & 0xFFu;\n");
        out.append("    vec2 hz_lm = vec2(float(hz_lights >> 4u), float(hz_lights & 15u)) * 16.0;\n");
        // DH's face index: down, up, north, south, west, east
        out.append("    uint hz_face = hz_dhFace.y;\n");
        out.append("    vec3 hz_n = hz_face == 0u ? vec3(0.0, -1.0, 0.0) : hz_face == 2u ? vec3(0.0, 0.0, -1.0) : hz_face == 3u ? vec3(0.0, 0.0, 1.0)\n");
        out.append("            : hz_face == 4u ? vec3(-1.0, 0.0, 0.0) : hz_face == 5u ? vec3(1.0, 0.0, 0.0) : vec3(0.0, 1.0, 0.0);\n");
        for (Map.Entry<String, String> e : inputs.entrySet()) {
            String value = switch (e.getKey()) {
                case "hz_in_Position", "vaPosition" -> "vec4(hz_pos, 1.0)";
                case "hz_in_Color", "vaColor" -> "hz_dhColour";
                case "hz_in_UV0", "vaUV0", "mc_midTexCoord" -> "vec4(0.0, 0.0, 0.0, 1.0)";
                case "hz_in_UV1", "vaUV1" -> "vec4(0.0, 10.0, 0.0, 1.0)";
                case "hz_in_UV2", "vaUV2" -> "vec4(hz_lm, 0.0, 1.0)";
                case "hz_in_Normal", "vaNormal" -> "vec4(hz_n, 0.0)";
                case "dhMaterialId" -> "vec4(float(hz_dhFace.x), 0.0, 0.0, 0.0)";
                case "mc_Entity" -> "vec4(-1.0, 0.0, 0.0, 0.0)";
                case "at_tangent" -> "vec4(1.0, 0.0, 0.0, 1.0)";
                default -> "vec4(0.0)";
            };
            out.append("    ").append(e.getKey()).append(" = ").append(convert(e.getValue(), value)).append(";\n");
        }
        out.append("}\n");
        out.append("void main() {\n    hz_dhDecode();\n    hz_main();");
        out.append(glsl, wrapper + WRAPPER.length(), glsl.length());
        return out.toString();
    }

    /**
     * 2026-12-08: gl_VertexID counted from the section's first vertex, as Iris's draws give it (Complementary voxelizes once per
     * quad, on gl_VertexID % 4 == 0): VulkanMod draws each section at a vertex offset, which gl_VertexIndex includes.
     */
    static String quadVertexIndex(String text) {
        if (!Pattern.compile("\\bgl_VertexIndex\\b").matcher(text).find()) return text;
        text = text.replaceAll("\\bgl_VertexIndex\\b", "(gl_VertexIndex - gl_BaseVertexARB)");
        int line = text.startsWith("#version") ? text.indexOf('\n') + 1 : 0;
        return text.substring(0, line) + "#extension GL_ARB_shader_draw_parameters : require\n" + text.substring(line);
    }

    /** {@code renderStage} in a terrain program: the push constant's whole part (PackTerrainDraw.stageAndCutout). */
    private static final String STAGE = "#define renderStage int(hz_terrainArea.w)\n";
    private static final Pattern UNIFORM_BLOCK = Pattern.compile("uniform HzUniforms \\{[^}]*\\};\\n");

    /**
     * The text with the push constant declared right after its uniform block, and renderStage, where the block has it, read from
     * the push constant (each terrain layer is its own render stage, as Iris's); null without a uniform block.
     */
    static String pushAfterUniforms(String text) {
        Matcher m = UNIFORM_BLOCK.matcher(text);
        if (!m.find()) return null;
        String stage = Pattern.compile("\\brenderStage\\s*;").matcher(m.group()).find() ? STAGE : "";
        return text.substring(0, m.end()) + PUSH + stage + text.substring(m.end());
    }

    /** The stage before its translated main, every vertex input turned into a plain global (non-array ones listed in inputs). */
    private static StringBuilder globals(String glsl, int wrapper, Map<String, String> inputs) {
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
        return out;
    }

    /**
     * The translated vertex stage reading the entity vertices PackEntityCapture keeps (vanilla's entity layout at locations 0 to 5,
     * camera-relative world positions and normals): the colour, the overlay and light coordinates and the normal as vanilla gives
     * them, mc_Entity -1 (entities have no block ID), mc_midTexCoord the vertex's own UV.
     */
    static String entityVertex(String glsl) throws PackPreprocessor.PackException {
        return entityVertex(glsl, -1);
    }

    /**
     * As above; with entityColorLocation >= 0, entityColor (Iris: the hurt flash's red, the creeper's white flash) is worked out
     * from the vertex's overlay coordinate as vanilla's overlay texture holds it, and handed to the fragment stage at that location
     * (entityFragment).
     */
    static String entityVertex(String glsl, int entityColorLocation) throws PackPreprocessor.PackException {
        if (entityColorLocation >= 0) glsl = withEntityColor(glsl, "layout(location = " + entityColorLocation + ") flat out vec4 hz_entityColorV;\n");
        int wrapper = glsl.lastIndexOf(WRAPPER);
        if (wrapper < 0) throw new PackPreprocessor.PackException("the vertex stage has no translated main");
        Map<String, String> inputs = new LinkedHashMap<>();
        StringBuilder out = globals(glsl, wrapper, inputs);
        out.append("""
                layout(location = 0) in vec3 hz_raw_Position;
                layout(location = 1) in vec4 hz_raw_Color;
                layout(location = 2) in vec2 hz_raw_UV0;
                layout(location = 3) in ivec2 hz_raw_UV1;
                layout(location = 4) in ivec2 hz_raw_UV2;
                layout(location = 5) in vec4 hz_raw_Normal;
                """).append(PUSH);
        out.append("void hz_entityDecode() {\n");
        if (entityColorLocation >= 0) {
            // OverlayTexture: v below 8 is the hurt red (alpha 0xB2 over the colour: 30% red), u the white flash (u/15 of 75% white)
            out.append("    hz_entityColorV = hz_raw_UV1.y < 8 ? vec4(1.0, 0.0, 0.0, 0.3)\n");
            out.append("            : hz_raw_UV1.x > 0 ? vec4(1.0, 1.0, 1.0, float(hz_raw_UV1.x) / 15.0 * 0.75) : vec4(0.0);\n");
        }
        for (Map.Entry<String, String> e : inputs.entrySet()) {
            String value = switch (e.getKey()) {
                case "hz_in_Position", "vaPosition" -> "vec4(hz_raw_Position, 1.0)";
                case "hz_in_Color", "vaColor" -> "hz_raw_Color";
                case "hz_in_UV0", "vaUV0", "mc_midTexCoord" -> "vec4(hz_raw_UV0, 0.0, 1.0)";
                case "hz_in_UV1", "vaUV1" -> "vec4(vec2(hz_raw_UV1), 0.0, 1.0)";
                case "hz_in_UV2", "vaUV2" -> "vec4(vec2(hz_raw_UV2), 0.0, 1.0)";
                case "hz_in_Normal", "vaNormal" -> "vec4(normalize(hz_raw_Normal.xyz + vec3(0.0, 1e-6, 0.0)), 0.0)";
                case "mc_Entity" -> "vec4(-1.0, 0.0, 0.0, 0.0)";
                case "at_tangent" -> "vec4(1.0, 0.0, 0.0, 1.0)";
                default -> "vec4(0.0)";
            };
            out.append("    ").append(e.getKey()).append(" = ").append(convert(e.getValue(), value)).append(";\n");
        }
        out.append("}\n");
        out.append("void main() {\n    hz_entityDecode();\n    hz_main();");
        out.append(glsl, wrapper + WRAPPER.length(), glsl.length());
        return out.toString();
    }

    /** The translated fragment stage of an entity pass: as fragment, entityColor read from the vertex stage at that location. */
    static String entityFragment(String glsl, int entityColorLocation) {
        if (entityColorLocation >= 0) glsl = withEntityColor(glsl, "layout(location = " + entityColorLocation + ") flat in vec4 hz_entityColorV;\n");
        return fragment(glsl);
    }

    /**
     * Where a program's entity passes hand entityColor to the fragment stage: the first varying location past every one its vertex
     * stage writes (arrays and matrices taking a location per element or column); -1 when the program does not read entityColor or
     * no location up to 31 is free.
     */
    static int entityColorLocation(PackGlslTranslator.Program p) {
        if (p.uniforms().stream().noneMatch(u -> u.name().equals("entityColor"))) return -1;
        String vertex = p.glsl().get(PackGlslTranslator.Stage.VERTEX);
        if (vertex == null) return -1;
        int end = 0;
        // and past the geometry stage's outputs, when it has one
        for (String stage : new String[]{vertex, p.glsl().get(PackGlslTranslator.Stage.GEOMETRY)}) {
            if (stage == null) continue;
            Matcher m = VARYING.matcher(stage);
            while (m.find()) {
                String type = m.group(2);
                int per = type.startsWith("mat4") || type.startsWith("dmat") ? 4 : type.startsWith("mat3") ? 3 : type.startsWith("mat2") ? 2 : 1;
                int count = m.group(3) == null ? 1 : Integer.parseInt(m.group(3));
                end = Math.max(end, Integer.parseInt(m.group(1)) + per * count);
            }
        }
        return end <= 31 ? end : -1;
    }

    private static final Pattern VARYING = Pattern.compile(
            "layout\\s*\\(\\s*location\\s*=\\s*(\\d+)\\s*\\)\\s*(?:(?:flat|smooth|noperspective|centroid)\\s+)*out\\s+(\\w+)\\s+\\w+\\s*(?:\\[\\s*(\\d+)\\s*\\])?");

    /** The stage with entityColor reading hz_entityColorV (declared by declaration) from right after the uniform block that holds it. */
    private static String withEntityColor(String glsl, String declaration) {
        int block = glsl.indexOf("uniform HzUniforms {");
        int end = block < 0 ? -1 : glsl.indexOf("};", block);
        // A stage without uniforms: after its #version line
        end = end < 0 ? glsl.indexOf('\n') : end + 2;
        if (end < 0) return glsl;
        return glsl.substring(0, end) + "\n" + declaration + "#define entityColor hz_entityColorV\n" + glsl.substring(end);
    }

    /** A vec4 expression as a value of type. */
    private static String convert(String type, String vec4) {
        return switch (type) {
            case "vec4" -> vec4;
            case "float", "int", "uint", "bool" -> type + "((" + vec4 + ").x)";
            default -> type + "(" + vec4 + ")";
        };
    }

    /**
     * The translated geometry stage of a terrain program, renderStage read from the push constant as the other stages read it
     * (Arc's shadow geometry stage keeps the terrain layers' triangles apart from the entities').
     */
    static String geometry(String glsl) {
        String pushed = pushAfterUniforms(glsl);
        return pushed != null ? pushed : glsl;
    }

    /**
     * The translated geometry stage of an entity pass: as geometry, entityColor handed on from the vertex stage to the fragment
     * stage at entityColorLocation (entityVertex, entityFragment), the first vertex's value given to each vertex it emits (the value
     * is the same for a whole draw).
     */
    static String entityGeometry(String glsl, int entityColorLocation) {
        glsl = geometry(glsl);
        if (entityColorLocation < 0) return glsl;
        glsl = withEntityColor(glsl, "layout(location = " + entityColorLocation + ") flat in vec4 hz_entityColorG[];\n"
                + "layout(location = " + entityColorLocation + ") flat out vec4 hz_entityColorV;\n");
        // An output is undefined after EmitVertex: set before each one
        return glsl.replace(EMIT, EMIT + "    hz_entityColorV = hz_entityColorG[0];\n");
    }

    /** The head of the translator's EmitVertex wrapper (PackGlslTranslator). */
    private static final String EMIT = "void hz_EmitVertex() {\n";

    /** The translated fragment stage, discarding below the layer's alpha cutout what it writes to location 0. */
    static String fragment(String glsl) {
        // The push constant's fraction is the cutout, its whole part the render stage
        String pushed = pushAfterUniforms(glsl);
        String push = pushed == null ? PUSH : "";
        if (pushed != null) glsl = pushed;
        Matcher output = OUTPUT_0.matcher(glsl);
        if (!output.find()) return glsl + "\n" + push;
        Matcher main = MAIN.matcher(glsl);
        if (!main.find()) return glsl;
        return main.replaceFirst("void hz_fragmentMain()") + "\n" + push
                + "void main() {\n    hz_fragmentMain();\n    if (" + output.group(1) + ".a < fract(hz_terrainArea.w)) discard;\n}\n";
    }
}
