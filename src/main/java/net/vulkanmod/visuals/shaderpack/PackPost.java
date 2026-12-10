package net.vulkanmod.visuals.shaderpack;

import net.vulkanmod.visuals.VisualsLog;
import net.vulkanmod.visuals.vk.DeferredFree;
import net.vulkanmod.visuals.vk.VkContext;
import net.vulkanmod.visuals.vk.VkDescriptorRing;
import net.vulkanmod.visuals.vk.VkFrames;
import net.vulkanmod.visuals.vk.VkGpuBuffer;
import net.vulkanmod.visuals.vk.VkImage2D;
import net.vulkanmod.visuals.vk.VkSamplers;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VkBufferImageCopy;
import org.lwjgl.vulkan.VkClearColorValue;
import org.lwjgl.vulkan.VkClearDepthStencilValue;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkImageCopy;
import org.lwjgl.vulkan.VkImageSubresourceRange;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.lwjgl.vulkan.VK10.*;

/**
 * A pack's post-processing over Vulkan Anchor's own picture (spec 2.1 rows 4, 6, 8, 9; 6.1; 6.2): the level's colour becomes
 * colortex0 and its depth depthtex0 (copied upside down, so the pack's images keep GL's rows), then the pack's
 * {@code prepare}, {@code deferred}, {@code composite} and {@code final} programs run in order, and what {@code final} drew is
 * copied onto the main target under the hand and the HUD. No gbuffers program runs yet: the pack reads the game's picture
 * and cleared buffers where its gbuffers would have written. Its {@code shadow} program draws the terrain into the shadow
 * map first ({@link PackShadow}); without one the map is empty.
 * <p>
 * Every colortex buffer a program reads or writes has two images: programs read "main" and write the other, and a buffer a
 * program wrote flips after it (6.1.6). Which image is main carries over from frame to frame, so a buffer that is not cleared
 * reads what was last written into it.
 */
public final class PackPost {
    public static final int BUFFERS = 16;
    private static final String[] ALIASES = {"gcolor", "gdepth", "gnormal", "composite", "gaux1", "gaux2", "gaux3", "gaux4"};
    private static final int UBO_ALIGN = 256;
    private static final Pattern PROGRAM = Pattern.compile("^(setup|begin|shadowcomp|prepare|deferred|composite)(\\d*)$|^final$");

    private static final String FULLSCREEN_VERT = """
            #version 450
            void main() {
                vec2 corner = vec2(float(gl_VertexIndex & 1), float((gl_VertexIndex >> 1) & 1));
                gl_Position = vec4(corner * 2.0 - 1.0, 0.0, 1.0);
            }
            """;
    /** The level's colour and depth into colortex0 and depthtex0, upside down: row 0 of the main target is the top. */
    private static final String INGEST_FRAG = """
            #version 450
            layout(set = 0, binding = 0) uniform sampler2D mainColour;
            layout(set = 0, binding = 1) uniform sampler2D mainDepth;
            layout(location = 0) out COLOUR_TYPE colour;
            layout(location = 1) out float depth;
            layout(push_constant) uniform Push { float gameDepthScale; };
            void main() {
                ivec2 size = textureSize(mainColour, 0);
                ivec2 p = ivec2(gl_FragCoord.xy);
                ivec2 src = ivec2(p.x, size.y - 1 - p.y);
                colour = COLOUR(texelFetch(mainColour, src, 0));
                depth = min(texelFetch(mainDepth, src, 0).r * gameDepthScale, 1.0);
            }
            """;
    /**
     * With the pack's gbuffers_terrain: Vulkan Anchor's picture over the pack's terrain where it is nearer (entities, particles,
     * clouds, the block outline) or where the pack drew nothing (the sky). Its picture has no terrain of its own then
     * (WorldRenderer.renderSectionLayer, PackRuntime.drawsOpaqueTerrain): 2026-12-07 (the user: Complementary's flowers showed
     * swaying and still at once), its plants, still or in its own wind, came through wherever the pack's wind had moved them away.
     * The colour blends by alpha into colortex0; the nearer depth goes to depthtex1's image and to the scene depth, which
     * gbuffers_water then draws over (depthtex0). 2026-12-10: where the pack's dh_terrain drew a LOD (its own depth, binding 3, below
     * 1) and the pack's terrain did not, Vulkan Anchor's sky does not cover it; anything else of its picture there is nearer (LODs
     * lie past the render distance). The depth stays the terrain's (1), as Iris keeps the LODs out of depthtex.
     */
    private static final String MERGE_FRAG = """
            #version 450
            layout(set = 0, binding = 0) uniform sampler2D mainColour;
            layout(set = 0, binding = 1) uniform sampler2D mainDepth;
            layout(set = 0, binding = 2) uniform sampler2D terrainDepth;
            layout(set = 0, binding = 3) uniform sampler2D lodDepth;
            layout(location = 0) out COLOUR_TYPE colour;
            layout(location = 1) out float depth;
            layout(push_constant) uniform Push { float gameDepthScale; };
            void main() {
                ivec2 size = textureSize(mainColour, 0);
                ivec2 p = ivec2(gl_FragCoord.xy);
                ivec2 src = ivec2(p.x, size.y - 1 - p.y);
                float game = min(texelFetch(mainDepth, src, 0).r * gameDepthScale, 1.0);
                float terrain = texelFetch(terrainDepth, p, 0).r;
                float lod = texelFetch(lodDepth, p, 0).r;
                bool fromGame = terrain >= 1.0 ? lod >= 1.0 || game < 1.0 : game < terrain;
                colour = COLOUR(vec4(texelFetch(mainColour, src, 0).rgb, fromGame ? 1.0 : 0.0));
                depth = fromGame ? game : terrain;
                gl_FragDepth = depth;
            }
            """;
    /**
     * The merge while the pack draws the sky (PackSky): Vulkan Anchor's picture, cleared to transparent black and without its sky,
     * replaces the pack's where it is nearer (particles, clouds with depth, the block outline); elsewhere what it drew without depth
     * (rain, clouds) lies over the pack's sky and terrain by its alpha, its colour being premultiplied by it.
     */
    private static final String MERGE_SKY_FRAG = """
            #version 450
            layout(set = 0, binding = 0) uniform sampler2D mainColour;
            layout(set = 0, binding = 1) uniform sampler2D mainDepth;
            layout(set = 0, binding = 2) uniform sampler2D terrainDepth;
            layout(set = 0, binding = 3) uniform sampler2D lodDepth;
            layout(location = 0) out COLOUR_TYPE colour;
            layout(location = 1) out float depth;
            layout(push_constant) uniform Push { float gameDepthScale; };
            void main() {
                ivec2 size = textureSize(mainColour, 0);
                ivec2 p = ivec2(gl_FragCoord.xy);
                ivec2 src = ivec2(p.x, size.y - 1 - p.y);
                float game = min(texelFetch(mainDepth, src, 0).r * gameDepthScale, 1.0);
                float terrain = texelFetch(terrainDepth, p, 0).r;
                vec4 c = texelFetch(mainColour, src, 0);
                bool fromGame = game < terrain;
                float a = fromGame ? 1.0 : clamp(c.a, 0.0, 1.0);
                vec3 rgb = fromGame ? c.rgb : a > 0.0 ? c.rgb / a : vec3(0.0);
                colour = COLOUR(vec4(rgb, a));
                depth = fromGame ? game : terrain;
                gl_FragDepth = depth;
            }
            """;

    /**
     * The ingest and merge shaders' colortex0 output: the game's colour, or for an integer colortex0 (Arc's packed gbuffer) zeros,
     * which the merge does not write (the pack's terrain keeps its data; the sky is the cleared value).
     */
    private static String colourOutput(String source, int numeric) {
        String head = switch (numeric) {
            case PackVk.UINT -> "#define COLOUR_TYPE uvec4\n#define COLOUR(v) uvec4(0)\n";
            case PackVk.SINT -> "#define COLOUR_TYPE ivec4\n#define COLOUR(v) ivec4(0)\n";
            default -> "#define COLOUR_TYPE vec4\n#define COLOUR(v) (v)\n";
        };
        int line = source.indexOf('\n') + 1;
        return source.substring(0, line) + head + source.substring(line);
    }

    /** What the pack's final drew, back the right way up onto the main target. */
    private static final String BLIT_FRAG = """
            #version 450
            layout(set = 0, binding = 0) uniform sampler2D source;
            layout(location = 0) out vec4 colour;
            void main() {
                ivec2 size = textureSize(source, 0);
                ivec2 p = ivec2(gl_FragCoord.xy);
                colour = vec4(texelFetch(source, ivec2(p.x, size.y - 1 - p.y), 0).rgb, 1.0);
            }
            """;

    /** The debug view: the shadow map's depth in the top-left corner (no map: dark blue, nearer the light: darker), the picture elsewhere. */
    private static final String SHADOW_DEBUG_FRAG = """
            #version 450
            layout(set = 0, binding = 0) uniform sampler2D source;
            layout(set = 0, binding = 1) uniform sampler2D shadowMap;
            layout(location = 0) out vec4 colour;
            void main() {
                ivec2 size = textureSize(source, 0);
                ivec2 p = ivec2(gl_FragCoord.xy);
                int box = min(size.y, 1024);
                if (p.x < box && p.y < box) {
                    float d = textureLod(shadowMap, (vec2(p.x, box - 1 - p.y) + 0.5) / float(box), 0.0).r;
                    colour = d >= 1.0 ? vec4(0.05, 0.05, 0.3, 1.0) : vec4(vec3(clamp((d - 0.4) * 5.0, 0.0, 1.0)), 1.0);
                } else {
                    colour = vec4(texelFetch(source, ivec2(p.x, size.y - 1 - p.y), 0).rgb, 1.0);
                }
            }
            """;

    /** One program of the pack, ready to draw. */
    private static final class Pass {
        String name, stage;
        PackGlslTranslator.Program program;
        int[] outputs;
        boolean last;
        long renderPass, set0Layout, set1Layout, layout, pipeline, vert, frag;
        VkGpuBuffer vertices;
        int uboOffset, uboSize;
        int[] samplerBindings;
        String[] samplerNames, samplerTypes;
        /** A compute program (name.csh, name_a.csh...): dispatched instead of drawn, writing colorimgN in place. */
        boolean compute;
        /** Per opaque: the colortex a storage image (colorimgN) is, else -1; and its descriptor type. */
        int[] imageBuffers, descriptorTypes;
        /** workGroups (x, y, z), or null for workGroupsRender's fraction of the render size over the local size. */
        int[] groups;
        float[] renderScale;
        int[] local;
        /** The buffers whose mipmaps are made before this pass (its colortexNMipmapEnabled). */
        int[] mipBuffers = new int[0];
        /** Per opaque: the custom image (PackStorage, image.NAME) it writes as a storage image, else null. */
        PackStorage.Image[] customImages = new PackStorage.Image[0];
        /** The storage blocks' bindings (set 2), and their set layout (0 without any). */
        int[] storageBuffers = new int[0];
        long set2Layout;
        /** An Iris setup program: run once, the first frame. */
        boolean setup;
    }

