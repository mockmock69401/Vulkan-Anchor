package net.vulkanmod.mixin.render;

import com.mojang.blaze3d.platform.Window;
import com.mojang.blaze3d.shaders.Program;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceProvider;
import net.vulkanmod.Initializer;
import net.vulkanmod.interfaces.ShaderMixed;
import net.vulkanmod.vulkan.shader.GraphicsPipeline;
import net.vulkanmod.vulkan.shader.Pipeline;
import net.vulkanmod.vulkan.shader.layout.Uniform;
import net.vulkanmod.vulkan.shader.descriptor.UBO;
import net.vulkanmod.vulkan.shader.parser.GlslConverter;
import net.vulkanmod.vulkan.util.MappedBuffer;
import org.apache.commons.io.IOUtils;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.system.MemoryUtil;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Map;
import java.util.function.Supplier;

@SuppressWarnings("target")
@Mixin(value = ShaderInstance.class, priority = 900)
public class ShaderInstanceM implements ShaderMixed {

    @Shadow @Final private Map<String, com.mojang.blaze3d.shaders.Uniform> uniformMap;
    @Shadow @Final private String name;

    @Shadow @Final @Nullable public com.mojang.blaze3d.shaders.Uniform MODEL_VIEW_MATRIX;
    @Shadow @Final @Nullable public com.mojang.blaze3d.shaders.Uniform PROJECTION_MATRIX;
    @Shadow @Final @Nullable public com.mojang.blaze3d.shaders.Uniform INVERSE_VIEW_ROTATION_MATRIX;
    @Shadow @Final @Nullable public com.mojang.blaze3d.shaders.Uniform COLOR_MODULATOR;
    @Shadow @Final @Nullable public com.mojang.blaze3d.shaders.Uniform LINE_WIDTH;

    @Shadow @Final @Nullable public com.mojang.blaze3d.shaders.Uniform GLINT_ALPHA;
    @Shadow @Final @Nullable public com.mojang.blaze3d.shaders.Uniform FOG_START;
    @Shadow @Final @Nullable public com.mojang.blaze3d.shaders.Uniform FOG_END;
    @Shadow @Final @Nullable public com.mojang.blaze3d.shaders.Uniform FOG_COLOR;
    @Shadow @Final @Nullable public com.mojang.blaze3d.shaders.Uniform FOG_SHAPE;
    @Shadow @Final @Nullable public com.mojang.blaze3d.shaders.Uniform TEXTURE_MATRIX;
    @Shadow @Final @Nullable public com.mojang.blaze3d.shaders.Uniform GAME_TIME;
    @Shadow @Final @Nullable public com.mojang.blaze3d.shaders.Uniform SCREEN_SIZE;

    private String vsPath;
    private String fsName;

    private GraphicsPipeline pipeline;
    boolean isLegacy = false;


    public GraphicsPipeline getPipeline() {
        return pipeline;
    }

