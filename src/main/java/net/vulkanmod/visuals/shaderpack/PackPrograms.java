package net.vulkanmod.visuals.shaderpack;

import org.lwjgl.util.shaderc.Shaderc;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.lwjgl.system.MemoryUtil.memFree;
import static org.lwjgl.system.MemoryUtil.memUTF8;

/** A dimension's programs as stage files (spec 1.3), and their load: expand, preprocess, translate, compile to SPIR-V. */
public final class PackPrograms {
    private PackPrograms() {
    }

    /** A program's name and the pack path of each stage file it has. */
    public record Files(String name, Map<PackGlslTranslator.Stage, String> stages) {
    }

    /** The compiled program: its translation and each stage's SPIR-V words. */
    public record Compiled(PackGlslTranslator.Program program, Map<PackGlslTranslator.Stage, ByteBuffer> spirv) {
    }

    /** Program names of the base format (spec 2.2); other files are mod integrations (dh_, clrwl_, voxy) or includes. */
    private static final java.util.regex.Pattern BASE_FORMAT = java.util.regex.Pattern.compile(
            "^(gbuffers_\\w+|shadow(_\\w+)?|shadowcomp\\d*|prepare\\d*|deferred\\d*|composite\\d*|final|begin\\d*|setup\\d*)(_[a-z])?$");

    /** The base-format programs of a dimension folder that {@code shaders.properties} leaves enabled. */
    public static List<Files> enabled(ShaderPack pack, String folder, PackProperties properties, Map<String, String> macros) {
        List<Files> out = new ArrayList<>();
        for (Files f : list(pack, folder)) {
            String base = f.name().endsWith(".csh") ? f.name().substring(0, f.name().length() - 4) : f.name();
            if (!BASE_FORMAT.matcher(base).matches() || base.endsWith("_voxels")) continue;
            String program = base.replaceFirst("_[a-z]$", "");
            if (!properties.programEnabled(folder, program, macros)) continue;
            out.add(f);
        }
        return out;
    }

    /**
     * 2026-12-10: the pack's Distant Horizons programs Iris draws DH's LODs with (dh_terrain, dh_water, and dh_shadow into the shadow
     * map) that shaders.properties leaves enabled.
     */
    public static List<Files> dhPrograms(ShaderPack pack, String folder, PackProperties properties, Map<String, String> macros) {
        List<Files> out = new ArrayList<>();
        for (Files f : list(pack, folder)) {
            if (!f.name().equals("dh_terrain") && !f.name().equals("dh_water") && !f.name().equals("dh_shadow")) continue;
            if (!properties.programEnabled(folder, f.name(), macros)) continue;
            out.add(f);
        }
        return out;
    }

    /**
     * Iris declares dhMaterialId (DH's block material id, an int attribute) in a DH program's vertex stage itself; packs use it
     * undeclared. Declared right after the #version line.
     */
    static String withDhMaterialId(String text) {
        String declaration = "in int dhMaterialId;\n";
        if (!text.startsWith("#version")) return declaration + text;
        int line = text.indexOf('\n');
        return line < 0 ? text + "\n" + declaration : text.substring(0, line + 1) + declaration + text.substring(line + 1);
    }

    /**
     * 2026-12-10 (Noble's DH_TEXTURES): newer Iris gives a DH program dh_hasTexture() and dh_sampleTexture() for LODs DH draws
     * with block textures. Distant Horizons gives no textures here, so a stage that calls them and does not define them gets
     * dh_hasTexture() false, and the pack its own untextured LOD colour.
     */
    static String withDhTextureStubs(String text) {
        if (!java.util.regex.Pattern.compile("\\bdh_hasTexture\\s*\\(").matcher(text).find()
                || java.util.regex.Pattern.compile("\\bbool\\s+dh_hasTexture\\s*\\(").matcher(text).find()) return text;
        String stubs = "bool dh_hasTexture() { return false; }\nvec4 dh_sampleTexture() { return vec4(1.0); }\n";
        // After the #version and #extension lines, before any code that may call them
        int at = 0;
        for (String line : text.split("\n", -1)) {
            String t = line.strip();
            if (!(t.startsWith("#version") || t.startsWith("#extension") || t.isEmpty())) break;
            at += line.length() + 1;
        }
        at = Math.min(at, text.length());
        return text.substring(0, at) + stubs + text.substring(at);
    }

