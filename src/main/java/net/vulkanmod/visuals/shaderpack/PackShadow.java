package net.vulkanmod.visuals.shaderpack;

import net.minecraft.client.Minecraft;
import net.vulkanmod.visuals.vk.DeferredFree;
import net.vulkanmod.visuals.vk.VkContext;
import net.vulkanmod.visuals.vk.VkDescriptorRing;
import net.vulkanmod.visuals.vk.VkFrames;
import net.vulkanmod.visuals.vk.VkGpuBuffer;
import net.vulkanmod.visuals.vk.VkImage2D;
import net.vulkanmod.visuals.vk.VkSamplers;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VkCommandBuffer;

import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.lwjgl.vulkan.VK10.*;

/**
 * The pack's {@code shadow} program over VulkanMod's compiled terrain (spec 2.1 row 1): every layer but the translucent one,
 * of the sections the shadow camera can see, into shadowtex0 (a D32 map of shadowMapResolution) and the shadowcolor buffers
 * the program writes. shadowtex1 is the same map, since no translucent terrain is drawn. The entities and block entities the
 * camera's view drew this frame (PackEntityCapture) cast too, unless shadowEntities or shadowBlockEntities is false; the hand
 * casts no shadow. The program reads the uniforms of the frame with the shadow camera as its model-view and projection.
 */
final class PackShadow {
    /** Reads a sampler of the shadow program that is not the block atlas: {view, sampler}, the image moved to a readable layout. */
    interface Samplers {
        long[] bind(VkCommandBuffer cmd, String name, String type);
    }

    private static final int MAX_COLOURS = 8;

    private final DeferredFree deferred;
    private final PackGlslTranslator.Program program;
    private final int resolution;
    private final float shadowDistance;
    private final int[] outputs;
    /** The pack's block IDs by vertex index (PackBlockIds.idTable). */
    private final int[] blockIds;
    private final float[][] clearColours;
    private final VkImage2D depth;
    private final VkImage2D[] colours = new VkImage2D[MAX_COLOURS];
    private final int[] samplerBindings;
    private final String[] samplerNames, samplerTypes;
    /** By sampler index: the custom image a storage image uniform writes, else null. */
    private PackStorage.Image[] storageImages = new PackStorage.Image[0];
    private long renderPass, framebuffer, set0Layout, set1Layout, layout, pipeline, vert, frag;
    /** The entities' pipeline (their vertex stage reads PackEntityCapture's vertices) and its vertex buffers; 0 when they cast none. */
    private long entityPipeline, entityVert;
    /** The pack's geometry stage (Arc projects each triangle into its shadow cascades there), 0 without one. */
    private long geom;
    private PackEntityDraw.Buffers entityBuffers;
    /** The PackEntityCapture kinds that cast (a bit each). */
    private final int entityKinds;
    private final long atlasSampler;
    private VkGpuBuffer[] ubos;
    private int uboSize;
    private int lastDraws, lastEntityDraws;

    /** The pack's buffer objects and their set 2 layout (0 when the program declares no storage block). */
    private PackStorage objects;
    private long set2Layout;
    /** 2026-12-10: the pack's dh_shadow, drawing Distant Horizons' opaque LODs into the map after the terrain; null without one. */
    private Lods lods;
    private int lastLodDraws;

    /** Iris's dh_shadow pass: its own sets and pipeline in the shadow pass's render pass, DH's LOD vertices in. */
    static final class Lods {
        final PackGlslTranslator.Program program;
        final int[] samplerBindings;
        final String[] samplerNames, samplerTypes;
        long set0Layout, set1Layout, layout, vert, frag, pipeline;
        VkGpuBuffer[] ubos;
        int uboSize;

        Lods(PackGlslTranslator.Program program) {
            this.program = program;
            List<PackGlslTranslator.Opaque> opaques = program.opaques();
            this.samplerBindings = new int[opaques.size()];
            this.samplerNames = new String[opaques.size()];
            this.samplerTypes = new String[opaques.size()];
            for (int i = 0; i < opaques.size(); i++) {
                this.samplerBindings[i] = opaques.get(i).binding();
                this.samplerNames[i] = opaques.get(i).name();
                this.samplerTypes[i] = opaques.get(i).type();
            }
        }

