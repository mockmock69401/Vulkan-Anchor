package net.vulkanmod.vulkan.framebuffer;

import it.unimi.dsi.fastutil.longs.Long2ReferenceOpenHashMap;
import net.vulkanmod.Initializer;
import net.vulkanmod.gl.GlFramebuffer;
import net.vulkanmod.gl.GlTexture;
import net.vulkanmod.render.util.MathUtil;
import net.vulkanmod.vulkan.Renderer;
import net.vulkanmod.vulkan.Vulkan;
import net.vulkanmod.vulkan.device.DeviceManager;
import net.vulkanmod.vulkan.queue.Queue;
import net.vulkanmod.vulkan.texture.VulkanImage;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.*;

import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static net.vulkanmod.vulkan.Vulkan.*;
import static net.vulkanmod.vulkan.device.DeviceManager.vkDevice;
import static net.vulkanmod.vulkan.util.VUtil.UINT32_MAX;
import static org.lwjgl.glfw.GLFW.glfwGetFramebufferSize;
import static org.lwjgl.system.MemoryStack.stackGet;
import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.vulkan.KHRSurface.*;
import static org.lwjgl.vulkan.KHRSwapchain.*;
import static org.lwjgl.vulkan.VK10.*;

public class SwapChain extends Framebuffer {
    private static final int DEFAULT_IMAGE_COUNT = 3;

    private static final int defUncappedMode = checkPresentMode(VK_PRESENT_MODE_IMMEDIATE_KHR, VK_PRESENT_MODE_MAILBOX_KHR);

    private final Long2ReferenceOpenHashMap<long[]> FBO_map = new Long2ReferenceOpenHashMap<>();

    private long swapChainId = VK_NULL_HANDLE;
    private List<VulkanImage> swapChainImages;
    private VkExtent2D extent2D;
    public boolean isBGRAformat;
    private boolean vsync = false;

    private int[] glIds;
    private int depthAttachmentGlId = -1;

    /** The create info of the current swapchain (oldSwapchain cleared), kept for FSR's swapchain context (FSR design 4.4). */
    private final VkSwapchainCreateInfoKHR createInfo = VkSwapchainCreateInfoKHR.calloc();
    private final IntBuffer createInfoFamilies = MemoryUtil.memAllocInt(2);

    public SwapChain() {
        this.attachmentCount = 2;
        this.depthFormat = Vulkan.getDefaultDepthFormat();

        this.hasColorAttachment = true;
        this.hasDepthAttachment = true;

        recreate();
    }

    public void recreate() {
        GlFramebuffer.invalidateBorrowedAttachments();
        if (this.depthAttachment != null) {
            this.depthAttachment.free();
            this.depthAttachment = null;
            //2026-11-30: a minimised window (0x0) makes no new depth image, so the id must not keep the freed one
            if (this.depthAttachmentGlId != -1) {
                GlTexture.setVulkanImage(this.depthAttachmentGlId, null);
            }
        }

        if (!DYNAMIC_RENDERING) {
            this.destroyFramebuffers();
        }

        createSwapChain();
    }

