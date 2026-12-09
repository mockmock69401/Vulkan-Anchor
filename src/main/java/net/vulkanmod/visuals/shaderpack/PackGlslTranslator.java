package net.vulkanmod.visuals.shaderpack;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A pack program's preprocessed stages ({@link PackPreprocessor}), in any GLSL dialect from 110 to 460 in either profile,
 * turned into Vulkan GLSL 450 that shaderc compiles (spec 1.6, 5.5):
 * <ul>
 * <li>loose uniforms go into one std140 block at set 0, binding 0, shared by every stage of the program, with the
 *     compatibility profile's matrices and fog ({@code hz_*}) first;</li>
 * <li>samplers and images get bindings in set 1, by name, the same in every stage;</li>
 * <li>attributes get fixed locations by name ({@link #ATTRIBUTES}), varyings get locations by name across the stages,
 *     fragment outputs by their output-list index ({@code gl_FragData[n]}, {@code outColor<n>}, or their declared location);</li>
 * <li>the compatibility built-ins ({@code gl_Vertex}, {@code gl_MultiTexCoordN}, {@code gl_*Matrix}, {@code ftransform()},
 *     {@code gl_FragData}, {@code texture2D}, {@code shadow2D}...) become declarations of ours, named {@code hz_*};</li>
 * <li>the vertex stage's {@code main} becomes {@code hz_main}, called by ours, which then turns GL's clip space into
 *     Vulkan's: z from GL's [-w, w] to [0, w], so stored depth is GL's window depth. y stays: with a positive viewport
 *     Vulkan puts clip y = -1 in row 0 as GL does, and {@code gl_FragCoord} counts rows from there in both, so images hold
 *     GL's rows (row 0 at the bottom of the picture) and the pack's coordinates need no change.</li>
 * </ul>
 * The text is the preprocessor's: no comment, macro or conditional is left, so the rewrite reads declarations directly.
 */
public final class PackGlslTranslator {
    public enum Stage {
        VERTEX("vsh"), GEOMETRY("gsh"), FRAGMENT("fsh"), COMPUTE("csh");

        public final String extension;

        Stage(String extension) {
            this.extension = extension;
        }
    }

    /** A loose uniform in the block: its GLSL type, its declarator (name and array part) and the value it was declared with. */
    public record Uniform(String name, String type, String declarator, String initialiser, int offset) {
        Uniform at(int offset) {
            return new Uniform(name, type, declarator, initialiser, offset);
        }
    }

    /** A sampler or image: its type, the layout it was declared with (an image's format) and its binding in set 1. */
    public record Opaque(String name, String type, int binding) {
    }

    /**
     * A translated program. {@code buffers} are the bindings of the shader storage blocks it declares (Iris's bufferObject.N), moved
     * to set 2 at the same binding.
     */
    public record Program(String name, Map<Stage, String> glsl, List<Uniform> uniforms, List<Opaque> opaques, int[] renderTargets,
                          Map<String, Integer> attributes, Map<String, String> attributeTypes, List<String> notes, int[] buffers) {
        public Program(String name, Map<Stage, String> glsl, List<Uniform> uniforms, List<Opaque> opaques, int[] renderTargets,
                       Map<String, Integer> attributes, Map<String, String> attributeTypes, List<String> notes) {
            this(name, glsl, uniforms, opaques, renderTargets, attributes, attributeTypes, notes, new int[0]);
        }
    }

    /** A block's head (its text before '{') that makes it a shader storage block, and its layout qualifier. */
    private static final Pattern BUFFER_HEAD = Pattern.compile("\\bbuffer\\s+\\w+\\s*$");
    private static final Pattern LAYOUT_QUALIFIER = Pattern.compile("layout\\s*\\(([^)]*)\\)");
    private static final Pattern BINDING = Pattern.compile("\\bbinding\\s*=\\s*(\\d+)");

    /** The vertex inputs and their locations: the compatibility attributes as ours, then the core and the pack-specific names. */
    public static final Map<String, Integer> ATTRIBUTES = Map.ofEntries(
            Map.entry("hz_in_Position", 0), Map.entry("vaPosition", 0),
            Map.entry("hz_in_Color", 1), Map.entry("vaColor", 1),
            Map.entry("hz_in_UV0", 2), Map.entry("vaUV0", 2),
            Map.entry("hz_in_UV1", 3), Map.entry("vaUV1", 3),
            Map.entry("hz_in_UV2", 4), Map.entry("vaUV2", 4),
            Map.entry("hz_in_Normal", 5), Map.entry("vaNormal", 5),
            Map.entry("mc_Entity", 6), Map.entry("mc_midTexCoord", 7), Map.entry("at_tangent", 8), Map.entry("at_midBlock", 9));
    private static final int FIRST_FREE_ATTRIBUTE = 10;

    /** The compatibility uniform state as block members of ours. */
    private static final String[][] STATE = {
            {"gl_ModelViewMatrixInverseTranspose", "hz_ModelViewMatrixInverseTranspose", "mat4"},
            {"gl_ModelViewMatrixInverse", "hz_ModelViewMatrixInverse", "mat4"},
            {"gl_ModelViewMatrixTranspose", "hz_ModelViewMatrixTranspose", "mat4"},
            {"gl_ModelViewMatrix", "hz_ModelViewMatrix", "mat4"},
            {"gl_ProjectionMatrixInverse", "hz_ProjectionMatrixInverse", "mat4"},
            {"gl_ProjectionMatrix", "hz_ProjectionMatrix", "mat4"},
            {"gl_ModelViewProjectionMatrixInverse", "hz_ModelViewProjectionMatrixInverse", "mat4"},
            {"gl_ModelViewProjectionMatrix", "hz_ModelViewProjectionMatrix", "mat4"},
            {"gl_NormalMatrix", "hz_NormalMatrix", "mat3"},
            {"gl_TextureMatrix", "hz_TextureMatrix", "mat4[3]"},
            {"gl_Fog", "hz_Fog", "HzFog"},
    };

    /** Core-profile uniforms (spec 1.6), declared for the pack when it reads them without declaring them. */
    private static final String[][] CORE_UNIFORMS = {
            {"modelViewMatrix", "mat4"}, {"modelViewMatrixInverse", "mat4"}, {"projectionMatrix", "mat4"}, {"projectionMatrixInverse", "mat4"},
            {"textureMatrix", "mat4"}, {"normalMatrix", "mat3"}, {"chunkOffset", "vec3"}, {"modelOffset", "vec3"}, {"colorModulator", "vec4"},
            {"alphaTestRef", "float"}};

    /** Core-profile attributes (spec 1.6), declared for the pack when it reads them without declaring them. */
    private static final String[][] CORE_ATTRIBUTES = {
            {"vaPosition", "vec3"}, {"vaColor", "vec4"}, {"vaUV0", "vec2"}, {"vaUV1", "ivec2"}, {"vaUV2", "ivec2"}, {"vaNormal", "vec3"}};

    private static final String PRELUDE = """
            #define texture2D texture
            #define texture2DLod textureLod
            #define texture2DLodEXT textureLod
            #define texture2DGrad textureGrad
            #define texture2DGradARB textureGrad
            #define texture2DGradEXT textureGrad
            #define texture2DProj textureProj
            #define texture2DProjLod textureProjLod
            #define texture3D texture
            #define texture3DLod textureLod
            #define textureCube texture
            #define textureCubeLod textureLod
            #define texelFetch2D texelFetch
            #define texelFetch3D texelFetch
            #define shadow2D(s, c) vec4(texture(s, c))
            #define shadow2DLod(s, c, l) vec4(textureLod(s, c, l))
            #define shadow2DProj(s, c) vec4(textureProj(s, c))
            struct HzFog { vec4 color; float density; float start; float end; float scale; };
            """;

    private static final Set<String> QUALIFIERS = Set.of("const", "uniform", "in", "out", "inout", "varying", "attribute", "flat", "smooth",
            "noperspective", "centroid", "sample", "invariant", "precise", "highp", "mediump", "lowp", "readonly", "writeonly", "coherent",
            "volatile", "restrict", "shared", "buffer", "patch");
    private static final Pattern OPAQUE = Pattern.compile("^[iu]?(sampler|image|texture)\\w*$|^atomic_uint$");
    private static final Pattern FRAG_DATA = Pattern.compile("\\bgl_FragData\\s*\\[\\s*(\\d+)\\s*\\]");
    private static final Pattern OUT_COLOR = Pattern.compile("^outColor(\\d+)$");
    private static final Pattern LOCATION = Pattern.compile("\\blocation\\s*=\\s*(\\d+)");
    private static final Pattern STRUCT = Pattern.compile("^\\s*struct\\s+(\\w+)\\s*\\{");
    private static final Pattern MAIN = Pattern.compile("\\bvoid\\s+main\\s*\\(\\s*(void)?\\s*\\)");
    private static final Pattern RENDER_TARGETS = Pattern.compile("^[ \\t]*#pragma\\s*hz_rendertargets\\s*([0-9,]*)\\s*$", Pattern.MULTILINE);

    private PackGlslTranslator() {
    }

    /** One top-level piece of a stage: a preprocessor line, a declaration ending in ';', or a braced block (a function, a struct). */
    private record Item(Kind kind, String text) {
    }

    private enum Kind {DIRECTIVE, DECLARATION, BLOCK}

    /** A parsed declaration: layout contents (or null), qualifiers in order, the type, and the declarators split at top-level commas. */
    private record Decl(String layout, List<String> qualifiers, String type, List<String> declarators) {
        boolean has(String q) {
            return qualifiers.contains(q);
        }

        String qualifierText(Set<String> drop) {
            StringBuilder b = new StringBuilder();
            for (String q : qualifiers) if (!drop.contains(q)) b.append(q).append(' ');
            return b.toString();
        }
    }

    /**
     * Renames the pack's identifiers that Vulkan GLSL 450 reserves: {@code sampler} (a type in Vulkan GLSL), a variable named
     * {@code texture} (the old name of the atlas sampler, which would hide the function), and the words later GLSL versions
     * made keywords where the pack was written for a version before them.
     */
    public static String renameReserved(String text, int version) {
        String out = TEXTURE_VARIABLE.matcher(text).replaceAll("hz_texture");
        out = out.replaceAll("\\bsampler\\b", "hz_sampler");
        // 2026-12-08: an extension makes some of them keywords earlier (Complementary's version 120 shadow program stores its voxels
        // through a writeonly uimage3D under GL_ARB_shader_image_load_store)
        boolean imageLoadStore = Pattern.compile("(?m)^\\s*#\\s*extension\\s+GL_ARB_shader_image_load_store\\b").matcher(out).find();
        boolean storageBuffers = Pattern.compile("(?m)^\\s*#\\s*extension\\s+GL_ARB_shader_storage_buffer_object\\b").matcher(out).find();
        for (String[] k : LATER_KEYWORDS) {
            if (imageLoadStore && k[1].equals("420") || storageBuffers && k[0].equals("buffer")) continue;
            if (version < Integer.parseInt(k[1])) out = out.replaceAll("\\b" + k[0] + "\\b", "hz_" + k[0]);
        }
        // A function the pack defines under the name of a built-in its version did not have yet.
        for (String[] f : LATER_BUILTINS) {
            if (version < Integer.parseInt(f[1]) && Pattern.compile("(?m)^\\s*\\w+\\s+" + f[0] + "\\s*\\(").matcher(out).find()) {
                out = out.replaceAll("\\b" + f[0] + "\\b", "hz_fn_" + f[0]);
            }
        }
        return out;
    }

    private static final String[][] LATER_BUILTINS = {
            {"sinh", "130"}, {"cosh", "130"}, {"tanh", "130"}, {"asinh", "130"}, {"acosh", "130"}, {"atanh", "130"}, {"trunc", "130"},
            {"round", "130"}, {"roundEven", "130"}, {"isnan", "130"}, {"isinf", "130"}, {"modf", "130"}, {"inverse", "140"},
            {"determinant", "150"}, {"fma", "400"}, {"bitfieldExtract", "400"}, {"bitfieldInsert", "400"}, {"bitfieldReverse", "400"},
            {"bitCount", "400"}, {"findLSB", "400"}, {"findMSB", "400"}, {"packUnorm2x16", "400"}, {"unpackUnorm2x16", "400"},
            {"packUnorm4x8", "400"}, {"unpackUnorm4x8", "400"}, {"packSnorm4x8", "400"}, {"unpackSnorm4x8", "400"},
            {"packHalf2x16", "420"}, {"unpackHalf2x16", "420"}, {"packSnorm2x16", "420"}, {"unpackSnorm2x16", "420"},
            {"floatBitsToInt", "330"}, {"floatBitsToUint", "330"}, {"intBitsToFloat", "330"}, {"uintBitsToFloat", "330"},
            {"textureQueryLod", "400"}, {"textureQueryLevels", "430"}};

    private static final Pattern TEXTURE_VARIABLE = Pattern.compile("\\btexture\\b(?!\\s*\\()");
    private static final String[][] LATER_KEYWORDS = {{"sample", "400"}, {"patch", "400"}, {"subroutine", "400"}, {"precise", "400"},
            {"coherent", "420"}, {"volatile", "420"}, {"restrict", "420"}, {"readonly", "420"}, {"writeonly", "420"}, {"buffer", "430"},
            {"shared", "430"}};

    public static Program translate(String name, Map<Stage, String> stages) throws PackPreprocessor.PackException {
        List<String> notes = new ArrayList<>();
        Map<Stage, List<Item>> parsed = new EnumMap<>(Stage.class);
        for (Map.Entry<Stage, String> e : stages.entrySet()) {
            List<Item> items = split(e.getValue());
            dropUncalledFunctions(items);
            dropUnusedImages(items);
            parsed.put(e.getKey(), items);
        }

        // Pass 1: the program's uniforms, opaque bindings and varying names, across its stages.
        Map<String, Uniform> uniforms = new LinkedHashMap<>();
        Map<String, Opaque> opaques = new LinkedHashMap<>();
        Map<String, Integer> varyingSlots = new LinkedHashMap<>();
        Map<String, Set<Stage>> uniformStages = new LinkedHashMap<>();
        Map<String, Integer> structSlots = new LinkedHashMap<>();
        for (List<Item> items : parsed.values()) {
            for (Item item : items) {
                Matcher sm = STRUCT.matcher(item.text);
                if (item.kind == Kind.BLOCK && sm.find()) {
                    int total = 0;
                    String inner = item.text.substring(item.text.indexOf('{') + 1, item.text.lastIndexOf('}'));
                    for (String member : inner.split(";")) {
                        Decl md = parseDecl(member + ";");
                        if (md == null) continue;
                        for (String decl : md.declarators) total += slots(md.type, declaratorParts(decl)[0], structSlots);
                    }
                    structSlots.put(sm.group(1), Math.max(total, 1));
                }
            }
        }
        for (Map.Entry<Stage, List<Item>> e : parsed.entrySet()) {
            Stage stage = e.getKey();
            for (Item item : e.getValue()) {
                if (item.kind != Kind.DECLARATION) continue;
                Decl d = parseDecl(item.text);
                if (d == null) continue;
                if (d.has("uniform")) {
                    for (String decl : d.declarators) {
                        String[] nameAndInit = declaratorParts(decl);
                        String n = baseName(nameAndInit[0]);
                        if (OPAQUE.matcher(d.type).matches()) {
                            opaques.putIfAbsent(n, new Opaque(n, d.type, opaques.size()));
                        } else {
                            Uniform u = new Uniform(n, d.type, nameAndInit[0], nameAndInit[1], -1);
                            uniformStages.computeIfAbsent(n, k -> java.util.EnumSet.noneOf(Stage.class)).add(stage);
                            Uniform before = uniforms.putIfAbsent(n, u);
                            if (before != null && !before.type.equals(u.type)) {
                                notes.add("uniform " + n + " declared as " + before.type + " and " + u.type + "; keeping " + before.type);
                            }
                        }
                    }
                } else if (isVarying(stage, d)) {
                    for (String decl : d.declarators) {
                        String declarator = declaratorParts(decl)[0];
                        String n = baseName(declarator);
                        int slots = slots(d.type, stage == Stage.GEOMETRY && isInput(stage, d) ? stripLastArray(declarator) : declarator, structSlots);
                        varyingSlots.merge(n, slots, Math::max);
                    }
                }
            }
        }
        // Built-in varyings of the compatibility profile, where read or written.
        String all = String.join("\n", stages.values());
        // The core-profile uniforms a loader supplies undeclared (spec 1.6).
        for (String[] c : CORE_UNIFORMS) {
            if (uniforms.containsKey(c[0])) continue;
            for (Map.Entry<Stage, String> st : stages.entrySet()) {
                if (Pattern.compile("\\b" + c[0] + "\\b").matcher(st.getValue()).find()) {
                    uniforms.putIfAbsent(c[0], new Uniform(c[0], c[1], c[0], null, -1));
                    uniformStages.computeIfAbsent(c[0], k -> java.util.EnumSet.noneOf(Stage.class)).add(st.getKey());
                }
            }
        }
        if (all.contains("gl_FrontColor") || stages.containsKey(Stage.FRAGMENT) && stages.get(Stage.FRAGMENT).contains("gl_Color")) varyingSlots.put("hz_v_Color", 1);
        if (all.contains("gl_TexCoord")) varyingSlots.put("hz_v_TexCoord", 8);
        if (all.contains("gl_FogFragCoord")) varyingSlots.put("hz_v_FogFragCoord", 1);
        Map<String, Integer> varyingLocations = new LinkedHashMap<>();
        int next = 0;
        for (String n : new TreeSet<>(varyingSlots.keySet())) {
            varyingLocations.put(n, next);
            next += varyingSlots.get(n);
        }

        // The block: the compatibility state that is read, then the pack's uniforms, at std140 offsets over the whole program.
        // Each stage declares only the members it declared itself (at their offsets), as a stage may use a name for a
        // global of its own that another stage declares as a uniform.
        List<Uniform> blockUniforms = new ArrayList<>();
        for (String[] s : STATE) {
            for (Map.Entry<Stage, String> st : stages.entrySet()) {
                String text = st.getValue();
                if (Pattern.compile("\\b" + s[0] + "\\b").matcher(text).find()
                        || s[0].equals("gl_ModelViewProjectionMatrix") && st.getKey() == Stage.VERTEX && text.contains("ftransform")) {
                    String type = s[2].endsWith("]") ? s[2].substring(0, s[2].indexOf('[')) : s[2];
                    String declarator = s[1] + (s[2].endsWith("]") ? s[2].substring(s[2].indexOf('[')) : "");
                    if (blockUniforms.stream().noneMatch(u -> u.name.equals(s[1]))) blockUniforms.add(new Uniform(s[1], type, declarator, null, -1));
                    uniformStages.computeIfAbsent(s[1], k -> java.util.EnumSet.noneOf(Stage.class)).add(st.getKey());
                }
            }
        }
        blockUniforms.addAll(uniforms.values());
        int offset = 0;
        for (int i = 0; i < blockUniforms.size(); i++) {
            Uniform u = blockUniforms.get(i);
            int[] alignSize = std140(u.type, u.declarator);
            if (alignSize == null) {
                notes.add("uniform " + u.name + " of type " + u.type + " has no std140 layout here");
                alignSize = new int[]{16, 16};
            }
            offset = (offset + alignSize[0] - 1) / alignSize[0] * alignSize[0];
            blockUniforms.set(i, u.at(offset));
            offset += alignSize[1];
        }
        Map<Stage, List<String>> members = new EnumMap<>(Stage.class);
        for (Stage stage : stages.keySet()) {
            List<String> m = new ArrayList<>();
            for (Uniform u : blockUniforms) {
                if (uniformStages.getOrDefault(u.name, Set.of()).contains(stage)) {
                    m.add("layout(offset = " + u.offset + ") " + u.type + " " + u.declarator + ";");
                }
            }
            members.put(stage, m);
        }

        Map<Stage, String> out = new EnumMap<>(Stage.class);
        Map<String, Integer> attributes = new LinkedHashMap<>();
        Map<String, String> attributeTypes = new LinkedHashMap<>();
        int[] renderTargets = new int[0];
        for (Map.Entry<Stage, List<Item>> e : parsed.entrySet()) {
            Stage stage = e.getKey();
            StageOutput so = rewriteStage(stage, e.getValue(), opaques, varyingLocations, attributes, attributeTypes, members.get(stage), notes,
                    parsed.containsKey(Stage.GEOMETRY));
            out.put(stage, so.text);
            if (stage == Stage.FRAGMENT) renderTargets = so.renderTargets;
        }
        java.util.TreeSet<Integer> buffers = new java.util.TreeSet<>();
        for (List<Item> items : parsed.values()) {
            for (Item item : items) {
                if (item.kind != Kind.BLOCK) continue;
                int binding = storageBinding(item.text);
                if (binding >= 0) buffers.add(binding);
            }
        }
        return new Program(name, out, blockUniforms, List.copyOf(opaques.values()), renderTargets, attributes, attributeTypes, notes,
                buffers.stream().mapToInt(Integer::intValue).toArray());
    }

    private record StageOutput(String text, int[] renderTargets) {
    }

    private static final Pattern EMIT_VERTEX = Pattern.compile("\\bEmitVertex\\s*\\(\\s*\\)");
    private static final String HZ_EMIT_VERTEX = "void hz_EmitVertex() {\n    gl_Position.z = (gl_Position.z + gl_Position.w) * 0.5;\n    EmitVertex();\n}\n";

    private static StageOutput rewriteStage(Stage stage, List<Item> items, Map<String, Opaque> opaques, Map<String, Integer> varyingLocations,
                                            Map<String, Integer> attributes, Map<String, String> attributeTypes, List<String> members,
                                            List<String> notes, boolean geometryStage) {
        StringBuilder head = new StringBuilder("#version 450\n");
        StringBuilder body = new StringBuilder();
        int nextOutput = 0;
        String lastTargets = null;
        for (Item item : items) {
            switch (item.kind) {
                case DIRECTIVE -> {
                    String t = item.text.trim();
                    Matcher rt = RENDER_TARGETS.matcher(t);
                    if (rt.matches()) {
                        lastTargets = rt.group(1);
                    } else if (t.startsWith("#version") || t.startsWith("#extension") || t.startsWith("#line") || t.startsWith("#pragma")) {
                        // dropped: ours is 450, its extensions are core there, and line numbers are not mapped back
                    } else {
                        body.append(item.text).append('\n');
                    }
                }
                case BLOCK -> body.append(storageBlock(item.text)).append('\n');
                case DECLARATION -> {
                    Decl d = parseDecl(item.text);
                    if (d == null) {
                        body.append(item.text).append('\n');
                    } else if (d.has("uniform")) {
                        if (OPAQUE.matcher(d.type).matches()) {
                            for (String decl : d.declarators) {
                                String declarator = declaratorParts(decl)[0];
                                Opaque o = opaques.get(baseName(declarator));
                                body.append(layout(d.layout, "set = 1, binding = " + o.binding)).append(d.qualifierText(Set.of()))
                                        .append(d.type).append(' ').append(declarator).append(";\n");
                            }
                        }
                        // loose uniforms are members of the block
                    } else if (isVarying(stage, d)) {
                        boolean input = isInput(stage, d);
                        String keyword = input ? "in " : "out ";
                        for (String decl : d.declarators) {
                            String declarator = declaratorParts(decl)[0];
                            Integer loc = varyingLocations.get(baseName(declarator));
                            body.append(layout(stripLocation(d.layout), "location = " + loc))
                                    .append(d.qualifierText(Set.of("in", "out", "varying", "attribute"))).append(keyword)
                                    .append(d.type).append(' ').append(declarator).append(";\n");
                        }
                    } else if (stage == Stage.VERTEX && (d.has("in") || d.has("attribute")) && !d.declarators.isEmpty()) {
                        for (String decl : d.declarators) {
                            String declarator = declaratorParts(decl)[0];
                            String n = baseName(declarator);
                            int loc = attributes.computeIfAbsent(n, k -> ATTRIBUTES.getOrDefault(k,
                                    FIRST_FREE_ATTRIBUTE + (int) attributes.keySet().stream().filter(a -> !ATTRIBUTES.containsKey(a)).count()));
                            attributeTypes.put(n, d.type);
                            body.append(layout(stripLocation(d.layout), "location = " + loc))
                                    .append(d.qualifierText(Set.of("in", "attribute"))).append("in ").append(d.type).append(' ').append(declarator).append(";\n");
                        }
                    } else if (stage == Stage.FRAGMENT && d.has("out") && !d.declarators.isEmpty()) {
                        for (String decl : d.declarators) {
                            String declarator = declaratorParts(decl)[0];
                            String n = baseName(declarator);
                            int loc;
                            Matcher explicit = d.layout == null ? null : LOCATION.matcher(d.layout);
                            Matcher oc = OUT_COLOR.matcher(n);
                            if (explicit != null && explicit.find()) loc = Integer.parseInt(explicit.group(1));
                            else if (oc.matches()) loc = Integer.parseInt(oc.group(1));
                            else loc = nextOutput;
                            nextOutput = Math.max(nextOutput, loc + 1);
                            body.append(layout(stripLocation(d.layout), "location = " + loc)).append(d.qualifierText(Set.of("out")))
                                    .append("out ").append(d.type).append(' ').append(declarator).append(";\n");
                        }
                    } else {
                        body.append(item.text).append('\n');
                    }
                }
            }
        }

        String code = body.toString();
        // Output lists written inside functions (as most packs write them, next to the writes): the last one counts.
        Matcher inBody = RENDER_TARGETS.matcher(code);
        while (inBody.find()) lastTargets = inBody.group(1);
        code = Pattern.compile("^[ \\t]*#pragma\\b.*$", Pattern.MULTILINE).matcher(code).replaceAll("");
        // Compatibility built-ins.
        Set<Integer> fragData = new TreeSet<>();
        if (stage == Stage.FRAGMENT) {
            Matcher fd = FRAG_DATA.matcher(code);
            while (fd.find()) fragData.add(Integer.parseInt(fd.group(1)));
            code = FRAG_DATA.matcher(code).replaceAll("hz_FragData$1");
            if (code.matches("(?s).*\\bgl_FragColor\\b.*")) {
                fragData.add(0);
                code = code.replaceAll("\\bgl_FragColor\\b", "hz_FragData0");
            }
            if (code.contains("gl_FragData")) notes.add("gl_FragData indexed by a non-constant");
            code = code.replaceAll("\\bgl_Color\\b", "hz_v_Color");
            // 2026-12-08 (Noble's gbuffers_water passes gl_FragDepth to a function before any write): GL leaves an unwritten
            // gl_FragDepth undefined, but SPIR-V needs DepthReplacing, which glslang declares only for a write it sees in main; it
            // starts as the fragment's own depth, what GL drivers read there
            if (Pattern.compile("\\bgl_FragDepth\\b").matcher(code).find() && MAIN.matcher(code).find()) {
                code = MAIN.matcher(code).replaceFirst("void hz_fragMain()")
                        + "\nvoid main() {\n    gl_FragDepth = gl_FragCoord.z;\n    hz_fragMain();\n}\n";
            }
        } else if (stage == Stage.VERTEX) {
            code = code.replaceAll("\\bftransform\\s*\\(\\s*\\)", "(hz_ModelViewProjectionMatrix * vec4(hz_in_Position, 1.0))")
                    .replaceAll("\\bgl_Vertex\\b", "vec4(hz_in_Position, 1.0)")
                    .replaceAll("\\bgl_Color\\b", "hz_in_Color")
                    .replaceAll("\\bgl_Normal\\b", "hz_in_Normal")
                    .replaceAll("\\bgl_MultiTexCoord0\\b", "vec4(hz_in_UV0, 0.0, 1.0)")
                    .replaceAll("\\bgl_MultiTexCoord[12]\\b", "vec4(hz_in_UV2, 0.0, 1.0)")
                    .replaceAll("\\bgl_MultiTexCoord[3-7]\\b", "vec4(0.0, 0.0, 0.0, 1.0)")
                    .replaceAll("\\bgl_FrontColor\\b", "hz_v_Color")
                    .replaceAll("\\bgl_VertexID\\b", "gl_VertexIndex")
                    .replaceAll("\\bgl_InstanceID\\b", "gl_InstanceIndex");
            code = MAIN.matcher(code).replaceFirst("void hz_main()");
            // A stage that reads both a compatibility attribute and its core name reads one input at that location.
            String[][] aliases = {{"hz_in_Position", "vaPosition", "vaPosition"}, {"hz_in_Color", "vaColor", "vaColor"}, {"hz_in_UV0", "vaUV0", "vaUV0"},
                    {"hz_in_UV2", "vaUV2", "vec2(vaUV2)"}, {"hz_in_Normal", "vaNormal", "vaNormal"}};
            for (String[] a : aliases) {
                if (code.contains(a[0]) && Pattern.compile("\\b" + a[1] + "\\b").matcher(code).find()) code = code.replace(a[0], a[2]);
            }
        }
        code = code.replaceAll("\\bgl_TexCoord\\b", "hz_v_TexCoord").replaceAll("\\bgl_FogFragCoord\\b", "hz_v_FogFragCoord");
        for (String[] s : STATE) code = code.replaceAll("\\b" + s[0] + "\\b", s[1]);

        head.append(PRELUDE);
        if (!members.isEmpty()) {
            head.append("layout(std140, set = 0, binding = 0) uniform HzUniforms {\n");
            for (String m : members) head.append("    ").append(m).append('\n');
            head.append("};\n");
        }
        if (stage == Stage.VERTEX) {
            for (String[] a : CORE_ATTRIBUTES) {
                if (!attributes.containsKey(a[0]) && Pattern.compile("\\b" + a[0] + "\\b").matcher(code).find()) {
                    attributes.put(a[0], ATTRIBUTES.get(a[0]));
                    attributeTypes.put(a[0], a[1]);
                    head.append("layout(location = ").append(ATTRIBUTES.get(a[0])).append(") in ").append(a[1]).append(' ').append(a[0]).append(";\n");
                }
            }
            for (String[] a : new String[][]{{"hz_in_Position", "vec3"}, {"hz_in_Color", "vec4"}, {"hz_in_UV0", "vec2"}, {"hz_in_UV2", "vec2"}, {"hz_in_Normal", "vec3"}}) {
                if (code.contains(a[0])) {
                    attributes.put(a[0], ATTRIBUTES.get(a[0]));
                    attributeTypes.put(a[0], a[1]);
                    head.append("layout(location = ").append(ATTRIBUTES.get(a[0])).append(") in ").append(a[1]).append(' ').append(a[0]).append(";\n");
                }
            }
        }
        if (stage == Stage.VERTEX || stage == Stage.FRAGMENT) {
            String dir = stage == Stage.VERTEX ? "out" : "in";
            if (varyingLocations.containsKey("hz_v_Color") && code.contains("hz_v_Color")) {
                head.append("layout(location = ").append(varyingLocations.get("hz_v_Color")).append(") ").append(dir).append(" vec4 hz_v_Color;\n");
            }
            if (varyingLocations.containsKey("hz_v_TexCoord") && code.contains("hz_v_TexCoord")) {
                head.append("layout(location = ").append(varyingLocations.get("hz_v_TexCoord")).append(") ").append(dir).append(" vec4 hz_v_TexCoord[8];\n");
            }
            if (varyingLocations.containsKey("hz_v_FogFragCoord") && code.contains("hz_v_FogFragCoord")) {
                head.append("layout(location = ").append(varyingLocations.get("hz_v_FogFragCoord")).append(") ").append(dir).append(" float hz_v_FogFragCoord;\n");
            }
        }
        for (int i : fragData) head.append("layout(location = ").append(i).append(") out vec4 hz_FragData").append(i).append(";\n");

        // GL's clip depth (-w..w) to Vulkan's (0..w) where the position is final: after the vertex stage, or at each vertex a
        // geometry stage emits (Arc's vertex stage hands it a shadow view position, which it projects per cascade)
        if (stage == Stage.GEOMETRY) code = EMIT_VERTEX.matcher(code).replaceAll("hz_EmitVertex()");
        StringBuilder text = new StringBuilder(head);
        if (stage == Stage.GEOMETRY) text.append(HZ_EMIT_VERTEX);
        text.append(code);
        if (stage == Stage.VERTEX) {
            text.append(geometryStage ? "\nvoid main() {\n    hz_main();\n}\n"
                    : "\nvoid main() {\n    hz_main();\n    gl_Position.z = (gl_Position.z + gl_Position.w) * 0.5;\n}\n");
        }

        int[] targets;
        if (lastTargets != null && !lastTargets.isEmpty()) {
            String[] parts = lastTargets.split(",");
            targets = new int[parts.length];
            for (int i = 0; i < parts.length; i++) targets[i] = Integer.parseInt(parts[i].trim());
        } else {
            int count = Math.max(nextOutput, fragData.isEmpty() ? 0 : ((TreeSet<Integer>) fragData).last() + 1);
            targets = new int[count];
            for (int i = 0; i < count; i++) targets[i] = i;
        }
        return new StageOutput(text.toString(), stage == Stage.FRAGMENT ? targets : new int[0]);
    }

    /** Whether a varying declaration is an input of this stage ({@code varying} is the vertex stage's output, the fragment stage's input). */
    private static boolean isInput(Stage stage, Decl d) {
        return d.has("in") || d.has("attribute") || stage == Stage.FRAGMENT && d.has("varying");
    }

    /** Whether a declaration is a varying of this stage: one passed between stages, not an attribute or a fragment output. */
    private static boolean isVarying(Stage stage, Decl d) {
        if (d.declarators.isEmpty() || d.has("uniform") || d.has("buffer") || d.has("shared")) return false;
        boolean in = d.has("in") || d.has("attribute");
        boolean out = d.has("out");
        boolean varying = d.has("varying");
        return switch (stage) {
            case VERTEX -> out || varying;
            case FRAGMENT -> in || varying;
            case GEOMETRY -> in || out || varying;
            case COMPUTE -> false;
        };
    }

    /**
     * A shader storage block in set 2 at its binding (0 without one), where PackPost binds the pack's buffer objects; any other
     * block as it is.
     */
    static String storageBlock(String text) {
        int brace = text.indexOf('{');
        if (brace < 0 || !BUFFER_HEAD.matcher(text.substring(0, brace)).find()) return text;
        String head = text.substring(0, brace);
        Matcher layout = LAYOUT_QUALIFIER.matcher(head);
        boolean has = layout.find();
        List<String> parts = new ArrayList<>();
        boolean bound = false;
        if (has) {
            for (String p : splitTopLevel(layout.group(1), ',')) {
                String t = p.trim();
                if (t.startsWith("set")) continue;
                bound |= t.startsWith("binding");
                if (!t.isEmpty()) parts.add(t);
            }
        }
        if (!bound) parts.add("binding = 0");
        parts.add("set = 2");
        String qualifier = "layout(" + String.join(", ", parts) + ")";
        String newHead = has ? head.substring(0, layout.start()) + qualifier + head.substring(layout.end()) : qualifier + " " + head.stripLeading();
        return newHead + text.substring(brace);
    }

    /** A storage block's binding (0 without one), or -1 for another block. */
    static int storageBinding(String text) {
        int brace = text.indexOf('{');
        if (brace < 0) return -1;
        String head = text.substring(0, brace);
        if (!BUFFER_HEAD.matcher(head).find()) return -1;
        Matcher layout = LAYOUT_QUALIFIER.matcher(head);
        Matcher b = layout.find() ? BINDING.matcher(layout.group(1)) : null;
        return b != null && b.find() ? Integer.parseInt(b.group(1)) : 0;
    }

    private static String layout(String existing, String add) {
        if (existing == null || existing.isBlank()) return "layout(" + add + ") ";
        return "layout(" + existing + ", " + add + ") ";
    }

    private static String stripLocation(String layout) {
        if (layout == null) return null;
        List<String> kept = new ArrayList<>();
        for (String p : splitTopLevel(layout, ',')) if (!p.trim().startsWith("location")) kept.add(p.trim());
        return kept.isEmpty() ? null : String.join(", ", kept);
    }

    /** {@code name[4] = x} into {@code name[4]} and {@code x} (null without an initialiser). */
    private static String[] declaratorParts(String decl) {
        int depth = 0;
        for (int i = 0; i < decl.length(); i++) {
            char c = decl.charAt(i);
            if (c == '(' || c == '[') depth++;
            else if (c == ')' || c == ']') depth--;
            else if (c == '=' && depth == 0) return new String[]{decl.substring(0, i).trim(), decl.substring(i + 1).trim()};
        }
        return new String[]{decl.trim(), null};
    }

    private static String baseName(String declarator) {
        int b = declarator.indexOf('[');
        return (b < 0 ? declarator : declarator.substring(0, b)).trim();
    }

    private static String stripLastArray(String declarator) {
        int b = declarator.lastIndexOf('[');
        return b < 0 ? declarator : declarator.substring(0, b).trim();
    }

    /** The interface locations a varying of this type and declarator takes. */
    static int slots(String type, String declarator, Map<String, Integer> structs) {
        // An array written on the type (Noble: "flat out vec3[9] coefficients") counts as one written on the name
        int bracket = type.indexOf('[');
        if (bracket >= 0) return slots(type.substring(0, bracket).strip(), declarator + type.substring(bracket), structs);
        int per = switch (type) {
            case "mat2", "mat2x2", "mat2x3", "mat2x4" -> 2;
            case "mat3", "mat3x3", "mat3x2", "mat3x4" -> 3;
            case "mat4", "mat4x4", "mat4x2", "mat4x3" -> 4;
            default -> structs.getOrDefault(type, 1);
        };
        int count = 1;
        Matcher m = Pattern.compile("\\[\\s*(\\d+)\\s*\\]").matcher(declarator);
        while (m.find()) count *= Integer.parseInt(m.group(1));
        return per * count;
    }

    /** std140 alignment and size of a block member of this type and declarator, or null for a type it does not know. */
    static int[] std140(String type, String declarator) {
        int align, size;
        boolean array = declarator.contains("[");
        switch (type) {
            case "float", "int", "uint", "bool" -> { align = 4; size = 4; }
            case "vec2", "ivec2", "uvec2", "bvec2" -> { align = 8; size = 8; }
            case "vec3", "ivec3", "uvec3", "bvec3" -> { align = 16; size = 12; }
            case "vec4", "ivec4", "uvec4", "bvec4" -> { align = 16; size = 16; }
            case "mat2", "mat2x2", "mat3x2", "mat4x2" -> { align = 16; size = 16 * columns(type); }
            case "mat3", "mat3x3", "mat2x3", "mat4x3", "mat4", "mat4x4", "mat2x4", "mat3x4" -> { align = 16; size = 16 * columns(type); }
            case "HzFog" -> { align = 16; size = 32; }
            default -> {
                return null;
            }
        }
        if (!array) return new int[]{align, size};
        int count = 1;
        Matcher m = Pattern.compile("\\[\\s*(\\d+)\\s*\\]").matcher(declarator);
        boolean any = false;
        while (m.find()) {
            count *= Integer.parseInt(m.group(1));
            any = true;
        }
        if (!any) return null;
        int stride = (size + 15) / 16 * 16;
        return new int[]{16, stride * count};
    }

    private static int columns(String matrix) {
        return matrix.charAt(3) - '0';
    }

    /** Parses a global declaration, or returns null for one this does not understand (kept as written). */
    private static Decl parseDecl(String text) {
        String t = text.trim();
        if (t.endsWith(";")) t = t.substring(0, t.length() - 1).trim();
        if (t.isEmpty() || t.contains("{")) return null;
        String layout = null;
        List<String> qualifiers = new ArrayList<>();
        int i = 0;
        while (i < t.length()) {
            while (i < t.length() && Character.isWhitespace(t.charAt(i))) i++;
            if (t.startsWith("layout", i) && t.substring(i + 6).trim().startsWith("(")) {
                int open = t.indexOf('(', i);
                int close = matching(t, open, '(', ')');
                if (close < 0) return null;
                String inner = t.substring(open + 1, close).trim();
                layout = layout == null ? inner : layout + ", " + inner;
                i = close + 1;
                continue;
            }
            int j = i;
            while (j < t.length() && (Character.isLetterOrDigit(t.charAt(j)) || t.charAt(j) == '_')) j++;
            if (j == i) return null;
            String word = t.substring(i, j);
            if (QUALIFIERS.contains(word)) {
                qualifiers.add(word);
                i = j;
                continue;
            }
            String type = word;
            String rest = t.substring(j).trim();
            // an array type (float[4] x) keeps its brackets with the type
            if (rest.startsWith("[")) {
                int close = rest.indexOf(']');
                type += rest.substring(0, close + 1);
                rest = rest.substring(close + 1).trim();
            }
            if (rest.startsWith("(")) return null; // a prototype or an expression
            List<String> declarators = new ArrayList<>();
            if (!rest.isEmpty()) for (String p : splitTopLevel(rest, ',')) declarators.add(p.trim());
            return new Decl(layout, qualifiers, type, declarators);
        }
        // only qualifiers: "layout(local_size_x = 8) in"
        return new Decl(layout, qualifiers, "", List.of());
    }

    private static int matching(String s, int open, char o, char c) {
        int depth = 0;
        for (int i = open; i < s.length(); i++) {
            if (s.charAt(i) == o) depth++;
            else if (s.charAt(i) == c && --depth == 0) return i;
        }
        return -1;
    }

    private static List<String> splitTopLevel(String s, char sep) {
        List<String> out = new ArrayList<>();
        int depth = 0, start = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '(' || c == '[' || c == '{') depth++;
            else if (c == ')' || c == ']' || c == '}') depth--;
            else if (c == sep && depth == 0) {
                out.add(s.substring(start, i));
                start = i + 1;
            }
        }
        out.add(s.substring(start));
        return out;
    }

    private static final Pattern CALL = Pattern.compile("\\b([A-Za-z_]\\w*)\\s*\\(");
    private static final Pattern PROTOTYPE = Pattern.compile("^\\s*(?:\\w+\\s+)+(\\w+)\\s*\\([^;{=]*\\)\\s*;\\s*$");

    /**
     * Removes the functions nothing calls (and their prototypes), until none is left. A pack may keep a function its stage never
     * calls that does not compile (Arc's lightning.glsl reads an undeclared lightPos under IS_IRIS): GL drivers that drop dead code
     * first let it through, glslang does not.
     */
    /**
     * Removes the image uniforms nothing reads any more (after dropUncalledFunctions). Arc declares imgSceneLights in every program
     * that includes its lighting buffers, though only its colored lighting option makes the image (shaders.properties image.NAME).
     */
    static void dropUnusedImages(List<Item> items) {
        for (int i = items.size() - 1; i >= 0; i--) {
            Item item = items.get(i);
            if (item.kind != Kind.DECLARATION) continue;
            Decl d = parseDecl(item.text);
            if (d == null || !d.has("uniform") || !d.type.matches("[iu]?image\\w*") || d.declarators.size() != 1) continue;
            Pattern use = Pattern.compile("\\b" + Pattern.quote(baseName(declaratorParts(d.declarators.get(0))[0])) + "\\b");
            boolean used = false;
            for (int j = 0; j < items.size() && !used; j++) used = j != i && use.matcher(items.get(j).text).find();
            if (!used) items.remove(i);
        }
    }

    static void dropUncalledFunctions(List<Item> items) {
        int n = items.size();
        String[] defined = new String[n];
        List<Set<String>> calls = new ArrayList<>(n);
        Map<String, Integer> callers = new LinkedHashMap<>();
        for (int i = 0; i < n; i++) {
            Item item = items.get(i);
            String body = item.text;
            if (item.kind == Kind.BLOCK && item.text.trim().endsWith("}")) {
                int brace = item.text.indexOf('{');
                String head = item.text.substring(0, brace).replaceAll("layout\\s*\\([^)]*\\)", "");
                int paren = head.indexOf('(');
                if (paren > 0 && head.indexOf('=') < 0) {
                    Matcher m = Pattern.compile("(\\w+)\\s*$").matcher(head.substring(0, paren));
                    if (m.find()) {
                        defined[i] = m.group(1);
                        body = item.text.substring(brace);
                    }
                }
            } else if (item.kind == Kind.DECLARATION && PROTOTYPE.matcher(item.text).matches()) {
                calls.add(Set.of());
                continue;
            }
            Set<String> called = new LinkedHashSet<>();
            Matcher m = CALL.matcher(body);
            while (m.find()) called.add(m.group(1));
            calls.add(called);
            for (String c : called) callers.merge(c, 1, Integer::sum);
        }
        boolean[] dropped = new boolean[n];
        boolean changed = true;
        while (changed) {
            changed = false;
            for (int i = 0; i < n; i++) {
                if (dropped[i] || defined[i] == null || defined[i].equals("main")) continue;
                if (callers.getOrDefault(defined[i], 0) > 0) continue;
                dropped[i] = true;
                changed = true;
                for (String c : calls.get(i)) callers.merge(c, -1, Integer::sum);
            }
        }
        Set<String> gone = new java.util.HashSet<>();
        for (int i = 0; i < n; i++) if (dropped[i]) gone.add(defined[i]);
        for (int i = 0; i < n; i++) if (defined[i] != null && !dropped[i]) gone.remove(defined[i]);
        if (gone.isEmpty()) return;
        for (int i = n - 1; i >= 0; i--) {
            Item item = items.get(i);
            if (dropped[i]) items.remove(i);
            else if (item.kind == Kind.DECLARATION) {
                Matcher pm = PROTOTYPE.matcher(item.text);
                if (pm.matches() && gone.contains(pm.group(1))) items.remove(i);
            }
        }
    }

    /** Splits preprocessed GLSL into its top-level items. */
    private static List<Item> split(String src) {
        List<Item> items = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        int depth = 0;
        boolean sawFunctionHead = false;
        int i = 0, n = src.length();
        boolean lineStart = true;
        while (i < n) {
            char c = src.charAt(i);
            if (lineStart && depth == 0 && c == '#') {
                int end = i;
                while (end < n) {
                    int nl = src.indexOf('\n', end);
                    if (nl < 0) {
                        end = n;
                        break;
                    }
                    if (nl > 0 && src.charAt(nl - 1) == '\\') {
                        end = nl + 1;
                        continue;
                    }
                    end = nl;
                    break;
                }
                if (!cur.toString().isBlank()) {
                    // a directive in the middle of a declaration: keep it inside
                    cur.append(src, i, end).append('\n');
                } else {
                    items.add(new Item(Kind.DIRECTIVE, src.substring(i, end)));
                    cur.setLength(0);
                }
                i = end;
                continue;
            }
            if (c == '\n') {
                lineStart = true;
                cur.append(c);
                i++;
                continue;
            }
            if (!Character.isWhitespace(c)) lineStart = false;
            cur.append(c);
            if (c == '{') {
                if (depth == 0) {
                    String head = cur.substring(0, cur.length() - 1);
                    String h = head.replaceAll("layout\\s*\\([^)]*\\)", "").trim();
                    sawFunctionHead = h.contains("(");
                }
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0 && sawFunctionHead) {
                    items.add(new Item(Kind.BLOCK, cur.toString()));
                    cur.setLength(0);
                    sawFunctionHead = false;
                }
            } else if (c == ';' && depth == 0) {
                String text = cur.toString();
                items.add(new Item(text.contains("{") ? Kind.BLOCK : Kind.DECLARATION, text));
                cur.setLength(0);
            }
            i++;
        }
        if (!cur.toString().isBlank()) items.add(new Item(Kind.BLOCK, cur.toString()));
        return items;
    }
}
