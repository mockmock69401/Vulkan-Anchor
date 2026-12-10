package net.vulkanmod.visuals.shaderpack;

import net.minecraft.client.Minecraft;
import net.vulkanmod.visuals.vk.DeferredFree;
import net.vulkanmod.visuals.vk.VkContext;
import net.vulkanmod.visuals.vk.VkDescriptorRing;
import net.vulkanmod.visuals.vk.VkFrames;
import net.vulkanmod.visuals.vk.VkGpuBuffer;
import net.vulkanmod.visuals.vk.VkImage2D;
import net.vulkanmod.visuals.vk.VkSamplers;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VkCommandBuffer;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.lwjgl.vulkan.VK10.*;

/**
 * A pack's gbuffers program over VulkanMod's compiled terrain from the player's camera (spec 2.1 rows 2 and 5), into the colortex
 * buffers the program writes (their "main" images, which the deferred and composite passes then read) and a depth buffer PackPost
 * gives it. {@code gbuffers_terrain} draws every layer but the translucent one, the depth cleared first, without blending;
 * {@code gbuffers_water} draws the translucent layer farthest first over the opaque depth, blending as shaders.properties says
 * (spec 6.3; OptiFine's default for it: source alpha over). {@code gbuffers_entities} and {@code gbuffers_block} draw the
 * entities and block entities PackEntityCapture kept this frame over the terrain's depth, each batch with its own texture and,
 * unless shaders.properties sets the program's blending, vanilla's (none, source alpha over or additive); {@code gbuffers_hand}
 * draws the hand PackHand kept with its own view and projection, and {@code gbuffers_skybasic} and {@code gbuffers_skytextured}
 * PackSky's sky, sun and moon before the terrain, writing no depth. Particles, clouds and weather still come from Vulkan Anchor's
 * picture, merged in by PackPost.
 */
final class PackGbuffers {
    private static final String WATER_BLEND = "SRC_ALPHA ONE_MINUS_SRC_ALPHA ONE ONE_MINUS_SRC_ALPHA";
    private static final String ALPHA_BLEND = "SRC_ALPHA ONE_MINUS_SRC_ALPHA ONE ONE_MINUS_SRC_ALPHA";
    private static final String ADDITIVE_BLEND = "SRC_ALPHA ONE ONE ONE";

    /** What a pass draws. */
    enum Geometry {
        TERRAIN, WATER, ENTITIES, BLOCK_ENTITIES, HAND, SKY, SKY_TEXTURED, PARTICLES, PARTICLES_LATE, WEATHER, CLOUDS,
        /** 2026-12-10: Distant Horizons' LODs, opaque (dh_terrain) and translucent (dh_water), in DH's vertex (DhExtension.drawForPack). */
        DH_TERRAIN, DH_WATER;

        /** Drawn from batches in vanilla's entity vertex layout (PackEntityCapture's or PackSky's). */
        boolean entities() {
            return this != TERRAIN && this != WATER && !this.lods();
        }

        /** Drawn from DH's LOD buffers. */
        boolean lods() {
            return this == DH_TERRAIN || this == DH_WATER;
        }

        boolean sky() {
            return this == SKY || this == SKY_TEXTURED;
        }

        /** Drawn after the deferred passes, over the water, as Iris draws the translucent particles, the clouds and the weather. */
        boolean late() {
            return this == WATER || this == PARTICLES_LATE || this == WEATHER || this == CLOUDS || this == DH_WATER;
        }

        /** The PackEntityCapture kind of batch it draws. */
        int kind() {
            return switch (this) {
                case BLOCK_ENTITIES -> PackEntityCapture.BLOCK_ENTITY;
                case HAND -> PackEntityCapture.HAND;
                case SKY -> PackEntityCapture.SKY;
                case SKY_TEXTURED -> PackEntityCapture.SKY_TEXTURED;
                case PARTICLES -> PackEntityCapture.PARTICLES;
                case PARTICLES_LATE -> PackEntityCapture.PARTICLES_LATE;
                case WEATHER -> PackEntityCapture.WEATHER;
                case CLOUDS -> PackEntityCapture.CLOUDS;
                default -> PackEntityCapture.ENTITY;
            };
        }
    }

