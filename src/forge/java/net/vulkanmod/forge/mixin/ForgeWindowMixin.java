package net.vulkanmod.forge.mixin;

import com.mojang.blaze3d.platform.Window;
import net.vulkanmod.compat.EarlyWindowCompat;
import org.lwjgl.glfw.GLFW;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import static org.lwjgl.glfw.GLFW.*;

/** WindowMixin's Forge half: FML's early loading window, which Forge's patch hands to Window's constructor. */
@Mixin(Window.class)
public abstract class ForgeWindowMixin {

    @Redirect(method = "<init>", at = @At(value = "INVOKE", target = "Lnet/minecraftforge/fml/loading/ImmediateWindowHandler;setupMinecraftWindow(Ljava/util/function/IntSupplier;Ljava/util/function/IntSupplier;Ljava/util/function/Supplier;Ljava/util/function/LongSupplier;)J", remap = false), require = 0)
    private long redirectSetupMinecraftWindow(java.util.function.IntSupplier newWidth, java.util.function.IntSupplier newHeight, java.util.function.Supplier title, java.util.function.LongSupplier monitor) {
        long handle = net.minecraftforge.fml.loading.ImmediateWindowHandler.setupMinecraftWindow(newWidth, newHeight, (java.util.function.Supplier<String>) title, monitor);

        if (GLFW.glfwGetWindowAttrib(handle, GLFW_CLIENT_API) != GLFW_NO_API) {
            net.vulkanmod.Initializer.LOGGER.info("VulkanMod: Intercepted OpenGL early window. Performing Vulkan handoff...");

            EarlyWindowCompat.setHandoffComplete(true);
            EarlyWindowCompat.disableFmlEarlyWindowProvider();

            GLFW.glfwMakeContextCurrent(0L);
            GLFW.glfwDestroyWindow(handle);

            GLFW.glfwDefaultWindowHints();
            GLFW.glfwWindowHint(GLFW_CLIENT_API, GLFW_NO_API);
            long freshWindow = GLFW.glfwCreateWindow(newWidth.getAsInt(), newHeight.getAsInt(), (CharSequence) title.get(), monitor.getAsLong(), 0L);
            if (freshWindow == 0L) {
                throw new RuntimeException("Failed to create fresh contextless Vulkan window during FML handoff");
            }
            net.vulkanmod.Initializer.LOGGER.info("VulkanMod: Vulkan handoff complete. Fresh contextless window created.");
            return freshWindow;
        }

        return handle;
    }

    @Redirect(method = "<init>", at = @At(value = "INVOKE", target = "Lnet/minecraftforge/fml/loading/ImmediateWindowHandler;positionWindow(Ljava/util/Optional;Ljava/util/function/IntConsumer;Ljava/util/function/IntConsumer;Ljava/util/function/IntConsumer;Ljava/util/function/IntConsumer;)Z", remap = false), require = 0)
    private boolean redirectPositionWindow(java.util.Optional opt, java.util.function.IntConsumer c1, java.util.function.IntConsumer c2, java.util.function.IntConsumer c3, java.util.function.IntConsumer c4) {
        if (EarlyWindowCompat.isHandoffComplete()) {
            return false;
        }
        return net.minecraftforge.fml.loading.ImmediateWindowHandler.positionWindow((java.util.Optional<Object>) opt, c1, c2, c3, c4);
    }
}
