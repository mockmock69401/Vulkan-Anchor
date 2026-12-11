package dev.vulkanfix.mixin.prominentsettings;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.vulkanmod.config.gui.VOptionScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.lang.reflect.Field;

/**
 * 2026-12-11 (the user: the video settings show Prominence's UI): Prominent Settings (Prominence II) replaces the options screen with
 * its own, whose Video page draws vanilla's video options itself, so Vulkan Anchor's video settings (OptionsScreenM, on vanilla's
 * Video button) were never reached. The Video page now opens Vulkan Anchor's screen, whose Done returns here. The page is the one
 * the screen opens on (its init sets page 0), so there it shows the next page instead: opening the options would otherwise jump
 * straight to the video settings, and coming back would jump there again.
 */
// Another mod's class, absent from the build's classpath: @Pseudo lets the annotation processor pass it
@Pseudo
@Mixin(targets = "elocindev.prominent.settings.client.screen.ClassicOptionsScreen", remap = false)
public abstract class VideoPageMixin {
    @Unique
    private static final String VIDEO_PAGE = "elocindev.prominent.settings.client.screen.page.VideoSettingsPage";

    @Shadow(remap = false)
    private int activePageIndex;

    @Shadow(remap = false)
    private void setPage(int index) {
    }

    @Unique
    private boolean vulkanfix$initialising;

    @Inject(method = {"method_25426", "m_7856_"}, at = @At("HEAD"), remap = false)
    private void vulkanfix$initStarts(CallbackInfo ci) {
        this.vulkanfix$initialising = true;
    }

    @Inject(method = {"method_25426", "m_7856_"}, at = @At("RETURN"), remap = false)
    private void vulkanfix$initEnds(CallbackInfo ci) {
        this.vulkanfix$initialising = false;
    }

    @Inject(method = "setPage(I)V", at = @At("HEAD"), cancellable = true, remap = false)
    private void vulkanfix$videoPageOpensVulkanAnchor(int index, CallbackInfo ci) {
        Object[] pages = vulkanfix$pages();
        if (pages == null || index < 0 || index >= pages.length || pages[index] == null
                || !pages[index].getClass().getName().equals(VIDEO_PAGE)) {
            return;
        }
        ci.cancel();
        if (this.vulkanfix$initialising) {
            //the screen opens on the Video page: the next one instead (the sidebar follows the page shown)
            int next = (index + 1) % pages.length;
            if (next != index) {
                this.setPage(next);
                vulkanfix$highlight(next);
            }
            return;
        }
        Screen self = (Screen) (Object) this;
        Minecraft.getInstance().setScreen(new VOptionScreen(Component.literal("Video Setting"), self));
        //as Prominent's own redirect does: the sidebar keeps the page that is shown
        vulkanfix$highlight(this.activePageIndex);
    }

    @Unique
    private Object[] vulkanfix$pages() {
        try {
            Field f = this.getClass().getDeclaredField("pages");
            f.setAccessible(true);
            return (Object[]) f.get(this);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    @Unique
    private void vulkanfix$highlight(int index) {
        try {
            Field f = this.getClass().getDeclaredField("sidebar");
            f.setAccessible(true);
            Object sidebar = f.get(this);
            sidebar.getClass().getMethod("setActiveIndex", int.class).invoke(sidebar, index);
        } catch (ReflectiveOperationException | RuntimeException e) {
            //Prominent changed shape: the sidebar keeps what it had
        }
    }
}
