package net.vulkanmod.visuals.shaderpack;

import net.vulkanmod.visuals.vk.VkContext;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.nio.ByteBuffer;
import java.nio.LongBuffer;

import static org.lwjgl.vulkan.VK10.*;

/** The Vulkan objects the pack passes are made of: render passes, framebuffers, layouts and full-screen pipelines. */
final class PackVk {
    private PackVk() {
    }

    static void check(int result, String what) {
        if (result != VK_SUCCESS) throw new IllegalStateException(what + " failed: " + result);
    }

    /** One subpass writing these colour formats, loaded and stored, kept in COLOR_ATTACHMENT_OPTIMAL before and after. */
    static long renderPass(int[] formats) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkAttachmentDescription.Buffer attachments = VkAttachmentDescription.calloc(formats.length, stack);
            VkAttachmentReference.Buffer refs = VkAttachmentReference.calloc(formats.length, stack);
            for (int i = 0; i < formats.length; i++) {
                attachments.get(i).format(formats[i]).samples(VK_SAMPLE_COUNT_1_BIT).loadOp(VK_ATTACHMENT_LOAD_OP_LOAD)
                        .storeOp(VK_ATTACHMENT_STORE_OP_STORE).stencilLoadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                        .stencilStoreOp(VK_ATTACHMENT_STORE_OP_DONT_CARE).initialLayout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL)
                        .finalLayout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
                refs.get(i).attachment(i).layout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
            }
            VkSubpassDescription.Buffer subpass = VkSubpassDescription.calloc(1, stack).pipelineBindPoint(VK_PIPELINE_BIND_POINT_GRAPHICS)
                    .colorAttachmentCount(formats.length).pColorAttachments(refs);
            LongBuffer p = stack.mallocLong(1);
            check(vkCreateRenderPass(VkContext.device(), VkRenderPassCreateInfo.calloc(stack).sType$Default().pAttachments(attachments)
                    .pSubpasses(subpass), null, p), "pack render pass");
            return p.get(0);
        }
    }

    static long framebuffer(long renderPass, long[] views, int width, int height) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            LongBuffer p = stack.mallocLong(1);
            check(vkCreateFramebuffer(VkContext.device(), VkFramebufferCreateInfo.calloc(stack).sType$Default().renderPass(renderPass)
                    .pAttachments(stack.longs(views)).width(width).height(height).layers(1), null, p), "pack framebuffer");
            return p.get(0);
        }
    }

    /**
     * The stages a pack's sets and push constants are visible to: vertex, fragment and, where the device has them, geometry (a
     * pack's geometry stage reads the same uniforms, samplers and push constant; pushes name these same stages, as Vulkan asks).
     */
    static int rasterStages() {
        return VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT
                | (net.vulkanmod.visuals.vk.VkFeatures.geometryShader() ? VK_SHADER_STAGE_GEOMETRY_BIT : 0);
    }

    /** A descriptor set layout of these bindings and types, visible to the raster stages. */
    static long setLayout(int[] bindings, int[] types) {
        return setLayout(bindings, types, rasterStages());
    }

    /** As above, visible to these stages. */
    static long setLayout(int[] bindings, int[] types, int stages) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkDescriptorSetLayoutBinding.Buffer b = VkDescriptorSetLayoutBinding.calloc(Math.max(1, bindings.length), stack);
            for (int i = 0; i < bindings.length; i++) {
                b.get(i).binding(bindings[i]).descriptorType(types[i]).descriptorCount(1)
                        .stageFlags(stages);
            }
            VkDescriptorSetLayoutCreateInfo info = VkDescriptorSetLayoutCreateInfo.calloc(stack).sType$Default();
            if (bindings.length > 0) info.pBindings(b.limit(bindings.length));
            LongBuffer p = stack.mallocLong(1);
            check(vkCreateDescriptorSetLayout(VkContext.device(), info, null, p), "pack set layout");
            return p.get(0);
        }
    }

    static long pipelineLayout(long... setLayouts) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            LongBuffer p = stack.mallocLong(1);
            check(vkCreatePipelineLayout(VkContext.device(), VkPipelineLayoutCreateInfo.calloc(stack).sType$Default()
                    .pSetLayouts(stack.longs(setLayouts)), null, p), "pack pipeline layout");
            return p.get(0);
        }
    }

    /** A pipeline layout of these sets and one push constant range of pushBytes, visible to the raster stages. */
    static long pipelineLayout(int pushBytes, long... setLayouts) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkPushConstantRange.Buffer push = VkPushConstantRange.calloc(1, stack)
                    .stageFlags(rasterStages()).offset(0).size(pushBytes);
            LongBuffer p = stack.mallocLong(1);
            check(vkCreatePipelineLayout(VkContext.device(), VkPipelineLayoutCreateInfo.calloc(stack).sType$Default()
                    .pSetLayouts(stack.longs(setLayouts)).pPushConstantRanges(push), null, p), "pack pipeline layout");
            return p.get(0);
        }
    }

    /**
     * A render pass of these colour formats and a depth format, all stored, each kept in its attachment layout before and after
     * (the caller moves them there and back). The depth is cleared; the colours too when clearColours, else loaded.
     */
    static long clearingRenderPass(int[] colourFormats, int depthFormat, boolean clearColours) {
        return clearingRenderPass(colourFormats, depthFormat, clearColours, true);
    }

    /** As above; the depth is cleared when clearDepth, else loaded. */
    static long clearingRenderPass(int[] colourFormats, int depthFormat, boolean clearColours, boolean clearDepth) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            int n = colourFormats.length;
            VkAttachmentDescription.Buffer attachments = VkAttachmentDescription.calloc(n + 1, stack);
            VkAttachmentReference.Buffer refs = VkAttachmentReference.calloc(Math.max(n, 1), stack);
            for (int i = 0; i < n; i++) {
                attachments.get(i).format(colourFormats[i]).samples(VK_SAMPLE_COUNT_1_BIT)
                        .loadOp(clearColours ? VK_ATTACHMENT_LOAD_OP_CLEAR : VK_ATTACHMENT_LOAD_OP_LOAD)
                        .storeOp(VK_ATTACHMENT_STORE_OP_STORE).stencilLoadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                        .stencilStoreOp(VK_ATTACHMENT_STORE_OP_DONT_CARE).initialLayout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL)
                        .finalLayout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
                refs.get(i).attachment(i).layout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
            }
            attachments.get(n).format(depthFormat).samples(VK_SAMPLE_COUNT_1_BIT)
                    .loadOp(clearDepth ? VK_ATTACHMENT_LOAD_OP_CLEAR : VK_ATTACHMENT_LOAD_OP_LOAD)
                    .storeOp(VK_ATTACHMENT_STORE_OP_STORE).stencilLoadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                    .stencilStoreOp(VK_ATTACHMENT_STORE_OP_DONT_CARE).initialLayout(VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL)
                    .finalLayout(VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL);
            VkAttachmentReference depthRef = VkAttachmentReference.calloc(stack).attachment(n).layout(VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL);
            VkSubpassDescription.Buffer subpass = VkSubpassDescription.calloc(1, stack).pipelineBindPoint(VK_PIPELINE_BIND_POINT_GRAPHICS)
                    .colorAttachmentCount(n).pDepthStencilAttachment(depthRef);
            if (n > 0) subpass.pColorAttachments(refs.limit(n));
            LongBuffer p = stack.mallocLong(1);
            check(vkCreateRenderPass(VkContext.device(), VkRenderPassCreateInfo.calloc(stack).sType$Default().pAttachments(attachments)
                    .pSubpasses(subpass), null, p), "pack shadow render pass");
            return p.get(0);
        }
    }

    /**
     * A pipeline drawing VulkanMod's compressed terrain (20 bytes: short4 position, ubyte4 colour, ushort2 uv0, short2 flags at
     * locations 0 to 3) as indexed triangles, depth tested and written, each colour attachment blending by its {src, dst, srcAlpha, dstAlpha} VkBlendFactors (null: no blending);
     * {@link #blendFactors} reads them from a pack's blend setting. With cullBack the faces turned away from the camera are not
     * drawn, as vanilla's terrain: GL's counter-clockwise front is clockwise here, the pack's passes keeping GL's rows under an
     * unflipped viewport (VulkanMod flips its viewport and keeps counter-clockwise).
     */
    static long terrainPipeline(long renderPass, long layout, long vert, long frag, int attachments, int[][] blends, boolean cullBack) {
        return geometryPipeline(renderPass, layout, vert, frag, attachments, blends, cullBack, TERRAIN_INPUT, true);
    }

    /** VulkanMod's compressed terrain vertex. */
    static final VertexInput TERRAIN_INPUT = new VertexInput(20, new int[]{0, 1, 2, 3},
            new int[]{VK_FORMAT_R16G16B16A16_SINT, VK_FORMAT_R8G8B8A8_UNORM, VK_FORMAT_R16G16_UINT, VK_FORMAT_R16G16_SINT}, new int[]{0, 8, 12, 16});
    /** Distant Horizons' LOD vertex (DhVertexFormat): u16 x, y, z, meta; u8 r, g, b, a; u8 material, normal. */
    static final VertexInput DH_INPUT = new VertexInput(16, new int[]{0, 1, 2},
            new int[]{VK_FORMAT_R16G16B16A16_UINT, VK_FORMAT_R8G8B8A8_UNORM, VK_FORMAT_R8G8_UINT}, new int[]{0, 8, 12});
    /** Vanilla's entity vertex (PackEntityCapture): float3 position, ubyte4 colour, float2 uv0, short2 overlay, short2 light, byte3 normal. */
    static final VertexInput ENTITY_INPUT = new VertexInput(36, new int[]{0, 1, 2, 3, 4, 5},
            new int[]{VK_FORMAT_R32G32B32_SFLOAT, VK_FORMAT_R8G8B8A8_UNORM, VK_FORMAT_R32G32_SFLOAT, VK_FORMAT_R16G16_SINT, VK_FORMAT_R16G16_SINT,
                    VK_FORMAT_R8G8B8A8_SNORM}, new int[]{0, 12, 16, 24, 28, 32});

    /**
     * 2026-12-10: a geometryPipeline blends entry that leaves its attachment as it is (write mask 0), for a program that writes fewer
     * buffers than the pass holds (Iris gives dh_shadow its own draw buffers in the shadow framebuffer).
     */
    static final int[] KEEP = new int[0];

    /** As terrainPipeline, for vertices of this input, the depth written or only tested. */
    static long geometryPipeline(long renderPass, long layout, long vert, long frag, int attachments, int[][] blends, boolean cullBack,
                                 VertexInput input, boolean writeDepth) {
        return geometryPipeline(renderPass, layout, vert, 0, frag, attachments, blends, cullBack, input, writeDepth);
    }

    /** As above, with the pack's geometry stage between the vertex and fragment ones (geom 0: none). */
    static long geometryPipeline(long renderPass, long layout, long vert, long geom, long frag, int attachments, int[][] blends,
                                 boolean cullBack, VertexInput input, boolean writeDepth) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkPipelineShaderStageCreateInfo.Buffer stages = VkPipelineShaderStageCreateInfo.calloc(geom != 0 ? 3 : 2, stack);
            stages.get(0).sType$Default().stage(VK_SHADER_STAGE_VERTEX_BIT).module(vert).pName(stack.UTF8("main"));
            stages.get(1).sType$Default().stage(VK_SHADER_STAGE_FRAGMENT_BIT).module(frag).pName(stack.UTF8("main"));
            if (geom != 0) stages.get(2).sType$Default().stage(VK_SHADER_STAGE_GEOMETRY_BIT).module(geom).pName(stack.UTF8("main"));
            int n = input.locations().length;
            VkVertexInputAttributeDescription.Buffer a = VkVertexInputAttributeDescription.calloc(n, stack);
            for (int i = 0; i < n; i++) a.get(i).location(input.locations()[i]).binding(0).format(input.formats()[i]).offset(input.offsets()[i]);
            VkPipelineVertexInputStateCreateInfo vertexInput = VkPipelineVertexInputStateCreateInfo.calloc(stack).sType$Default()
                    .pVertexBindingDescriptions(VkVertexInputBindingDescription.calloc(1, stack).binding(0).stride(input.stride())
                            .inputRate(VK_VERTEX_INPUT_RATE_VERTEX))
                    .pVertexAttributeDescriptions(a);
            VkPipelineInputAssemblyStateCreateInfo assembly = VkPipelineInputAssemblyStateCreateInfo.calloc(stack).sType$Default()
                    .topology(VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST);
            VkPipelineViewportStateCreateInfo viewport = VkPipelineViewportStateCreateInfo.calloc(stack).sType$Default().viewportCount(1).scissorCount(1);
            VkPipelineRasterizationStateCreateInfo raster = VkPipelineRasterizationStateCreateInfo.calloc(stack).sType$Default()
                    .polygonMode(VK_POLYGON_MODE_FILL).cullMode(cullBack ? VK_CULL_MODE_BACK_BIT : VK_CULL_MODE_NONE)
                    .frontFace(VK_FRONT_FACE_CLOCKWISE).lineWidth(1.0f);
            VkPipelineMultisampleStateCreateInfo multisample = VkPipelineMultisampleStateCreateInfo.calloc(stack).sType$Default()
                    .rasterizationSamples(VK_SAMPLE_COUNT_1_BIT);
            VkPipelineDepthStencilStateCreateInfo depth = VkPipelineDepthStencilStateCreateInfo.calloc(stack).sType$Default()
                    .depthTestEnable(true).depthWriteEnable(writeDepth).depthCompareOp(VK_COMPARE_OP_LESS_OR_EQUAL);
            VkPipelineColorBlendAttachmentState.Buffer blendAttachments = VkPipelineColorBlendAttachmentState.calloc(Math.max(attachments, 1), stack);
            for (int i = 0; i < attachments; i++) {
                int[] b = blends[i];
                if (b == KEEP) {
                    blendAttachments.get(i).blendEnable(false).colorWriteMask(0);
                    continue;
                }
                blendAttachments.get(i).blendEnable(b != null).colorWriteMask(VK_COLOR_COMPONENT_R_BIT | VK_COLOR_COMPONENT_G_BIT
                        | VK_COLOR_COMPONENT_B_BIT | VK_COLOR_COMPONENT_A_BIT);
                if (b != null) {
                    blendAttachments.get(i).srcColorBlendFactor(b[0]).dstColorBlendFactor(b[1]).colorBlendOp(VK_BLEND_OP_ADD)
                            .srcAlphaBlendFactor(b[2]).dstAlphaBlendFactor(b[3]).alphaBlendOp(VK_BLEND_OP_ADD);
                }
            }
            VkPipelineColorBlendStateCreateInfo blend = VkPipelineColorBlendStateCreateInfo.calloc(stack).sType$Default().logicOpEnable(false);
            if (attachments > 0) blend.pAttachments(blendAttachments.limit(attachments));
            VkPipelineDynamicStateCreateInfo dynamic = VkPipelineDynamicStateCreateInfo.calloc(stack).sType$Default()
                    .pDynamicStates(stack.ints(VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR));
            VkGraphicsPipelineCreateInfo.Buffer info = VkGraphicsPipelineCreateInfo.calloc(1, stack);
            info.get(0).sType$Default().pStages(stages).pVertexInputState(vertexInput).pInputAssemblyState(assembly).pViewportState(viewport)
                    .pRasterizationState(raster).pMultisampleState(multisample).pDepthStencilState(depth).pColorBlendState(blend)
                    .pDynamicState(dynamic).layout(layout).renderPass(renderPass).subpass(0);
            LongBuffer p = stack.mallocLong(1);
            check(vkCreateGraphicsPipelines(VkContext.device(), VK_NULL_HANDLE, info, null, p), "pack geometry pipeline");
            return p.get(0);
        }
    }

    /**
     * A blend setting of shaders.properties (spec 6.3: "off", or four GL factor names: source and destination colour, then
     * alpha) as VkBlendFactors, or null for off or a setting this cannot read.
     */
    static int[] blendFactors(String setting) {
        if (setting == null) return null;
        String[] parts = setting.trim().split("\\s+");
        if (parts.length != 4) return null;
        int[] out = new int[4];
        for (int i = 0; i < 4; i++) {
            out[i] = switch (parts[i].toUpperCase(java.util.Locale.ROOT)) {
                case "ZERO" -> VK_BLEND_FACTOR_ZERO;
                case "ONE" -> VK_BLEND_FACTOR_ONE;
                case "SRC_COLOR" -> VK_BLEND_FACTOR_SRC_COLOR;
                case "ONE_MINUS_SRC_COLOR" -> VK_BLEND_FACTOR_ONE_MINUS_SRC_COLOR;
                case "DST_COLOR" -> VK_BLEND_FACTOR_DST_COLOR;
                case "ONE_MINUS_DST_COLOR" -> VK_BLEND_FACTOR_ONE_MINUS_DST_COLOR;
                case "SRC_ALPHA" -> VK_BLEND_FACTOR_SRC_ALPHA;
                case "ONE_MINUS_SRC_ALPHA" -> VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA;
                case "DST_ALPHA" -> VK_BLEND_FACTOR_DST_ALPHA;
                case "ONE_MINUS_DST_ALPHA" -> VK_BLEND_FACTOR_ONE_MINUS_DST_ALPHA;
                case "SRC_ALPHA_SATURATE" -> VK_BLEND_FACTOR_SRC_ALPHA_SATURATE;
                default -> -1;
            };
            if (out[i] < 0) return null;
        }
        return out;
    }

    static long shaderModule(ByteBuffer spirv) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            LongBuffer p = stack.mallocLong(1);
            check(vkCreateShaderModule(VkContext.device(), VkShaderModuleCreateInfo.calloc(stack).sType$Default().pCode(spirv), null, p),
                    "pack shader module");
            return p.get(0);
        }
    }

    /** Vertex input: one binding of {@code stride} bytes, these locations, formats and offsets (none: no vertex buffer). */
    record VertexInput(int stride, int[] locations, int[] formats, int[] offsets) {
    }

    /**
     * A triangle-strip pipeline with no depth, no culling, no blending, dynamic viewport and scissor, for {@code attachments}
     * colour attachments of {@code renderPass} subpass 0.
     */
    static long pipeline(long renderPass, long layout, long vert, long frag, int attachments, VertexInput input) {
        return pipeline(renderPass, layout, vert, frag, attachments, input, false);
    }

    /** As above; with blendFirst the first attachment blends by the output's alpha (source over). */
    static long pipeline(long renderPass, long layout, long vert, long frag, int attachments, VertexInput input, boolean blendFirst) {
        return pipeline(renderPass, layout, vert, frag, attachments, input, blendFirst, false);
    }

    /** As above; with writeDepth the fragment's depth is written to the pass's depth attachment, untested. */
    static long pipeline(long renderPass, long layout, long vert, long frag, int attachments, VertexInput input, boolean blendFirst, boolean writeDepth) {
        return pipeline(renderPass, layout, vert, frag, attachments, input, blendFirst, writeDepth, false);
    }

    /** As above; with keepFirst nothing is written to the first attachment (an integer buffer, which cannot blend). */
    static long pipeline(long renderPass, long layout, long vert, long frag, int attachments, VertexInput input, boolean blendFirst,
                         boolean writeDepth, boolean keepFirst) {
        return pipeline(renderPass, layout, vert, frag, attachments, input, blendFirst, writeDepth, keepFirst, null);
    }

    /** A pack program's pipeline: each colour attachment blending by its {src, dst, srcAlpha, dstAlpha} VkBlendFactors (null: none). */
    static long pipeline(long renderPass, long layout, long vert, long frag, int attachments, VertexInput input, int[][] blends) {
        return pipeline(renderPass, layout, vert, frag, attachments, input, false, false, false, blends);
    }

    private static long pipeline(long renderPass, long layout, long vert, long frag, int attachments, VertexInput input, boolean blendFirst,
                                 boolean writeDepth, boolean keepFirst, int[][] blends) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkPipelineShaderStageCreateInfo.Buffer stages = VkPipelineShaderStageCreateInfo.calloc(2, stack);
            stages.get(0).sType$Default().stage(VK_SHADER_STAGE_VERTEX_BIT).module(vert).pName(stack.UTF8("main"));
            stages.get(1).sType$Default().stage(VK_SHADER_STAGE_FRAGMENT_BIT).module(frag).pName(stack.UTF8("main"));
            VkPipelineVertexInputStateCreateInfo vertexInput = VkPipelineVertexInputStateCreateInfo.calloc(stack).sType$Default();
            if (input != null && input.locations.length > 0) {
                vertexInput.pVertexBindingDescriptions(VkVertexInputBindingDescription.calloc(1, stack).binding(0).stride(input.stride)
                        .inputRate(VK_VERTEX_INPUT_RATE_VERTEX));
                VkVertexInputAttributeDescription.Buffer a = VkVertexInputAttributeDescription.calloc(input.locations.length, stack);
                for (int i = 0; i < input.locations.length; i++) {
                    a.get(i).location(input.locations[i]).binding(0).format(input.formats[i]).offset(input.offsets[i]);
                }
                vertexInput.pVertexAttributeDescriptions(a);
            }
            VkPipelineInputAssemblyStateCreateInfo assembly = VkPipelineInputAssemblyStateCreateInfo.calloc(stack).sType$Default()
                    .topology(VK_PRIMITIVE_TOPOLOGY_TRIANGLE_STRIP);
            VkPipelineViewportStateCreateInfo viewport = VkPipelineViewportStateCreateInfo.calloc(stack).sType$Default().viewportCount(1).scissorCount(1);
            VkPipelineRasterizationStateCreateInfo raster = VkPipelineRasterizationStateCreateInfo.calloc(stack).sType$Default()
                    .polygonMode(VK_POLYGON_MODE_FILL).cullMode(VK_CULL_MODE_NONE).frontFace(VK_FRONT_FACE_COUNTER_CLOCKWISE).lineWidth(1.0f);
            VkPipelineMultisampleStateCreateInfo multisample = VkPipelineMultisampleStateCreateInfo.calloc(stack).sType$Default()
                    .rasterizationSamples(VK_SAMPLE_COUNT_1_BIT);
            VkPipelineDepthStencilStateCreateInfo depth = VkPipelineDepthStencilStateCreateInfo.calloc(stack).sType$Default()
                    .depthTestEnable(writeDepth).depthWriteEnable(writeDepth).depthCompareOp(VK_COMPARE_OP_ALWAYS);
            VkPipelineColorBlendAttachmentState.Buffer blendAttachments = VkPipelineColorBlendAttachmentState.calloc(Math.max(attachments, 1), stack);
            for (int i = 0; i < attachments; i++) {
                int[] b = blends != null ? blends[i] : null;
                blendAttachments.get(i).blendEnable(b != null).colorWriteMask(VK_COLOR_COMPONENT_R_BIT | VK_COLOR_COMPONENT_G_BIT
                        | VK_COLOR_COMPONENT_B_BIT | VK_COLOR_COMPONENT_A_BIT);
                if (b != null) {
                    blendAttachments.get(i).srcColorBlendFactor(b[0]).dstColorBlendFactor(b[1]).colorBlendOp(VK_BLEND_OP_ADD)
                            .srcAlphaBlendFactor(b[2]).dstAlphaBlendFactor(b[3]).alphaBlendOp(VK_BLEND_OP_ADD);
                }
            }
            if (blendFirst && attachments > 0) {
                blendAttachments.get(0).blendEnable(true).srcColorBlendFactor(VK_BLEND_FACTOR_SRC_ALPHA).dstColorBlendFactor(VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA)
                        .colorBlendOp(VK_BLEND_OP_ADD).srcAlphaBlendFactor(VK_BLEND_FACTOR_ZERO).dstAlphaBlendFactor(VK_BLEND_FACTOR_ONE)
                        .alphaBlendOp(VK_BLEND_OP_ADD).colorWriteMask(VK_COLOR_COMPONENT_R_BIT | VK_COLOR_COMPONENT_G_BIT | VK_COLOR_COMPONENT_B_BIT);
            }
            if (keepFirst && attachments > 0) blendAttachments.get(0).blendEnable(false).colorWriteMask(0);
            VkPipelineColorBlendStateCreateInfo blend = VkPipelineColorBlendStateCreateInfo.calloc(stack).sType$Default().logicOpEnable(false);
            if (attachments > 0) blend.pAttachments(blendAttachments.limit(attachments));
            VkPipelineDynamicStateCreateInfo dynamic = VkPipelineDynamicStateCreateInfo.calloc(stack).sType$Default()
                    .pDynamicStates(stack.ints(VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR));
            VkGraphicsPipelineCreateInfo.Buffer info = VkGraphicsPipelineCreateInfo.calloc(1, stack);
            info.get(0).sType$Default().pStages(stages).pVertexInputState(vertexInput).pInputAssemblyState(assembly).pViewportState(viewport)
                    .pRasterizationState(raster).pMultisampleState(multisample).pDepthStencilState(depth).pColorBlendState(blend)
                    .pDynamicState(dynamic).layout(layout).renderPass(renderPass).subpass(0);
            LongBuffer p = stack.mallocLong(1);
            check(vkCreateGraphicsPipelines(VkContext.device(), VK_NULL_HANDLE, info, null, p), "pack pipeline");
            return p.get(0);
        }
    }

    /** A positive full-size viewport and scissor: images keep GL's rows (see PackGlslTranslator). */
    static void viewport(VkCommandBuffer cmd, int width, int height) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            vkCmdSetViewport(cmd, 0, VkViewport.calloc(1, stack).x(0).y(0).width(width).height(height).minDepth(0).maxDepth(1));
            VkRect2D.Buffer scissor = VkRect2D.calloc(1, stack);
            scissor.get(0).offset().set(0, 0);
            scissor.get(0).extent().set(width, height);
            vkCmdSetScissor(cmd, 0, scissor);
        }
    }

    /** Begins a render pass whose attachments are cleared: colours to these values, then the depth to 1. */
    static void beginClearingPass(VkCommandBuffer cmd, long renderPass, long framebuffer, int width, int height, float[][] colours) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkClearValue.Buffer clear = VkClearValue.calloc(colours.length + 1, stack);
            for (int i = 0; i < colours.length; i++) for (int c = 0; c < 4; c++) clear.get(i).color().float32(c, colours[i][c]);
            clear.get(colours.length).depthStencil().set(1.0f, 0);
            VkRenderPassBeginInfo info = VkRenderPassBeginInfo.calloc(stack).sType$Default().renderPass(renderPass).framebuffer(framebuffer)
                    .pClearValues(clear);
            info.renderArea().offset().set(0, 0);
            info.renderArea().extent().set(width, height);
            vkCmdBeginRenderPass(cmd, info, VK_SUBPASS_CONTENTS_INLINE);
        }
    }

    static void beginPass(VkCommandBuffer cmd, long renderPass, long framebuffer, int width, int height) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkRenderPassBeginInfo info = VkRenderPassBeginInfo.calloc(stack).sType$Default().renderPass(renderPass).framebuffer(framebuffer);
            info.renderArea().offset().set(0, 0);
            info.renderArea().extent().set(width, height);
            vkCmdBeginRenderPass(cmd, info, VK_SUBPASS_CONTENTS_INLINE);
        }
    }

    /** A sampler for sampler2DShadow: linear, clamped, comparing with LESS_OR_EQUAL as GL's default compare mode does. */
    static long shadowSampler() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkSamplerCreateInfo info = VkSamplerCreateInfo.calloc(stack).sType$Default().magFilter(VK_FILTER_LINEAR).minFilter(VK_FILTER_LINEAR)
                    .mipmapMode(VK_SAMPLER_MIPMAP_MODE_NEAREST).addressModeU(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                    .addressModeV(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE).addressModeW(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                    .compareEnable(true).compareOp(VK_COMPARE_OP_LESS_OR_EQUAL).minLod(0).maxLod(VK_LOD_CLAMP_NONE)
                    .borderColor(VK_BORDER_COLOR_FLOAT_OPAQUE_WHITE);
            LongBuffer p = stack.mallocLong(1);
            check(vkCreateSampler(VkContext.device(), info, null, p), "pack shadow sampler");
            return p.get(0);
        }
    }

    /** Writes a uniform buffer range and combined image samplers into a freshly allocated set. */
    static void writeUniform(long set, int binding, long buffer, long offset, long range) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkDescriptorBufferInfo.Buffer info = VkDescriptorBufferInfo.calloc(1, stack).buffer(buffer).offset(offset).range(range);
            VkWriteDescriptorSet.Buffer w = VkWriteDescriptorSet.calloc(1, stack).sType$Default().dstSet(set).dstBinding(binding)
                    .descriptorType(VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER).descriptorCount(1).pBufferInfo(info);
            vkUpdateDescriptorSets(VkContext.device(), w, null);
        }
    }

    /** Combined image samplers and storage images (types) into a set, each image in its layout. */
    static void writeDescriptors(long set, int[] bindings, int[] types, long[] views, long[] samplers, int[] layouts) {
        if (bindings.length == 0) return;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkWriteDescriptorSet.Buffer w = VkWriteDescriptorSet.calloc(bindings.length, stack);
            for (int i = 0; i < bindings.length; i++) {
                VkDescriptorImageInfo.Buffer image = VkDescriptorImageInfo.calloc(1, stack).imageView(views[i]).imageLayout(layouts[i]);
                if (types[i] == VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER) image.sampler(samplers[i]);
                w.get(i).sType$Default().dstSet(set).dstBinding(bindings[i]).descriptorType(types[i]).descriptorCount(1).pImageInfo(image);
            }
            vkUpdateDescriptorSets(VkContext.device(), w, null);
        }
    }

    /** A compute pipeline of this layout and module. */
    static long computePipeline(long layout, long module) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkComputePipelineCreateInfo.Buffer info = VkComputePipelineCreateInfo.calloc(1, stack);
            info.get(0).sType$Default().layout(layout).stage(VkPipelineShaderStageCreateInfo.calloc(stack).sType$Default()
                    .stage(VK_SHADER_STAGE_COMPUTE_BIT).module(module).pName(stack.UTF8("main")));
            LongBuffer p = stack.mallocLong(1);
            check(vkCreateComputePipelines(VkContext.device(), VK_NULL_HANDLE, info, null, p), "pack compute pipeline");
            return p.get(0);
        }
    }

    /** Whether images of this format can be storage images (written by a compute program). */
    static boolean storable(int format) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkFormatProperties props = VkFormatProperties.calloc(stack);
            vkGetPhysicalDeviceFormatProperties(net.vulkanmod.vulkan.device.DeviceManager.physicalDevice, format, props);
            return (props.optimalTilingFeatures() & VK_FORMAT_FEATURE_STORAGE_IMAGE_BIT) != 0;
        }
    }

    /** Sampled views of images kept in the GENERAL layout (PackStorage's custom images): their descriptors say GENERAL. */
    static final java.util.Set<Long> GENERAL_VIEWS = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** In writeSamplers' samplers: the view is a storage image (an image.NAME a program writes), in the GENERAL layout. */
    static final long STORAGE = -1L;

    static void writeSamplers(long set, int[] bindings, long[] views, long[] samplers) {
        if (bindings.length == 0) return;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkWriteDescriptorSet.Buffer w = VkWriteDescriptorSet.calloc(bindings.length, stack);
            for (int i = 0; i < bindings.length; i++) {
                boolean storage = samplers[i] == STORAGE;
                VkDescriptorImageInfo.Buffer image = VkDescriptorImageInfo.calloc(1, stack).sampler(storage ? 0 : samplers[i]).imageView(views[i])
                        .imageLayout(storage || GENERAL_VIEWS.contains(views[i]) ? VK_IMAGE_LAYOUT_GENERAL : VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
                w.get(i).sType$Default().dstSet(set).dstBinding(bindings[i])
                        .descriptorType(storage ? VK_DESCRIPTOR_TYPE_STORAGE_IMAGE : VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)
                        .descriptorCount(1).pImageInfo(image);
            }
            vkUpdateDescriptorSets(VkContext.device(), w, null);
        }
    }

    /** The VkFormat of a pack buffer format name (spec 6.7); RGB formats become their RGBA forms, which can be attachments. */
    static int format(String name) {
        if (name == null) return VK_FORMAT_R8G8B8A8_UNORM;
        return switch (name.toUpperCase(java.util.Locale.ROOT)) {
            case "R8" -> VK_FORMAT_R8_UNORM;
            case "RG8" -> VK_FORMAT_R8G8_UNORM;
            case "RGB8", "RGBA8", "RGB" , "RGBA" -> VK_FORMAT_R8G8B8A8_UNORM;
            case "R8_SNORM" -> VK_FORMAT_R8_SNORM;
            case "RG8_SNORM" -> VK_FORMAT_R8G8_SNORM;
            case "RGB8_SNORM", "RGBA8_SNORM" -> VK_FORMAT_R8G8B8A8_SNORM;
            case "R16" -> VK_FORMAT_R16_UNORM;
            case "RG16" -> VK_FORMAT_R16G16_UNORM;
            case "RGB16", "RGBA16" -> VK_FORMAT_R16G16B16A16_UNORM;
            case "R16_SNORM" -> VK_FORMAT_R16_SNORM;
            case "RG16_SNORM" -> VK_FORMAT_R16G16_SNORM;
            case "RGB16_SNORM", "RGBA16_SNORM" -> VK_FORMAT_R16G16B16A16_SNORM;
            case "R16F" -> VK_FORMAT_R16_SFLOAT;
            case "RG16F" -> VK_FORMAT_R16G16_SFLOAT;
            case "RGB16F", "RGBA16F" -> VK_FORMAT_R16G16B16A16_SFLOAT;
            case "R32F" -> VK_FORMAT_R32_SFLOAT;
            case "RG32F" -> VK_FORMAT_R32G32_SFLOAT;
            case "RGB32F", "RGBA32F" -> VK_FORMAT_R32G32B32A32_SFLOAT;
            case "R11F_G11F_B10F" -> VK_FORMAT_B10G11R11_UFLOAT_PACK32;
            case "RGB10_A2", "RGB5_A1", "RGBA2", "R3_G3_B2", "RGB4", "RGB5", "RGB10", "RGB12", "RGBA4", "RGBA12" -> VK_FORMAT_A2B10G10R10_UNORM_PACK32;
            case "RGB9_E5" -> VK_FORMAT_R16G16B16A16_SFLOAT;
            case "R8I" -> VK_FORMAT_R8_SINT;
            case "R8UI" -> VK_FORMAT_R8_UINT;
            case "R16I" -> VK_FORMAT_R16_SINT;
            case "R16UI" -> VK_FORMAT_R16_UINT;
            case "R32I" -> VK_FORMAT_R32_SINT;
            case "R32UI" -> VK_FORMAT_R32_UINT;
            case "RG8I" -> VK_FORMAT_R8G8_SINT;
            case "RG8UI" -> VK_FORMAT_R8G8_UINT;
            case "RG16I" -> VK_FORMAT_R16G16_SINT;
            case "RG16UI" -> VK_FORMAT_R16G16_UINT;
            case "RG32I" -> VK_FORMAT_R32G32_SINT;
            case "RG32UI" -> VK_FORMAT_R32G32_UINT;
            case "RGBA8I", "RGB8I" -> VK_FORMAT_R8G8B8A8_SINT;
            case "RGBA8UI", "RGB8UI" -> VK_FORMAT_R8G8B8A8_UINT;
            case "RGBA16I", "RGB16I" -> VK_FORMAT_R16G16B16A16_SINT;
            case "RGBA16UI", "RGB16UI" -> VK_FORMAT_R16G16B16A16_UINT;
            case "RGBA32I", "RGB32I" -> VK_FORMAT_R32G32B32A32_SINT;
            case "RGBA32UI", "RGB32UI" -> VK_FORMAT_R32G32B32A32_UINT;
            default -> VK_FORMAT_R8G8B8A8_UNORM;
        };
    }

    /** What a format's texels read as in a shader: {@link #FLOAT}, {@link #UINT} (usampler) or {@link #SINT} (isampler). */
    static int numeric(int format) {
        return switch (format) {
            case VK_FORMAT_R8_UINT, VK_FORMAT_R8G8_UINT, VK_FORMAT_R8G8B8A8_UINT, VK_FORMAT_R16_UINT, VK_FORMAT_R16G16_UINT,
                 VK_FORMAT_R16G16B16A16_UINT, VK_FORMAT_R32_UINT, VK_FORMAT_R32G32_UINT, VK_FORMAT_R32G32B32A32_UINT -> UINT;
            case VK_FORMAT_R8_SINT, VK_FORMAT_R8G8_SINT, VK_FORMAT_R8G8B8A8_SINT, VK_FORMAT_R16_SINT, VK_FORMAT_R16G16_SINT,
                 VK_FORMAT_R16G16B16A16_SINT, VK_FORMAT_R32_SINT, VK_FORMAT_R32G32_SINT, VK_FORMAT_R32G32B32A32_SINT -> SINT;
            default -> FLOAT;
        };
    }

    /** What a sampler type reads: usampler* {@link #UINT}, isampler* {@link #SINT}, the rest {@link #FLOAT}. */
    static int numeric(String samplerType) {
        return samplerType.startsWith("usampler") ? UINT : samplerType.startsWith("isampler") ? SINT : FLOAT;
    }

    static final int FLOAT = 0, UINT = 1, SINT = 2;
}