    private void createSwapChain() {
        try (MemoryStack stack = stackPush()) {
            VkDevice device = Vulkan.getVkDevice();
            SwapchainFunctions functions = SwapchainFunctions.current();
            DeviceManager.SurfaceProperties surfaceProperties = DeviceManager.querySurfaceProperties(device.getPhysicalDevice(), stack);

            VkSurfaceFormatKHR surfaceFormat = getFormat(surfaceProperties.formats);
            int presentMode = getPresentMode(surfaceProperties.presentModes);
            VkExtent2D extent = getExtent(surfaceProperties.capabilities);

            if (extent.width() == 0 && extent.height() == 0) {
                destroySwapchain();

                this.width = 0;
                this.height = 0;
                return;
            }

            int requestedImages = Math.max(DEFAULT_IMAGE_COUNT, surfaceProperties.capabilities.minImageCount());

            VkSwapchainCreateInfoKHR createInfo = VkSwapchainCreateInfoKHR.calloc(stack);

            createInfo.sType(VK_STRUCTURE_TYPE_SWAPCHAIN_CREATE_INFO_KHR);
            createInfo.surface(Vulkan.getSurface());

            this.format = surfaceFormat.format();
            this.extent2D = VkExtent2D.create().set(extent);

            createInfo.minImageCount(requestedImages);
            createInfo.imageFormat(this.format);
            createInfo.imageColorSpace(surfaceFormat.colorSpace());
            createInfo.imageExtent(extent);
            createInfo.imageArrayLayers(1);
            int supportedTransfers = surfaceProperties.capabilities.supportedUsageFlags()
                    & (VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT);
            createInfo.imageUsage(VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_SAMPLED_BIT | supportedTransfers);

            Queue.QueueFamilyIndices indices = Queue.getQueueFamilies();

            if (indices.graphicsFamily != indices.presentFamily) {
                createInfo.imageSharingMode(VK_SHARING_MODE_CONCURRENT);
                createInfo.pQueueFamilyIndices(stack.ints(indices.graphicsFamily, indices.presentFamily));
            } else {
                createInfo.imageSharingMode(VK_SHARING_MODE_EXCLUSIVE);
            }

            createInfo.preTransform(surfaceProperties.capabilities.currentTransform());
            createInfo.compositeAlpha(VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR);
            createInfo.presentMode(presentMode);
            createInfo.clipped(true);

            //FSR's swapchain cannot retire the previous one through oldSwapchain: that one goes first
            if (!functions.retiresOldSwapchain()) {
                destroySwapchain();
            }

            createInfo.oldSwapchain(this.swapChainId);

            long swapchain = functions.create(device, createInfo);

            if (this.swapChainId != VK_NULL_HANDLE) {
                this.swapChainImages.forEach(image -> vkDestroyImageView(device, image.getImageView(), null));
                functions.destroy(device, this.swapChainId);
            }

            this.swapChainId = swapchain;
            keepCreateInfo(createInfo);

            this.width = extent2D.width();
            this.height = extent2D.height();

            takeImages(device, functions);
        }

        createGlIds();
        createDepthResources();
    }

    private void takeImages(VkDevice device, SwapchainFunctions functions) {
        long[] images = functions.images(device, this.swapChainId);

        this.swapChainImages = new ArrayList<>(images.length);

        for (long imageId : images) {
            long imageView = VulkanImage.createImageView(imageId, this.format, VK_IMAGE_ASPECT_COLOR_BIT, 1);

            VulkanImage image = new VulkanImage(imageId, this.format, 1, this.width, this.height, 4,
                    this.createInfo.imageUsage(), imageView);
            image.updateTextureSampler(true, true, false);
            this.swapChainImages.add(image);
        }
    }

    private void keepCreateInfo(VkSwapchainCreateInfoKHR info) {
        IntBuffer families = info.pQueueFamilyIndices();
        MemoryUtil.memCopy(info.address(), this.createInfo.address(), VkSwapchainCreateInfoKHR.SIZEOF);
        this.createInfo.oldSwapchain(VK_NULL_HANDLE);
        if (families != null) {
            this.createInfoFamilies.clear();
            this.createInfoFamilies.put(families).flip();
            this.createInfo.pQueueFamilyIndices(this.createInfoFamilies);
        }
    }

    /** FSR design 4.4: the create info of the current swapchain, oldSwapchain cleared; valid until the next recreation. */
    public VkSwapchainCreateInfoKHR getCreateInfo() {
        return this.createInfo;
    }

    /** Destroys the image views and the swapchain through the current functions; afterwards there is no swapchain. */
    public void destroySwapchain() {
        if (this.swapChainId == VK_NULL_HANDLE) {
            return;
        }
        VkDevice device = Vulkan.getVkDevice();
        this.swapChainImages.forEach(image -> vkDestroyImageView(device, image.getImageView(), null));
        //the views are gone: a releaseSwapchain after a failed destroy (FSR's stop) must not destroy them again
        this.swapChainImages = new ArrayList<>();
        unbindGlIds();
        SwapchainFunctions.current().destroy(device, this.swapChainId);
        this.swapChainId = VK_NULL_HANDLE;
    }