    /**
     * The programs in a dimension folder: every name with a vertex or fragment file (with a geometry file beside them where
     * there is one), and every compute file as a program of its own.
     */
    public static List<Files> list(ShaderPack pack, String folder) {
        Map<String, Map<PackGlslTranslator.Stage, String>> byName = new TreeMap<>();
        String prefix = folder.isEmpty() ? "" : folder + "/";
        for (String file : pack.list(folder)) {
            int dot = file.lastIndexOf('.');
            if (dot < 0) continue;
            String base = file.substring(0, dot);
            String ext = file.substring(dot + 1);
            for (PackGlslTranslator.Stage s : PackGlslTranslator.Stage.values()) {
                if (!s.extension.equals(ext)) continue;
                String key = s == PackGlslTranslator.Stage.COMPUTE ? base + ".csh" : base;
                byName.computeIfAbsent(key, k -> new EnumMap<>(PackGlslTranslator.Stage.class)).put(s, prefix + file);
            }
        }
        List<Files> out = new ArrayList<>();
        byName.forEach((k, v) -> out.add(new Files(k, v)));
        return out;
    }

    private static final java.util.regex.Pattern FORMAT_PRAGMA = java.util.regex.Pattern.compile("#pragma\\s*hz_format\\s*(\\w+?)Format\\s*(\\w+)");
    private static final java.util.regex.Pattern CONST_PRAGMA = java.util.regex.Pattern.compile("(?m)^\\s*#pragma\\s*hz_const\\s*(\\w+?)\\s*=\\s*(.+?)\\s*$");
    private static final java.util.regex.Pattern CONST = java.util.regex.Pattern.compile(
            "(?m)^\\s*const\\s+(?:bool|int|float|vec2|vec3|vec4|ivec2|ivec3)\\s+(\\w+)\\s*=\\s*([^;]+);");

    /** A translated program and the settings its stage files carry: buffer formats and the configuration constants (spec 1.7). */
    public record Translated(PackGlslTranslator.Program program, Map<String, String> settings) {
    }

    /** Translates a program and reads its settings ({@code colortex0Format}, {@code colortex1Clear}, {@code sunPathRotation}...). */
    public static Translated translateWithSettings(ShaderPack pack, Files files, Map<String, String> macros) throws PackPreprocessor.PackException {
        Map<PackGlslTranslator.Stage, String> pre = new EnumMap<>(PackGlslTranslator.Stage.class);
        Map<String, String> settings = new java.util.LinkedHashMap<>();
        for (Map.Entry<PackGlslTranslator.Stage, String> e : files.stages().entrySet()) {
            PackPreprocessor.Result r = PackPreprocessor.preprocess(PackPreprocessor.expand(pack, e.getValue()), e.getValue(), new java.util.LinkedHashMap<>(macros));
            java.util.regex.Matcher f = FORMAT_PRAGMA.matcher(r.text());
            while (f.find()) settings.put(f.group(1) + "Format", f.group(2));
            java.util.regex.Matcher c = CONST.matcher(r.text());
            while (c.find()) settings.putIfAbsent(c.group(1), c.group(2).trim());
            // Buffer settings from block comments (PackPreprocessor.commentsToPragmas)
            java.util.regex.Matcher k = CONST_PRAGMA.matcher(r.text());
            while (k.find()) settings.putIfAbsent(k.group(1), k.group(2));
            String text = !files.name().startsWith("dh_") ? r.text()
                    : e.getKey() == PackGlslTranslator.Stage.VERTEX ? withDhMaterialId(r.text()) : withDhTextureStubs(r.text());
            pre.put(e.getKey(), PackGlslTranslator.renameReserved(text, r.version()));
        }
        return new Translated(PackGlslTranslator.translate(files.name(), pre), settings);
    }