    public GraphicsPipeline getPipeline(VertexFormat drawFormat) {
        return pipeline;
    }

                                                                                                   
                                                                                                    
                                                                                                 
                                                                                                
                   
    /**
     * The shader's Vulkan pipeline, once the vanilla constructor has read the shader's JSON: called at the end of the constructor that
     * reads it, by ForgeShaderInstanceM (Forge's ResourceLocation constructor) and FabricShaderInstanceM (vanilla's String one).
     */
    @Override
    public void vulkanmod$create(ResourceProvider resourceProvider, VertexFormat format) {
        String shaderName = this.name;

        try {
            String path = getVulkanShaderPath(shaderName);
            Initializer.LOGGER.info("[VM-DBG] create shader '{}' vulkanPath={}", shaderName, path);
            if (path == null) {
                createLegacyShader(resourceProvider, format);
                return;
            }

            Pipeline.Builder pipelineBuilder = new Pipeline.Builder(format, path);
            pipelineBuilder.parseBindingsJSON();
            pipelineBuilder.compileShaders();
            this.pipeline = pipelineBuilder.createGraphicsPipeline();
            wireUnresolvedUniforms();
        } catch (Exception e) {
            Initializer.LOGGER.error("Error on shader {} creation", shaderName, e);
            createFallbackShader(format);
        }
    }

                                                                                                 
                                                                                           
                                                                                               
                                                                                                
                                                                                   
    private void wireUnresolvedUniforms() {
        if (this.pipeline == null) {
            return;
        }

        for (UBO ubo : this.pipeline.getBuffers()) {
            for (Uniform vUniform : ubo.getUniforms()) {
                if (vUniform.hasSupplier()) {
                    continue;
                }

                com.mojang.blaze3d.shaders.Uniform uniform = this.uniformMap.get(vUniform.getName());

                ByteBuffer byteBuffer;
                if (uniform != null && uniform.getType() <= 3) {
                    byteBuffer = MemoryUtil.memByteBuffer(uniform.getIntBuffer());
                } else if (uniform != null && uniform.getType() <= 10) {
                    byteBuffer = MemoryUtil.memByteBuffer(uniform.getFloatBuffer());
                } else {
                    Initializer.LOGGER.warn("No supplier or ShaderInstance uniform for '{}' in shader {}; zero-filling",
                            vUniform.getName(), this.name);
                    byteBuffer = MemoryUtil.memCalloc(vUniform.getSize() * 4);
                }

                MappedBuffer mappedBuffer = MappedBuffer.createFromBuffer(byteBuffer);
                vUniform.setSupplier(() -> mappedBuffer);
            }
        }
    }

