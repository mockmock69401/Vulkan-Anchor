package dev.vulkanfix.mixin.resources;

import dev.vulkanfix.compat.PackListings;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.nio.file.Path;
import java.util.List;

/**
 * 2026-12-12 (Prominence II, the stutter flying toward the spawn's airships): a mod jar's resource pack (Fabric API) answers a file it
 * does not have from its directory listings (PackListings) instead of Files.exists, which throws and catches a NoSuchFileException
 * on the jar's file system. Only a file missing from every root is answered here; one that is there, or a name the listings cannot
 * tell, goes through getPath as before, so what is found is what was found before.
 */
// Fabric API's class, absent from the Forge build's classpath: @Pseudo lets the annotation processor pass it
@Pseudo
@Mixin(targets = "net.fabricmc.fabric.impl.resource.loader.ModNioResourcePack", remap = false)
public abstract class ModPackMissMixin {
    @Shadow(remap = false)
    @Final
    private List<Path> basePaths;

    @Unique
    private volatile PackListings[] vulkanfix$listings;

    @Inject(method = "getPath", at = @At("HEAD"), cancellable = true, remap = false)
    private void vulkanfix$missing(String filename, CallbackInfoReturnable<Path> cir) {
        PackListings[] listings = this.vulkanfix$listings;
        if (listings == null) this.vulkanfix$listings = listings = PackListings.of(this.basePaths);
        if (PackListings.absentFromAll(listings, filename)) cir.setReturnValue(null);
    }
}