    private final DeferredFree deferred;
    private final PackGlslTranslator.Program program;
    private final Geometry geometry;
    private final boolean translucent;
    private final int[] blockIds;
    private final int[] outputs;
    private final int[] samplerBindings;
    private final String[] samplerNames, samplerTypes;
    /** By sampler index: the custom image a storage image uniform writes, else null. */
    private PackStorage.Image[] storageImages = new PackStorage.Image[0];
    private final long atlasSampler;
    private long renderPass, set0Layout, set1Layout, layout, pipeline, vert, frag;
    /** The pack's geometry stage, 0 without one. */
    private long geom;
    /** The entity passes' pipelines by PackEntityCapture blending (OPAQUE, ALPHA, ADDITIVE). */
    private final long[] blendPipelines = new long[3];
    /** The entity passes' vertices. */
    private PackEntityDraw.Buffers vertexBuffers;
    private VkGpuBuffer[] ubos;
    private int uboSize;
    private int width, height;
    private final Map<String, Long> framebuffers = new HashMap<>();
    private int lastDraws;
    /** The pack's buffer objects and their set 2 layout (0 when the program declares no storage block). */
    private PackStorage objects;
    private long set2Layout;

    private PackGbuffers(DeferredFree deferred, PackGlslTranslator.Program program, Geometry geometry, int[] blockIds) {
        this.deferred = deferred;
        this.program = program;
        this.geometry = geometry;
        this.translucent = geometry == Geometry.WATER || geometry == Geometry.DH_WATER;
        this.blockIds = blockIds;
        int[] targets = program.renderTargets().length == 0 ? new int[]{0} : program.renderTargets();
        this.outputs = java.util.Arrays.stream(targets).filter(t -> t >= 0 && t < PackPost.BUFFERS).toArray();
        List<PackGlslTranslator.Opaque> opaques = program.opaques();
        this.samplerBindings = new int[opaques.size()];
        this.samplerNames = new String[opaques.size()];
        this.samplerTypes = new String[opaques.size()];
        for (int i = 0; i < opaques.size(); i++) {
            this.samplerBindings[i] = opaques.get(i).binding();
            this.samplerNames[i] = opaques.get(i).name();
            this.samplerTypes[i] = opaques.get(i).type();
        }
        this.atlasSampler = VkSamplers.modelAtlas(4);
    }

    /**
     * The pass drawing this geometry with a translated gbuffers program writing the buffers of these formats (PackPost's), or
     * null with a note when it cannot run. blockIds are the pack's block IDs by vertex index (PackBlockIds.idTable).
     */
    static PackGbuffers create(PackPrograms.Translated translated, int[] bufferFormats, PackProperties properties, Geometry geometry,
                               int[] blockIds, DeferredFree deferred, List<String> notes, PackStorage objects) {
        PackGlslTranslator.Program p = translated.program();
        String why = geometry.entities() || geometry.lods() ? null : PackTerrainDraw.unsupported();
        if (why == null && p.glsl().containsKey(PackGlslTranslator.Stage.GEOMETRY) && !net.vulkanmod.visuals.vk.VkFeatures.geometryShader()) {
            why = "the GPU runs no geometry stages";
        }
        if (why == null && (!p.glsl().containsKey(PackGlslTranslator.Stage.VERTEX) || !p.glsl().containsKey(PackGlslTranslator.Stage.FRAGMENT))) {
            why = "it needs a vertex and a fragment stage";
        }
        if (why == null) {
            for (PackGlslTranslator.Opaque o : p.opaques()) {
                if (!PackPost.sampledType(o.type()) && !PackStorage.customImage(objects, o)) {
                    why = o.name() + " is a " + o.type();
                    break;
                }
            }
        }
        if (why != null) {
            notes.add(p.name() + " left out: " + why);
            return null;
        }
        PackGbuffers g = new PackGbuffers(deferred, p, geometry, blockIds);
        g.objects = objects;
        try {
            g.build(bufferFormats, properties);
            return g;
        } catch (RuntimeException | PackPreprocessor.PackException e) {
            notes.add(p.name() + (geometry.entities() ? " (entities)" : "") + " left out: " + e.getMessage());
            g.free();
            return null;
        }
    }

