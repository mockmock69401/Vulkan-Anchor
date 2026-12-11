package net.vulkanmod.forge.mixin;

import net.vulkanmod.render.model.quad.BakedQuadDeduplicator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** ModelBakerImplM for Forge's bake overload with a sprite getter, which Forge adds (no SRG name: remap = false). */
@Mixin(targets = "net.minecraft.client.resources.model.ModelBakery$ModelBakerImpl")
public class ForgeModelBakerImplM {

    @Inject(method = "bake(Lnet/minecraft/resources/ResourceLocation;Lnet/minecraft/client/resources/model/ModelState;Ljava/util/function/Function;)Lnet/minecraft/client/resources/model/BakedModel;",
            at = @At("HEAD"), remap = false, require = 0)
    private void vulkanmod$enterForgeBake(CallbackInfoReturnable<?> cir) {
        BakedQuadDeduplicator.enterBake();
    }

    @Inject(method = "bake(Lnet/minecraft/resources/ResourceLocation;Lnet/minecraft/client/resources/model/ModelState;Ljava/util/function/Function;)Lnet/minecraft/client/resources/model/BakedModel;",
            at = @At("RETURN"), remap = false, require = 0)
    private void vulkanmod$exitForgeBake(CallbackInfoReturnable<?> cir) {
        BakedQuadDeduplicator.exitBake();
    }
}
