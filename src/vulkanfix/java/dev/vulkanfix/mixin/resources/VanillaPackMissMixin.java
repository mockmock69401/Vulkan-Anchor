package dev.vulkanfix.mixin.resources;

import dev.vulkanfix.compat.PackListings;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.VanillaPackResources;
import net.minecraft.server.packs.resources.IoSupplier;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.io.InputStream;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * 2026-12-12 (Prominence II, the stutter flying toward the spawn's airships): the game's own assets answer a file they do not have from
 * their directory listings (PackListings) instead of Files.exists, which on their link file system throws and catches a
 * NoSuchFileException and first spells out the whole path for its message. Only a file missing from every root is answered here; the
 * rest goes through getResource as before.
 */
@Mixin(VanillaPackResources.class)
public abstract class VanillaPackMissMixin {
    @Shadow
    @Final
    private Map<PackType, List<Path>> pathsForType;

    /** Per PackType (by ordinal): the listings of its roots. */
    @Unique
    private final PackListings[][] vulkanfix$listings = new PackListings[PackType.values().length][];

    @Inject(method = "getResource", at = @At("HEAD"), cancellable = true)
    private void vulkanfix$missing(PackType type, ResourceLocation location, CallbackInfoReturnable<IoSupplier<InputStream>> cir) {
        PackListings[] listings = this.vulkanfix$listings[type.ordinal()];
        if (listings == null) {
            List<Path> roots = this.pathsForType.get(type);
            if (roots == null) return;
            this.vulkanfix$listings[type.ordinal()] = listings = PackListings.of(roots);
        }
        //the roots are each type's directory (assets, data), the namespace below them
        if (PackListings.absentFromAll(listings, location.getNamespace() + "/" + location.getPath())) cir.setReturnValue(null);
    }
}