    /** Translates a program; the macros are the standard ones plus the option values. */
    public static PackGlslTranslator.Program translate(ShaderPack pack, Files files, Map<String, String> macros) throws PackPreprocessor.PackException {
        Map<PackGlslTranslator.Stage, String> pre = new EnumMap<>(PackGlslTranslator.Stage.class);
        for (Map.Entry<PackGlslTranslator.Stage, String> e : files.stages().entrySet()) {
            Map<String, String> stageMacros = new java.util.LinkedHashMap<>(macros);
            PackPreprocessor.Result r = PackPreprocessor.preprocess(PackPreprocessor.expand(pack, e.getValue()), e.getValue(), stageMacros);
            pre.put(e.getKey(), PackGlslTranslator.renameReserved(r.text(), r.version()));
        }
        return PackGlslTranslator.translate(files.name(), pre);
    }

    private static final java.util.regex.Pattern DISCARD_MAIN =
            java.util.regex.Pattern.compile("\\bvoid\\s+main\\s*\\(\\s*(?:void)?\\s*\\)\\s*\\{\\s*discard\\s*;");

    /**
     * Whether the pack's gbuffers_clouds throws every fragment away, as BSL's does while it draws its own clouds in deferred1:
     * OptiFine draws vanilla's clouds with that program, so none show, where the merged vanilla picture would still hold them.
     */
    public static boolean cloudsDiscarded(ShaderPack pack, List<Files> enabled, Map<String, String> macros) {
        for (Files f : enabled) {
            if (!f.name().equals("gbuffers_clouds")) continue;
            String path = f.stages().get(PackGlslTranslator.Stage.FRAGMENT);
            if (path == null) return false;
            try {
                String text = PackPreprocessor.preprocess(PackPreprocessor.expand(pack, path), path, new java.util.LinkedHashMap<>(macros)).text();
                return DISCARD_MAIN.matcher(text).find();
            } catch (PackPreprocessor.PackException unreadable) {
                return false;
            }
        }
        return false;
    }

    /**
     * Compiles one translated stage into SPIR-V; the result buffer is the caller's to free with {@code memFree}. A stage whose
     * texel offset is not a constant (Arc passes {@code textureLodOffset} a function's {@code const in ivec2}, which GL drivers
     * take and SPIR-V does not) is compiled again with the offset calls as plain reads at the offset texel.
     */
    public static ByteBuffer compile(String name, String source, PackGlslTranslator.Stage stage) throws PackPreprocessor.PackException {
        Map<String, Object> cached = CACHE.get();
        if (cached != null) {
            Object hit = cached.get(cacheKey(source, stage));
            if (hit instanceof byte[] words) {
                ByteBuffer copy = org.lwjgl.system.MemoryUtil.memAlloc(words.length);
                copy.put(words).flip();
                return copy;
            }
            if (hit instanceof String error) throw new PackPreprocessor.PackException(error);
            MISSES.get()[0]++;
        }
        return compileFresh(name, source, stage);
    }

    /**
     * 2026-12-08 (the user: "처음 적용하면 게임이 멈추는 경우, 백그라운드로 컴파일을 옮기고"): what a pack's load compiled ahead on the
     * loader's threads (precompile), read by compile while its Vulkan objects are made on the loader's thread (withCache, per thread): a stage's
     * SPIR-V words by its source, or the error compiling it gave.
     */
    private static final ThreadLocal<Map<String, Object>> CACHE = new ThreadLocal<>();
    private static final ThreadLocal<int[]> MISSES = ThreadLocal.withInitial(() -> new int[1]);

