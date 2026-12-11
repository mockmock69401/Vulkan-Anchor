package net.vulkanmod.mixin.compatibility;

import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.shaders.BlendMode;
import com.mojang.blaze3d.shaders.EffectProgram;
import com.mojang.blaze3d.shaders.Program;
import com.mojang.blaze3d.shaders.ProgramManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import net.minecraft.client.renderer.EffectInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceProvider;
import net.minecraft.util.GsonHelper;
import net.vulkanmod.vulkan.Renderer;
import net.vulkanmod.vulkan.shader.GraphicsPipeline;
import net.vulkanmod.vulkan.shader.Pipeline;
import net.vulkanmod.vulkan.shader.layout.Uniform;
import net.vulkanmod.vulkan.shader.descriptor.UBO;
import net.vulkanmod.vulkan.shader.parser.GlslConverter;
import net.vulkanmod.vulkan.util.MappedBuffer;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryUtil;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.LocalCapture;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

@SuppressWarnings("target")
@Mixin(value = EffectInstance.class, priority = 900)
public class EffectInstanceM {

    @Shadow @Final private Map<String, com.mojang.blaze3d.shaders.Uniform> uniformMap;
    @Shadow @Final private List<com.mojang.blaze3d.shaders.Uniform> uniforms;

    @Shadow private boolean dirty;
    @Shadow private static EffectInstance lastAppliedEffect;
    @Shadow @Final private BlendMode blend;
    @Shadow private static int lastProgramId;
    @Shadow @Final private int programId;
    @Shadow @Final private List<Integer> samplerLocations;
    @Shadow @Final private List<String> samplerNames;
    @Shadow @Final private Map<String, IntSupplier> samplerMap;

    @Shadow @Final private String name;
    private static GraphicsPipeline lastPipeline;