    private final DeferredFree deferred;
    private final List<Pass> passes = new ArrayList<>();
    private final List<String> notes;
    private final int[] formats = new int[BUFFERS];
    private final boolean[] used = new boolean[BUFFERS];
    /** Buffers a compute program writes as an image (colorimgN): made with storage usage. */
    private final boolean[] storage = new boolean[BUFFERS];
    /** Buffers some program asks mipmaps of (colortexNMipmapEnabled): made with a full mip chain. */
    private final boolean[] mipmapped = new boolean[BUFFERS];
    /** The buffers whose mip levels the pass now running sees (its mipBuffers; none outside the post passes). */
    private int[] mipsShown = new int[0];
    private final boolean[] clear = new boolean[BUFFERS];
    private final float[][] clearColour = new float[BUFFERS][];
    /** size.buffer.<buffer>: {width, height}, each a fraction of the render size or (whole numbers) pixels; null for the render size. */
    private final String[][] bufferSize = new String[BUFFERS][];
    private final int[] bufferWidth = new int[BUFFERS], bufferHeight = new int[BUFFERS];
    private final VkImage2D[][] images = new VkImage2D[BUFFERS][];
    private final int[] main = new int[BUFFERS];
    /** The custom textures (PackTextures) by stage.sampler, ":3d" after a 3D one's; image null for the live block atlas. */
    private final Map<String, Custom> textures = new HashMap<>();
    private List<PackTextures.Texture> pendingTextures = new ArrayList<>();
    private final Map<String, Long> framebuffers = new HashMap<>();
    private final Map<Long, Long> blitPipelines = new HashMap<>(), debugPipelines = new HashMap<>();
    private final long linearClamp, nearestClamp, linearRepeat, nearestRepeat, shadowCompare;
    private long ingestPass, ingestSetLayout, ingestLayout, ingestPipeline, blitSetLayout, blitLayout, fullscreenVert, ingestFrag, blitFrag,
            debugSetLayout, debugLayout, debugFrag, mergeFrag, mergeSetLayout, mergeLayout, mergePipeline, mergeSkyFrag, mergeSkyPipeline;
    private VkImage2D depth0, finalImage, shadowDepth, white, black, black3D, blackUint, blackSint, blackUint3D, blackSint3D;
    private PackShadow shadow;
    private PackGbuffers gbuffers, water, entities, blockEntities, hand, sky, skyTextured;
    /** The particles (opaque with the entities, blended after the water), the rain and snow and vanilla's clouds. */
    private PackGbuffers particles, particlesLate, weather, clouds;
    /**
     * 2026-12-10: Iris's DH programs, drawing Distant Horizons' LODs (DhExtension.drawForPack): dh_terrain into the LODs' own depth
     * (dhDepthTex1), dh_water into a copy of it (dhDepthTex, dhDepthTex0).
     */
    private PackGbuffers dhTerrain, dhWater;
    private VkImage2D terrainDepth, sceneDepth, lodDepth1, lodDepth0;
    private long mergePass;
    private int waterFrames;
    private int gbufferFrames;
    private int shadowFrames;
    private VkGpuBuffer[] ubos;
    private int uboTotal;
    private int width, height;
    private boolean initialised, buffersFresh, setupDone;
    /** Iris's buffer objects and custom images (bufferObject.N, image.NAME). */
    private PackStorage objects;
    private long mainDepthView;
    private Object mainDepthIdentity;

    private PackPost(DeferredFree deferred, List<String> notes) {
        this.deferred = deferred;
        this.notes = notes;
        this.linearClamp = VkSamplers.linearClamp();
        this.nearestClamp = VkSamplers.nearestClamp();
        this.linearRepeat = VkSamplers.linearRepeat();
        this.nearestRepeat = VkSamplers.nearestRepeat();
        this.shadowCompare = PackVk.shadowSampler();
    }

    /** The gbuffers programs that draw the level's geometry (each null when the pack has none): spec 2.3's choice with fallbacks. */
    public record Geometry(PackPrograms.Translated terrain, PackPrograms.Translated water, PackPrograms.Translated entities,
                           PackPrograms.Translated block, PackPrograms.Translated hand, PackPrograms.Translated skyBasic,
                           PackPrograms.Translated skyTextured, PackPrograms.Translated particles, PackPrograms.Translated weather,
                           PackPrograms.Translated clouds, PackPrograms.Translated dhTerrain, PackPrograms.Translated dhWater,
                           PackPrograms.Translated dhShadow) {
        public Geometry(PackPrograms.Translated terrain, PackPrograms.Translated water, PackPrograms.Translated entities,
                        PackPrograms.Translated block) {
            this(terrain, water, entities, block, null, null, null, null, null, null, null, null, null);
        }
    }

    /** An uploaded custom texture and the sampler its filtering asks for; image null for the live block atlas. */
    private record Custom(VkImage2D image, long sampler) {
    }

    /**
     * The pass order of spec 2.1: prepare, deferred, composite (each by number), then final. A compute program (name.csh,
     * name_a.csh to name_z.csh) has its program's place. Iris's setup (once) and begin compute programs come before the shadow
     * pass, its shadowcomp compute programs after it, then the prepare programs, all before the gbuffers; a begin or shadowcomp
     * program that draws is not run.
     */
    static int order(String name) {
        Matcher m = PROGRAM.matcher(programBase(name));
        if (!m.matches()) return Integer.MAX_VALUE;
        if (m.group(1) == null) return 3 * 1000;
        if ((m.group(1).equals("shadowcomp") || m.group(1).equals("begin")) && !name.endsWith(".csh")) return Integer.MAX_VALUE;
        int kind = switch (m.group(1)) {
            // Iris's setup compute programs: once, before everything (they fill lookup images and buffers)
            case "setup" -> -3;
            // 2026-12-08: Iris's begin compute programs, each frame before the shadow pass (Arc's Iris path fills its scene buffer
            // there: exposure, sun and sky colours; without them its picture is black)
            case "begin" -> -2;
            // 2026-12-08: Complementary's colored lighting spreads its light volume here from the voxels the shadow pass wrote
            case "shadowcomp" -> -1;
            case "prepare" -> 0;
            case "deferred" -> 1;
            default -> 2;
        };
        return kind * 1000 + (m.group(2).isEmpty() ? 0 : Integer.parseInt(m.group(2)) + 1);
    }

    /** A program's name without a compute file's ".csh" and its "_a" to "_z" suffix. */
    static String programBase(String name) {
        String base = name.endsWith(".csh") ? name.substring(0, name.length() - 4) : name;
        return base.replaceFirst("_[a-z]$", "");
    }

    /** The order passes run in: by program (order), a program's compute stages first (plain, then _a to _z), then its draw. */
    static long passKey(String name) {
        int o = order(name);
        if (o == Integer.MAX_VALUE) return Long.MAX_VALUE;
        int within = 40;
        if (name.endsWith(".csh")) {
            String base = name.substring(0, name.length() - 4);
            within = base.matches(".*_[a-z]$") ? base.charAt(base.length() - 1) - 'a' + 1 : 0;
        }
        return (long) o * 64 + within;
    }

    /** The colortex a storage image of a compute program writes (colorimg0 to colorimg15), or -1. */
    static int storageImage(PackGlslTranslator.Opaque o) {
        if (!o.type().equals("image2D") && !o.type().equals("uimage2D") && !o.type().equals("iimage2D")) return -1;
        Matcher m = Pattern.compile("^colorimg(\\d+)$").matcher(o.name());
        if (!m.matches()) return -1;
        int b = Integer.parseInt(m.group(1));
        return b < BUFFERS ? b : -1;
    }

    /**
     * Builds the passes of a dimension's post programs. Programs this cannot run yet (compute passes, storage images, sampler
     * types other than sampler2D and sampler2DShadow) are left out, each with a note.
     */
    public static PackPost create(ShaderPack pack, List<PackPrograms.Translated> programs, PackPrograms.Translated shadow,
                                  Geometry geometry, int[] blockIds, Map<String, String> settings,
                                  PackProperties properties, DeferredFree deferred, List<String> notes) throws PackPreprocessor.PackException {
        PackPost post = new PackPost(deferred, notes);
        PackPrograms.Translated terrain = geometry.terrain(), water = geometry.water();
        try {
            post.objects = PackStorage.parse(properties, deferred, notes);
            post.build(pack, programs, settings, properties);
            if (shadow != null) post.shadow = PackShadow.create(shadow, geometry.dhShadow(), settings, properties, blockIds, deferred, notes,
                    post.objects);
            if (terrain != null) {
                post.gbuffers = PackGbuffers.create(terrain, post.formats, properties, PackGbuffers.Geometry.TERRAIN, blockIds, deferred, notes, post.objects);
                if (post.gbuffers != null) for (int b : post.gbuffers.outputs()) post.used[b] = true;
            }
            // The pack's water needs its terrain's depth under it
            if (post.gbuffers != null) {
                if (water != null) post.water = PackGbuffers.create(water, post.formats, properties, PackGbuffers.Geometry.WATER, blockIds, deferred, notes, post.objects);
                // Without a gbuffers_water that runs, its terrain's program draws the water, as OptiFine's fallback (spec 2.3)
                if (post.water == null) {
                    post.water = PackGbuffers.create(terrain, post.formats, properties, PackGbuffers.Geometry.WATER, blockIds, deferred, notes, post.objects);
                    if (post.water != null && water != null) notes.add("gbuffers_water drawn with " + terrain.program().name());
                }
                if (post.water != null) for (int b : post.water.outputs()) post.used[b] = true;
                // The entities and block entities over the terrain's depth (they leave Vulkan Anchor's picture then)
                if (geometry.entities() != null) {
                    post.entities = PackGbuffers.create(geometry.entities(), post.formats, properties, PackGbuffers.Geometry.ENTITIES, blockIds,
                            deferred, notes, post.objects);
                    if (post.entities != null) for (int b : post.entities.outputs()) post.used[b] = true;
                }
                if (post.entities != null && geometry.block() != null) {
                    post.blockEntities = PackGbuffers.create(geometry.block(), post.formats, properties, PackGbuffers.Geometry.BLOCK_ENTITIES,
                            blockIds, deferred, notes, post.objects);
                    if (post.blockEntities != null) for (int b : post.blockEntities.outputs()) post.used[b] = true;
                }
                // The hand over them (PackHand), and the sky under everything (PackSky)
                if (geometry.hand() != null) {
                    post.hand = PackGbuffers.create(geometry.hand(), post.formats, properties, PackGbuffers.Geometry.HAND, blockIds, deferred, notes, post.objects);
                    if (post.hand != null) for (int b : post.hand.outputs()) post.used[b] = true;
                }
                if (geometry.skyBasic() != null) {
                    post.sky = PackGbuffers.create(geometry.skyBasic(), post.formats, properties, PackGbuffers.Geometry.SKY, blockIds, deferred, notes, post.objects);
                    if (post.sky != null) for (int b : post.sky.outputs()) post.used[b] = true;
                }
                if (post.sky != null && geometry.skyTextured() != null) {
                    post.skyTextured = PackGbuffers.create(geometry.skyTextured(), post.formats, properties, PackGbuffers.Geometry.SKY_TEXTURED,
                            blockIds, deferred, notes, post.objects);
                    if (post.skyTextured != null) for (int b : post.skyTextured.outputs()) post.used[b] = true;
                }
                // The particles, rain and snow and clouds (Vulkan Anchor's picture leaves them out then)
                if (geometry.particles() != null) {
                    post.particles = PackGbuffers.create(geometry.particles(), post.formats, properties, PackGbuffers.Geometry.PARTICLES, blockIds,
                            deferred, notes, post.objects);
                    if (post.particles != null) post.particlesLate = PackGbuffers.create(geometry.particles(), post.formats, properties,
                            PackGbuffers.Geometry.PARTICLES_LATE, blockIds, deferred, notes, post.objects);
                    if (post.particlesLate == null && post.particles != null) {
                        post.particles.free();
                        post.particles = null;
                    }
                }
                if (geometry.weather() != null) post.weather = PackGbuffers.create(geometry.weather(), post.formats, properties,
                        PackGbuffers.Geometry.WEATHER, blockIds, deferred, notes, post.objects);
                if (geometry.clouds() != null) post.clouds = PackGbuffers.create(geometry.clouds(), post.formats, properties,
                        PackGbuffers.Geometry.CLOUDS, blockIds, deferred, notes, post.objects);
                // Distant Horizons' LODs, when the loader made the pack's DH programs (DH present, its LODs on)
                if (geometry.dhTerrain() != null) {
                    post.dhTerrain = PackGbuffers.create(geometry.dhTerrain(), post.formats, properties, PackGbuffers.Geometry.DH_TERRAIN,
                            blockIds, deferred, notes, post.objects);
                    if (post.dhTerrain != null && geometry.dhWater() != null) post.dhWater = PackGbuffers.create(geometry.dhWater(), post.formats,
                            properties, PackGbuffers.Geometry.DH_WATER, blockIds, deferred, notes, post.objects);
                }
                for (PackGbuffers g : new PackGbuffers[]{post.particles, post.particlesLate, post.weather, post.clouds, post.dhTerrain, post.dhWater}) {
                    if (g != null) for (int b : g.outputs()) post.used[b] = true;
                }
            }
        } catch (RuntimeException | PackPreprocessor.PackException e) {
            post.free();
            throw e;
        }
        return post;
    }