    private static String cacheKey(String source, PackGlslTranslator.Stage stage) {
        return stage.name() + '|' + source;
    }

    /** Compiles source into the cache map into, unless it is there; a failure is kept as its message. Any thread. */
    static void precompile(Map<String, Object> into, String name, String source, PackGlslTranslator.Stage stage) {
        String key = cacheKey(source, stage);
        if (into.containsKey(key)) return;
        try {
            ByteBuffer words = compileFresh(name, source, stage);
            byte[] copy = new byte[words.remaining()];
            words.get(copy);
            memFree(words);
            into.put(key, copy);
        } catch (PackPreprocessor.PackException e) {
            into.put(key, e.getMessage() == null ? name + ": failed" : e.getMessage());
        }
    }

    /** Runs make with compile reading from precompiled; returns what it made and how many stages it compiled itself. */
    static <T> T withCache(Map<String, Object> precompiled, java.util.concurrent.Callable<T> make, int[] misses) throws Exception {
        CACHE.set(precompiled);
        MISSES.get()[0] = 0;
        try {
            return make.call();
        } finally {
            CACHE.remove();
            if (misses != null && misses.length > 0) misses[0] = MISSES.get()[0];
        }
    }

    private static ByteBuffer compileFresh(String name, String source, PackGlslTranslator.Stage stage) throws PackPreprocessor.PackException {
        try {
            return compileOnce(name, source, stage);
        } catch (PackPreprocessor.PackException e) {
            if (e.getMessage() == null || !e.getMessage().contains("'texel offset' : argument must be compile-time constant")) throw e;
            return compileOnce(name, withOffsetReads(source, stage), stage);
        }
    }

    private static final String OFFSET_READS = """
            vec4 hz_textureLodOffset(sampler2D s, vec2 p, float l, ivec2 o) { return textureLod(s, p + vec2(o) / vec2(textureSize(s, int(l))), l); }
            ivec4 hz_textureLodOffset(isampler2D s, vec2 p, float l, ivec2 o) { return textureLod(s, p + vec2(o) / vec2(textureSize(s, int(l))), l); }
            uvec4 hz_textureLodOffset(usampler2D s, vec2 p, float l, ivec2 o) { return textureLod(s, p + vec2(o) / vec2(textureSize(s, int(l))), l); }
            vec4 hz_textureOffset(sampler2D s, vec2 p, ivec2 o) { return texture(s, p + vec2(o) / vec2(textureSize(s, 0))); }
            ivec4 hz_textureOffset(isampler2D s, vec2 p, ivec2 o) { return texture(s, p + vec2(o) / vec2(textureSize(s, 0))); }
            uvec4 hz_textureOffset(usampler2D s, vec2 p, ivec2 o) { return texture(s, p + vec2(o) / vec2(textureSize(s, 0))); }
            float hz_textureOffset(sampler2DShadow s, vec3 p, ivec2 o) { return texture(s, vec3(p.xy + vec2(o) / vec2(textureSize(s, 0)), p.z)); }
            vec4 hz_texelFetchOffset(sampler2D s, ivec2 p, int l, ivec2 o) { return texelFetch(s, p + o, l); }
            ivec4 hz_texelFetchOffset(isampler2D s, ivec2 p, int l, ivec2 o) { return texelFetch(s, p + o, l); }
            uvec4 hz_texelFetchOffset(usampler2D s, ivec2 p, int l, ivec2 o) { return texelFetch(s, p + o, l); }
            """;

    private static final String OFFSET_READS_BIAS = """
            vec4 hz_textureOffset(sampler2D s, vec2 p, ivec2 o, float b) { return texture(s, p + vec2(o) / vec2(textureSize(s, 0)), b); }
            """;

