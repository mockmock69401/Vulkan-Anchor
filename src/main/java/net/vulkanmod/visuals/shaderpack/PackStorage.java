package net.vulkanmod.visuals.shaderpack;

import net.vulkanmod.visuals.vk.DeferredFree;
import net.vulkanmod.visuals.vk.VkContext;
import net.vulkanmod.visuals.vk.VkDescriptorRing;
import net.vulkanmod.visuals.vk.VkFrames;
import net.vulkanmod.visuals.vk.VkGpuBuffer;
import net.vulkanmod.visuals.vk.VkImage2D;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkBufferMemoryBarrier;
import org.lwjgl.vulkan.VkClearColorValue;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkDescriptorBufferInfo;
import org.lwjgl.vulkan.VkImageSubresourceRange;
import org.lwjgl.vulkan.VkMemoryBarrier;
import org.lwjgl.vulkan.VkWriteDescriptorSet;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.lwjgl.vulkan.VK10.*;

/**
 * Iris's shader storage buffers and custom images (shaders.properties {@code bufferObject.N} and {@code image.NAME}), one set a pack:
 * <ul>
 * <li>{@code bufferObject.<binding> = <bytes> [<relative> <scaleX> <scaleY>]}: a buffer of that many bytes (times the scaled render
 * size when relative), zeroed once and kept from frame to frame, bound in set 2 at its binding to every program that declares a
 * storage block there (PackGlslTranslator.storageBlock). A binding no property sizes gets a small zeroed buffer.</li>
 * <li>{@code image.<name> = <sampler> <format> <internalFormat> <pixelType> <clear> [<relative>] <width> <height> [<depth>]}: an image
 * the programs write and read as the image uniform {@code name} and sample as {@code sampler} (none: not sampled), 3D with a
 * depth, a fraction of the render size when relative, cleared to zero each frame when clear is true. It stays in the GENERAL
 * layout, so the descriptors that sample it say so (PackVk.GENERAL_VIEWS).</li>
 * </ul>
 * Writes are made visible to what follows by a memory barrier after each pass that may write them (barrier()).
 */
final class PackStorage {
    /** An image of {@code image.NAME}. */
    static final class Image {
        final String name, sampler;
        final int format;
        final boolean clear, relative, threeD;
        final float scaleX, scaleY;
        final int width, height, depth;
        VkImage2D image;

        Image(String name, String sampler, int format, boolean clear, boolean relative, float scaleX, float scaleY, int width, int height, int depth) {
            this.name = name;
            this.sampler = sampler;
            this.format = format;
            this.clear = clear;
            this.relative = relative;
            this.threeD = depth > 0;
            this.scaleX = scaleX;
            this.scaleY = scaleY;
            this.width = width;
            this.height = height;
            this.depth = depth;
        }
    }

    private record Sized(long bytes, boolean relative, float scaleX, float scaleY) {
    }

    private static final long DUMMY_BYTES = 256;
    /** The most a buffer object may take (Arc asks 96 MB twice). */
    private static final long MAX_BYTES = 512L << 20;

    private final DeferredFree deferred;
    private final Map<Integer, Sized> sizes = new LinkedHashMap<>();
    private final Map<Integer, VkGpuBuffer> buffers = new LinkedHashMap<>();
    private final Map<String, Image> images = new LinkedHashMap<>();
    private final Map<String, Image> samplers = new LinkedHashMap<>();
    private final List<VkGpuBuffer> fresh = new ArrayList<>();
    private final List<Image> freshImages = new ArrayList<>();
    private int renderWidth, renderHeight;

    private PackStorage(DeferredFree deferred) {
        this.deferred = deferred;
    }

