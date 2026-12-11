package net.vulkanmod.mixin.chunk;

import com.mojang.blaze3d.vertex.PoseStack;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.*;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.BlockDestructionProgress;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import net.vulkanmod.render.chunk.WorldRenderer;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Set;
import java.util.SortedSet;

@SuppressWarnings("target")
@Mixin(LevelRenderer.class)
public abstract class LevelRendererMixin {

    @Shadow
    @Final
    private RenderBuffers renderBuffers;

    @Shadow
    @Final
    private Long2ObjectMap<SortedSet<BlockDestructionProgress>> destructionProgress;
    @Shadow
    private @Nullable ClientLevel level;

    @Shadow
    public abstract void graphicsChanged();

    @Shadow
    private int lastViewDistance;
    @Shadow
    @Final
    private Minecraft minecraft;
    @Shadow
    @Final
    private Set<BlockEntity> globalBlockEntities;
    @Shadow
    private boolean generateClouds;
    @Shadow
    @Final
    private EntityRenderDispatcher entityRenderDispatcher;

    @Shadow
    protected abstract boolean shouldShowEntityOutlines();

    @Shadow
    public abstract void needsUpdate();

    @Shadow
    public abstract void renderLevel(PoseStack poseStack, float f, long l, boolean bl, Camera camera, GameRenderer gameRenderer, LightTexture lightTexture, Matrix4f matrix4f);

    private WorldRenderer worldRenderer;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void init(Minecraft minecraft, EntityRenderDispatcher entityRenderDispatcher, BlockEntityRenderDispatcher blockEntityRenderDispatcher, RenderBuffers renderBuffers, CallbackInfo ci) {
        this.worldRenderer = WorldRenderer.init(this.renderBuffers);
    }

    @Inject(method = "setLevel", at = @At("RETURN"))
    private void setLevel(ClientLevel clientLevel, CallbackInfo ci) {
        this.worldRenderer.setLevel(clientLevel);
    }

    @Inject(method = "renderLevel", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/LevelRenderer;checkPoseStack(Lcom/mojang/blaze3d/vertex/PoseStack;)V", ordinal = 1, shift = At.Shift.BEFORE))
    private void renderBlockEntities(PoseStack poseStack, float f, long l, boolean bl, Camera camera, GameRenderer gameRenderer, LightTexture lightTexture, Matrix4f matrix4f, CallbackInfo ci) {
        Vec3 pos = camera.getPosition();
        this.worldRenderer.renderBlockEntities(poseStack, pos.x(), pos.y(), pos.z(), this.destructionProgress, f);
    }

                                                                                                 
                                                                                                   
                                                                                                  

                  
    @Inject(method = "setupRender", at = @At("HEAD"), cancellable = true)
    private void setupRender(Camera camera, Frustum frustum, boolean isCapturedFrustum, boolean spectator, CallbackInfo ci) {
        this.worldRenderer.setupRenderer(camera, frustum, isCapturedFrustum, spectator);
        //The loader's after-setup hook, which the cancel skips (Fabric API's WorldRenderEvents.AFTER_SETUP)
        net.vulkanmod.loader.ClientLoader.afterTerrainSetup((LevelRenderer) (Object) this, frustum);
        ci.cancel();
    }

                                                                                               
    @Inject(method = "compileChunks", at = @At("HEAD"), cancellable = true)
    private void skipCompileSections(Camera camera, CallbackInfo ci) {
        ci.cancel();
    }

                        
    @Inject(method = "isChunkCompiled", at = @At("HEAD"), cancellable = true)
    private void isSectionCompiled(BlockPos blockPos, CallbackInfoReturnable<Boolean> cir) {
        cir.setReturnValue(this.worldRenderer.isSectionCompiled(blockPos));
    }

                       
                                                                                                  
                                                                                              
                                        
    @Inject(method = "allChanged", at = @At("HEAD"), cancellable = true)
    private void allChanged(CallbackInfo ci) {
        if (this.level != null) {
            this.graphicsChanged();
            this.level.clearTintCaches();

            this.generateClouds = true;
            ItemBlockRenderTypes.setFancy(Minecraft.useFancyGraphics());
            this.lastViewDistance = this.minecraft.options.getEffectiveRenderDistance();
            synchronized (this.globalBlockEntities) {
                this.globalBlockEntities.clear();
            }
        }

        this.worldRenderer.allChanged();
        ci.cancel();
    }

                      
    @Inject(method = "setSectionDirty(IIIZ)V", at = @At("HEAD"), cancellable = true)
    private void setSectionDirty(int x, int y, int z, boolean flag, CallbackInfo ci) {
        this.worldRenderer.setSectionDirty(x, y, z, flag);
        ci.cancel();
    }

                           
    @Inject(method = "getChunkStatistics", at = @At("HEAD"), cancellable = true)
    private void getSectionStatistics(CallbackInfoReturnable<String> cir) {
        cir.setReturnValue(this.worldRenderer.getChunkStatistics());
    }

                             
    @Inject(method = "hasRenderedAllChunks", at = @At("HEAD"), cancellable = true)
    private void hasRenderedAllSections(CallbackInfoReturnable<Boolean> cir) {
        cir.setReturnValue(this.worldRenderer.graphNeedsUpdate());
    }

                            
    @Inject(method = "countRenderedChunks", at = @At("HEAD"), cancellable = true)
    private void countRenderedSections(CallbackInfoReturnable<Integer> cir) {
        cir.setReturnValue(this.worldRenderer.getVisibleSectionsCount());
    }

                   
    @Inject(method = "renderEntity", at = @At("HEAD"), cancellable = true)
    private void renderEntity(Entity entity, double d, double e, double f, float g, PoseStack poseStack, MultiBufferSource multiBufferSource, CallbackInfo ci) {
        double h = Mth.lerp(g, entity.xOld, entity.getX());
        double i = Mth.lerp(g, entity.yOld, entity.getY());
        double j = Mth.lerp(g, entity.zOld, entity.getZ());
        float k = Mth.lerp(g, entity.yRotO, entity.getYRot());
        this.entityRenderDispatcher.render(entity, h - d, i - e, j - f, k, g, poseStack, multiBufferSource, this.entityRenderDispatcher.getPackedLightCoords(entity, g));
        ci.cancel();
    }

    @Redirect(method = "renderWorldBorder", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GameRenderer;getDepthFar()F"))
    private float getRenderDistanceZFar(GameRenderer instance) {
        return instance.getRenderDistance() * 4F;
    }

                                                                                                                                                                        
                                                                      
  
                                               
                       
                                        
                               
               
  
                       
                                    
                              
               
            
       
  
                                                                
                                                                                                                  
                                      
                                                    
       
                                                                                                                                                                                              
                                                                  
                                                                                                                                                
                                                             
                                                                                                                                                                                                                                                                                                                                                            
                                              
                                                  
                                                      
                                                      
                                                      
                       
  
                                                          
                                                                                                                
                                       
                                                                                                             
                                                                  
                                                        
                                      
                                                
                                               
                                           
                                                                      
                              
                                                 
                       
  
                                                                                                     
                   
               
           
       

}