        /** Why it cannot run in this map, or null. */
        static String unsupported(PackGlslTranslator.Program p, int[] outputs) {
            if (!p.glsl().containsKey(PackGlslTranslator.Stage.VERTEX) || !p.glsl().containsKey(PackGlslTranslator.Stage.FRAGMENT)) {
                return "it needs a vertex and a fragment stage";
            }
            if (p.glsl().containsKey(PackGlslTranslator.Stage.GEOMETRY)) return "it has a geometry stage";
            if (p.buffers().length > 0) return "it uses storage buffers";
            for (PackGlslTranslator.Opaque o : p.opaques()) if (!PackPost.sampledType(o.type())) return o.name() + " is a " + o.type();
            return writes(p.renderTargets(), outputs) < 0 ? "it writes shadowcolors " + java.util.Arrays.toString(p.renderTargets())
                    + ", the shadow program " + java.util.Arrays.toString(outputs) : null;
        }

        /**
         * How many of the shadow pass's attachments (outputs, the shadow program's shadowcolors) the program's render targets write:
         * its output i goes to attachment i, so they must be the first of outputs in order (Noble's dh_shadow writes shadowcolor0 of
         * the shadow program's 0 and 1; the rest are kept, as Iris's own draw buffers for dh_shadow leave them); -1 when they are not.
         */
        static int writes(int[] targets, int[] outputs) {
            int n = 0;
            for (int t : targets) {
                if (t < 0 || t >= MAX_COLOURS) continue;
                if (n >= outputs.length || outputs[n] != t) return -1;
                n++;
            }
            return n;
        }

        void build(long renderPass, int[] outputs) throws PackPreprocessor.PackException {
            int attachments = outputs.length;
            int[][] blends = new int[attachments][];
            for (int i = writes(this.program.renderTargets(), outputs); i < attachments; i++) blends[i] = PackVk.KEEP;
            this.set0Layout = PackVk.setLayout(new int[]{0}, new int[]{VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER});
            int[] types = new int[this.samplerBindings.length];
            java.util.Arrays.fill(types, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER);
            this.set1Layout = PackVk.setLayout(this.samplerBindings, types);
            this.layout = PackVk.pipelineLayout(PackTerrainGlsl.PUSH_BYTES, this.set0Layout, this.set1Layout);
            this.vert = module(this.program.name() + ".dh.vsh", PackTerrainGlsl.dhVertex(this.program.glsl().get(PackGlslTranslator.Stage.VERTEX)),
                    PackGlslTranslator.Stage.VERTEX);
            this.frag = module(this.program.name() + ".fsh", PackTerrainGlsl.fragment(this.program.glsl().get(PackGlslTranslator.Stage.FRAGMENT)),
                    PackGlslTranslator.Stage.FRAGMENT);
            this.pipeline = PackVk.geometryPipeline(renderPass, this.layout, this.vert, 0, this.frag, attachments, blends, false,
                    PackVk.DH_INPUT, true);
            this.uboSize = PackUniforms.size(this.program.uniforms());
            this.ubos = new VkGpuBuffer[Math.max(VkContext.framesInFlight(), 1) + 1];
            for (int i = 0; i < this.ubos.length; i++) this.ubos[i] = PackUniforms.ubo(this.uboSize);
        }

