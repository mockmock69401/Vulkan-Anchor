package net.vulkanmod.interfaces;

import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.server.packs.resources.ResourceProvider;
import net.vulkanmod.vulkan.shader.GraphicsPipeline;

public interface ShaderMixed {

    GraphicsPipeline getPipeline();

    GraphicsPipeline getPipeline(VertexFormat drawFormat);

    /** Builds the shader's pipeline; the loader's constructor hook calls it once (ShaderInstanceM). */
    void vulkanmod$create(ResourceProvider resourceProvider, VertexFormat format);
}