    /**
     * 2026-11-30 (pc-sunlit crash, validation "image must be a valid VkImage handle"): with no swapchain (minimised window, FSR's
     * hand-over) the window's ids kept the destroyed images, and a screenshot from a client tick recorded a barrier and a copy on a
     * dead handle, which crashed the driver. Unbound, a read of the window finds no image and fails in Java (ScreenshotRecorderM).
     * createGlIds binds the same ids again.
     */
    private void unbindGlIds() {
        if (this.glIds != null) {
            for (int id : this.glIds) {
                GlTexture.setVulkanImage(id, null);
            }
        }
    }

    /**
     * FSR design 4.4: hands the swapchain over to FSR, which destroys it: its framebuffers and image views go and SwapChain
     * holds no swapchain until {@link #adopt}. Returns the handle. The device is idle.
     */
    public long releaseSwapchain() {
        if (!DYNAMIC_RENDERING) {
            this.destroyFramebuffers();
        }
        VkDevice device = Vulkan.getVkDevice();
        this.swapChainImages.forEach(image -> vkDestroyImageView(device, image.getImageView(), null));
        this.swapChainImages = new ArrayList<>();
        unbindGlIds();
        long swapchain = this.swapChainId;
        this.swapChainId = VK_NULL_HANDLE;
        return swapchain;
    }

    /**
     * FSR design 4.4: takes the swapchain FSR made in place of the one it was given (0: none) and its images through the
     * current functions. Same format and size, so the depth attachment stays.
     */
    public void adopt(long swapchain) {
        this.swapChainId = swapchain;
        if (swapchain == VK_NULL_HANDLE) {
            return;
        }
        takeImages(Vulkan.getVkDevice(), SwapchainFunctions.current());
        createGlIds();
    }

    /**
     * 2026-10-30 (audit): the ids of the previous images are reused (every recreation and adopt made new ones and kept the old,
     * pointing at destroyed images); ids beyond the new image count are deleted.
     */
    private void createGlIds() {
        int[] old = this.glIds;
        this.glIds = new int[this.swapChainImages.size()];

        for (int i = 0; i < this.swapChainImages.size(); i++) {
            int id = old != null && i < old.length ? old[i] : GlTexture.genTextureId();
            this.glIds[i] = id;
            GlTexture.bindIdToImage(id, this.swapChainImages.get(i));
        }
        if (old != null) {
            for (int i = this.glIds.length; i < old.length; i++) {
                GlTexture.setVulkanImage(old[i], null);
                GlTexture.glDeleteTextures(old[i]);
            }
        }
    }

    public int getColorAttachmentGlId() {
        return this.glIds[Renderer.getCurrentImage()];
    }

    /** The framebuffer map is read by the frame generation pacer thread too (beginRenderPass with an image index). */
    private synchronized void destroyFramebuffers() {
        this.FBO_map.forEach((pass, framebuffers) -> Arrays.stream(framebuffers).forEach(id -> vkDestroyFramebuffer(getVkDevice(), id, null)));
        this.FBO_map.clear();
    }

    private long[] createFramebuffers(long renderPass) {

        try (MemoryStack stack = MemoryStack.stackPush()) {

            long[] framebuffers = new long[this.swapChainImages.size()];

            for (int i = 0; i < this.swapChainImages.size(); ++i) {
                LongBuffer attachments = stack.longs(this.swapChainImages.get(i).getImageView(), this.depthAttachment.getImageView());

                LongBuffer pFramebuffer = stack.mallocLong(1);

                VkFramebufferCreateInfo framebufferInfo = VkFramebufferCreateInfo.calloc(stack);
                framebufferInfo.sType(VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO);
                framebufferInfo.renderPass(renderPass);
                framebufferInfo.width(this.width);
                framebufferInfo.height(this.height);
                framebufferInfo.layers(1);
                framebufferInfo.pAttachments(attachments);

                if (vkCreateFramebuffer(Vulkan.getVkDevice(), framebufferInfo, null, pFramebuffer) != VK_SUCCESS) {
                    throw new RuntimeException("Failed to create framebuffer");
                }

                framebuffers[i] = pFramebuffer.get(0);
            }

            return framebuffers;
        }
    }

