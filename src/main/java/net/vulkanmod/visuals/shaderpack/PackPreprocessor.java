package net.vulkanmod.visuals.shaderpack;

import org.lwjgl.util.shaderc.Shaderc;

import java.nio.ByteBuffer;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.lwjgl.system.MemoryUtil.memFree;
import static org.lwjgl.system.MemoryUtil.memUTF8;

/**
 * A stage file of a pack, made into one self-contained GLSL text (spec 1.4 to 1.7):
 * <ol>
 * <li>each file's comments go, except the directive comments, which become {@code #pragma hz_*} lines so that they
 *     survive the GLSL preprocessor and still obey the {@code #if}s around them ({@code DRAWBUFFERS}, {@code RENDERTARGETS},
 *     and {@code const int <buffer>Format = <format>;} written in a block comment);</li>
 * <li>{@code #include} lines are replaced by their files, a leading '/' meaning the shaders folder;</li>
 * <li>the {@code #version} line is noted and replaced by 460, so the front end takes any of the pack's dialects;</li>
 * <li>shaderc's preprocessor then runs with the standard macros and the option values, leaving text with no macro,
 *     conditional or comment left.</li>
 * </ol>
 */
public final class PackPreprocessor {
    private static final Pattern INCLUDE = Pattern.compile("^[ \\t]*#[ \\t]*include[ \\t]+[\"<]([^\">]+)[\">].*$", Pattern.MULTILINE);
    private static final Pattern VERSION = Pattern.compile("^[ \\t]*#[ \\t]*version[ \\t]+(\\d+)[ \\t]*(\\w*).*$", Pattern.MULTILINE);
    private static final Pattern FORMAT_CONST = Pattern.compile("const\\s+int\\s+(\\w+Format)\\s*=\\s*(\\w+)\\s*;");
    /** A buffer's clearing and mipmap settings, which OptiFine reads in block comments too (Photon keeps them all there). */
    private static final Pattern BUFFER_CONST = Pattern.compile(
            "const\\s+(?:bool|vec4)\\s+(\\w+(?:Clear|ClearColor|MipmapEnabled))\\s*=\\s*([^;\\n]+?)\\s*;");
    private static final int MAX_INCLUDE_DEPTH = 32;

    /** The render stages packs compare {@code renderStage} with, each its index (spec 5.4). */
    public static final String[] RENDER_STAGES = {
            "NONE", "SKY", "SUNSET", "CUSTOM_SKY", "SUN", "MOON", "STARS", "VOID", "TERRAIN_SOLID", "TERRAIN_CUTOUT_MIPPED",
            "TERRAIN_CUTOUT", "ENTITIES", "BLOCK_ENTITIES", "DESTROY", "OUTLINE", "DEBUG", "HAND_SOLID", "TERRAIN_TRANSLUCENT",
            "TRIPWIRE", "PARTICLES", "CLOUDS", "RAIN_SNOW", "WORLD_BORDER", "HAND_TRANSLUCENT"};

    private PackPreprocessor() {
    }

    public record Result(String text, int version, String profile) {
    }

    public static final class PackException extends Exception {
        public PackException(String message) {
            super(message);
        }
    }

    /**
     * Whether packs are told they run under Iris (IS_IRIS, IRIS_VERSION and the IRIS_FEATURE_ macros of what PackPost runs: compute
     * programs, storage buffers, custom images). On unless the pick file has the line iris=false (2026-12-08: packs' Iris paths
     * run since begin and shadowcomp programs and shadow-pass voxelization do; Complementary's colored lighting needs it).
     */
    static volatile boolean irisMode = true;