    /** The buffer objects and images shaders.properties asks for (none: an empty set). */
    static PackStorage parse(PackProperties properties, DeferredFree deferred, List<String> notes) {
        PackStorage s = new PackStorage(deferred);
        for (Map.Entry<String, String> e : properties.entries().entrySet()) {
            String key = e.getKey().strip();
            String[] v = e.getValue().strip().split("\\s+");
            try {
                if (key.startsWith("bufferObject.")) {
                    int binding = Integer.parseInt(key.substring("bufferObject.".length()));
                    long bytes = Long.parseLong(v[0]);
                    boolean relative = v.length >= 4 && v[1].equalsIgnoreCase("true");
                    s.sizes.put(binding, new Sized(bytes, relative, relative ? Float.parseFloat(v[2]) : 1, relative ? Float.parseFloat(v[3]) : 1));
                } else if (key.startsWith("image.")) {
                    String name = key.substring("image.".length());
                    // sampler format internalFormat pixelType clear [relative] sizes...
                    if (v.length < 7) throw new IllegalArgumentException("too few values");
                    int format = PackVk.format(v[2]);
                    boolean clear = v[4].equalsIgnoreCase("true");
                    int at = 5;
                    boolean relative = false;
                    if (v[5].equalsIgnoreCase("true") || v[5].equalsIgnoreCase("false")) {
                        relative = v[5].equalsIgnoreCase("true");
                        at = 6;
                    }
                    Image image;
                    if (relative) {
                        image = new Image(name, v[0], format, clear, true, Float.parseFloat(v[at]), Float.parseFloat(v[at + 1]), 0, 0, 0);
                    } else {
                        int depth = v.length > at + 2 ? Integer.parseInt(v[at + 2]) : 0;
                        image = new Image(name, v[0], format, clear, false, 1, 1, Integer.parseInt(v[at]), Integer.parseInt(v[at + 1]), depth);
                    }
                    s.images.put(name, image);
                    if (!v[0].equalsIgnoreCase("none")) s.samplers.put(v[0], image);
                }
            } catch (RuntimeException bad) {
                notes.add(key + " is not understood: " + e.getValue().strip());
            }
        }
        return s;
    }

    /** Storage blocks at these bindings are declared: each gets a buffer, a small zeroed one when no property sizes it. */
    void require(int[] bindings) {
        for (int b : bindings) this.sizes.putIfAbsent(b, new Sized(DUMMY_BYTES, false, 1, 1));
    }

    boolean empty() {
        return this.sizes.isEmpty() && this.images.isEmpty();
    }

    /** The image uniform of this name, or null. */
    Image image(String name) {
        return this.images.get(name);
    }

    /** Whether a program's image uniform is one of the pack's custom images, bound as a storage image. */
    static boolean customImage(PackStorage objects, PackGlslTranslator.Opaque o) {
        return objects != null && PackPost.imageType(o.type()) && objects.image(o.name()) != null;
    }

    /** The image sampled under this sampler name, or null. */
    Image sampled(String samplerName) {
        return this.samplers.get(samplerName);
    }

    /** Makes what this render size needs: the buffers once (relative ones again when the size changes) and the images. */
    void ensure(int width, int height) {
        boolean resized = width != this.renderWidth || height != this.renderHeight;
        this.renderWidth = width;
        this.renderHeight = height;
        for (Map.Entry<Integer, Sized> e : this.sizes.entrySet()) {
            Sized z = e.getValue();
            VkGpuBuffer old = this.buffers.get(e.getKey());
            if (old != null && !(z.relative() && resized)) continue;
            long bytes = z.relative() ? (long) (z.bytes() * Math.ceil(width * z.scaleX()) * Math.ceil(height * z.scaleY())) : z.bytes();
            bytes = Math.max(4, Math.min(MAX_BYTES, (bytes + 3) / 4 * 4));
            if (old != null) this.deferred.retire(old::free, VkFrames.serial());
            VkGpuBuffer b = VkGpuBuffer.device(bytes, VK_BUFFER_USAGE_STORAGE_BUFFER_BIT | VK_BUFFER_USAGE_TRANSFER_DST_BIT);
            this.buffers.put(e.getKey(), b);
            this.fresh.add(b);
        }
        for (Image i : this.images.values()) {
            if (i.image != null && !(i.relative && resized)) continue;
            if (i.image != null) {
                VkImage2D old = i.image;
                PackVk.GENERAL_VIEWS.remove(old.sampledView());
                this.deferred.retire(old::free, VkFrames.serial());
            }
            int usage = VK_IMAGE_USAGE_STORAGE_BIT | VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT;
            if (i.threeD) {
                i.image = VkImage2D.create3D(i.format, i.width, i.height, i.depth, usage);
            } else {
                int w = i.relative ? Math.max(1, (int) Math.ceil(width * i.scaleX)) : i.width;
                int h = i.relative ? Math.max(1, (int) Math.ceil(height * i.scaleY)) : i.height;
                i.image = VkImage2D.create(i.format, w, h, 1, usage);
            }
            PackVk.GENERAL_VIEWS.add(i.image.sampledView());
            this.freshImages.add(i);
        }
    }