    private void build(ShaderPack pack, List<PackPrograms.Translated> programs, Map<String, String> settings, PackProperties properties)
            throws PackPreprocessor.PackException {
        for (int b = 0; b < BUFFERS; b++) {
            String alias = b < ALIASES.length ? ALIASES[b] : null;
            String format = settings.get("colortex" + b + "Format");
            if (format == null && alias != null) format = settings.get(alias + "Format");
            this.formats[b] = PackVk.format(format);
            String clearSetting = settings.get("colortex" + b + "Clear");
            if (clearSetting == null && alias != null) clearSetting = settings.get(alias + "Clear");
            this.clear[b] = clearSetting == null || !clearSetting.trim().equals("false");
            float[] colour = b == 1 ? new float[]{1, 1, 1, 1} : new float[]{0, 0, 0, 0};
            String clearColour = settings.get("colortex" + b + "ClearColor");
            if (clearColour != null) {
                Matcher m = Pattern.compile("vec4\\s*\\(([^)]*)\\)").matcher(clearColour);
                if (m.find()) {
                    String[] parts = m.group(1).split(",");
                    for (int i = 0; i < 4; i++) colour[i] = PackUniforms.parseFloat(parts.length == 1 ? parts[0] : i < parts.length ? parts[i] : "1", 0);
                }
            }
            this.clearColour[b] = colour;
            String size = properties.get("size.buffer.colortex" + b);
            if (size == null && alias != null) size = properties.get("size.buffer." + alias);
            String[] sides = size == null ? null : size.strip().split("\\s+");
            if (sides != null && sides.length == 2) this.bufferSize[b] = sides;
        }
        this.used[0] = true;
        this.fullscreenVert = module("pack_fullscreen.vert", FULLSCREEN_VERT, PackGlslTranslator.Stage.VERTEX);
        int numeric0 = PackVk.numeric(this.formats[0]);
        this.ingestFrag = module("pack_ingest.frag", colourOutput(INGEST_FRAG, numeric0), PackGlslTranslator.Stage.FRAGMENT);
        this.blitFrag = module("pack_blit.frag", BLIT_FRAG, PackGlslTranslator.Stage.FRAGMENT);
        this.ingestSetLayout = PackVk.setLayout(new int[]{0, 1}, new int[]{VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER});
        this.ingestLayout = PackVk.pipelineLayout(16, this.ingestSetLayout);
        this.ingestPass = PackVk.renderPass(new int[]{this.formats[0], VK_FORMAT_R32_SFLOAT});
        this.ingestPipeline = PackVk.pipeline(this.ingestPass, this.ingestLayout, this.fullscreenVert, this.ingestFrag, 2, null);
        this.blitSetLayout = PackVk.setLayout(new int[]{0}, new int[]{VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER});
        this.blitLayout = PackVk.pipelineLayout(this.blitSetLayout);
        this.debugFrag = module("pack_shadow_debug.frag", SHADOW_DEBUG_FRAG, PackGlslTranslator.Stage.FRAGMENT);
        this.mergeFrag = module("pack_merge.frag", colourOutput(MERGE_FRAG, numeric0), PackGlslTranslator.Stage.FRAGMENT);
        this.mergeSetLayout = PackVk.setLayout(new int[]{0, 1, 2, 3}, new int[]{VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER,
                VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER});
        this.mergeLayout = PackVk.pipelineLayout(16, this.mergeSetLayout);
        this.mergePass = PackVk.clearingRenderPass(new int[]{this.formats[0], VK_FORMAT_R32_SFLOAT}, VK_FORMAT_D32_SFLOAT, false, true);
        this.mergePipeline = PackVk.pipeline(this.mergePass, this.mergeLayout, this.fullscreenVert, this.mergeFrag, 2, null,
                numeric0 == PackVk.FLOAT, true, numeric0 != PackVk.FLOAT);
        this.mergeSkyFrag = module("pack_merge_sky.frag", colourOutput(MERGE_SKY_FRAG, numeric0), PackGlslTranslator.Stage.FRAGMENT);
        this.mergeSkyPipeline = PackVk.pipeline(this.mergePass, this.mergeLayout, this.fullscreenVert, this.mergeSkyFrag, 2, null,
                numeric0 == PackVk.FLOAT, true, numeric0 != PackVk.FLOAT);
        this.debugSetLayout = PackVk.setLayout(new int[]{0, 1}, new int[]{VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER});
        this.debugLayout = PackVk.pipelineLayout(this.debugSetLayout);

        List<PackPrograms.Translated> sorted = new ArrayList<>(programs);
        sorted.sort(java.util.Comparator.comparingLong(t -> passKey(t.program().name())));
        int offset = 0;
        for (PackPrograms.Translated t : sorted) {
            PackGlslTranslator.Program p = t.program();
            if (order(p.name()) == Integer.MAX_VALUE) continue;
            String why = unsupported(p, n -> this.objects.image(n) != null);
            if (why != null) {
                this.notes.add(p.name() + " left out: " + why);
                continue;
            }
            Pass pass = new Pass();
            pass.name = p.name();
            pass.program = p;
            pass.mipBuffers = mipBuffers(t.settings());
            pass.setup = p.name().startsWith("setup");
            pass.stage = pass.setup ? "setup" : p.name().startsWith("begin") ? "begin" : p.name().startsWith("shadowcomp") ? "shadowcomp" : p.name().startsWith("prepare") ? "prepare" : p.name().startsWith("deferred") ? "deferred" : "composite";
            pass.storageBuffers = p.buffers();
            pass.set2Layout = storageLayout(p, VK_SHADER_STAGE_ALL);
            if (p.glsl().containsKey(PackGlslTranslator.Stage.COMPUTE)) {
                why = buildCompute(pass, t);
                if (why != null) {
                    this.notes.add(p.name() + " left out: " + why);
                    continue;
                }
                pass.uboSize = PackUniforms.size(p.uniforms());
                pass.uboOffset = offset;
                offset += (pass.uboSize + UBO_ALIGN - 1) / UBO_ALIGN * UBO_ALIGN;
                this.passes.add(pass);
                continue;
            }
            pass.last = p.name().equals("final");
            pass.outputs = pass.last ? new int[]{0} : p.renderTargets().length == 0 ? new int[]{0} : p.renderTargets();
            int[] attachmentFormats = new int[pass.outputs.length];
            for (int i = 0; i < pass.outputs.length; i++) {
                if (!pass.last) this.used[pass.outputs[i]] = true;
                attachmentFormats[i] = pass.last ? VK_FORMAT_R8G8B8A8_UNORM : this.formats[pass.outputs[i]];
            }
            List<PackGlslTranslator.Opaque> opaques = p.opaques();
            pass.samplerBindings = new int[opaques.size()];
            pass.samplerNames = new String[opaques.size()];
            pass.samplerTypes = new String[opaques.size()];
            int[] types = new int[opaques.size()];
            pass.customImages = new PackStorage.Image[opaques.size()];
            for (int i = 0; i < opaques.size(); i++) {
                pass.samplerBindings[i] = opaques.get(i).binding();
                pass.samplerNames[i] = opaques.get(i).name();
                pass.samplerTypes[i] = opaques.get(i).type();
                // A custom image the program writes or loads (image.NAME), else a sampler
                pass.customImages[i] = imageType(opaques.get(i).type()) ? this.objects.image(opaques.get(i).name()) : null;
                types[i] = pass.customImages[i] != null ? VK_DESCRIPTOR_TYPE_STORAGE_IMAGE : VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER;
                int buffer = bufferIndex(opaques.get(i).name());
                if (buffer >= 0) this.used[buffer] = true;
            }
            pass.descriptorTypes = types;
            pass.set0Layout = PackVk.setLayout(new int[]{0}, new int[]{VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER});
            pass.set1Layout = PackVk.setLayout(pass.samplerBindings, types);
            pass.layout = layout(pass.set0Layout, pass.set1Layout, pass.set2Layout);
            pass.renderPass = PackVk.renderPass(attachmentFormats);
            ByteBuffer vs = PackPrograms.compile(p.name() + ".vsh", p.glsl().get(PackGlslTranslator.Stage.VERTEX), PackGlslTranslator.Stage.VERTEX);
            try {
                pass.vert = PackVk.shaderModule(vs);
            } finally {
                MemoryUtil.memFree(vs);
            }
            ByteBuffer fs = PackPrograms.compile(p.name() + ".fsh", p.glsl().get(PackGlslTranslator.Stage.FRAGMENT), PackGlslTranslator.Stage.FRAGMENT);
            try {
                pass.frag = PackVk.shaderModule(fs);
            } finally {
                MemoryUtil.memFree(fs);
            }
            PackVk.VertexInput input = vertexInput(p);
            // blend.<program> (Noble's bloom adds each upsampled tile onto the one already in colortex5)
            pass.pipeline = PackVk.pipeline(pass.renderPass, pass.layout, pass.vert, pass.frag, pass.outputs.length, input,
                    blends(properties, p.name(), pass.outputs, attachmentFormats, null));
            if (input.locations().length > 0) pass.vertices = vertices(p, input);
            pass.uboSize = PackUniforms.size(p.uniforms());
            pass.uboOffset = offset;
            offset += (pass.uboSize + UBO_ALIGN - 1) / UBO_ALIGN * UBO_ALIGN;
            this.passes.add(pass);
        }
        this.uboTotal = Math.max(offset, UBO_ALIGN);
        this.ubos = new VkGpuBuffer[Math.max(VkContext.framesInFlight(), 1) + 1];
        for (int i = 0; i < this.ubos.length; i++) this.ubos[i] = PackUniforms.ubo(this.uboTotal);
        loadTextures(pack, properties);
        VisualsLog.info("Shader pack " + pack.name() + ": " + this.passes.size() + " post passes ("
                + String.join(", ", this.passes.stream().map(x -> x.name).toList()) + ")");
    }