    private void createDepthResources() {
        this.depthAttachment = VulkanImage.createDepthImage(depthFormat, this.width, this.height,
                MainDepthSnapshot.depthAttachmentUsage(),
                false, false);

        if (this.depthAttachmentGlId == -1) {
            this.depthAttachmentGlId = GlTexture.genTextureId();
        }
        GlTexture.bindIdToImage(this.depthAttachmentGlId, this.depthAttachment);
    }

    public int getDepthAttachmentGlId() {
        return this.depthAttachmentGlId;
    }

    @Override
    protected long getFramebufferId(RenderPass renderPass) {
        return getFramebufferId(renderPass.id, Renderer.getCurrentImage());
    }

    /** The framebuffer of swapchain image image for renderPass (created on first use). Any thread. */
    public synchronized long getFramebufferId(long renderPass, int image) {
        return this.FBO_map.computeIfAbsent(renderPass, id -> createFramebuffers(renderPass))[image];
    }

    /**
     * Frame generation's pacer (FG design 3.1): begins renderPass on swapchain image image. Unlike Framebuffer.beginRenderPass it records
     * no tracked layout transition and leaves the Renderer's bound pass alone, so it is safe off the render thread; the caller puts the
     * image (and the depth attachment) into the pass's initial layouts with its own barriers.
     */
    public void beginRenderPass(VkCommandBuffer commandBuffer, RenderPass renderPass, int image, MemoryStack stack) {
        beginRenderPass(commandBuffer, renderPass.getId(), image, stack);
    }

    /** As {@link #beginRenderPass(VkCommandBuffer, RenderPass, int, MemoryStack)}, by the render pass handle. */
    public void beginRenderPass(VkCommandBuffer commandBuffer, long renderPass, int image, MemoryStack stack) {
        VkRenderPassBeginInfo info = VkRenderPassBeginInfo.calloc(stack).sType$Default()
                .renderPass(renderPass)
                .framebuffer(getFramebufferId(renderPass, image))
                .pClearValues(VkClearValue.calloc(2, stack));
        info.renderArea().offset().set(0, 0);
        info.renderArea().extent().set(this.width, this.height);
        vkCmdBeginRenderPass(commandBuffer, info, VK_SUBPASS_CONTENTS_INLINE);
    }

    public void cleanUp() {
        GlFramebuffer.invalidateBorrowedAttachments();
        VkDevice device = Vulkan.getVkDevice();

        if (!DYNAMIC_RENDERING) {
            this.destroyFramebuffers();
        }

        destroySwapchain();
        unbindGlIds();

        if (this.depthAttachmentGlId != -1) {
            GlTexture.setVulkanImage(this.depthAttachmentGlId, null);
            this.depthAttachmentGlId = -1;
        }

        //null after a recreation at 0x0 (the window was minimised when the game closed)
        if (this.depthAttachment != null) {
            this.depthAttachment.free();
            this.depthAttachment = null;
        }
        this.createInfo.free();
        MemoryUtil.memFree(this.createInfoFamilies);
    }

    public long getId() {
        return this.swapChainId;
    }

    public List<VulkanImage> getImages() {
        return this.swapChainImages;
    }

    public long getImageId(int i) {
        return this.swapChainImages.get(i).getId();
    }

    public VkExtent2D getExtent() {
        return this.extent2D;
    }

    /** The current image; null while there is no swapchain (minimised window, FSR's hand-over), when ticks may still ask. */
    public VulkanImage getColorAttachment() {
        int image = Renderer.getCurrentImage();
        return image < this.swapChainImages.size() ? this.swapChainImages.get(image) : null;
    }