    /** Outside any render pass, at the frame's start: zeroes new buffers and images, and clears the images that ask it each frame. */
    void beginFrame(VkCommandBuffer cmd) {
        if (empty()) return;
        for (VkGpuBuffer b : this.fresh) vkCmdFillBuffer(cmd, b.handle(), 0, VK_WHOLE_SIZE, 0);
        this.fresh.clear();
        for (Image i : this.freshImages) {
            i.image.transitionFromUndefined(cmd, VK_IMAGE_LAYOUT_GENERAL, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT,
                    VK_ACCESS_TRANSFER_WRITE_BIT);
            clear(cmd, i);
        }
        for (Image i : this.images.values()) if (i.clear && !this.freshImages.contains(i)) clear(cmd, i);
        this.freshImages.clear();
        barrier(cmd);
    }

    private static void clear(VkCommandBuffer cmd, Image i) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkClearColorValue zero = VkClearColorValue.calloc(stack);
            VkImageSubresourceRange range = VkImageSubresourceRange.calloc(stack).aspectMask(VK_IMAGE_ASPECT_COLOR_BIT).levelCount(1).layerCount(1);
            vkCmdClearColorImage(cmd, i.image.handle(), VK_IMAGE_LAYOUT_GENERAL, zero, range);
        }
    }

    /** What every shader stage wrote to the buffers and images, visible to every later read and write. */
    static void barrier(VkCommandBuffer cmd) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkMemoryBarrier.Buffer b = VkMemoryBarrier.calloc(1, stack).sType$Default()
                    .srcAccessMask(VK_ACCESS_SHADER_WRITE_BIT | VK_ACCESS_TRANSFER_WRITE_BIT)
                    .dstAccessMask(VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_SHADER_WRITE_BIT);
            int stages = VK_PIPELINE_STAGE_VERTEX_SHADER_BIT | VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT | VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT;
            vkCmdPipelineBarrier(cmd, stages | VK_PIPELINE_STAGE_TRANSFER_BIT, stages, 0, b, (VkBufferMemoryBarrier.Buffer) null, null);
        }
    }

    /** A set 2 layout of storage buffers at these bindings, seen by these stages. */
    static long setLayout(int[] bindings, int stages) {
        int[] types = new int[bindings.length];
        java.util.Arrays.fill(types, VK_DESCRIPTOR_TYPE_STORAGE_BUFFER);
        return PackVk.setLayout(bindings, types, stages);
    }

    /** Set 2 of a program: its storage buffers (every binding was require()d). Call after ensure(). */
    long set(long layout, int[] bindings) {
        long set = VkDescriptorRing.INSTANCE.allocate(layout);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkWriteDescriptorSet.Buffer w = VkWriteDescriptorSet.calloc(bindings.length, stack);
            for (int i = 0; i < bindings.length; i++) {
                VkGpuBuffer b = this.buffers.get(bindings[i]);
                VkDescriptorBufferInfo.Buffer info = VkDescriptorBufferInfo.calloc(1, stack).buffer(b.handle()).offset(0).range(VK_WHOLE_SIZE);
                w.get(i).sType$Default().dstSet(set).dstBinding(bindings[i]).descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_BUFFER).descriptorCount(1)
                        .pBufferInfo(info);
            }
            if (bindings.length > 0) vkUpdateDescriptorSets(VkContext.device(), w, null);
        }
        return set;
    }

    /** Frees everything once no submitted frame can use it. */
    void free() {
        List<VkGpuBuffer> b = new ArrayList<>(this.buffers.values());
        List<VkImage2D> i = new ArrayList<>();
        for (Image image : this.images.values()) {
            if (image.image != null) {
                i.add(image.image);
                PackVk.GENERAL_VIEWS.remove(image.image.sampledView());
            }
        }
        this.buffers.clear();
        this.deferred.retire(() -> {
            for (VkGpuBuffer x : b) x.free();
            for (VkImage2D x : i) x.free();
        }, VkFrames.serial());
    }

}