    /**
     * A compute program's pass: its samplers and storage images (colorimgN, the colortex's current image, written in place), and
     * its dispatch size (spec: workGroups, else workGroupsRender of the render size, 1x1 by default, over its local size). Returns
     * why it cannot run, or null.
     */
    private String buildCompute(Pass pass, PackPrograms.Translated t) throws PackPreprocessor.PackException {
        PackGlslTranslator.Program p = t.program();
        pass.compute = true;
        pass.outputs = new int[0];
        List<PackGlslTranslator.Opaque> opaques = p.opaques();
        int n = opaques.size();
        pass.samplerBindings = new int[n];
        pass.samplerNames = new String[n];
        pass.samplerTypes = new String[n];
        pass.imageBuffers = new int[n];
        pass.descriptorTypes = new int[n];
        pass.customImages = new PackStorage.Image[n];
        for (int i = 0; i < n; i++) {
            PackGlslTranslator.Opaque o = opaques.get(i);
            pass.samplerBindings[i] = o.binding();
            pass.samplerNames[i] = o.name();
            pass.samplerTypes[i] = o.type();
            int image = storageImage(o);
            pass.imageBuffers[i] = image;
            pass.customImages[i] = image < 0 && imageType(o.type()) ? this.objects.image(o.name()) : null;
            boolean stored = image >= 0 || pass.customImages[i] != null;
            pass.descriptorTypes[i] = stored ? VK_DESCRIPTOR_TYPE_STORAGE_IMAGE : VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER;
            if (image >= 0 && !PackVk.storable(this.formats[image])) return o.name() + "'s format cannot be written as a storage image here";
            if (pass.customImages[i] != null && !PackVk.storable(pass.customImages[i].format)) {
                return o.name() + "'s format cannot be written as a storage image here";
            }
            int buffer = image >= 0 ? image : bufferIndex(o.name());
            if (buffer >= 0) this.used[buffer] = true;
        }
        for (int b : pass.imageBuffers) if (b >= 0) this.storage[b] = true;
        String glsl = p.glsl().get(PackGlslTranslator.Stage.COMPUTE);
        pass.local = new int[]{localSize(glsl, "x"), localSize(glsl, "y"), localSize(glsl, "z")};
        String fixed = t.settings().get("workGroups");
        if (fixed != null) {
            Matcher m = Pattern.compile("ivec3\\s*\\(\\s*(\\d+)\\s*,\\s*(\\d+)\\s*,\\s*(\\d+)\\s*\\)").matcher(fixed);
            if (m.find()) pass.groups = new int[]{Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3))};
        }
        pass.renderScale = new float[]{1, 1};
        String scale = t.settings().get("workGroupsRender");
        if (pass.groups == null && scale != null) {
            Matcher m = Pattern.compile("vec2\\s*\\(([^,]+),([^)]+)\\)").matcher(scale);
            if (m.find()) pass.renderScale = new float[]{PackUniforms.parseFloat(m.group(1).strip(), 1), PackUniforms.parseFloat(m.group(2).strip(), 1)};
        }
        pass.set0Layout = PackVk.setLayout(new int[]{0}, new int[]{VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER}, VK_SHADER_STAGE_COMPUTE_BIT);
        pass.set1Layout = PackVk.setLayout(pass.samplerBindings, pass.descriptorTypes, VK_SHADER_STAGE_COMPUTE_BIT);
        pass.layout = layout(pass.set0Layout, pass.set1Layout, pass.set2Layout);
        pass.vert = module(p.name(), glsl, PackGlslTranslator.Stage.COMPUTE);
        pass.pipeline = PackVk.computePipeline(pass.layout, pass.vert);
        return null;
    }

    /**
     * The float buffers a program asks mipmaps of (spec: const bool colortexNMipmapEnabled = true, or an alias's), marked as
     * mipmapped; Iris and OptiFine make them before the program runs.
     */
    private int[] mipBuffers(Map<String, String> settings) {
        List<Integer> out = new ArrayList<>();
        for (Map.Entry<String, String> e : settings.entrySet()) {
            if (!e.getKey().endsWith("MipmapEnabled") || !"true".equals(e.getValue().strip())) continue;
            int b = bufferIndex(e.getKey().substring(0, e.getKey().length() - "MipmapEnabled".length()));
            if (b < 0 || PackVk.numeric(this.formats[b]) != PackVk.FLOAT || out.contains(b)) continue;
            this.mipmapped[b] = true;
            this.used[b] = true;
            out.add(b);
        }
        return out.stream().mapToInt(Integer::intValue).toArray();
    }

    private static int localSize(String glsl, String axis) {
        Matcher m = Pattern.compile("local_size_" + axis + "\\s*=\\s*(\\d+)").matcher(glsl);
        return m.find() ? Math.max(1, Integer.parseInt(m.group(1))) : 1;
    }

    /** Why a program cannot run as a post pass yet, or null. */
    static String unsupported(PackGlslTranslator.Program p) {
        return unsupported(p, name -> false);
    }

    /** As above, with the names of the pack's custom images (image.NAME), which bind as storage images in any program. */
    static String unsupported(PackGlslTranslator.Program p, java.util.function.Predicate<String> customImage) {
        if (p.glsl().containsKey(PackGlslTranslator.Stage.COMPUTE)) {
            for (PackGlslTranslator.Opaque o : p.opaques()) {
                if (!PackPost.sampledType(o.type()) && storageImage(o) < 0 && !(imageType(o.type()) && customImage.test(o.name()))) {
                    return o.name() + " is a " + o.type() + " this cannot bind yet";
                }
            }
            return null;
        }
        if (p.glsl().containsKey(PackGlslTranslator.Stage.GEOMETRY)) return "geometry stages are not run yet";
        if (!p.glsl().containsKey(PackGlslTranslator.Stage.VERTEX) || !p.glsl().containsKey(PackGlslTranslator.Stage.FRAGMENT)) {
            return "it needs a vertex and a fragment stage";
        }
        for (PackGlslTranslator.Opaque o : p.opaques()) {
            if (!PackPost.sampledType(o.type()) && !(imageType(o.type()) && customImage.test(o.name()))) return o.name() + " is a " + o.type();
        }
        return null;
    }

    /** Whether a GLSL type is an image (image2D, uimage3D...). */
    static boolean imageType(String type) {
        return type.matches("[iu]?image[23]D");
    }

    /** Set 2 of a program's storage blocks (0 without any); their bindings are required of the pack's buffer objects. */
    private long storageLayout(PackGlslTranslator.Program p, int stages) {
        if (p.buffers().length == 0) return 0;
        this.objects.require(p.buffers());
        return PackStorage.setLayout(p.buffers(), stages);
    }

    private static long layout(long set0, long set1, long set2) {
        return set2 == 0 ? PackVk.pipelineLayout(set0, set1) : PackVk.pipelineLayout(set0, set1, set2);
    }

    private static long module(String name, String source, PackGlslTranslator.Stage stage) throws PackPreprocessor.PackException {
        ByteBuffer spirv = PackPrograms.compile(name, source, stage);
        try {
            return PackVk.shaderModule(spirv);
        } finally {
            MemoryUtil.memFree(spirv);
        }
    }

    /** PackRuntime.drawsShadowMap. */
    boolean drawsShadowMap() {
        return this.shadow != null;
    }

    /** PackRuntime.castsShadow. */
    boolean castsShadow(int x, int y, int z) {
        PackShadow s = this.shadow;
        return s != null && s.casts(x, y, z);
    }

    /** PackRuntime.shadowReach. */
    double shadowReach(double camX, double camZ) {
        PackShadow s = this.shadow;
        return s == null ? 0 : s.casterReach(camX, camZ);
    }

    /** The old name of colortex b (gcolor, gdepth, ...), or null. */
    static String alias(int b) {
        return b >= 0 && b < ALIASES.length ? ALIASES[b] : null;
    }

    /**
     * The VkBlendFactors of each of a program's outputs (spec 6.3): its own blend.&lt;program&gt;.&lt;buffer&gt; setting, else
     * blend.&lt;program&gt;, else {@code fallback}; null (no blending) for off and for an integer buffer, which GL never blends.
     */
    static int[][] blends(PackProperties properties, String program, int[] outputs, int[] formats, String fallback) {
        String whole = properties.get("blend." + program);
        if (whole == null) whole = fallback;
        int[][] blends = new int[outputs.length][];
        for (int i = 0; i < outputs.length; i++) {
            String own = properties.get("blend." + program + ".colortex" + outputs[i]);
            String alias = alias(outputs[i]);
            if (own == null && alias != null) own = properties.get("blend." + program + "." + alias);
            blends[i] = PackVk.numeric(formats[i]) != PackVk.FLOAT ? null : PackVk.blendFactors(own != null ? own : whole);
        }
        return blends;
    }

    /**
     * Whether the pack draws the terrain but the translucent layer itself (Vulkan Anchor's picture then leaves it out); only with
     * its water, which else Vulkan Anchor draws over a picture with nothing under it.
     */
    public boolean drawsTerrain() {
        return this.gbuffers != null && this.water != null;
    }

    /** Whether the pack draws the translucent terrain itself (Vulkan Anchor's picture then leaves it out). */
    public boolean drawsWater() {
        return this.water != null;
    }

    /** colortexN and its old names (gcolor, gdepth, gnormal, composite, gaux1 to gaux4), or -1. */
    static int bufferIndex(String name) {
        if (name.startsWith("colortex")) {
            try {
                int n = Integer.parseInt(name.substring("colortex".length()));
                return n >= 0 && n < BUFFERS ? n : -1;
            } catch (NumberFormatException e) {
                return -1;
            }
        }
        for (int i = 0; i < ALIASES.length; i++) if (ALIASES[i].equals(name)) return i;
        return -1;
    }

    /** One 16-byte slot per attribute the vertex stage reads, in the formats its declarations ask for. */
    private static PackVk.VertexInput vertexInput(PackGlslTranslator.Program p) {
        int n = p.attributes().size();
        int[] locations = new int[n], formats = new int[n], offsets = new int[n];
        int i = 0;
        for (Map.Entry<String, Integer> a : p.attributes().entrySet()) {
            locations[i] = a.getValue();
            formats[i] = attributeFormat(p.attributeTypes().getOrDefault(a.getKey(), "vec4"));
            offsets[i] = i * 16;
            i++;
        }
        return new PackVk.VertexInput(Math.max(16, n * 16), locations, formats, offsets);
    }

    private static int attributeFormat(String type) {
        int size = type.length() > 1 && Character.isDigit(type.charAt(type.length() - 1)) ? type.charAt(type.length() - 1) - '0' : 1;
        if (type.startsWith("ivec") || type.equals("int")) {
            return switch (size) {
                case 2 -> VK_FORMAT_R32G32_SINT;
                case 3 -> VK_FORMAT_R32G32B32_SINT;
                case 4 -> VK_FORMAT_R32G32B32A32_SINT;
                default -> VK_FORMAT_R32_SINT;
            };
        }
        if (type.startsWith("uvec") || type.equals("uint")) {
            return switch (size) {
                case 2 -> VK_FORMAT_R32G32_UINT;
                case 3 -> VK_FORMAT_R32G32B32_UINT;
                case 4 -> VK_FORMAT_R32G32B32A32_UINT;
                default -> VK_FORMAT_R32_UINT;
            };
        }
        return switch (size) {
            case 2 -> VK_FORMAT_R32G32_SFLOAT;
            case 3 -> VK_FORMAT_R32G32B32_SFLOAT;
            case 4 -> VK_FORMAT_R32G32B32A32_SFLOAT;
            default -> VK_FORMAT_R32_SFLOAT;
        };
    }

    /** The composite quad, (0,0) to (1,1) as a strip, with each attribute's value for a full-screen pass (spec OQ-6). */
    private static VkGpuBuffer vertices(PackGlslTranslator.Program p, PackVk.VertexInput input) {
        VkGpuBuffer buffer = VkGpuBuffer.host((long) input.stride() * 4, VK_BUFFER_USAGE_VERTEX_BUFFER_BIT);
        ByteBuffer m = buffer.mapped();
        float[][] corners = {{0, 0}, {1, 0}, {0, 1}, {1, 1}};
        for (int v = 0; v < 4; v++) {
            int i = 0;
            for (Map.Entry<String, Integer> a : p.attributes().entrySet()) {
                int at = v * input.stride() + i * 16;
                float x = corners[v][0], y = corners[v][1];
                float[] value = switch (a.getKey()) {
                    case "hz_in_Position", "vaPosition", "hz_in_UV0", "vaUV0" -> new float[]{x, y, 0, 1};
                    case "hz_in_Color", "vaColor" -> new float[]{1, 1, 1, 1};
                    case "hz_in_Normal", "vaNormal" -> new float[]{0, 0, 1, 0};
                    case "hz_in_UV2", "vaUV2" -> new float[]{240, 240, 0, 1};
                    default -> new float[]{0, 0, 0, 0};
                };
                boolean integer = input.formats()[i] != VK_FORMAT_R32_SFLOAT && input.formats()[i] != VK_FORMAT_R32G32_SFLOAT
                        && input.formats()[i] != VK_FORMAT_R32G32B32_SFLOAT && input.formats()[i] != VK_FORMAT_R32G32B32A32_SFLOAT;
                for (int c = 0; c < 4; c++) {
                    if (integer) m.putInt(at + c * 4, (int) value[c]);
                    else m.putFloat(at + c * 4, value[c]);
                }
                i++;
            }
        }
        return buffer;
    }

    /** The sampler types a pass can be given: 2D and 3D float and integer textures and the shadow map. */
    static boolean sampledType(String type) {
        return type.equals("sampler2D") || type.equals("sampler2DShadow") || type.equals("sampler3D")
                || type.equals("usampler2D") || type.equals("isampler2D") || type.equals("usampler3D") || type.equals("isampler3D");
    }

    /**
     * The custom textures (spec 6.5, PackTextures), uploaded on the first frame, and noisetex: texture.noise, else a white noise of
     * 256 texels a side, linear and repeating.
     */
    private void loadTextures(ShaderPack pack, PackProperties properties) {
        this.pendingTextures = PackTextures.load(pack, properties, PackPost::gameResource, this.notes);
        if (this.pendingTextures.stream().noneMatch(t -> t.sampler().equals("noisetex"))) {
            int size = 256;
            java.util.Random random = new java.util.Random(0x5eed);
            byte[] noise = new byte[size * size * 4];
            random.nextBytes(noise);
            this.pendingTextures.add(new PackTextures.Texture(PackTextures.EVERY_STAGE, "noisetex", false, VK_FORMAT_R8G8B8A8_UNORM,
                    size, size, 1, noise, true, false, false));
        }
    }

    /** A resource of the game's resource packs ({@code minecraft:textures/...}), or null. */
    private static byte[] gameResource(String path) {
        try {
            var resource = net.minecraft.client.Minecraft.getInstance().getResourceManager().getResource(new net.minecraft.resources.ResourceLocation(path));
            if (resource.isEmpty()) return null;
            try (java.io.InputStream in = resource.get().open()) {
                return in.readAllBytes();
            }
        } catch (java.io.IOException | RuntimeException e) {
            return null;
        }
    }

    /** One custom texture's image, uploaded and left readable. */
    private VkImage2D upload(VkCommandBuffer cmd, PackTextures.Texture t) {
        int usage = VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT;
        VkImage2D image = t.is3D() ? VkImage2D.create3D(t.format(), t.width(), t.height(), t.depth(), usage)
                : VkImage2D.create(t.format(), t.width(), t.height(), 1, usage);
        VkGpuBuffer staging = VkGpuBuffer.host(t.texels().length, VK_BUFFER_USAGE_TRANSFER_SRC_BIT);
        staging.mapped().put(0, t.texels());
        image.transitionFromUndefined(cmd, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT,
                VK_PIPELINE_STAGE_TRANSFER_BIT, VK_ACCESS_TRANSFER_WRITE_BIT);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkBufferImageCopy.Buffer region = VkBufferImageCopy.calloc(1, stack);
            region.get(0).imageSubresource().set(VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1);
            region.get(0).imageExtent().set(t.width(), t.height(), t.depth());
            vkCmdCopyBufferToImage(cmd, staging.handle(), image.handle(), VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, region);
        }
        toRead(cmd, image);
        this.deferred.retire(staging::free, VkFrames.serial());
        return image;
    }

    /** The first frame: the dummies cleared and the textures uploaded. */
    private void initialise(VkCommandBuffer cmd) {
        this.white = VkImage2D.create(VK_FORMAT_R8G8B8A8_UNORM, 1, 1, 1, VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT);
        this.black = VkImage2D.create(VK_FORMAT_R8G8B8A8_UNORM, 1, 1, 1, VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT);
        this.shadowDepth = VkImage2D.createDepth(VK_FORMAT_D32_SFLOAT, 1, 1, VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT);
        clearColour(cmd, this.white, new float[]{1, 1, 1, 1});
        clearColour(cmd, this.black, new float[]{0, 0, 0, 0});
        try (MemoryStack stack = MemoryStack.stackPush()) {
            this.shadowDepth.transitionFromUndefined(cmd, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT,
                    VK_PIPELINE_STAGE_TRANSFER_BIT, VK_ACCESS_TRANSFER_WRITE_BIT);
            VkImageSubresourceRange.Buffer range = VkImageSubresourceRange.calloc(1, stack);
            range.get(0).set(VK_IMAGE_ASPECT_DEPTH_BIT, 0, 1, 0, 1);
            vkCmdClearDepthStencilImage(cmd, this.shadowDepth.handle(), VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                    VkClearDepthStencilValue.calloc(stack).set(1.0f, 0), range);
        }
        toRead(cmd, this.white);
        toRead(cmd, this.black);
        toRead(cmd, this.shadowDepth);
        // Two slices deep: one would make a 2D image
        this.black3D = VkImage2D.create3D(VK_FORMAT_R8G8B8A8_UNORM, 1, 1, 2, VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT);
        clearColour(cmd, this.black3D, new float[]{0, 0, 0, 0});
        toRead(cmd, this.black3D);
        // What usampler2D and isampler2D read where nothing of their kind is bound
        this.blackUint = VkImage2D.create(VK_FORMAT_R8G8B8A8_UINT, 1, 1, 1, VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT);
        this.blackSint = VkImage2D.create(VK_FORMAT_R8G8B8A8_SINT, 1, 1, 1, VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT);
        clearColour(cmd, this.blackUint, new float[]{0, 0, 0, 0});
        clearColour(cmd, this.blackSint, new float[]{0, 0, 0, 0});
        toRead(cmd, this.blackUint);
        toRead(cmd, this.blackSint);
        // And usampler3D and isampler3D (Complementary's voxel volume) where no custom image is
        this.blackUint3D = VkImage2D.create3D(VK_FORMAT_R8G8B8A8_UINT, 1, 1, 2, VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT);
        this.blackSint3D = VkImage2D.create3D(VK_FORMAT_R8G8B8A8_SINT, 1, 1, 2, VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT);
        clearColour(cmd, this.blackUint3D, new float[]{0, 0, 0, 0});
        clearColour(cmd, this.blackSint3D, new float[]{0, 0, 0, 0});
        toRead(cmd, this.blackUint3D);
        toRead(cmd, this.blackSint3D);
        Map<byte[], VkImage2D> uploaded = new java.util.IdentityHashMap<>();
        for (PackTextures.Texture t : this.pendingTextures) {
            long sampler = t.linear() ? (t.clamp() ? this.linearClamp : this.linearRepeat) : (t.clamp() ? this.nearestClamp : this.nearestRepeat);
            String key = t.stage() + "." + t.sampler() + (t.is3D() ? ":3d" : "");
            if (t.atlas()) {
                this.textures.put(key, new Custom(null, this.nearestRepeat));
                continue;
            }
            VkImage2D image = uploaded.get(t.texels());
            if (image == null) {
                image = upload(cmd, t);
                uploaded.put(t.texels(), image);
            }
            this.textures.put(key, new Custom(image, sampler));
        }
        this.pendingTextures = new ArrayList<>();
        this.initialised = true;
    }

    private void ensureSize(int width, int height) {
        if (this.depth0 != null && this.width == width && this.height == height) return;
        retireTargets();
        int usage = VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT;
        for (int b = 0; b < BUFFERS; b++) {
            if (!this.used[b]) continue;
            int w = sized(this.bufferSize[b], 0, width), h = sized(this.bufferSize[b], 1, height);
            this.bufferWidth[b] = w;
            this.bufferHeight[b] = h;
            int u = this.storage[b] ? usage | VK_IMAGE_USAGE_STORAGE_BIT : usage;
            if (this.mipmapped[b]) {
                int levels = 32 - Integer.numberOfLeadingZeros(Math.max(w, h));
                u |= VK_IMAGE_USAGE_TRANSFER_SRC_BIT;
                this.images[b] = new VkImage2D[]{VkImage2D.createMipmapped(this.formats[b], w, h, levels, u),
                        VkImage2D.createMipmapped(this.formats[b], w, h, levels, u)};
            } else {
                this.images[b] = new VkImage2D[]{VkImage2D.create(this.formats[b], w, h, 1, u), VkImage2D.create(this.formats[b], w, h, 1, u)};
            }
            this.main[b] = 0;
        }
        this.depth0 = VkImage2D.create(VK_FORMAT_R32_SFLOAT, width, height, 1, usage);
        if (this.gbuffers != null) {
            int depthUsage = VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT | VK_IMAGE_USAGE_SAMPLED_BIT;
            this.terrainDepth = VkImage2D.createDepth(VK_FORMAT_D32_SFLOAT, width, height, depthUsage);
            this.sceneDepth = VkImage2D.createDepth(VK_FORMAT_D32_SFLOAT, width, height, depthUsage);
            if (this.dhTerrain != null) {
                this.lodDepth1 = VkImage2D.createDepth(VK_FORMAT_D32_SFLOAT, width, height, depthUsage | VK_IMAGE_USAGE_TRANSFER_SRC_BIT);
                this.lodDepth0 = VkImage2D.createDepth(VK_FORMAT_D32_SFLOAT, width, height, depthUsage | VK_IMAGE_USAGE_TRANSFER_DST_BIT);
            }
        }
        this.finalImage = VkImage2D.create(VK_FORMAT_R8G8B8A8_UNORM, width, height, 1, usage);
        this.width = width;
        this.height = height;
        this.buffersFresh = true;
        VisualsLog.info("Shader pack targets " + width + "x" + height);
    }

    private void retireTargets() {
        List<VkImage2D> old = new ArrayList<>();
        for (int b = 0; b < BUFFERS; b++) {
            if (this.images[b] != null) {
                old.add(this.images[b][0]);
                old.add(this.images[b][1]);
                this.images[b] = null;
            }
        }
        if (this.depth0 != null) old.add(this.depth0);
        if (this.terrainDepth != null) old.add(this.terrainDepth);
        if (this.sceneDepth != null) old.add(this.sceneDepth);
        if (this.lodDepth1 != null) old.add(this.lodDepth1);
        if (this.lodDepth0 != null) old.add(this.lodDepth0);
        this.terrainDepth = null;
        this.sceneDepth = null;
        this.lodDepth1 = null;
        this.lodDepth0 = null;
        if (this.finalImage != null) old.add(this.finalImage);
        this.depth0 = null;
        this.finalImage = null;
        List<Long> fbs = new ArrayList<>(this.framebuffers.values());
        this.framebuffers.clear();
        if (old.isEmpty() && fbs.isEmpty()) return;
        this.deferred.retire(() -> {
            for (long fb : fbs) vkDestroyFramebuffer(VkContext.device(), fb, null);
            for (VkImage2D i : old) i.free();
        }, VkFrames.serial());
    }

    /**
     * One side of a buffer under size.buffer (spec 3.2): a number with a decimal point is a fraction of the render size, a whole
     * number is pixels; at least one pixel.
     */
    static int sized(String[] size, int axis, int render) {
        if (size == null) return render;
        String v = size[axis];
        try {
            double d = Double.parseDouble(v);
            int pixels = v.contains(".") ? (int) (render * d) : (int) d;
            return Math.max(1, pixels);
        } catch (NumberFormatException e) {
            return render;
        }
    }

    private long framebuffer(long renderPass, long... views) {
        return framebuffer(renderPass, this.width, this.height, views);
    }

    private long framebuffer(long renderPass, int width, int height, long... views) {
        StringBuilder key = new StringBuilder(Long.toString(renderPass)).append('@').append(width).append('x').append(height);
        for (long v : views) key.append(':').append(v);
        return this.framebuffers.computeIfAbsent(key.toString(), k -> PackVk.framebuffer(renderPass, views, width, height));
    }

    /**
     * Outside any render pass, after the level and before the hand: runs the pack over the main target's colour and depth, then
     * resumes the main pass and draws the result into it. {@code values} are this frame's uniforms.
     */
    /**
     * Draws the pack for this frame. {@code view} ("pass:n", a debug line of the pick file) stops after the pass of that name
     * ("gbuffers": before the first pass) and shows colortex n as it is instead of the pack's output; null for the pack's picture.
     */
    public void run(VkCommandBuffer cmd, VkContext.MainTarget target, Map<String, double[]> values, boolean showShadowMap, String view) {
        String viewAfter = null;
        int viewBuffer = -1;
        if (view != null && view.lastIndexOf(':') > 0) {
            try {
                viewBuffer = Integer.parseInt(view.substring(view.lastIndexOf(':') + 1).strip());
                viewAfter = view.substring(0, view.lastIndexOf(':')).strip();
            } catch (NumberFormatException notABuffer) {
                viewAfter = null;
            }
        }
        ensureSize(target.width(), target.height());
        tick();
        if (!this.initialised) initialise(cmd);
        this.objects.ensure(this.width, this.height);
        this.objects.beginFrame(cmd);
        if (this.mainDepthIdentity != target.identity()) {
            long old = this.mainDepthView;
            if (old != 0) this.deferred.retire(() -> VkImage2D.destroyView(old), VkFrames.serial());
            this.mainDepthView = VkContext.createMainDepthView(target.identity());
            this.mainDepthIdentity = target.identity();
        }
        VkContext.mainColourToShaderRead(cmd, target);
        VkContext.mainDepthToShaderRead(cmd, target);

        for (int b = 0; b < BUFFERS; b++) {
            if (this.images[b] == null || !(this.clear[b] || this.buffersFresh)) continue;
            clearColour(cmd, this.images[b][0], this.clearColour[b]);
            clearColour(cmd, this.images[b][1], this.clearColour[b]);
        }
        this.buffersFresh = false;

        // The level into colortex0 (main) and depthtex0
        VkImage2D colour0 = this.images[0][this.main[0]];
        VkGpuBuffer ubo = this.ubos[Math.floorMod(VkFrames.recordingSlot(), this.ubos.length)];
        ByteBuffer mapped = ubo.mapped();
        // Iris's frame: setup (once) and begin, the shadow pass, shadowcomp, then the gbuffers
        dispatchEarly(cmd, mapped, ubo, values, Integer.MIN_VALUE, -1000);
        if (this.shadow != null) drawShadow(cmd, values);
        dispatchEarly(cmd, mapped, ubo, values, -1000, 0);
        // OptiFine's and Iris's prepare programs come before the gbuffers too (Noble's water reads the light its prepare.csh works
        // out; MakeUp's prepare draws its sky into colortex1, where the terrain then goes)
        for (Pass pass : this.passes) {
            int o = order(pass.name);
            if (o < 0 || o >= 1000) continue;
            showMips(cmd, pass);
            if (pass.compute) dispatch(cmd, pass, mapped, ubo, values);
            else drawPass(cmd, pass, mapped, ubo, values);
        }
        this.mipsShown = new int[0];
        colour0 = this.images[0][this.main[0]];
        long ingestSet;
        long ingestPipeline, ingestLayout;
        if (this.gbuffers != null) {
            drawTerrain(cmd, values);
            ingestSet = VkDescriptorRing.INSTANCE.allocate(this.mergeSetLayout);
            VkImage2D lodDepth = this.lodDepth1 != null ? this.lodDepth1 : this.white;
            toRead(cmd, lodDepth);
            PackVk.writeSamplers(ingestSet, new int[]{0, 1, 2, 3}, new long[]{VkContext.mainColourView(target), this.mainDepthView,
                    this.terrainDepth.sampledView(), lodDepth.sampledView()}, new long[]{this.nearestClamp, this.nearestClamp, this.nearestClamp,
                    this.nearestClamp});
            ingestPipeline = this.sky != null ? this.mergeSkyPipeline : this.mergePipeline;
            ingestLayout = this.mergeLayout;
        } else {
            ingestSet = VkDescriptorRing.INSTANCE.allocate(this.ingestSetLayout);
            PackVk.writeSamplers(ingestSet, new int[]{0, 1}, new long[]{VkContext.mainColourView(target), this.mainDepthView},
                    new long[]{this.nearestClamp, this.nearestClamp});
            ingestPipeline = this.ingestPipeline;
            ingestLayout = this.ingestLayout;
        }
        toWrite(cmd, colour0);
        toWrite(cmd, this.depth0);
        if (this.gbuffers != null) {
            // Last frame's passes may still read the scene depth
            this.sceneDepth.transition(cmd, VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL, VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT, 0,
                    VK_PIPELINE_STAGE_EARLY_FRAGMENT_TESTS_BIT | VK_PIPELINE_STAGE_LATE_FRAGMENT_TESTS_BIT,
                    VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_READ_BIT | VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT);
            PackVk.beginClearingPass(cmd, this.mergePass, framebuffer(this.mergePass, colour0.view(), this.depth0.view(), this.sceneDepth.view()),
                    this.width, this.height, new float[2][4]);
        } else {
            PackVk.beginPass(cmd, this.ingestPass, framebuffer(this.ingestPass, colour0.view(), this.depth0.view()), this.width, this.height);
        }
        PackVk.viewport(cmd, this.width, this.height);
        vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, ingestPipeline);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, ingestLayout, 0, stack.longs(ingestSet), null);
            // The game's depth (an infinite far plane) as the pack's projection would have written it (PackUniforms.depthScale)
            double[] scale = values.get("hz_GameDepthScale");
            vkCmdPushConstants(cmd, ingestLayout, PackVk.rasterStages(), 0,
                    stack.floats(scale != null ? (float) scale[0] : 1f, 0, 0, 0));
        }
        vkCmdDraw(cmd, 4, 1, 0, 0);
        vkCmdEndRenderPass(cmd);
        colour0.assumeLayout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
        this.depth0.assumeLayout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
        toRead(cmd, this.depth0);
        if (this.gbuffers != null) {
            this.sceneDepth.assumeLayout(VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL);
            this.sceneDepth.transition(cmd, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL, VK_PIPELINE_STAGE_LATE_FRAGMENT_TESTS_BIT,
                    VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT, VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT, VK_ACCESS_SHADER_READ_BIT);
        }

        boolean drewFinal = false;
        boolean drewWater = this.water == null;
        if (viewAfter != null && (viewBuffer < 0 || viewBuffer >= BUFFERS || this.images[viewBuffer] == null
                || PackVk.numeric(this.formats[viewBuffer]) != PackVk.FLOAT)) viewAfter = null;
        boolean stopped = "gbuffers".equals(viewAfter);
        for (Pass pass : this.passes) {
            if (stopped) break;
            if (order(pass.name) < 1000) continue;
            // OptiFine's order: the translucent terrain after the deferred passes, before the composite ones (spec 2.1)
            if (!drewWater && order(pass.name) >= 2000) {
                this.mipsShown = new int[0];
                drawWater(cmd, values);
                drewWater = true;
            }
            showMips(cmd, pass);
            if (pass.compute) {
                dispatch(cmd, pass, mapped, ubo, values);
                stopped = pass.name.equals(viewAfter);
                continue;
            }
            drawPass(cmd, pass, mapped, ubo, values);
            drewFinal |= pass.last;
            stopped = pass.name.equals(viewAfter);
        }

        this.setupDone = true;
        this.mipsShown = new int[0];
        if (!drewWater) drawWater(cmd, values);
        // Without a final program, colortex0 is what reaches the screen (spec 2.1 row 9)
        VkImage2D source = viewAfter != null ? this.images[viewBuffer][this.main[viewBuffer]]
                : drewFinal ? this.finalImage : this.images[0][this.main[0]];
        toRead(cmd, source);
        VkContext.mainColourToAttachment(cmd, target);
        VkContext.resumeMainPass();
        long renderPass = VkContext.boundRenderPassHandle();
        if (showShadowMap && this.shadow != null) {
            long pipeline = this.debugPipelines.computeIfAbsent(renderPass,
                    rp -> PackVk.pipeline(rp, this.debugLayout, this.fullscreenVert, this.debugFrag, 1, null));
            long set = VkDescriptorRing.INSTANCE.allocate(this.debugSetLayout);
            PackVk.writeSamplers(set, new int[]{0, 1}, new long[]{source.view(), this.shadow.depth().sampledView()},
                    new long[]{this.nearestClamp, this.nearestClamp});
            vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, pipeline);
            try (MemoryStack stack = MemoryStack.stackPush()) {
                vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, this.debugLayout, 0, stack.longs(set), null);
            }
        } else {
            long pipeline = this.blitPipelines.computeIfAbsent(renderPass,
                    rp -> PackVk.pipeline(rp, this.blitLayout, this.fullscreenVert, this.blitFrag, 1, null));
            long blitSet = VkDescriptorRing.INSTANCE.allocate(this.blitSetLayout);
            PackVk.writeSamplers(blitSet, new int[]{0}, new long[]{source.view()}, new long[]{this.nearestClamp});
            vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, pipeline);
            try (MemoryStack stack = MemoryStack.stackPush()) {
                vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, this.blitLayout, 0, stack.longs(blitSet), null);
            }
        }
        vkCmdDraw(cmd, 4, 1, 0, 0);
        VkContext.invalidatePipelineCache();
    }

    /** A post program's draw: its samplers and images bound, a full-screen quad into the buffers it writes (then the main ones). */
    private void drawPass(VkCommandBuffer cmd, Pass pass, ByteBuffer mapped, VkGpuBuffer ubo, Map<String, double[]> values) {
        PackUniforms.write(mapped, pass.uboOffset, pass.program.uniforms(), values);
        long[] views = new long[pass.samplerNames.length], samplers = new long[pass.samplerNames.length];
        int[] layouts = new int[pass.samplerNames.length];
        boolean writesObjects = pass.storageBuffers.length > 0;
        for (int i = 0; i < pass.samplerNames.length; i++) {
            if (pass.customImages[i] != null) {
                // A custom image the program writes or loads, in place
                views[i] = pass.customImages[i].image.view();
                layouts[i] = VK_IMAGE_LAYOUT_GENERAL;
                writesObjects = true;
                continue;
            }
            String name = pass.samplerNames[i], type = pass.samplerTypes[i];
            long[] bound = bind(cmd, pass.stage, name, type, () -> resolve(name, type));
            views[i] = bound[0];
            samplers[i] = bound[1];
            layouts[i] = PackVk.GENERAL_VIEWS.contains(views[i]) ? VK_IMAGE_LAYOUT_GENERAL : VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL;
        }
        long[] attachments = new long[pass.outputs.length];
        for (int i = 0; i < pass.outputs.length; i++) {
            VkImage2D out = pass.last ? this.finalImage : this.images[pass.outputs[i]][1 - this.main[pass.outputs[i]]];
            toWrite(cmd, out);
            attachments[i] = out.view();
        }
        long set0 = VkDescriptorRing.INSTANCE.allocate(pass.set0Layout);
        PackVk.writeUniform(set0, 0, ubo.handle(), pass.uboOffset, pass.uboSize);
        long set1 = VkDescriptorRing.INSTANCE.allocate(pass.set1Layout);
        PackVk.writeDescriptors(set1, pass.samplerBindings, pass.descriptorTypes, views, samplers, layouts);
        long set2 = pass.set2Layout != 0 ? this.objects.set(pass.set2Layout, pass.storageBuffers) : 0;
        // A program draws at the size of the buffers it writes (size.buffer); OptiFine asks them to share one
        int w = pass.last ? this.width : this.bufferWidth[pass.outputs[0]], h = pass.last ? this.height : this.bufferHeight[pass.outputs[0]];
        for (int b : pass.outputs) {
            if (!pass.last) {
                w = Math.min(w, this.bufferWidth[b]);
                h = Math.min(h, this.bufferHeight[b]);
            }
        }
        PackVk.beginPass(cmd, pass.renderPass, framebuffer(pass.renderPass, w, h, attachments), w, h);
        PackVk.viewport(cmd, w, h);
        vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, pass.pipeline);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, pass.layout, 0,
                    set2 != 0 ? stack.longs(set0, set1, set2) : stack.longs(set0, set1), null);
            if (pass.vertices != null) vkCmdBindVertexBuffers(cmd, 0, stack.longs(pass.vertices.handle()), stack.longs(0));
        }
        vkCmdDraw(cmd, 4, 1, 0, 0);
        vkCmdEndRenderPass(cmd);
        if (writesObjects) PackStorage.barrier(cmd);
        for (int i = 0; i < pass.outputs.length; i++) {
            if (pass.last) {
                this.finalImage.assumeLayout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
            } else {
                int b = pass.outputs[i];
                this.images[b][1 - this.main[b]].assumeLayout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
            }
        }
        if (!pass.last) for (int b : distinct(pass.outputs)) this.main[b] = 1 - this.main[b];
    }

    /** The compute passes that run before the gbuffers (setup once, begin, shadowcomp) whose order is in [from, to). */
    private void dispatchEarly(VkCommandBuffer cmd, ByteBuffer mapped, VkGpuBuffer ubo, Map<String, double[]> values, int from, int to) {
        for (Pass pass : this.passes) {
            int o = order(pass.name);
            if (o < from || o >= to || !pass.compute || pass.setup && this.setupDone) continue;
            // Arc's begin_a meters its exposure from colortex5's last mip level, last frame's picture
            showMips(cmd, pass);
            dispatch(cmd, pass, mapped, ubo, values);
        }
        this.mipsShown = new int[0];
    }

    /** The mipmaps a program reads, made from what its buffers hold now, and only those buffers' levels shown (levelsShown). */
    private void showMips(VkCommandBuffer cmd, Pass pass) {
        this.mipsShown = pass.mipBuffers;
        for (int b : pass.mipBuffers) {
            if (this.images[b] != null) this.images[b][this.main[b]].generateMips(cmd, VK_PIPELINE_STAGE_VERTEX_SHADER_BIT
                    | VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT | VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT);
        }
    }

    /**
     * A compute pass, outside any render pass: its storage images (the colortex's current image) in GENERAL, its samplers as the
     * post passes read them (a buffer it also writes read in GENERAL), then the dispatch; the images go back to the read layout.
     */
    private void dispatch(VkCommandBuffer cmd, Pass pass, ByteBuffer mapped, VkGpuBuffer ubo, Map<String, double[]> values) {
        PackUniforms.write(mapped, pass.uboOffset, pass.program.uniforms(), values);
        int n = pass.samplerNames.length;
        long[] views = new long[n], samplers = new long[n];
        int[] layouts = new int[n];
        List<VkImage2D> written = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            if (pass.customImages[i] != null) {
                views[i] = pass.customImages[i].image.view();
                layouts[i] = VK_IMAGE_LAYOUT_GENERAL;
                continue;
            }
            int b = pass.imageBuffers[i];
            if (b < 0 || this.images[b] == null) continue;
            VkImage2D image = this.images[b][this.main[b]];
            if (!written.contains(image)) {
                image.transition(cmd, VK_IMAGE_LAYOUT_GENERAL, VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT | VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT
                                | VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT | VK_PIPELINE_STAGE_TRANSFER_BIT,
                        VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT | VK_ACCESS_SHADER_WRITE_BIT | VK_ACCESS_TRANSFER_WRITE_BIT,
                        VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_SHADER_WRITE_BIT);
                written.add(image);
            }
            views[i] = image.view();
            layouts[i] = VK_IMAGE_LAYOUT_GENERAL;
        }
        for (int i = 0; i < n; i++) {
            if (pass.customImages[i] != null) continue;
            if (pass.imageBuffers[i] >= 0) {
                if (views[i] == 0) {
                    // A colorimg of a buffer nothing made: the black dummy cannot be stored to, so the pass is skipped
                    return;
                }
                continue;
            }
            String name = pass.samplerNames[i], type = pass.samplerTypes[i];
            int b = bufferIndex(name);
            VkImage2D image = b >= 0 && this.images[b] != null ? this.images[b][this.main[b]] : null;
            if (image != null && written.contains(image)) {
                views[i] = levelsShown(image, b);
                samplers[i] = sampler(name, type);
                layouts[i] = VK_IMAGE_LAYOUT_GENERAL;
            } else {
                long[] bound = bind(cmd, pass.stage, name, type, () -> resolve(name, type));
                views[i] = bound[0];
                samplers[i] = bound[1];
                layouts[i] = PackVk.GENERAL_VIEWS.contains(views[i]) ? VK_IMAGE_LAYOUT_GENERAL : VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL;
            }
        }
        long set0 = VkDescriptorRing.INSTANCE.allocate(pass.set0Layout);
        PackVk.writeUniform(set0, 0, ubo.handle(), pass.uboOffset, pass.uboSize);
        long set1 = VkDescriptorRing.INSTANCE.allocate(pass.set1Layout);
        PackVk.writeDescriptors(set1, pass.samplerBindings, pass.descriptorTypes, views, samplers, layouts);
        int[] groups = pass.groups != null ? pass.groups : new int[]{
                Math.max(1, (int) Math.ceil(this.width * pass.renderScale[0] / pass.local[0])),
                Math.max(1, (int) Math.ceil(this.height * pass.renderScale[1] / pass.local[1])), 1};
        long set2 = pass.set2Layout != 0 ? this.objects.set(pass.set2Layout, pass.storageBuffers) : 0;
        vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, pass.pipeline);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, pass.layout, 0, set2 != 0 ? stack.longs(set0, set1, set2) : stack.longs(set0, set1), null);
        }
        vkCmdDispatch(cmd, groups[0], groups[1], groups[2]);
        PackStorage.barrier(cmd);
        for (VkImage2D image : written) {
            image.transition(cmd, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_ACCESS_SHADER_WRITE_BIT,
                    VK_PIPELINE_STAGE_VERTEX_SHADER_BIT | VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT | VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                    VK_ACCESS_SHADER_READ_BIT);
        }
    }

    /** The pack's gbuffers_terrain, then its entities and block entities, into the main images of the buffers they write and the terrain's depth. */
    private void drawTerrain(VkCommandBuffer cmd, Map<String, double[]> values) {
        if (this.sky != null) drawGbuffers(cmd, values, this.sky, this.terrainDepth);
        if (this.skyTextured != null) drawGbuffers(cmd, values, this.skyTextured, this.terrainDepth);
        // Distant Horizons' LODs under the terrain (Iris draws them first, into their own depth); the terrain then covers them where it draws
        if (this.dhTerrain != null) drawGbuffers(cmd, values, this.dhTerrain, this.lodDepth1);
        drawGbuffers(cmd, values, this.gbuffers, this.terrainDepth);
        if (this.entities != null) drawGbuffers(cmd, values, this.entities, this.terrainDepth);
        if (this.blockEntities != null) drawGbuffers(cmd, values, this.blockEntities, this.terrainDepth);
        if (this.hand != null) drawGbuffers(cmd, values, this.hand, this.terrainDepth);
        if (this.particles != null) drawGbuffers(cmd, values, this.particles, this.terrainDepth);
        if (this.gbufferFrames++ == 600) {
            VisualsLog.info("Shader pack gbuffers_terrain: " + this.gbuffers.lastDraws() + " terrain draws"
                    + (this.entities != null ? ", " + this.entities.lastDraws() + " entity batches" : "")
                    + (this.blockEntities != null ? ", " + this.blockEntities.lastDraws() + " block entity batches" : "")
                    + (this.hand != null ? ", " + this.hand.lastDraws() + " hand batches" : "")
                    + (this.sky != null ? ", " + this.sky.lastDraws() + " sky batches" : "")
                    + " (entity-format draws: " + PackEntityCapture.lastCounts() + ")");
        }
    }

    /** Whether the pack draws the entities (PackEntityCapture takes them from Vulkan Anchor's picture). */
    boolean drawsEntities() {
        return this.entities != null;
    }

    /** Whether the pack's shadow map takes the entities' shadows (PackEntityCapture keeps them for it). */
    boolean castsEntityShadows() {
        return this.shadow != null && this.shadow.castsEntities();
    }

    /** Whether the pack draws the block entities too. */
    boolean drawsBlockEntities() {
        return this.blockEntities != null;
    }

    /** Whether the pack draws the hand (PackHand keeps it for gbuffers_hand). */
    boolean drawsHand() {
        return this.hand != null;
    }

    /** Whether the pack draws the particles (PackEntityCapture takes them from Vulkan Anchor's picture). */
    boolean drawsParticles() {
        return this.particles != null;
    }

    /** Whether the pack draws the rain and snow. */
    boolean drawsWeather() {
        return this.weather != null;
    }

    /** Whether the pack draws vanilla's clouds (PackClouds). */
    boolean drawsClouds() {
        return this.clouds != null;
    }

    /** Whether the pack draws the sky (PackSky, gbuffers_skybasic); Vulkan Anchor's picture then has none. */
    boolean drawsSky() {
        return this.sky != null;
    }

    /** The pack's gbuffers_water over the scene depth, into the main images of the buffers it writes. */
    private void drawWater(VkCommandBuffer cmd, Map<String, double[]> values) {
        // The LODs' water first, over a copy of their opaque depth (dhDepthTex0 then holds it), where the pack's dh_water keeps it
        if (this.lodDepth0 != null) {
            copyDepth(cmd, this.lodDepth1, this.lodDepth0);
            if (this.dhWater != null) drawGbuffers(cmd, values, this.dhWater, this.lodDepth0);
        }
        drawGbuffers(cmd, values, this.water, this.sceneDepth);
        // Then, as vanilla and Iris order them, the blended particles, the clouds and the rain and snow
        for (PackGbuffers g : new PackGbuffers[]{this.particlesLate, this.clouds, this.weather}) if (g != null) drawGbuffers(cmd, values, g, this.sceneDepth);
        if (this.waterFrames++ == 600) VisualsLog.info("Shader pack gbuffers_water: " + this.water.lastDraws() + " translucent draws"
                + (this.particlesLate != null ? ", " + this.particles.lastDraws() + " + " + this.particlesLate.lastDraws() + " particle batches" : "")
                + (this.clouds != null ? ", " + this.clouds.lastDraws() + " cloud batches" : "")
                + (this.weather != null ? ", " + this.weather.lastDraws() + " weather batches" : "")
                + (this.dhTerrain != null ? ", " + this.dhTerrain.lastDraws() + " + " + (this.dhWater != null ? this.dhWater.lastDraws() : 0) + " LOD draws" : ""));
    }

    /** Whether the pack draws Distant Horizons' LODs (its dh_terrain was made). */
    boolean drawsLodTerrain() {
        return this.dhTerrain != null;
    }

    /** from's depth into to's (same size and format), both left readable by fragment shaders. */
    private static void copyDepth(VkCommandBuffer cmd, VkImage2D from, VkImage2D to) {
        from.transition(cmd, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, VK_PIPELINE_STAGE_LATE_FRAGMENT_TESTS_BIT | VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT,
                VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_ACCESS_TRANSFER_READ_BIT);
        to.transition(cmd, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_PIPELINE_STAGE_LATE_FRAGMENT_TESTS_BIT | VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT,
                VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_ACCESS_TRANSFER_WRITE_BIT);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkImageCopy.Buffer region = VkImageCopy.calloc(1, stack);
            region.get(0).srcSubresource().set(VK_IMAGE_ASPECT_DEPTH_BIT, 0, 0, 1);
            region.get(0).dstSubresource().set(VK_IMAGE_ASPECT_DEPTH_BIT, 0, 0, 1);
            region.get(0).extent().set(from.width, from.height, 1);
            vkCmdCopyImage(cmd, from.handle(), VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, to.handle(), VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, region);
        }
        from.transition(cmd, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_ACCESS_TRANSFER_READ_BIT,
                VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT, VK_ACCESS_SHADER_READ_BIT);
        to.transition(cmd, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_ACCESS_TRANSFER_WRITE_BIT,
                VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT | VK_PIPELINE_STAGE_EARLY_FRAGMENT_TESTS_BIT, VK_ACCESS_SHADER_READ_BIT);
    }

    /**
     * A gbuffers pass into the main images of its buffers and depth; its samplers read what the post passes would, but a buffer
     * it writes reads black and the depth textures read the opaque scene's (depthtex1's image).
     */
    private void drawGbuffers(VkCommandBuffer cmd, Map<String, double[]> values, PackGbuffers gbuffers, VkImage2D depth) {
        int[] outputs = gbuffers.outputs();
        VkImage2D[] targets = new VkImage2D[outputs.length];
        for (int i = 0; i < outputs.length; i++) {
            targets[i] = this.images[outputs[i]][this.main[outputs[i]]];
            toWrite(cmd, targets[i]);
        }
        gbuffers.draw(cmd, values, targets, depth, (c, name, type) -> {
            int buffer = bufferIndex(name);
            boolean written = false;
            for (int b : outputs) written |= b == buffer;
            if (written && !type.equals("sampler3D")) return new long[]{blackOf(type).sampledView(), sampler(name, type)};
            return bind(c, "gbuffers", name, type, () -> {
                if (name.startsWith("depthtex") || name.equals("gdepthtex")) return gbuffers.late() ? this.depth0 : this.black;
                // The LODs' opaque depth, not the one a DH pass may be drawing into
                if (name.startsWith("dhDepthTex")) return gbuffers.late() && this.lodDepth1 != null ? this.lodDepth1 : this.white;
                if (name.startsWith("shadowcolor")) {
                    VkImage2D sc = this.shadow == null ? null : this.shadow.colour(name.equals("shadowcolor1") ? 1 : 0);
                    return sc != null ? sc : this.white;
                }
                return resolve(name, type);
            });
        });
    }

    /** The pack's shadow program into the shadow map; its samplers read what the post passes would, the shadow map aside. */
    private void drawShadow(VkCommandBuffer cmd, Map<String, double[]> values) {
        // The shadow pass reads the gbuffers stage's custom textures (spec 6.5)
        this.shadow.draw(cmd, values, (c, name, type) -> bind(c, "gbuffers", name, type, () -> {
            if (type.equals("sampler2DShadow") || name.startsWith("shadowtex") || name.equals("shadow") || name.equals("watershadow")) {
                return this.shadowDepth;
            }
            return name.startsWith("shadowcolor") ? this.white : resolve(name, type);
        }));
        // Once, when the world around has had time to load
        if (this.shadowFrames++ == 600) {
            VisualsLog.info("Shader pack shadow map " + this.shadow.resolution() + "x" + this.shadow.resolution() + ": " + this.shadow.lastDraws()
                    + " terrain draws, " + this.shadow.lastEntityDraws() + " entity batches, " + this.shadow.lastLodDraws() + " LOD draws");
        }
    }

    private static int[] distinct(int[] a) {
        return java.util.Arrays.stream(a).distinct().toArray();
    }

    /**
     * The view and sampler a sampler of a stage reads: its custom texture of the same dimensions (the stage's, else every stage's),
     * else what {@code fallback} gives with the usual sampler; a 3D sampler with no texture reads black.
     */
    private long[] bind(VkCommandBuffer cmd, String stage, String name, String type, java.util.function.Supplier<VkImage2D> fallback) {
        // A custom image's sampler (image.NAME's), read in GENERAL where it stays
        PackStorage.Image sampled = this.objects == null ? null : this.objects.sampled(name);
        if (sampled != null && sampled.image != null) return new long[]{sampled.image.sampledView(), sampler(name, type)};
        String suffix = type.endsWith("sampler3D") ? ":3d" : "";
        int buffer = bufferIndex(name);
        String canonical = buffer >= 0 ? "colortex" + buffer : name;
        Custom custom = this.textures.get(stage + "." + canonical + suffix);
        if (custom == null) custom = this.textures.get(PackTextures.EVERY_STAGE + "." + canonical + suffix);
        int numeric = PackVk.numeric(type);
        if (custom != null && custom.image() == null) {
            long atlas = PackTerrainDraw.atlasView();
            if (atlas != 0 && numeric == PackVk.FLOAT) return new long[]{atlas, custom.sampler()};
            custom = null;
        }
        VkImage2D image = custom != null ? custom.image() : !suffix.isEmpty() ? black3DOf(type) : fallback.get();
        // A float image under an integer sampler (or the other way) reads nothing defined: black of the sampler's kind instead
        if (PackVk.numeric(image.format) != numeric) {
            image = suffix.isEmpty() ? blackOf(type) : black3DOf(type);
            custom = null;
        }
        toRead(cmd, image);
        return new long[]{custom == null ? levelsShown(image, buffer) : image.sampledView(), custom != null ? custom.sampler() : sampler(name, type)};
    }

    /**
     * A mipmapped buffer's view as the pass now running reads it: every level for a program that asked for its mipmaps, else only
     * its first, as Iris samples it without mipmaps there. Its other levels hold an earlier frame's (or nothing yet), which a
     * texture() call with steep derivatives would pick: Complementary's scattered black pixels.
     */
    private long levelsShown(VkImage2D image, int buffer) {
        if (image.levels() <= 1 || buffer < 0) return image.sampledView();
        for (int b : this.mipsShown) if (b == buffer) return image.sampledView();
        return image.view();
    }

    /** The 3D black dummy a 3D sampler type can read: float, unsigned or signed integer. */
    private VkImage2D black3DOf(String type) {
        return switch (PackVk.numeric(type)) {
            case PackVk.UINT -> this.blackUint3D;
            case PackVk.SINT -> this.blackSint3D;
            default -> this.black3D;
        };
    }

    /** The black dummy a sampler type can read: float, unsigned or signed integer. */
    private VkImage2D blackOf(String type) {
        return switch (PackVk.numeric(type)) {
            case PackVk.UINT -> this.blackUint;
            case PackVk.SINT -> this.blackSint;
            default -> this.black;
        };
    }

    /** The image a sampler of a pass reads when the pack gives it no custom texture. */
    private VkImage2D resolve(String name, String type) {
        VkImage2D shadowMap = this.shadow != null ? this.shadow.depth() : this.shadowDepth;
        if (type.equals("sampler2DShadow")) return shadowMap;
        int buffer = bufferIndex(name);
        if (buffer >= 0) return this.images[buffer] != null ? this.images[buffer][this.main[buffer]] : this.black;
        return switch (name) {
            case "depthtex0", "gdepthtex" -> this.sceneDepth != null ? this.sceneDepth : this.depth0;
            case "depthtex1", "depthtex2" -> this.depth0;
            // Iris's DH depths: with the LODs' water, and without it; nothing (1) without the LODs
            case "dhDepthTex", "dhDepthTex0" -> this.lodDepth0 != null ? this.lodDepth0 : this.white;
            case "dhDepthTex1" -> this.lodDepth1 != null ? this.lodDepth1 : this.white;
            case "shadowtex0", "shadowtex1", "shadow", "watershadow" -> shadowMap;
            case "shadowcolor0", "shadowcolor", "shadowcolor1" -> {
                VkImage2D c = this.shadow == null ? null : this.shadow.colour(name.equals("shadowcolor1") ? 1 : 0);
                yield c != null ? c : this.white;
            }
            case "hz_texture", "gtexture", "tex", "lightmap", "specular" -> this.white;
            default -> this.black;
        };
    }

    private long sampler(String name, String type) {
        if (type.equals("sampler2DShadow")) return this.shadowCompare;
        // Integer texels cannot be filtered
        if (PackVk.numeric(type) != PackVk.FLOAT) return this.nearestClamp;
        if (name.startsWith("depthtex") || name.startsWith("shadowtex") || name.equals("gdepthtex") || name.startsWith("dhDepthTex")) return this.nearestClamp;
        return this.linearClamp;
    }

    private static void clearColour(VkCommandBuffer cmd, VkImage2D image, float[] colour) {
        image.transition(cmd, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT | VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT | VK_PIPELINE_STAGE_TRANSFER_BIT
                        | VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT | VK_ACCESS_TRANSFER_WRITE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_ACCESS_TRANSFER_WRITE_BIT);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkClearColorValue value = VkClearColorValue.calloc(stack);
            int numeric = PackVk.numeric(image.format);
            for (int i = 0; i < 4; i++) {
                if (numeric == PackVk.FLOAT) value.float32(i, colour[i]);
                else value.int32(i, (int) colour[i]);
            }
            VkImageSubresourceRange.Buffer range = VkImageSubresourceRange.calloc(1, stack);
            range.get(0).set(VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1);
            vkCmdClearColorImage(cmd, image.handle(), VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, value, range);
        }
    }

    private static void toRead(VkCommandBuffer cmd, VkImage2D image) {
        image.transition(cmd, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
                VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT | VK_PIPELINE_STAGE_TRANSFER_BIT | VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT | VK_ACCESS_TRANSFER_WRITE_BIT | VK_ACCESS_SHADER_WRITE_BIT,
                VK_PIPELINE_STAGE_VERTEX_SHADER_BIT | VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT | VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                VK_ACCESS_SHADER_READ_BIT);
    }

    private static void toWrite(VkCommandBuffer cmd, VkImage2D image) {
        image.transition(cmd, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL,
                VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT | VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT | VK_PIPELINE_STAGE_TRANSFER_BIT
                        | VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT | VK_ACCESS_TRANSFER_WRITE_BIT,
                VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT, VK_ACCESS_COLOR_ATTACHMENT_READ_BIT | VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT);
    }

    /** Frames that were recorded but dropped undo their layout changes. */
    private void tick() {
        for (VkImage2D[] pair : this.images) if (pair != null) for (VkImage2D i : pair) i.tick();
        if (this.depth0 != null) this.depth0.tick();
        if (this.finalImage != null) this.finalImage.tick();
        for (Custom c : this.textures.values()) if (c.image() != null) c.image().tick();
        if (this.black3D != null) this.black3D.tick();
        if (this.blackUint != null) {
            this.blackUint.tick();
            this.blackSint.tick();
            this.blackUint3D.tick();
            this.blackSint3D.tick();
        }
        if (this.shadow != null) this.shadow.tick();
        if (this.terrainDepth != null) this.terrainDepth.tick();
        if (this.sceneDepth != null) this.sceneDepth.tick();
        if (this.lodDepth1 != null) this.lodDepth1.tick();
        if (this.lodDepth0 != null) this.lodDepth0.tick();
        if (this.white != null) {
            this.white.tick();
            this.black.tick();
            this.shadowDepth.tick();
        }
    }

    /** Frees everything once no submitted frame can still use it. */
    public void free() {
        retireTargets();
        if (this.shadow != null) this.shadow.free();
        this.shadow = null;
        if (this.gbuffers != null) this.gbuffers.free();
        this.gbuffers = null;
        if (this.water != null) this.water.free();
        this.water = null;
        if (this.entities != null) this.entities.free();
        this.entities = null;
        if (this.blockEntities != null) this.blockEntities.free();
        this.blockEntities = null;
        if (this.objects != null) this.objects.free();
        this.objects = null;
        for (PackGbuffers g : new PackGbuffers[]{this.hand, this.sky, this.skyTextured, this.particles, this.particlesLate, this.weather, this.clouds,
                this.dhTerrain, this.dhWater}) {
            if (g != null) g.free();
        }
        this.dhTerrain = null;
        this.dhWater = null;
        this.particles = null;
        this.particlesLate = null;
        this.weather = null;
        this.clouds = null;
        this.hand = null;
        this.sky = null;
        this.skyTextured = null;
        List<Pass> passes = new ArrayList<>(this.passes);
        this.passes.clear();
        List<VkImage2D> images = new ArrayList<>();
        for (Custom c : this.textures.values()) if (c.image() != null && !images.contains(c.image())) images.add(c.image());
        this.textures.clear();
        if (this.white != null) {
            images.add(this.white);
            images.add(this.black);
            images.add(this.shadowDepth);
        }
        if (this.black3D != null) images.add(this.black3D);
        if (this.blackUint != null) {
            images.add(this.blackUint);
            images.add(this.blackSint);
            images.add(this.blackUint3D);
            images.add(this.blackSint3D);
        }
        VkGpuBuffer[] ubos = this.ubos;
        long depthView = this.mainDepthView;
        List<Long> blits = new ArrayList<>(this.blitPipelines.values());
        blits.addAll(this.debugPipelines.values());
        long debugSetLayout = this.debugSetLayout, debugLayout = this.debugLayout, debugFrag = this.debugFrag,
                mergeFrag = this.mergeFrag, mergeSetLayout = this.mergeSetLayout, mergeLayout = this.mergeLayout, mergePipeline = this.mergePipeline,
                mergePass = this.mergePass, mergeSkyFrag = this.mergeSkyFrag, mergeSkyPipeline = this.mergeSkyPipeline;
        long ingestPass = this.ingestPass, ingestSetLayout = this.ingestSetLayout, ingestLayout = this.ingestLayout, ingestPipeline = this.ingestPipeline,
                blitSetLayout = this.blitSetLayout, blitLayout = this.blitLayout, vert = this.fullscreenVert, ingestFrag = this.ingestFrag,
                blitFrag = this.blitFrag;
        long[] samplers = {this.linearClamp, this.nearestClamp, this.linearRepeat, this.nearestRepeat, this.shadowCompare};
        this.deferred.retire(() -> {
            var device = VkContext.device();
            for (Pass p : passes) {
                vkDestroyPipeline(device, p.pipeline, null);
                vkDestroyPipelineLayout(device, p.layout, null);
                vkDestroyDescriptorSetLayout(device, p.set0Layout, null);
                vkDestroyDescriptorSetLayout(device, p.set1Layout, null);
                if (p.set2Layout != 0) vkDestroyDescriptorSetLayout(device, p.set2Layout, null);
                vkDestroyRenderPass(device, p.renderPass, null);
                vkDestroyShaderModule(device, p.vert, null);
                vkDestroyShaderModule(device, p.frag, null);
                if (p.vertices != null) p.vertices.free();
            }
            for (long pl : blits) vkDestroyPipeline(device, pl, null);
            if (ingestPipeline != 0) vkDestroyPipeline(device, ingestPipeline, null);
            if (ingestLayout != 0) vkDestroyPipelineLayout(device, ingestLayout, null);
            if (blitLayout != 0) vkDestroyPipelineLayout(device, blitLayout, null);
            if (debugLayout != 0) vkDestroyPipelineLayout(device, debugLayout, null);
            if (debugSetLayout != 0) vkDestroyDescriptorSetLayout(device, debugSetLayout, null);
            if (debugFrag != 0) vkDestroyShaderModule(device, debugFrag, null);
            if (mergePipeline != 0) vkDestroyPipeline(device, mergePipeline, null);
            if (mergePass != 0) vkDestroyRenderPass(device, mergePass, null);
            if (mergeLayout != 0) vkDestroyPipelineLayout(device, mergeLayout, null);
            if (mergeSetLayout != 0) vkDestroyDescriptorSetLayout(device, mergeSetLayout, null);
            if (mergeFrag != 0) vkDestroyShaderModule(device, mergeFrag, null);
            if (mergeSkyPipeline != 0) vkDestroyPipeline(device, mergeSkyPipeline, null);
            if (mergeSkyFrag != 0) vkDestroyShaderModule(device, mergeSkyFrag, null);
            if (ingestSetLayout != 0) vkDestroyDescriptorSetLayout(device, ingestSetLayout, null);
            if (blitSetLayout != 0) vkDestroyDescriptorSetLayout(device, blitSetLayout, null);
            if (ingestPass != 0) vkDestroyRenderPass(device, ingestPass, null);
            for (long m : new long[]{vert, ingestFrag, blitFrag}) if (m != 0) vkDestroyShaderModule(device, m, null);
            for (VkImage2D i : images) i.free();
            if (ubos != null) for (VkGpuBuffer b : ubos) if (b != null) b.free();
            if (depthView != 0) VkImage2D.destroyView(depthView);
            for (long s : samplers) VkSamplers.free(s);
        }, VkFrames.serial());
    }
}