    private void build(int[] bufferFormats, PackProperties properties) throws PackPreprocessor.PackException {
        int[] formats = new int[this.outputs.length];
        String name = this.program.name();
        String whole = properties.get("blend." + name);
        if (whole == null && this.translucent) whole = WATER_BLEND;
        for (int i = 0; i < this.outputs.length; i++) formats[i] = bufferFormats[this.outputs[i]];
        // The terrain clears the depth; the water and the entities draw over it; the sky, drawn first, writes none and tests
        // against a cleared one
        this.renderPass = PackVk.clearingRenderPass(formats, VK_FORMAT_D32_SFLOAT, false, this.geometry == Geometry.TERRAIN || this.geometry == Geometry.DH_TERRAIN || this.geometry.sky());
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
        String vs = this.program.glsl().get(PackGlslTranslator.Stage.VERTEX);
        String fs = this.program.glsl().get(PackGlslTranslator.Stage.FRAGMENT);
        // 2026-12-09: the pack's geometry stage between them, as in the shadow pass (PackShadow)
        String gs = this.program.glsl().get(PackGlslTranslator.Stage.GEOMETRY);
        if (this.geometry.entities()) {
            // entityColor from each vertex's overlay coordinate (hurt and creeper flashes)
            int entityColor = PackTerrainGlsl.entityColorLocation(this.program);
            this.vert = module(this.program.name() + ".entity.vsh", PackTerrainGlsl.entityVertex(vs, entityColor), PackGlslTranslator.Stage.VERTEX);
            this.frag = module(this.program.name() + ".entity.fsh", PackTerrainGlsl.entityFragment(fs, entityColor), PackGlslTranslator.Stage.FRAGMENT);
            if (gs != null) {
                this.geom = module(this.program.name() + ".entity.gsh", PackTerrainGlsl.entityGeometry(gs, entityColor), PackGlslTranslator.Stage.GEOMETRY);
            }
        } else if (this.geometry.lods()) {
            this.vert = module(this.program.name() + ".dh.vsh", PackTerrainGlsl.dhVertex(vs), PackGlslTranslator.Stage.VERTEX);
            this.frag = module(this.program.name() + ".fsh", PackTerrainGlsl.fragment(fs), PackGlslTranslator.Stage.FRAGMENT);
            if (gs != null) this.geom = module(this.program.name() + ".gsh", PackTerrainGlsl.geometry(gs), PackGlslTranslator.Stage.GEOMETRY);
        } else {
            this.vert = module(this.program.name() + ".vsh", PackTerrainGlsl.vertex(vs, this.blockIds), PackGlslTranslator.Stage.VERTEX);
            this.frag = module(this.program.name() + ".fsh", PackTerrainGlsl.fragment(fs), PackGlslTranslator.Stage.FRAGMENT);
            if (gs != null) this.geom = module(this.program.name() + ".gsh", PackTerrainGlsl.geometry(gs), PackGlslTranslator.Stage.GEOMETRY);
        }
        if (this.geometry.entities()) {
            String[] vanilla = {null, ALPHA_BLEND, ADDITIVE_BLEND};
            for (int mode = 0; mode < 3; mode++) {
                // shaders.properties' blending for the program, else vanilla's for the batch; additive batches and the sky do not
                // write depth
                this.blendPipelines[mode] = PackVk.geometryPipeline(this.renderPass, this.layout, this.vert, this.geom, this.frag, this.outputs.length,
                        blends(properties, formats, whole != null ? whole : vanilla[mode]), false, PackVk.ENTITY_INPUT,
                        mode != PackEntityCapture.ADDITIVE && !this.geometry.sky() && this.geometry != Geometry.WEATHER);
            }
            this.vertexBuffers = new PackEntityDraw.Buffers(Math.max(VkContext.framesInFlight(), 1) + 1, this.deferred);
        } else if (this.geometry.lods()) {
            // DH's LODs are closed, but their faces' winding under the pack's viewport is not checked: both sides drawn
            this.pipeline = PackVk.geometryPipeline(this.renderPass, this.layout, this.vert, this.geom, this.frag, this.outputs.length,
                    blends(properties, formats, whole), false, PackVk.DH_INPUT, true);
        } else {
            this.pipeline = PackVk.geometryPipeline(this.renderPass, this.layout, this.vert, this.geom, this.frag, this.outputs.length,
                    blends(properties, formats, whole), true, PackVk.TERRAIN_INPUT, true);
        }
        this.uboSize = PackUniforms.size(this.program.uniforms());
        this.ubos = new VkGpuBuffer[Math.max(VkContext.framesInFlight(), 1) + 1];
        for (int i = 0; i < this.ubos.length; i++) this.ubos[i] = PackUniforms.ubo(this.uboSize);
    }

    /** Each output's VkBlendFactors: its own blend.<program>.<buffer> setting, else whole; null (no blending) for an integer buffer. */
    private int[][] blends(PackProperties properties, int[] formats, String whole) {
        return PackPost.blends(properties, this.program.name(), this.outputs, formats, whole);
    }

    private static long module(String name, String source, PackGlslTranslator.Stage stage) throws PackPreprocessor.PackException {
        ByteBuffer spirv = PackPrograms.compile(name, source, stage);
        try {
            return PackVk.shaderModule(spirv);
        } finally {
            MemoryUtil.memFree(spirv);
        }
    }