    @Redirect(method = "<init>", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/ShaderInstance;getOrCreate(Lnet/minecraft/server/packs/resources/ResourceProvider;Lcom/mojang/blaze3d/shaders/Program$Type;Ljava/lang/String;)Lcom/mojang/blaze3d/shaders/Program;"), require = 0)
    // Every shader's stage paths, namespaced or not (2026-12-11, Prominence II on Fabric: FancyMenu's fancymenu_gui_alpha_texture has
    // no namespace and found no stages, "minecraft:null.vsh"). Only on Fabric does this redirect apply (on Forge the constructor that
    // reads the shader is Forge's, and vulkanfix's ShaderInstancePathsMixin fills the paths); a Vulkan Anchor shader does not read them.
    private Program loadNames(ResourceProvider resourceProvider, Program.Type type, String shaderName) {
        ResourceLocation location = ResourceLocation.tryParse(shaderName);
        if (location != null) {
            String path = location.withPath("shaders/core/%s".formatted(location.getPath())).toString();

            switch (type) {
                case VERTEX -> this.vsPath = path;
                case FRAGMENT -> this.fsName = path;
            }
        }

        return null;
    }

    @Redirect(method = "<init>", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/shaders/Uniform;glBindAttribLocation(IILjava/lang/CharSequence;)V"), require = 0)
    private void bindAttr(int program, int index, CharSequence shaderName) {}

                                                                                                 
                                                                                       

    @Inject(method = "close", at = @At("HEAD"), cancellable = true, remap = false)
    private void onClose(CallbackInfo ci) {
        if (this.pipeline != null)
            this.pipeline.cleanUp();
        ci.cancel();
    }

            
    @Inject(method = "apply", at = @At("HEAD"), cancellable = true)
    private void apply(CallbackInfo ci) {
        ci.cancel();

        if (!this.isLegacy)
            return;

        if (this.MODEL_VIEW_MATRIX != null) {
            this.MODEL_VIEW_MATRIX.set(RenderSystem.getModelViewMatrix());
        }

        if (this.PROJECTION_MATRIX != null) {
            this.PROJECTION_MATRIX.set(RenderSystem.getProjectionMatrix());
        }

        if (this.INVERSE_VIEW_ROTATION_MATRIX != null) {
            this.INVERSE_VIEW_ROTATION_MATRIX.set(RenderSystem.getInverseViewRotationMatrix());
        }

        if (this.COLOR_MODULATOR != null) {
            this.COLOR_MODULATOR.set(RenderSystem.getShaderColor());
        }

        if (this.GLINT_ALPHA != null) {
            this.GLINT_ALPHA.set(RenderSystem.getShaderGlintAlpha());
        }

        if (this.FOG_START != null) {
            this.FOG_START.set(RenderSystem.getShaderFogStart());
        }

        if (this.FOG_END != null) {
            this.FOG_END.set(RenderSystem.getShaderFogEnd());
        }

        if (this.FOG_COLOR != null) {
            this.FOG_COLOR.set(RenderSystem.getShaderFogColor());
        }

        if (this.FOG_SHAPE != null) {
            this.FOG_SHAPE.set(RenderSystem.getShaderFogShape().getIndex());
        }

        if (this.TEXTURE_MATRIX != null) {
            this.TEXTURE_MATRIX.set(RenderSystem.getTextureMatrix());
        }

        if (this.GAME_TIME != null) {
            this.GAME_TIME.set(RenderSystem.getShaderGameTime());
        }

        if (this.SCREEN_SIZE != null) {
            Window window = Minecraft.getInstance().getWindow();
            this.SCREEN_SIZE.set((float)window.getWidth(), (float)window.getHeight());
        }

        if (this.LINE_WIDTH != null) {
            this.LINE_WIDTH.set(RenderSystem.getShaderLineWidth());
        }

                                                                                                             
                                                                                                         
                                                                                                          
                                                                                                     
        RenderSystem.setupShaderLights((ShaderInstance) (Object) this);
    }

                                                                   
    @Inject(method = "clear", at = @At("HEAD"), cancellable = true)
    private void clear(CallbackInfo ci) {
        ci.cancel();
    }

    private void setUniformSuppliers(UBO ubo) {

        for(Uniform vUniform : ubo.getUniforms()) {
            com.mojang.blaze3d.shaders.Uniform uniform = this.uniformMap.get(vUniform.getName());

            if(uniform == null) {
                Initializer.LOGGER.error(String.format("Error: field %s not present in uniform map", vUniform.getName()));
                continue;
            }

            Supplier<MappedBuffer> supplier;
            ByteBuffer byteBuffer;

            if (uniform.getType() <= 3) {
                byteBuffer = MemoryUtil.memByteBuffer(uniform.getIntBuffer());
            } else if (uniform.getType() <= 10) {
                byteBuffer = MemoryUtil.memByteBuffer(uniform.getFloatBuffer());
            } else {
                throw new RuntimeException("out of bounds value for uniform " + uniform);
            }


            MappedBuffer mappedBuffer = MappedBuffer.createFromBuffer(byteBuffer);
            supplier = () -> mappedBuffer;

            vUniform.setSupplier(supplier);
        }

    }

    private void createLegacyShader(ResourceProvider resourceProvider, VertexFormat format) {
        try {
            String vertPath = this.vsPath + ".vsh";
            Resource resource = resourceProvider.getResourceOrThrow(ResourceLocation.tryParse(vertPath));
            InputStream inputStream = resource.open();
            String vshSrc = IOUtils.toString(inputStream, StandardCharsets.UTF_8);

            String fragPath = this.fsName + ".fsh";
            resource = resourceProvider.getResourceOrThrow(ResourceLocation.tryParse(fragPath));
            inputStream = resource.open();
            String fshSrc = IOUtils.toString(inputStream, StandardCharsets.UTF_8);

            GlslConverter converter = new GlslConverter();
            Pipeline.Builder builder = new Pipeline.Builder(format, this.name);

            converter.setFormat(format);
            converter.process(vshSrc, fshSrc);
            UBO ubo = converter.getUBO();
            this.setUniformSuppliers(ubo);

            builder.setUniforms(Collections.singletonList(ubo), converter.getSamplerList());
            builder.compileShaders(this.name, converter.getVshConverted(), converter.getFshConverted());

            this.pipeline = builder.createGraphicsPipeline();
            this.isLegacy = true;

            Initializer.LOGGER.info("[VM-DBG] legacy shader '{}' fmt={} samplers={} uboUniforms={}",
                    this.name, format,
                    converter.getSamplerList(),
                    ubo.getUniforms().stream().map(net.vulkanmod.vulkan.shader.layout.Uniform::getName).toList());

        } catch (Throwable e) {
            Initializer.LOGGER.error("[VM-DBG] createLegacyShader FAILED for '{}' (vsPath={}): {}", this.name, this.vsPath, e.toString(), e);
            createFallbackShader(format);
        }
    }

                                                                                                   
                                                                                                 
                                                                                                
                                
    private void createFallbackShader(VertexFormat format) {
        String fallbackPath = fallbackShaderPath(format);
        if (fallbackPath == null) {
            Initializer.LOGGER.warn("No safe Vulkan fallback shader for {} with vertex format {}", this.name, format);
            return;
        }

        try {
            Pipeline.Builder builder = new Pipeline.Builder(format, fallbackPath);
            builder.parseBindingsJSON();
            builder.compileShaders();
            this.pipeline = builder.createGraphicsPipeline();
            this.isLegacy = false;
            wireUnresolvedUniforms();
            Initializer.LOGGER.warn("Using Vulkan fallback shader {} for external shader {}", fallbackPath, this.name);
        } catch (Exception fallbackException) {
            Initializer.LOGGER.error("Error creating Vulkan fallback shader {} for {}", fallbackPath, this.name, fallbackException);
        }
    }

    private static String fallbackShaderPath(VertexFormat format) {
        if (DefaultVertexFormat.BLIT_SCREEN.equals(format)) {
            return "minecraft/core/blit_screen/blit_screen";
        }

        if (DefaultVertexFormat.PARTICLE.equals(format)) {
            return "minecraft/core/particle/particle";
        }

        if (DefaultVertexFormat.NEW_ENTITY.equals(format)) {
            return "minecraft/core/rendertype_entity_cutout_no_cull/rendertype_entity_cutout_no_cull";
        }

        if (DefaultVertexFormat.POSITION_TEX_COLOR.equals(format)) {
            return "minecraft/core/position_tex_color/position_tex_color";
        }

        if (DefaultVertexFormat.POSITION_TEX.equals(format)) {
            return "minecraft/core/position_tex/position_tex";
        }

        if (hasAttributes(format, "Position", "Color", "UV0")) {
            return "minecraft/core/position_color_tex/position_color_tex";
        }

        if (DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP.equals(format)) {
            return "minecraft/core/position_color_tex_lightmap/position_color_tex_lightmap";
        }

        if (hasAttributes(format, "Position", "UV0", "Color", "UV2")) {
            return "minecraft/core/particle/particle";
        }

        if (hasAttributes(format, "Position", "UV0", "Color")) {
            return "minecraft/core/position_tex_color/position_tex_color";
        }

        if (DefaultVertexFormat.POSITION_COLOR_LIGHTMAP.equals(format)) {
            return "minecraft/core/position_color_lightmap/position_color_lightmap";
        }

        if (DefaultVertexFormat.POSITION_COLOR_NORMAL.equals(format)) {
            return "minecraft/core/position_color_normal/position_color_normal";
        }

        if (DefaultVertexFormat.POSITION_TEX_COLOR_NORMAL.equals(format)) {
            return "minecraft/core/position_tex_color_normal/position_tex_color_normal";
        }

        if (DefaultVertexFormat.POSITION_COLOR.equals(format)) {
            return "minecraft/core/position_color/position_color";
        }

        if (DefaultVertexFormat.POSITION.equals(format)) {
            return "minecraft/core/position/position";
        }

        return null;
    }

    private static boolean hasAttributes(VertexFormat format, String... attributes) {
        return format != null && format.getElementAttributeNames().equals(java.util.List.of(attributes));
    }

    private static String getVulkanShaderPath(String shaderName) {
        ResourceLocation location = ResourceLocation.tryParse(shaderName);
        if (location == null) {
            return null;
        }

        String path = location.getNamespace().equals("minecraft")
                ? String.format("minecraft/core/%s/%s", location.getPath(), location.getPath())
                : String.format("%s/core/%s/%s", location.getNamespace(), location.getPath(), location.getPath());
        String resourcePath = String.format("/assets/vulkanmod/shaders/%s.json", path);
        return Pipeline.class.getResourceAsStream(resourcePath) != null ? path : null;
    }
}