    /**
     * 2026-12-10: Iris's Distant Horizons macros, given to packs while DH's LODs are drawn: DISTANT_HORIZONS, and DH_BLOCK_<material>
     * with DH's block material ids (EDhApiBlockMaterial's), which dh_terrain reads from dhMaterialId.
     */
    public static Map<String, String> distantHorizonsMacros() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("DISTANT_HORIZONS", "");
        String[] materials = {"UNKNOWN", "LEAVES", "STONE", "WOOD", "METAL", "DIRT", "LAVA", "DEEPSLATE", "SNOW", "SAND", "TERRACOTTA",
                "NETHER_STONE", "WATER", "GRASS", "AIR", "ILLUMINATED"};
        for (int i = 0; i < materials.length; i++) m.put("DH_BLOCK_" + materials[i], Integer.toString(i));
        return m;
    }

    /** The standard macros (spec 1.5.1) for Minecraft 1.20.1 on this system; the caller adds option macros. */
    public static Map<String, String> standardMacros() {
        Map<String, String> m = new LinkedHashMap<>();
        if (irisMode) {
            m.put("IS_IRIS", "");
            m.put("IRIS_VERSION", "10811");
            m.put("IRIS_FEATURE_COMPUTE_SHADERS", "");
            m.put("IRIS_FEATURE_SSBO", "");
            m.put("IRIS_FEATURE_CUSTOM_IMAGES", "");
        }
        m.put("MC_VERSION", "12001");
        m.put("MC_GL_VERSION", "330");
        m.put("MC_GLSL_VERSION", "330");
        String os = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT);
        m.put(os.contains("win") ? "MC_OS_WINDOWS" : os.contains("mac") ? "MC_OS_MAC" : os.contains("nux") ? "MC_OS_LINUX" : "MC_OS_OTHER", "");
        m.put("MC_GL_VENDOR_OTHER", "");
        m.put("MC_GL_RENDERER_OTHER", "");
        m.put("MC_RENDER_QUALITY", "1.0");
        m.put("MC_SHADOW_QUALITY", "1.0");
        m.put("MC_HAND_DEPTH", "0.125");
        m.put("MC_NORMAL_MAP", "");
        m.put("MC_SPECULAR_MAP", "");
        m.put("MC_MIPMAP_LEVEL", "4");
        m.put("MAX_COLOR_BUFFERS", "16");
        // GL extensions (spec 1.5.1: MC_GL_<extension> where the driver has it) whose functions Vulkan GLSL 460 has built in, so a
        // pack does not declare its own over them (Arc defines textureQueryLevels without this one, which clashes with ours)
        m.put("MC_GL_ARB_texture_query_levels", "");
        for (int i = 0; i < RENDER_STAGES.length; i++) m.put("MC_RENDER_STAGE_" + RENDER_STAGES[i], Integer.toString(i));
        return m;
    }

    /** The stage file at {@code path}, its includes expanded and its directive comments kept as pragmas, not yet preprocessed. */
    public static String expand(ShaderPack pack, String path) throws PackException {
        return expand(pack, ShaderPack.normalise(path), 0);
    }

    private static String expand(ShaderPack pack, String path, int depth) throws PackException {
        if (depth > MAX_INCLUDE_DEPTH) throw new PackException("#include nested deeper than " + MAX_INCLUDE_DEPTH + " at " + path);
        String text = pack.read(path).orElseThrow(() -> new PackException("missing file " + path));
        text = commentsToPragmas(text.replace("\r\n", "\n").replace('\r', '\n'));
        String folder = path.contains("/") ? path.substring(0, path.lastIndexOf('/') + 1) : "";
        Matcher m = INCLUDE.matcher(text);
        StringBuilder out = new StringBuilder(text.length());
        int last = 0;
        while (m.find()) {
            out.append(text, last, m.start());
            String target = m.group(1);
            String resolved = ShaderPack.normalise(target.startsWith("/") ? target : folder + target);
            out.append(expand(pack, resolved, depth + 1));
            last = m.end();
        }
        out.append(text, last, text.length());
        return out.toString();
    }

    /**
     * Removes comments, keeping their newlines; a block comment holding a directive becomes a {@code #pragma hz_*} line in
     * its place. Line continuations inside comments are not looked at.
     */
    static String commentsToPragmas(String s) {
        StringBuilder out = new StringBuilder(s.length());
        int i = 0, n = s.length();
        while (i < n) {
            char c = s.charAt(i);
            if (c == '/' && i + 1 < n && s.charAt(i + 1) == '/') {
                int end = s.indexOf('\n', i);
                i = end < 0 ? n : end;
            } else if (c == '/' && i + 1 < n && s.charAt(i + 1) == '*') {
                int end = s.indexOf("*/", i + 2);
                String body = s.substring(i + 2, end < 0 ? n : end);
                String pragma = directive(body);
                if (pragma != null) out.append('\n').append(pragma).append('\n');
                else out.append(' ');
                for (int k = 0; k < body.length(); k++) if (body.charAt(k) == '\n') out.append('\n');
                i = end < 0 ? n : end + 2;
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    private static String directive(String body) {
        String t = body.trim();
        if (t.startsWith("DRAWBUFFERS:")) {
            String digits = t.substring("DRAWBUFFERS:".length()).trim();
            StringBuilder list = new StringBuilder();
            for (char d : digits.toCharArray()) {
                if (!Character.isDigit(d)) break;
                if (!list.isEmpty()) list.append(',');
                list.append(d);
            }
            return "#pragma hz_rendertargets " + list;
        }
        if (t.startsWith("RENDERTARGETS:")) {
            return "#pragma hz_rendertargets " + t.substring("RENDERTARGETS:".length()).trim().replaceAll("\\s+", "");
        }
        Matcher m = FORMAT_CONST.matcher(t);
        StringBuilder pragmas = new StringBuilder();
        while (m.find()) {
            if (!pragmas.isEmpty()) pragmas.append('\n');
            pragmas.append("#pragma hz_format ").append(m.group(1)).append(' ').append(m.group(2));
        }
        Matcher b = BUFFER_CONST.matcher(t);
        while (b.find()) {
            if (!pragmas.isEmpty()) pragmas.append('\n');
            // The preprocessor drops a pragma's spaces: '=' keeps the name and the value apart
            pragmas.append("#pragma hz_const ").append(b.group(1)).append(" = ").append(b.group(2));
        }
        return pragmas.isEmpty() ? null : pragmas.toString();
    }

    /** Runs {@link #expand}'s text through the GLSL preprocessor with these macros. */
    public static Result preprocess(String expanded, String name, Map<String, String> macros) throws PackException {
        Matcher v = VERSION.matcher(expanded);
        int version = 110;
        String profile = "";
        String body = expanded;
        if (v.find()) {
            version = Integer.parseInt(v.group(1));
            profile = v.group(2);
            body = expanded.substring(0, v.start()) + "#version 460" + expanded.substring(v.end());
        } else {
            body = "#version 460\n" + expanded;
        }
        long compiler = Shaderc.shaderc_compiler_initialize();
        long options = Shaderc.shaderc_compile_options_initialize();
        ByteBuffer text = memUTF8(body, false);
        ByteBuffer file = memUTF8(name);
        ByteBuffer entry = memUTF8("main");
        long result = 0L;
        try {
            Shaderc.shaderc_compile_options_set_target_env(options, Shaderc.shaderc_target_env_opengl, Shaderc.shaderc_env_version_opengl_4_5);
            for (Map.Entry<String, String> e : macros.entrySet()) {
                Shaderc.shaderc_compile_options_add_macro_definition(options, e.getKey(), e.getValue());
            }
            result = Shaderc.shaderc_compile_into_preprocessed_text(compiler, text, Shaderc.shaderc_glsl_fragment_shader, file, entry, options);
            if (result == 0L) throw new PackException(name + ": the preprocessor returned nothing");
            if (Shaderc.shaderc_result_get_compilation_status(result) != Shaderc.shaderc_compilation_status_success) {
                throw new PackException(name + ": " + Shaderc.shaderc_result_get_error_message(result));
            }
            ByteBuffer bytes = Shaderc.shaderc_result_get_bytes(result);
            byte[] arr = new byte[bytes.remaining()];
            bytes.get(arr);
            return new Result(new String(arr, java.nio.charset.StandardCharsets.UTF_8), version, profile);
        } finally {
            if (result != 0L) Shaderc.shaderc_result_release(result);
            memFree(entry);
            memFree(file);
            memFree(text);
            Shaderc.shaderc_compile_options_release(options);
            Shaderc.shaderc_compiler_release(compiler);
        }
    }
}