    /** The source with {@code textureLodOffset}, {@code textureOffset} and {@code texelFetchOffset} read through {@link #OFFSET_READS}. */
    static String withOffsetReads(String source, PackGlslTranslator.Stage stage) {
        String[] lines = source.split("\n", -1);
        int after = 0;
        for (int i = 0; i < lines.length; i++) {
            String t = lines[i].strip();
            if (t.startsWith("#version") || t.startsWith("#extension")) after = i + 1;
        }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < lines.length; i++) {
            if (i == after) {
                out.append(OFFSET_READS);
                if (stage == PackGlslTranslator.Stage.FRAGMENT) out.append(OFFSET_READS_BIAS);
                out.append("#define textureLodOffset hz_textureLodOffset\n#define textureOffset hz_textureOffset\n")
                        .append("#define texelFetchOffset hz_texelFetchOffset\n");
            }
            out.append(lines[i]);
            if (i + 1 < lines.length) out.append('\n');
        }
        return out.toString();
    }

    private static ByteBuffer compileOnce(String name, String source, PackGlslTranslator.Stage stage) throws PackPreprocessor.PackException {
        long compiler = Shaderc.shaderc_compiler_initialize();
        long options = Shaderc.shaderc_compile_options_initialize();
        ByteBuffer text = memUTF8(source, false);
        ByteBuffer file = memUTF8(name);
        ByteBuffer entry = memUTF8("main");
        long result = 0L;
        try {
            Shaderc.shaderc_compile_options_set_target_env(options, Shaderc.shaderc_target_env_vulkan, Shaderc.shaderc_env_version_vulkan_1_2);
            Shaderc.shaderc_compile_options_set_optimization_level(options, Shaderc.shaderc_optimization_level_performance);
            int kind = switch (stage) {
                case VERTEX -> Shaderc.shaderc_glsl_vertex_shader;
                case GEOMETRY -> Shaderc.shaderc_glsl_geometry_shader;
                case FRAGMENT -> Shaderc.shaderc_glsl_fragment_shader;
                case COMPUTE -> Shaderc.shaderc_glsl_compute_shader;
            };
            result = Shaderc.shaderc_compile_into_spv(compiler, text, kind, file, entry, options);
            if (result == 0L) throw new PackPreprocessor.PackException(name + ": shaderc returned nothing");
            if (Shaderc.shaderc_result_get_compilation_status(result) != Shaderc.shaderc_compilation_status_success) {
                throw new PackPreprocessor.PackException(name + ": " + Shaderc.shaderc_result_get_error_message(result));
            }
            ByteBuffer bytes = Shaderc.shaderc_result_get_bytes(result).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            int[] words = new int[bytes.remaining() / 4];
            bytes.asIntBuffer().get(words);
            words = PackSpirv.zeroUndefined(words);
            ByteBuffer copy = org.lwjgl.system.MemoryUtil.memAlloc(words.length * 4);
            copy.order(java.nio.ByteOrder.LITTLE_ENDIAN).asIntBuffer().put(words);
            return copy;
        } finally {
            if (result != 0L) Shaderc.shaderc_result_release(result);
            memFree(entry);
            memFree(file);
            memFree(text);
            Shaderc.shaderc_compile_options_release(options);
            Shaderc.shaderc_compiler_release(compiler);
        }
    }

    /** Translates and compiles every stage of a program. */
    public static Compiled load(ShaderPack pack, Files files, Map<String, String> macros) throws PackPreprocessor.PackException {
        PackGlslTranslator.Program p = translate(pack, files, macros);
        Map<PackGlslTranslator.Stage, ByteBuffer> spirv = new EnumMap<>(PackGlslTranslator.Stage.class);
        try {
            for (Map.Entry<PackGlslTranslator.Stage, String> e : p.glsl().entrySet()) {
                spirv.put(e.getKey(), compile(files.name() + "." + e.getKey().extension, e.getValue(), e.getKey()));
            }
        } catch (PackPreprocessor.PackException ex) {
            spirv.values().forEach(org.lwjgl.system.MemoryUtil::memFree);
            throw ex;
        }
        return new Compiled(p, spirv);
    }
}