    /** Swapchain image image (the frame generation pacer presents by index; Renderer.getCurrentImage is the render thread's). */
    public VulkanImage getColorAttachment(int image) {
        return this.swapChainImages.get(image);
    }

    public long getImageView(int i) {
        return this.swapChainImages.get(i).getImageView();
    }

    private VkSurfaceFormatKHR getFormat(VkSurfaceFormatKHR.Buffer availableFormats) {
        List<VkSurfaceFormatKHR> list = availableFormats.stream().toList();

        VkSurfaceFormatKHR format = list.get(0);

        for (VkSurfaceFormatKHR availableFormat : list) {
            if (availableFormat.format() == VK_FORMAT_R8G8B8A8_UNORM && availableFormat.colorSpace() == VK_COLOR_SPACE_SRGB_NONLINEAR_KHR)
                return availableFormat;

            if (availableFormat.format() == VK_FORMAT_B8G8R8A8_UNORM && availableFormat.colorSpace() == VK_COLOR_SPACE_SRGB_NONLINEAR_KHR) {
                format = availableFormat;
            }
        }

        if (format.format() == VK_FORMAT_B8G8R8A8_UNORM)
            isBGRAformat = true;
        return format;
    }

    private int getPresentMode(IntBuffer availablePresentModes) {
        int requestedMode = vsync ? VK_PRESENT_MODE_FIFO_KHR : defUncappedMode;

        if (requestedMode == VK_PRESENT_MODE_FIFO_KHR)
            return VK_PRESENT_MODE_FIFO_KHR;

        for (int i = 0; i < availablePresentModes.capacity(); i++) {
            if (availablePresentModes.get(i) == requestedMode) {
                return requestedMode;
            }
        }

        Initializer.LOGGER.warn("Requested mode not supported: " + getDisplayModeString(requestedMode) + ": using VSync");
        return VK_PRESENT_MODE_FIFO_KHR;
    }

    private String getDisplayModeString(int requestedMode) {
        return switch (requestedMode) {
            case VK_PRESENT_MODE_IMMEDIATE_KHR -> "Immediate";
            case VK_PRESENT_MODE_MAILBOX_KHR -> "Mailbox (FastSync)";
            case VK_PRESENT_MODE_FIFO_RELAXED_KHR -> "FIFO Relaxed (Adaptive VSync)";
            default -> "FIFO (VSync)";
        };
    }

    private static VkExtent2D getExtent(VkSurfaceCapabilitiesKHR capabilities) {

        if (capabilities.currentExtent().width() != UINT32_MAX) {
            return capabilities.currentExtent();
        }

        IntBuffer width = stackGet().ints(0);
        IntBuffer height = stackGet().ints(0);

        glfwGetFramebufferSize(window, width, height);

        VkExtent2D actualExtent = VkExtent2D.mallocStack().set(width.get(0), height.get(0));

        VkExtent2D minExtent = capabilities.minImageExtent();
        VkExtent2D maxExtent = capabilities.maxImageExtent();

        actualExtent.width(MathUtil.clamp(minExtent.width(), maxExtent.width(), actualExtent.width()));
        actualExtent.height(MathUtil.clamp(minExtent.height(), maxExtent.height(), actualExtent.height()));

        return actualExtent;
    }

    private static int checkPresentMode(int... requestedModes) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var a = DeviceManager.querySurfaceProperties(vkDevice.getPhysicalDevice(), stack).presentModes;
            for (int dMode : requestedModes) {
                for (int i = 0; i < a.capacity(); i++) {
                    if (a.get(i) == dMode) {
                        return dMode;
                    }
                }
            }
            return VK_PRESENT_MODE_FIFO_KHR;
        }
    }

    public boolean isVsync() {
        return this.vsync;
    }

    public void setVsync(boolean vsync) {
        this.vsync = vsync;
    }

    public int getImagesNum() {
        return this.swapChainImages.size();
    }
}