    private GraphicsPipeline pipeline;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void inj(ResourceManager resourceManager, String string, CallbackInfo ci) {
                                                                                                     
                                                                                                         
                                                                                                    
        String[] programPathInfo = this.decompose(string, ':');
        ResourceLocation resourceLocation = new ResourceLocation(programPathInfo[0], "shaders/program/" + programPathInfo[1] + ".json");

        try {
            Resource resource = resourceManager.getResourceOrThrow(resourceLocation);
            try (Reader reader = new InputStreamReader(resource.open(), StandardCharsets.UTF_8)) {
                JsonObject jsonObject = GsonHelper.parse(reader);
                String vertexShader = GsonHelper.getAsString(jsonObject, "vertex");
                String fragmentShader = GsonHelper.getAsString(jsonObject, "fragment");
                createShaders(resourceManager, vertexShader, fragmentShader);
            }
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    @Redirect(method = "<init>", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/EffectInstance;getOrCreate(Lnet/minecraft/server/packs/resources/ResourceManager;Lcom/mojang/blaze3d/shaders/Program$Type;Ljava/lang/String;)Lcom/mojang/blaze3d/shaders/EffectProgram;"), require = 0)
    private EffectProgram redirectShader(ResourceManager resourceManager, Program.Type type, String string) {
        return null;
    }

    @Inject(method = "close", at = @At("HEAD"), cancellable = true)
    private void close(CallbackInfo ci) {
        ci.cancel();

        for (com.mojang.blaze3d.shaders.Uniform uniform : this.uniforms) {
            uniform.close();
        }

        //2026-11-30 (audit): the Vulkan pipeline was left behind: every post chain rebuilt (each reload's blur, entity outline and
        // transparency, spectator effects, mods' chains) leaked one with its layouts, modules and descriptor pools. It goes once the
        // frames that may still use it are done
        if (this.pipeline != null) {
            if (lastPipeline == this.pipeline) lastPipeline = null;
            this.pipeline.scheduleCleanUp();
            this.pipeline = null;
        }
    }

    private void createShaders(ResourceProvider resourceManager, String vertexShader, String fragShader) {

        try {
            String[] vshPathInfo = this.decompose(vertexShader, ':');
            ResourceLocation vshLocation = new ResourceLocation(vshPathInfo[0], "shaders/program/" + vshPathInfo[1] + ".vsh");
            Resource resource = resourceManager.getResourceOrThrow(vshLocation);
            InputStream inputStream = resource.open();
            String vshSrc = modernizeLegacyGlsl(new String(inputStream.readAllBytes(), StandardCharsets.UTF_8), false);

            String[] fshPathInfo = this.decompose(fragShader, ':');
            ResourceLocation fshLocation = new ResourceLocation(fshPathInfo[0], "shaders/program/" + fshPathInfo[1] + ".fsh");
            resource = resourceManager.getResourceOrThrow(fshLocation);
            inputStream = resource.open();
            String fshSrc = modernizeLegacyGlsl(new String(inputStream.readAllBytes(), StandardCharsets.UTF_8), true);

            GlslConverter converter = new GlslConverter();

            converter.process(vshSrc, fshSrc);
            UBO ubo = converter.getUBO();
            this.setUniformSuppliers(ubo);

            Pipeline.Builder builder = new Pipeline.Builder(DefaultVertexFormat.POSITION);
            builder.setUniforms(Collections.singletonList(ubo), converter.getSamplerList());
            builder.compileShaders(this.name, converter.getVshConverted(), converter.getFshConverted());

            this.pipeline = builder.createGraphicsPipeline();

        } catch (IOException e) {
            throw new RuntimeException(e);
        }

    }

    private void setUniformSuppliers(UBO ubo) {

        for(Uniform v_uniform : ubo.getUniforms()) {
            com.mojang.blaze3d.shaders.Uniform uniform = this.uniformMap.get(v_uniform.getName());

            if (uniform == null) {

                continue;
            }

            Supplier<MappedBuffer> supplier;
            ByteBuffer byteBuffer;

            if (uniform.getType() <= 3) {
                byteBuffer = MemoryUtil.memByteBuffer(uniform.getIntBuffer());
            }
            else if (uniform.getType() <= 10) {
                byteBuffer = MemoryUtil.memByteBuffer(uniform.getFloatBuffer());
            }
            else {
                throw new RuntimeException("out of bounds value for uniform " + uniform);
            }

            MappedBuffer mappedBuffer = MappedBuffer.createFromBuffer(byteBuffer);
            supplier = () -> mappedBuffer;

            v_uniform.setSupplier(supplier);
        }

    }

    private String[] decompose(String string, char c) {
        String[] strings = new String[]{"minecraft", string};
        int i = string.indexOf(c);
        if (i >= 0) {
            strings[1] = string.substring(i + 1);
            if (i >= 1) {
                strings[0] = string.substring(0, i);
            }
        }

        return strings;
    }

                                                                                                      
                                                                                                     
                                                                                                           
                                                                                                               
    private static String modernizeLegacyGlsl(String src, boolean fragment) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("#version\\s+(\\d{3})").matcher(src);
        if (!m.find() || Integer.parseInt(m.group(1)) >= 150) {
            return src;
        }
        src = src.replaceFirst("#version\\s+\\d{3}[^\\n]*", "#version 150");
        src = src.replaceAll("\\battribute\\b", "in");
        src = src.replaceAll("\\bvarying\\b", fragment ? "in" : "out");
        src = src.replaceAll("\\btexture(2D|3D|Cube)\\b", "texture");
        if (fragment && src.contains("gl_FragColor")) {
            src = src.replaceFirst("(#version[^\\n]*\\n)", "$1out vec4 fragColor;\n");
            src = src.replace("gl_FragColor", "fragColor");
        }
        return src;
    }

    @Inject(method = "apply", at = @At("HEAD"), cancellable = true)
    private void apply(CallbackInfo ci) {
        ci.cancel();

        this.dirty = false;
        this.blend.apply();

        Renderer renderer = Renderer.getInstance();

        if (this.pipeline != lastPipeline) {
            renderer.bindGraphicsPipeline(pipeline);
            lastPipeline = this.pipeline;
        }

        for(int i = 0; i < this.samplerLocations.size(); ++i) {
            String string = this.samplerNames.get(i);
            IntSupplier intSupplier = this.samplerMap.get(string);
            if (intSupplier != null) {
                RenderSystem.activeTexture(GL30.GL_TEXTURE0 + i);
                int j = intSupplier.getAsInt();
                if (j != -1) {
                    RenderSystem.bindTexture(j);
                    com.mojang.blaze3d.shaders.Uniform.uploadInteger(this.samplerLocations.get(i), i);
                }
            }
        }

        for (com.mojang.blaze3d.shaders.Uniform uniform : this.uniforms) {
            uniform.upload();
        }

        renderer.uploadAndBindUBOs(pipeline);

    }

    @Inject(method = "clear", at = @At("HEAD"), cancellable = true)
    private void clear(CallbackInfo ci) {
        ci.cancel();

        RenderSystem.assertOnRenderThread();
        ProgramManager.glUseProgram(0);
        lastProgramId = -1;
        lastAppliedEffect = null;
        lastPipeline = null;

        for(int i = 0; i < this.samplerLocations.size(); ++i) {
            if (this.samplerMap.get(this.samplerNames.get(i)) != null) {
                GlStateManager._activeTexture(GL30.GL_TEXTURE0 + i);
                GlStateManager._bindTexture(0);
            }
        }

    }
}