        /** Inside the shadow pass: DH's opaque LODs in the light's box; returns the draws. */
        int draw(VkCommandBuffer cmd, Map<String, double[]> v, Samplers samplers, long atlas, long atlasSampler, Matrix4f lightViewProjection,
                 double[] cam) {
            net.vulkanmod.visuals.dh.DhFrameCapture.Frame frame = net.vulkanmod.visuals.dh.DhExtension.INSTANCE.packFrame(VkFrames.serial());
            if (frame == null) return 0;
            VkGpuBuffer ubo = this.ubos[Math.floorMod(VkFrames.recordingSlot(), this.ubos.length)];
            PackUniforms.write(ubo.mapped(), 0, this.program.uniforms(), v);
            long[] views = new long[this.samplerNames.length], sampler = new long[this.samplerNames.length];
            for (int i = 0; i < this.samplerNames.length; i++) {
                if (atlas != 0 && PackTerrainDraw.isAtlas(this.samplerNames[i])) {
                    views[i] = atlas;
                    sampler[i] = atlasSampler;
                } else {
                    long[] bound = samplers.bind(cmd, this.samplerNames[i], this.samplerTypes[i]);
                    views[i] = bound[0];
                    sampler[i] = bound[1];
                }
            }
            long set0 = VkDescriptorRing.INSTANCE.allocate(this.set0Layout);
            PackVk.writeUniform(set0, 0, ubo.handle(), 0, this.uboSize);
            long set1 = VkDescriptorRing.INSTANCE.allocate(this.set1Layout);
            PackVk.writeSamplers(set1, this.samplerBindings, views, sampler);
            vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, this.pipeline);
            try (MemoryStack stack = MemoryStack.stackPush()) {
                vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, this.layout, 0, stack.longs(set0, set1), null);
            }
            return net.vulkanmod.visuals.dh.DhExtension.INSTANCE.drawForPackShadow(cmd, frame, this.layout, PackVk.rasterStages(), cam[0], cam[1], cam[2],
                    lightViewProjection);
        }

        void free(DeferredFree deferred) {
            long set0 = this.set0Layout, set1 = this.set1Layout, layout = this.layout, vert = this.vert, frag = this.frag, pipeline = this.pipeline;
            VkGpuBuffer[] ubos = this.ubos;
            deferred.retire(() -> {
                var device = VkContext.device();
                if (pipeline != 0) vkDestroyPipeline(device, pipeline, null);
                if (layout != 0) vkDestroyPipelineLayout(device, layout, null);
                if (set0 != 0) vkDestroyDescriptorSetLayout(device, set0, null);
                if (set1 != 0) vkDestroyDescriptorSetLayout(device, set1, null);
                if (vert != 0) vkDestroyShaderModule(device, vert, null);
                if (frag != 0) vkDestroyShaderModule(device, frag, null);
                if (ubos != null) for (VkGpuBuffer b : ubos) if (b != null) b.free();
            }, VkFrames.serial());
        }
    }

    private PackShadow(DeferredFree deferred, PackGlslTranslator.Program program, Map<String, String> settings, PackProperties properties,
                       int[] blockIds) {
        this.blockIds = blockIds;
        this.deferred = deferred;
        this.program = program;
        int res = (int) PackUniforms.parseFloat(settings.get("shadowMapResolution"), 2048);
        this.resolution = Math.max(256, Math.min(8192, res));
        this.shadowDistance = PackUniforms.parseFloat(settings.get("shadowDistance"), 160);
        // shaders.properties' shadowEntities and shadowBlockEntities (spec 3.2), on unless false
        int kinds = 0;
        if (!"false".equalsIgnoreCase(String.valueOf(properties.get("shadowEntities")).strip())) kinds |= 1 << PackEntityCapture.ENTITY;
        if (!"false".equalsIgnoreCase(String.valueOf(properties.get("shadowBlockEntities")).strip())) kinds |= 1 << PackEntityCapture.BLOCK_ENTITY;
        this.entityKinds = kinds;
        int[] targets = program.renderTargets();
        int n = 0;
        for (int t : targets) if (t >= 0 && t < MAX_COLOURS) n++;
        this.outputs = new int[n];
        n = 0;
        for (int t : targets) if (t >= 0 && t < MAX_COLOURS) this.outputs[n++] = t;
        this.clearColours = new float[this.outputs.length][];
        List<PackGlslTranslator.Opaque> opaques = program.opaques();
        this.samplerBindings = new int[opaques.size()];
        this.samplerNames = new String[opaques.size()];
        this.samplerTypes = new String[opaques.size()];
        for (int i = 0; i < opaques.size(); i++) {
            this.samplerBindings[i] = opaques.get(i).binding();
            this.samplerNames[i] = opaques.get(i).name();
            this.samplerTypes[i] = opaques.get(i).type();
        }
        this.depth = VkImage2D.createDepth(VK_FORMAT_D32_SFLOAT, this.resolution, this.resolution,
                VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT | VK_IMAGE_USAGE_SAMPLED_BIT);
        this.atlasSampler = VkSamplers.nearestClamp();
    }

    /** The shadow pass of a translated {@code shadow} program, or null (with a note) when it cannot run. */
    static PackShadow create(PackPrograms.Translated translated, PackPrograms.Translated dhShadow, Map<String, String> settings,
                             PackProperties properties, int[] blockIds, DeferredFree deferred, List<String> notes, PackStorage objects) {
        PackGlslTranslator.Program p = translated.program();
        String why = unsupported(p, objects);
        if (why != null) {
            notes.add("shadow left out: " + why);
            return null;
        }
        PackShadow shadow = null;
        try {
            shadow = new PackShadow(deferred, p, settings, properties, blockIds);
            shadow.objects = objects;
            shadow.build(settings, notes);
            if (dhShadow != null) shadow.buildLods(dhShadow.program(), notes);
            return shadow;
        } catch (RuntimeException | PackPreprocessor.PackException e) {
            notes.add("shadow left out: " + e.getMessage());
            if (shadow != null) shadow.free();
            return null;
        }
    }

    private static String unsupported(PackGlslTranslator.Program p, PackStorage objects) {
        String terrain = PackTerrainDraw.unsupported();
        if (terrain != null) return terrain;
        if (p.glsl().containsKey(PackGlslTranslator.Stage.GEOMETRY) && !net.vulkanmod.visuals.vk.VkFeatures.geometryShader()) {
            return "the GPU runs no geometry stages";
        }
        if (!p.glsl().containsKey(PackGlslTranslator.Stage.VERTEX) || !p.glsl().containsKey(PackGlslTranslator.Stage.FRAGMENT)) {
            return "it needs a vertex and a fragment stage";
        }
        for (PackGlslTranslator.Opaque o : p.opaques()) {
            if (!PackPost.sampledType(o.type()) && !PackStorage.customImage(objects, o)) return o.name() + " is a " + o.type();
        }
        return null;
    }

    private void build(Map<String, String> settings, List<String> notes) throws PackPreprocessor.PackException {
        int[] formats = new int[this.outputs.length];
        int usage = VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_SAMPLED_BIT;
        for (int i = 0; i < this.outputs.length; i++) {
            int b = this.outputs[i];
            formats[i] = PackVk.format(settings.get("shadowcolor" + b + "Format"));
            if (this.colours[b] == null) this.colours[b] = VkImage2D.create(formats[i], this.resolution, this.resolution, 1, usage);
            float[] colour = {1, 1, 1, 1};
            String clear = settings.get("shadowcolor" + b + "ClearColor");
            if (clear != null) {
                Matcher m = Pattern.compile("vec4\\s*\\(([^)]*)\\)").matcher(clear);
                if (m.find()) {
                    String[] parts = m.group(1).split(",");
                    for (int c = 0; c < 4; c++) colour[c] = PackUniforms.parseFloat(parts.length == 1 ? parts[0] : c < parts.length ? parts[c] : "1", 1);
                }
            }
            this.clearColours[i] = colour;
        }
        this.renderPass = PackVk.clearingRenderPass(formats, VK_FORMAT_D32_SFLOAT, true);
        long[] views = new long[this.outputs.length + 1];
        for (int i = 0; i < this.outputs.length; i++) views[i] = this.colours[this.outputs[i]].view();
        views[this.outputs.length] = this.depth.view();
        this.framebuffer = PackVk.framebuffer(this.renderPass, views, this.resolution, this.resolution);
        int[] types = new int[this.samplerBindings.length];
        // The image.NAME uniforms the program writes (Complementary's voxels in the shadow pass) are storage images
        this.storageImages = new PackStorage.Image[types.length];
        for (int i = 0; i < types.length; i++) {
            this.storageImages[i] = this.objects != null && PackPost.imageType(this.samplerTypes[i]) ? this.objects.image(this.samplerNames[i]) : null;
            types[i] = this.storageImages[i] != null ? VK_DESCRIPTOR_TYPE_STORAGE_IMAGE : VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER;
        }
        this.set0Layout = PackVk.setLayout(new int[]{0}, new int[]{VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER});
        this.set1Layout = PackVk.setLayout(this.samplerBindings, types);
        // The pack's storage blocks in set 2 (PackStorage)
        if (this.program.buffers().length > 0 && this.objects != null) {
            this.objects.require(this.program.buffers());
            this.set2Layout = PackStorage.setLayout(this.program.buffers(), PackVk.rasterStages());
        }
        this.layout = this.set2Layout == 0 ? PackVk.pipelineLayout(PackTerrainGlsl.PUSH_BYTES, this.set0Layout, this.set1Layout)
                : PackVk.pipelineLayout(PackTerrainGlsl.PUSH_BYTES, this.set0Layout, this.set1Layout, this.set2Layout);
        String vs = PackTerrainGlsl.vertex(this.program.glsl().get(PackGlslTranslator.Stage.VERTEX), this.blockIds);
        String fs = PackTerrainGlsl.fragment(this.program.glsl().get(PackGlslTranslator.Stage.FRAGMENT));
        this.vert = module("shadow.vsh", vs, PackGlslTranslator.Stage.VERTEX);
        this.frag = module("shadow.fsh", fs, PackGlslTranslator.Stage.FRAGMENT);
        String gs = this.program.glsl().get(PackGlslTranslator.Stage.GEOMETRY);
        if (gs != null) this.geom = module("shadow.gsh", PackTerrainGlsl.geometry(gs), PackGlslTranslator.Stage.GEOMETRY);
        this.pipeline = PackVk.geometryPipeline(this.renderPass, this.layout, this.vert, this.geom, this.frag, this.outputs.length,
                new int[this.outputs.length][], false, PackVk.TERRAIN_INPUT, true);
        if (this.entityKinds != 0) {
            try {
                this.entityVert = module("shadow.entity.vsh", PackTerrainGlsl.entityVertex(this.program.glsl().get(PackGlslTranslator.Stage.VERTEX)),
                        PackGlslTranslator.Stage.VERTEX);
                this.entityPipeline = PackVk.geometryPipeline(this.renderPass, this.layout, this.entityVert, this.geom, this.frag, this.outputs.length,
                        new int[this.outputs.length][], false, PackVk.ENTITY_INPUT, true);
                this.entityBuffers = new PackEntityDraw.Buffers(Math.max(VkContext.framesInFlight(), 1) + 1, this.deferred);
            } catch (RuntimeException | PackPreprocessor.PackException e) {
                // The terrain still casts
                notes.add("shadow: entities cast no shadow: " + e.getMessage());
            }
        }
        this.uboSize = PackUniforms.size(this.program.uniforms());
        this.ubos = new VkGpuBuffer[Math.max(VkContext.framesInFlight(), 1) + 1];
        for (int i = 0; i < this.ubos.length; i++) this.ubos[i] = PackUniforms.ubo(this.uboSize);
    }

    /** dh_shadow's pass, or a note why the LODs cast nothing (the terrain still casts). */
    private void buildLods(PackGlslTranslator.Program p, List<String> notes) {
        String why = Lods.unsupported(p, this.outputs);
        if (why != null) {
            notes.add("dh_shadow left out: " + why);
            return;
        }
        Lods l = new Lods(p);
        try {
            l.build(this.renderPass, this.outputs);
            this.lods = l;
        } catch (RuntimeException | PackPreprocessor.PackException e) {
            notes.add("dh_shadow left out: " + e.getMessage());
            l.free(this.deferred);
        }
    }

    /** Distant Horizons' LOD draws recorded into the last map. */
    int lastLodDraws() {
        return this.lastLodDraws;
    }

    private static long module(String name, String source, PackGlslTranslator.Stage stage) throws PackPreprocessor.PackException {
        ByteBuffer spirv = PackPrograms.compile(name, source, stage);
        try {
            return PackVk.shaderModule(spirv);
        } finally {
            MemoryUtil.memFree(spirv);
        }
    }

    int resolution() {
        return this.resolution;
    }

    /** shadowtex0 and shadowtex1. */
    VkImage2D depth() {
        return this.depth;
    }

    /** shadowcolorN, or null when the program does not write it. */
    VkImage2D colour(int n) {
        return n >= 0 && n < MAX_COLOURS ? this.colours[n] : null;
    }

    /** Terrain draws recorded into the last map. */
    int lastDraws() {
        return this.lastDraws;
    }

    /** Entity batches recorded into the last map. */
    int lastEntityDraws() {
        return this.lastEntityDraws;
    }

    /** Whether entities cast into the map (PackEntityCapture keeps them for it). */
    boolean castsEntities() {
        return this.entityPipeline != 0;
    }

    void tick() {
        this.depth.tick();
        for (VkImage2D c : this.colours) if (c != null) c.tick();
    }

    /**
     * Outside any render pass: clears the map and draws the terrain into it, then leaves the map and the colours readable by
     * the post passes' shaders. {@code values} are the frame's uniforms.
     */
    private volatile Matrix4f casterBox;
    private volatile double[] casterCamera;

    void draw(VkCommandBuffer cmd, Map<String, double[]> values, Samplers samplers) {
        Map<String, double[]> v = new HashMap<>(values);
        Matrix4f view = PackUniforms.matrix(values.get("shadowModelView")), projection = PackUniforms.matrix(values.get("shadowProjection"));
        PackTerrainDraw.cameraMatrices(v, view, projection);
        VkGpuBuffer ubo = this.ubos[Math.floorMod(VkFrames.recordingSlot(), this.ubos.length)];
        PackUniforms.write(ubo.mapped(), 0, this.program.uniforms(), v);

        long atlas = PackTerrainDraw.atlasView();
        long[] views = new long[this.samplerNames.length], sampler = new long[this.samplerNames.length];
        for (int i = 0; i < this.samplerNames.length; i++) {
            String name = this.samplerNames[i];
            if (this.storageImages[i] != null) {
                views[i] = this.storageImages[i].image.view();
                sampler[i] = PackVk.STORAGE;
                continue;
            }
            if (atlas != 0 && PackTerrainDraw.isAtlas(name)) {
                views[i] = atlas;
                sampler[i] = this.atlasSampler;
            } else {
                long[] bound = samplers.bind(cmd, name, this.samplerTypes[i]);
                views[i] = bound[0];
                sampler[i] = bound[1];
            }
        }
        long set0 = VkDescriptorRing.INSTANCE.allocate(this.set0Layout);
        PackVk.writeUniform(set0, 0, ubo.handle(), 0, this.uboSize);
        long set1 = VkDescriptorRing.INSTANCE.allocate(this.set1Layout);
        PackVk.writeSamplers(set1, this.samplerBindings, views, sampler);

        // Last frame's post passes may still read the map: wait for them before clearing it
        this.depth.transition(cmd, VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL, VK_PIPELINE_STAGE_VERTEX_SHADER_BIT | VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT, 0,
                VK_PIPELINE_STAGE_EARLY_FRAGMENT_TESTS_BIT | VK_PIPELINE_STAGE_LATE_FRAGMENT_TESTS_BIT,
                VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_READ_BIT | VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT);
        for (int b : this.outputs) {
            this.colours[b].transition(cmd, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, VK_PIPELINE_STAGE_VERTEX_SHADER_BIT | VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT, 0,
                    VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT, VK_ACCESS_COLOR_ATTACHMENT_READ_BIT | VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT);
        }
        PackVk.beginClearingPass(cmd, this.renderPass, this.framebuffer, this.resolution, this.resolution, this.clearColours);
        PackVk.viewport(cmd, this.resolution, this.resolution);
        if (this.set2Layout != 0) {
            try (MemoryStack stack = MemoryStack.stackPush()) {
                vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, this.layout, 2,
                        stack.longs(this.objects.set(this.set2Layout, this.program.buffers())), null);
            }
        }
        this.lastDraws = 0;
        if (atlas != 0) {
            vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, this.pipeline);
            try (MemoryStack stack = MemoryStack.stackPush()) {
                vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, this.layout, 0, stack.longs(set0, set1), null);
            }
            double[] cam = values.get("cameraPosition");
            if (cam != null) {
                // Sections whose centre is inside the shadow camera's square, with a 14-block margin (half a section's diagonal);
                // before a pack's distortion, which only pushes points outward
                Matrix4f lightViewProjection = new Matrix4f(projection).mul(view);
                double reach = reach();
                // The first box: the graph may be idle (every visible section built), so it walks again and queues the box's sections
                if (this.casterBox == null && net.vulkanmod.render.chunk.WorldRenderer.getInstance() != null) {
                    net.vulkanmod.render.chunk.WorldRenderer.getInstance().scheduleGraphUpdate();
                }
                this.casterBox = lightViewProjection;
                this.casterCamera = new double[]{cam[0], cam[1], cam[2]};
                this.lastDraws = PackTerrainDraw.draw(cmd, this.layout, (x, y, z) -> inBox(lightViewProjection, x, y, z), cam[0], cam[1], cam[2], reach);
            }
        }
        this.lastLodDraws = 0;
        double[] lodCam = values.get("cameraPosition");
        if (this.lods != null && lodCam != null) {
            this.lastLodDraws = this.lods.draw(cmd, v, samplers, atlas, this.atlasSampler, new Matrix4f(projection).mul(view), lodCam);
            // The LOD pass's own layout disturbs the shadow program's storage set; the entities bind sets 0 and 1 themselves
            if (this.set2Layout != 0) {
                try (MemoryStack stack = MemoryStack.stackPush()) {
                    vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, this.layout, 2,
                            stack.longs(this.objects.set(this.set2Layout, this.program.buffers())), null);
                }
            }
        }
        this.lastEntityDraws = 0;
        PackEntityCapture.Frame entities = this.entityPipeline == 0 ? PackEntityCapture.Frame.EMPTY : PackEntityCapture.frame(VkFrames.serial());
        if (entities.vertices() > 0) {
            // Each batch's texture as the atlas samplers', for the program's alpha test; no blending into the map
            long[] entityViews = views.clone(), entitySamplers = sampler.clone();
            for (int i = 0; i < this.samplerNames.length; i++) {
                if (PackTerrainDraw.isAtlas(this.samplerNames[i])) entityViews[i] = 0;
            }
            long p = this.entityPipeline;
            this.lastEntityDraws = PackEntityDraw.draw(cmd, entities, this.entityBuffers, this.entityKinds, new long[]{p, p, p}, this.layout, set0,
                    this.set1Layout, this.samplerBindings, entityViews, entitySamplers);
        }
        vkCmdEndRenderPass(cmd);
        // What the program stored (voxels) before the shadowcomp and later passes read it
        for (PackStorage.Image image : this.storageImages) {
            if (image != null) {
                PackStorage.barrier(cmd);
                break;
            }
        }
        this.depth.assumeLayout(VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL);
        this.depth.transition(cmd, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL, VK_PIPELINE_STAGE_LATE_FRAGMENT_TESTS_BIT,
                VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT, VK_PIPELINE_STAGE_VERTEX_SHADER_BIT | VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT,
                VK_ACCESS_SHADER_READ_BIT);
        for (int b : this.outputs) {
            this.colours[b].assumeLayout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
            this.colours[b].transition(cmd, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL, VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT,
                    VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT, VK_PIPELINE_STAGE_VERTEX_SHADER_BIT | VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT,
                    VK_ACCESS_SHADER_READ_BIT);
        }
    }

    /** How far from the camera (horizontally) the map's sections are looked for. */
    private double reach() {
        return Math.min(Minecraft.getInstance().options.getEffectiveRenderDistance() * 16.0 + 16, this.shadowDistance * 1.5 + 16);
    }

    /**
     * Whether a section whose corner is (x, y, z), camera-relative, has its centre inside the shadow camera's square, with a
     * 14-block margin (half a section's diagonal); before a pack's distortion, which only pushes points outward.
     */
    private boolean inBox(Matrix4f lightViewProjection, float x, float y, float z) {
        float limit = 1 + 14f / Math.max(1, this.shadowDistance);
        Vector4f centre = lightViewProjection.transform(new Vector4f(x + 8, y + 8, z + 8, 1));
        return Math.abs(centre.x) <= limit && Math.abs(centre.y) <= limit;
    }

    /**
     * SectionGraph, through PackRuntime.castsShadow: whether the section at block (x, y, z) is one the map draws, by last frame's
     * shadow camera. VulkanMod builds only the sections its walk from the camera reaches, so without this the map had no terrain
     * behind the player or beside the view until the player had looked there.
     */
    boolean casts(int x, int y, int z) {
        Matrix4f box = this.casterBox;
        double[] cam = this.casterCamera;
        if (box == null || cam == null) return false;
        float rx = (float) (x - cam[0]), rz = (float) (z - cam[2]);
        double reach = reach();
        if (Math.abs(rx + 8) > reach || Math.abs(rz + 8) > reach) return false;
        return inBox(box, rx, (float) (y - cam[1]), rz);
    }

    /** How far from (camX, camZ), horizontally, a section casts can be: 0 before the first map. */
    double casterReach(double camX, double camZ) {
        double[] cam = this.casterCamera;
        if (cam == null) return 0;
        return reach() + Math.max(Math.abs(cam[0] - camX), Math.abs(cam[2] - camZ));
    }

    /** Frees everything once no submitted frame can still use it. */
    void free() {
        VkImage2D depth = this.depth;
        VkImage2D[] colours = this.colours.clone();
        VkGpuBuffer[] ubos = this.ubos;
        long set2 = this.set2Layout;
        long renderPass = this.renderPass, framebuffer = this.framebuffer, set0 = this.set0Layout, set1 = this.set1Layout, layout = this.layout,
                pipeline = this.pipeline, vert = this.vert, frag = this.frag, sampler = this.atlasSampler,
                entityPipeline = this.entityPipeline, entityVert = this.entityVert, geom = this.geom;
        PackEntityDraw.Buffers entityBuffers = this.entityBuffers;
        if (this.lods != null) this.lods.free(this.deferred);
        this.lods = null;
        this.deferred.retire(() -> {
            var device = VkContext.device();
            if (pipeline != 0) vkDestroyPipeline(device, pipeline, null);
            if (entityPipeline != 0) vkDestroyPipeline(device, entityPipeline, null);
            if (entityVert != 0) vkDestroyShaderModule(device, entityVert, null);
            if (entityBuffers != null) entityBuffers.free();
            if (layout != 0) vkDestroyPipelineLayout(device, layout, null);
            if (set0 != 0) vkDestroyDescriptorSetLayout(device, set0, null);
            if (set1 != 0) vkDestroyDescriptorSetLayout(device, set1, null);
            if (set2 != 0) vkDestroyDescriptorSetLayout(device, set2, null);
            if (framebuffer != 0) vkDestroyFramebuffer(device, framebuffer, null);
            if (renderPass != 0) vkDestroyRenderPass(device, renderPass, null);
            if (vert != 0) vkDestroyShaderModule(device, vert, null);
            if (frag != 0) vkDestroyShaderModule(device, frag, null);
            if (geom != 0) vkDestroyShaderModule(device, geom, null);
            depth.free();
            for (VkImage2D c : colours) if (c != null) c.free();
            if (ubos != null) for (VkGpuBuffer b : ubos) if (b != null) b.free();
            VkSamplers.free(sampler);
        }, VkFrames.serial());
    }
}