    /** The colortex buffers the program writes. */
    int[] outputs() {
        return this.outputs;
    }

    int lastDraws() {
        return this.lastDraws;
    }

    /** Whether it draws after the deferred passes (Geometry.late). */
    boolean late() {
        return this.geometry.late();
    }

    private void retireFramebuffers() {
        List<Long> fbs = new ArrayList<>(this.framebuffers.values());
        this.framebuffers.clear();
        if (fbs.isEmpty()) return;
        this.deferred.retire(() -> {
            for (long fb : fbs) vkDestroyFramebuffer(VkContext.device(), fb, null);
        }, VkFrames.serial());
    }

    /**
     * Outside any render pass: draws the terrain into {@code targets} (the outputs' images, already in COLOR_ATTACHMENT_OPTIMAL,
     * left there) and {@code depth} (a D32 image, cleared first unless translucent; left readable). {@code values} are the
     * frame's uniforms.
     */
    void draw(VkCommandBuffer cmd, Map<String, double[]> values, VkImage2D[] targets, VkImage2D depth, PackShadow.Samplers samplers) {
        if (depth.width != this.width || depth.height != this.height) {
            retireFramebuffers();
            this.width = depth.width;
            this.height = depth.height;
        }
        Map<String, double[]> v = new HashMap<>(values);
        Matrix4f view = PackUniforms.matrix(values.get("gbufferModelView")), projection = PackUniforms.matrix(values.get("gbufferProjection"));
        if (this.geometry == Geometry.HAND) {
            // The hand is kept in its own view space and drawn with its own projection (PackHand)
            view = new Matrix4f();
            projection = new Matrix4f(PackEntityCapture.handProjection());
        }
        if (this.geometry.lods() && values.get("dhProjection") != null) {
            // Iris's DH programs draw with DH's projection (its near and far planes)
            projection = PackUniforms.matrix(values.get("dhProjection"));
        }
        PackTerrainDraw.cameraMatrices(v, view, projection);
        VkGpuBuffer ubo = this.ubos[Math.floorMod(VkFrames.recordingSlot(), this.ubos.length)];
        PackUniforms.write(ubo.mapped(), 0, this.program.uniforms(), v);

        PackEntityCapture.Frame entities = null;
        if (this.geometry.entities()) {
            entities = this.geometry.sky() ? PackSky.frame(VkFrames.serial()) : PackEntityCapture.frame(VkFrames.serial());
            if (!entities.has(this.geometry.kind())) {
                this.lastDraws = 0;
                return;
            }
        }
        long atlas = PackTerrainDraw.atlasView();
        long[] views = new long[this.samplerNames.length], sampler = new long[this.samplerNames.length];
        for (int i = 0; i < this.samplerNames.length; i++) {
            String name = this.samplerNames[i];
            if (this.storageImages[i] != null) {
                views[i] = this.storageImages[i].image.view();
                sampler[i] = PackVk.STORAGE;
            } else if (entities != null && PackTerrainDraw.isAtlas(name)) {
                // Each batch's own texture, set below
                views[i] = 0;
                sampler[i] = 0;
            } else if (atlas != 0 && PackTerrainDraw.isAtlas(name)) {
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
        long set1 = 0;
        if (entities == null) {
            set1 = VkDescriptorRing.INSTANCE.allocate(this.set1Layout);
            PackVk.writeSamplers(set1, this.samplerBindings, views, sampler);
        }

        // Passes before may still read the depth: wait for them before writing it
        depth.transition(cmd, VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL, VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT, 0,
                VK_PIPELINE_STAGE_EARLY_FRAGMENT_TESTS_BIT | VK_PIPELINE_STAGE_LATE_FRAGMENT_TESTS_BIT,
                VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_READ_BIT | VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT);
        long[] attachments = new long[targets.length + 1];
        StringBuilder key = new StringBuilder();
        for (int i = 0; i < targets.length; i++) {
            attachments[i] = targets[i].view();
            key.append(attachments[i]).append(':');
        }
        key.append(depth.view());
        attachments[targets.length] = depth.view();
        long framebuffer = this.framebuffers.computeIfAbsent(key.toString(), k -> PackVk.framebuffer(this.renderPass, attachments, this.width, this.height));
        float[][] clears = new float[targets.length][];
        java.util.Arrays.fill(clears, new float[4]);
        PackVk.beginClearingPass(cmd, this.renderPass, framebuffer, this.width, this.height, clears);
        PackVk.viewport(cmd, this.width, this.height);
        if (this.set2Layout != 0) {
            try (MemoryStack stack = MemoryStack.stackPush()) {
                vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, this.layout, 2,
                        stack.longs(this.objects.set(this.set2Layout, this.program.buffers())), null);
            }
        }
        this.lastDraws = 0;
        double[] cam = values.get("cameraPosition");
        if (entities != null) {
            this.lastDraws = drawEntities(cmd, entities, set0, views, sampler);
        } else if (this.geometry.lods()) {
            net.vulkanmod.visuals.dh.DhFrameCapture.Frame lods = net.vulkanmod.visuals.dh.DhExtension.INSTANCE.packFrame(VkFrames.serial());
            if (lods != null && cam != null) {
                vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, this.pipeline);
                try (MemoryStack stack = MemoryStack.stackPush()) {
                    vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, this.layout, 0, stack.longs(set0, set1), null);
                }
                this.lastDraws = net.vulkanmod.visuals.dh.DhExtension.INSTANCE.drawForPack(cmd, lods, this.geometry == Geometry.DH_TERRAIN,
                        this.layout, PackVk.rasterStages(), cam[0], cam[1], cam[2]);
            }
        } else if (atlas != 0 && cam != null) {
            vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, this.pipeline);
            try (MemoryStack stack = MemoryStack.stackPush()) {
                vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, this.layout, 0, stack.longs(set0, set1), null);
            }
            FrustumIntersection frustum = new FrustumIntersection(new Matrix4f(projection).mul(view));
            double reach = Minecraft.getInstance().options.getEffectiveRenderDistance() * 16.0 + 16;
            PackTerrainDraw.SectionTest inView = (x, y, z) -> frustum.testAab(x, y, z, x + 16, y + 16, z + 16);
            this.lastDraws = this.translucent ? PackTerrainDraw.drawTranslucent(cmd, this.layout, inView, cam[0], cam[1], cam[2], reach)
                    : PackTerrainDraw.draw(cmd, this.layout, inView, cam[0], cam[1], cam[2], reach);
        }
        vkCmdEndRenderPass(cmd);
        // What the program stored before later passes read it
        for (PackStorage.Image image : this.storageImages) {
            if (image != null) {
                PackStorage.barrier(cmd);
                break;
            }
        }
        depth.assumeLayout(VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL);
        depth.transition(cmd, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL, VK_PIPELINE_STAGE_LATE_FRAGMENT_TESTS_BIT,
                VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT, VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT, VK_ACCESS_SHADER_READ_BIT);
        for (VkImage2D t : targets) t.assumeLayout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
    }

    /** Inside the render pass: the batches of this pass's kind, each with its texture and the pipeline of its blending; returns how many. */
    private int drawEntities(VkCommandBuffer cmd, PackEntityCapture.Frame frame, long set0, long[] views, long[] samplers) {
        return PackEntityDraw.draw(cmd, frame, this.vertexBuffers, 1 << this.geometry.kind(), this.blendPipelines, this.layout, set0, this.set1Layout,
                this.samplerBindings, views, samplers);
    }

    /** Frees everything once no submitted frame can still use it. */
    void free() {
        retireFramebuffers();
        VkGpuBuffer[] ubos = this.ubos;
        PackEntityDraw.Buffers vertexBuffers = this.vertexBuffers;
        long[] blendPipelines = this.blendPipelines.clone();
        long set2 = this.set2Layout;
        long renderPass = this.renderPass, set0 = this.set0Layout, set1 = this.set1Layout, layout = this.layout,
                pipeline = this.pipeline, vert = this.vert, frag = this.frag, geom = this.geom, sampler = this.atlasSampler;
        this.deferred.retire(() -> {
            var device = VkContext.device();
            if (pipeline != 0) vkDestroyPipeline(device, pipeline, null);
            for (long p : blendPipelines) if (p != 0) vkDestroyPipeline(device, p, null);
            if (vertexBuffers != null) vertexBuffers.free();
            if (layout != 0) vkDestroyPipelineLayout(device, layout, null);
            if (set0 != 0) vkDestroyDescriptorSetLayout(device, set0, null);
            if (set1 != 0) vkDestroyDescriptorSetLayout(device, set1, null);
            if (set2 != 0) vkDestroyDescriptorSetLayout(device, set2, null);
            if (renderPass != 0) vkDestroyRenderPass(device, renderPass, null);
            if (vert != 0) vkDestroyShaderModule(device, vert, null);
            if (frag != 0) vkDestroyShaderModule(device, frag, null);
            if (geom != 0) vkDestroyShaderModule(device, geom, null);
            if (ubos != null) for (VkGpuBuffer b : ubos) if (b != null) b.free();
            VkSamplers.free(sampler);
        }, VkFrames.serial());
    }
}
