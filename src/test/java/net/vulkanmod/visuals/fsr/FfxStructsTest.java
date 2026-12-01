package net.vulkanmod.visuals.fsr;

import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryStack;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.lwjgl.system.MemoryUtil.*;

/** FSR design 4.2: the hand-written ffx struct layouts against the MSVC probe output. */
class FfxStructsTest {
    private static final Path PROBE = Path.of("tools", "fsr_layout_probe.txt");

    /** ffxCreateBackendVKDesc.vkDevice -> OFF_FFX_CREATE_BACKEND_VK_DESC_VK_DEVICE, VkQueueInfoFFXAPI -> SIZE_VK_QUEUE_INFO_FFXAPI. */
    private static String constantName(String probeName) {
        int dot = probeName.indexOf('.');
        String prefix = dot < 0 ? "SIZE_" : "OFF_";
        return prefix + snake(probeName.substring(0, dot < 0 ? probeName.length() : dot))
                + (dot < 0 ? "" : "_" + snake(probeName.substring(dot + 1)));
    }

    private static String snake(String name) {
        return name.replaceAll("([a-z0-9])([A-Z])", "$1_$2").replaceAll("([A-Z])([A-Z][a-z])", "$1_$2").toUpperCase();
    }

    @Test void layoutsMatchTheProbe() throws IOException, ReflectiveOperationException {
        List<String> lines = Files.readAllLines(PROBE).stream().map(String::strip).filter(l -> !l.isEmpty()).toList();
        assertFalse(lines.isEmpty());
        for (String line : lines) {
            String[] parts = line.split(" ");
            assertEquals(2, parts.length, line);
            Field f;
            try {
                f = FfxStructs.class.getField(constantName(parts[0]));
            } catch (NoSuchFieldException e) {
                throw new AssertionError("no constant " + constantName(parts[0]) + " for probe line " + line, e);
            }
            assertEquals(Integer.parseInt(parts[1]), f.getInt(null), parts[0]);
        }
    }

    @Test void writersPutValuesAtTheProbedOffsets() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            long cfg = FfxStructs.configureFrameGeneration(stack, 0xABCDL, true, false, 0, 7, 1920, 1080, 0x1122334455667788L);
            assertEquals(0x20002L, memGetLong(cfg));
            assertEquals(0L, memGetLong(cfg + 8));
            assertEquals(0xABCDL, memGetAddress(cfg + FfxStructs.OFF_FFX_CONFIGURE_DESC_FRAME_GENERATION_SWAP_CHAIN));
            assertEquals(1, memGetByte(cfg + FfxStructs.OFF_FFX_CONFIGURE_DESC_FRAME_GENERATION_FRAME_GENERATION_ENABLED));
            assertEquals(0, memGetByte(cfg + FfxStructs.OFF_FFX_CONFIGURE_DESC_FRAME_GENERATION_ALLOW_ASYNC_WORKLOADS));
            assertEquals(0L, memGetLong(cfg + FfxStructs.OFF_FFX_CONFIGURE_DESC_FRAME_GENERATION_HUD_LESS_COLOR));
            assertEquals(7, memGetInt(cfg + FfxStructs.OFF_FFX_CONFIGURE_DESC_FRAME_GENERATION_FLAGS));
            assertEquals(0, memGetByte(cfg + FfxStructs.OFF_FFX_CONFIGURE_DESC_FRAME_GENERATION_ONLY_PRESENT_GENERATED));
            assertEquals(1920, memGetInt(cfg + FfxStructs.OFF_FFX_CONFIGURE_DESC_FRAME_GENERATION_GENERATION_RECT + 8));
            assertEquals(1080, memGetInt(cfg + FfxStructs.OFF_FFX_CONFIGURE_DESC_FRAME_GENERATION_GENERATION_RECT + 12));
            assertEquals(0x1122334455667788L, memGetLong(cfg + FfxStructs.OFF_FFX_CONFIGURE_DESC_FRAME_GENERATION_FRAME_ID));

            long depth = FfxStructs.resource(stack, 0xD0L, 2, FfxStructs.FORMAT_R32_FLOAT, 2560, 1440, 1, 1, 0, 0, 4);
            long mv = FfxStructs.resource(stack, 0xE0L, 2, FfxStructs.FORMAT_R16G16_FLOAT, 2560, 1440, 1, 1, 0, 0, 4);
            long prep = FfxStructs.prepare(stack, 0x99L, 42L, 0, 0xC0DEL, 2560, 1440, 2560f, 1440f, 16.6f, 0.05f, 1024f,
                    1.2f, 1f, depth, mv);
            assertEquals(0x20004L, memGetLong(prep));
            assertEquals(0f, memGetFloat(prep + FfxStructs.OFF_FFX_DISPATCH_DESC_FRAME_GENERATION_PREPARE_JITTER_OFFSET));
            long jittered = FfxStructs.prepare(stack, 0L, 43L, 0, 0xC0DEL, 1280, 720, 0.25f, -0.375f, 1280f, 720f, 16.6f, 0.05f, 1024f,
                    1.2f, 1f, depth, mv);
            assertEquals(0.25f, memGetFloat(jittered + FfxStructs.OFF_FFX_DISPATCH_DESC_FRAME_GENERATION_PREPARE_JITTER_OFFSET));
            assertEquals(-0.375f, memGetFloat(jittered + FfxStructs.OFF_FFX_DISPATCH_DESC_FRAME_GENERATION_PREPARE_JITTER_OFFSET + 4));
            assertEquals(1280, memGetInt(jittered + FfxStructs.OFF_FFX_DISPATCH_DESC_FRAME_GENERATION_PREPARE_RENDER_SIZE));
            assertEquals(0x99L, memGetLong(prep + 8));
            assertEquals(42L, memGetLong(prep + FfxStructs.OFF_FFX_DISPATCH_DESC_FRAME_GENERATION_PREPARE_FRAME_ID));
            assertEquals(0xC0DEL, memGetAddress(prep + FfxStructs.OFF_FFX_DISPATCH_DESC_FRAME_GENERATION_PREPARE_COMMAND_LIST));
            assertEquals(2560, memGetInt(prep + FfxStructs.OFF_FFX_DISPATCH_DESC_FRAME_GENERATION_PREPARE_RENDER_SIZE));
            assertEquals(1440, memGetInt(prep + FfxStructs.OFF_FFX_DISPATCH_DESC_FRAME_GENERATION_PREPARE_RENDER_SIZE + 4));
            assertEquals(0f, memGetFloat(prep + FfxStructs.OFF_FFX_DISPATCH_DESC_FRAME_GENERATION_PREPARE_JITTER_OFFSET));
            assertEquals(1440f, memGetFloat(prep + FfxStructs.OFF_FFX_DISPATCH_DESC_FRAME_GENERATION_PREPARE_MOTION_VECTOR_SCALE + 4));
            assertEquals(16.6f, memGetFloat(prep + FfxStructs.OFF_FFX_DISPATCH_DESC_FRAME_GENERATION_PREPARE_FRAME_TIME_DELTA));
            assertEquals(1024f, memGetFloat(prep + FfxStructs.OFF_FFX_DISPATCH_DESC_FRAME_GENERATION_PREPARE_CAMERA_FAR));
            assertEquals(0xD0L, memGetAddress(prep + FfxStructs.OFF_FFX_DISPATCH_DESC_FRAME_GENERATION_PREPARE_DEPTH));
            assertEquals(FfxStructs.FORMAT_R32_FLOAT, memGetInt(prep + FfxStructs.OFF_FFX_DISPATCH_DESC_FRAME_GENERATION_PREPARE_DEPTH
                    + FfxStructs.OFF_FFX_API_RESOURCE_DESCRIPTION + FfxStructs.OFF_FFX_API_RESOURCE_DESCRIPTION_FORMAT));
            assertEquals(0xE0L, memGetAddress(prep + FfxStructs.OFF_FFX_DISPATCH_DESC_FRAME_GENERATION_PREPARE_MOTION_VECTORS));
            assertEquals(4, memGetInt(prep + FfxStructs.OFF_FFX_DISPATCH_DESC_FRAME_GENERATION_PREPARE_MOTION_VECTORS
                    + FfxStructs.OFF_FFX_API_RESOURCE_STATE));

            long gen = FfxStructs.dispatchFrameGeneration(stack, 0xC1L, depth, mv, true, 2560, 1440, 5L);
            assertEquals(0x20003L, memGetLong(gen));
            assertEquals(0xD0L, memGetAddress(gen + FfxStructs.OFF_FFX_DISPATCH_DESC_FRAME_GENERATION_PRESENT_COLOR));
            assertEquals(0xE0L, memGetAddress(gen + FfxStructs.OFF_FFX_DISPATCH_DESC_FRAME_GENERATION_OUTPUTS));
            assertEquals(0L, memGetAddress(gen + FfxStructs.OFF_FFX_DISPATCH_DESC_FRAME_GENERATION_OUTPUTS + FfxStructs.SIZE_FFX_API_RESOURCE));
            assertEquals(1, memGetInt(gen + FfxStructs.OFF_FFX_DISPATCH_DESC_FRAME_GENERATION_NUM_GENERATED_FRAMES));
            assertEquals(1, memGetByte(gen + FfxStructs.OFF_FFX_DISPATCH_DESC_FRAME_GENERATION_RESET));
            assertEquals(5L, memGetLong(gen + FfxStructs.OFF_FFX_DISPATCH_DESC_FRAME_GENERATION_FRAME_ID));
        }
    }

    @Test void swapchainModeChainsIntoTheSwapchainDesc() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            //FFX_API_CREATE_CONTEXT_DESC_TYPE_FGSWAPCHAIN_MODE_VK with composeOnPresentQueue = false: compose on the game queue
            long mode = FfxStructs.swapchainMode(stack, 0L, false);
            assertEquals(0x40010L, memGetLong(mode));
            assertEquals(0L, memGetLong(mode + 8));
            assertEquals(0, memGetByte(mode + FfxStructs.OFF_FFX_CREATE_CONTEXT_DESC_FRAME_GENERATION_SWAP_CHAIN_MODE_VK_COMPOSE_ON_PRESENT_QUEUE));
            assertEquals(1, memGetByte(FfxStructs.swapchainMode(stack, 0L, true)
                    + FfxStructs.OFF_FFX_CREATE_CONTEXT_DESC_FRAME_GENERATION_SWAP_CHAIN_MODE_VK_COMPOSE_ON_PRESENT_QUEUE));
            //the DLL walks the swapchain desc's pNext for it
            long chained = FfxStructs.swapchainMode(stack, 0x1234L, false);
            assertEquals(0x1234L, memGetAddress(chained + 8));
        }
    }

    @Test void upscaleWritersPutValuesAtTheProbedOffsets() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            //FFX_API_CREATE_CONTEXT_DESC_TYPE_UPSCALE, the backend desc chained behind it
            long create = FfxStructs.createUpscale(stack, 0xBEEFL, 0x118, 2560, 1440, 2560, 1440, 0x77L);
            assertEquals(0x10000L, memGetLong(create));
            assertEquals(0xBEEFL, memGetAddress(create + 8));
            assertEquals(0x118, memGetInt(create + FfxStructs.OFF_FFX_CREATE_CONTEXT_DESC_UPSCALE_FLAGS));
            assertEquals(2560, memGetInt(create + FfxStructs.OFF_FFX_CREATE_CONTEXT_DESC_UPSCALE_MAX_RENDER_SIZE));
            assertEquals(1440, memGetInt(create + FfxStructs.OFF_FFX_CREATE_CONTEXT_DESC_UPSCALE_MAX_UPSCALE_SIZE + 4));
            assertEquals(0x77L, memGetAddress(create + FfxStructs.OFF_FFX_CREATE_CONTEXT_DESC_UPSCALE_FP_MESSAGE));

            long colour = FfxStructs.resource(stack, 0xC0L, 2, FfxStructs.FORMAT_R8G8B8A8_UNORM, 1280, 720, 1, 1, 0, 0, 12);
            long depth = FfxStructs.resource(stack, 0xD0L, 2, FfxStructs.FORMAT_R32_FLOAT, 1280, 720, 1, 1, 0, 0, 12);
            long mv = FfxStructs.resource(stack, 0xE0L, 2, FfxStructs.FORMAT_R16G16_FLOAT, 1280, 720, 1, 1, 0, 0, 12);
            long out = FfxStructs.resource(stack, 0xF0L, 2, FfxStructs.FORMAT_R8G8B8A8_UNORM, 2560, 1440, 1, 1, 0,
                    FfxStructs.RESOURCE_USAGE_UAV, FfxStructs.RESOURCE_STATE_UNORDERED_ACCESS);
            long d = FfxStructs.dispatchUpscale(stack, new FfxStructs.UpscaleDispatch(0xC0DEL, colour, depth, mv, out, 0, 0, 0.25f, -0.125f,
                    1280f, 720f, 1280, 720, 2560, 1440, true, 0.5f, 16.6f, true, Float.MAX_VALUE, 0.05f, 1.2f, 1f, 2));
            assertEquals(0x10001L, memGetLong(d));
            assertEquals(0L, memGetLong(d + 8));
            assertEquals(0xC0DEL, memGetAddress(d + FfxStructs.OFF_FFX_DISPATCH_DESC_UPSCALE_COMMAND_LIST));
            assertEquals(0xC0L, memGetAddress(d + FfxStructs.OFF_FFX_DISPATCH_DESC_UPSCALE_COLOR));
            assertEquals(0xD0L, memGetAddress(d + FfxStructs.OFF_FFX_DISPATCH_DESC_UPSCALE_DEPTH));
            assertEquals(0xE0L, memGetAddress(d + FfxStructs.OFF_FFX_DISPATCH_DESC_UPSCALE_MOTION_VECTORS));
            assertEquals(0xF0L, memGetAddress(d + FfxStructs.OFF_FFX_DISPATCH_DESC_UPSCALE_OUTPUT));
            assertEquals(FfxStructs.RESOURCE_USAGE_UAV, memGetInt(d + FfxStructs.OFF_FFX_DISPATCH_DESC_UPSCALE_OUTPUT
                    + FfxStructs.OFF_FFX_API_RESOURCE_DESCRIPTION + FfxStructs.OFF_FFX_API_RESOURCE_DESCRIPTION_USAGE));
            //the optional inputs stay empty: no image
            assertEquals(0L, memGetAddress(d + FfxStructs.OFF_FFX_DISPATCH_DESC_UPSCALE_EXPOSURE));
            assertEquals(0L, memGetAddress(d + FfxStructs.OFF_FFX_DISPATCH_DESC_UPSCALE_REACTIVE));
            assertEquals(0L, memGetAddress(d + FfxStructs.OFF_FFX_DISPATCH_DESC_UPSCALE_TRANSPARENCY_AND_COMPOSITION));
            //2026-12-02: FsrMasks' two masks, when given, at their own fields
            long reactive = FfxStructs.resource(stack, 0xA1L, 2, FfxStructs.FORMAT_R32_FLOAT, 1280, 720, 1, 1, 0, 0, 12);
            long composition = FfxStructs.resource(stack, 0xA2L, 2, FfxStructs.FORMAT_R32_FLOAT, 1280, 720, 1, 1, 0, 0, 12);
            long masked = FfxStructs.dispatchUpscale(stack, new FfxStructs.UpscaleDispatch(0xC0DEL, colour, depth, mv, out, reactive, composition,
                    0f, 0f, 1280f, 720f, 1280, 720, 2560, 1440, false, 0f, 16.6f, false, Float.MAX_VALUE, 0.05f, 1.2f, 1f, 2));
            assertEquals(0xA1L, memGetAddress(masked + FfxStructs.OFF_FFX_DISPATCH_DESC_UPSCALE_REACTIVE));
            assertEquals(0xA2L, memGetAddress(masked + FfxStructs.OFF_FFX_DISPATCH_DESC_UPSCALE_TRANSPARENCY_AND_COMPOSITION));
            assertEquals(0L, memGetAddress(masked + FfxStructs.OFF_FFX_DISPATCH_DESC_UPSCALE_EXPOSURE));
            assertEquals(0.25f, memGetFloat(d + FfxStructs.OFF_FFX_DISPATCH_DESC_UPSCALE_JITTER_OFFSET));
            assertEquals(-0.125f, memGetFloat(d + FfxStructs.OFF_FFX_DISPATCH_DESC_UPSCALE_JITTER_OFFSET + 4));
            assertEquals(720f, memGetFloat(d + FfxStructs.OFF_FFX_DISPATCH_DESC_UPSCALE_MOTION_VECTOR_SCALE + 4));
            assertEquals(1280, memGetInt(d + FfxStructs.OFF_FFX_DISPATCH_DESC_UPSCALE_RENDER_SIZE));
            assertEquals(1440, memGetInt(d + FfxStructs.OFF_FFX_DISPATCH_DESC_UPSCALE_UPSCALE_SIZE + 4));
            assertEquals(1, memGetByte(d + FfxStructs.OFF_FFX_DISPATCH_DESC_UPSCALE_ENABLE_SHARPENING));
            assertEquals(0.5f, memGetFloat(d + FfxStructs.OFF_FFX_DISPATCH_DESC_UPSCALE_SHARPNESS));
            assertEquals(16.6f, memGetFloat(d + FfxStructs.OFF_FFX_DISPATCH_DESC_UPSCALE_FRAME_TIME_DELTA));
            assertEquals(1f, memGetFloat(d + FfxStructs.OFF_FFX_DISPATCH_DESC_UPSCALE_PRE_EXPOSURE));
            assertEquals(1, memGetByte(d + FfxStructs.OFF_FFX_DISPATCH_DESC_UPSCALE_RESET));
            assertEquals(Float.MAX_VALUE, memGetFloat(d + FfxStructs.OFF_FFX_DISPATCH_DESC_UPSCALE_CAMERA_NEAR));
            assertEquals(0.05f, memGetFloat(d + FfxStructs.OFF_FFX_DISPATCH_DESC_UPSCALE_CAMERA_FAR));
            assertEquals(1.2f, memGetFloat(d + FfxStructs.OFF_FFX_DISPATCH_DESC_UPSCALE_CAMERA_FOV_ANGLE_VERTICAL));
            assertEquals(1f, memGetFloat(d + FfxStructs.OFF_FFX_DISPATCH_DESC_UPSCALE_VIEW_SPACE_TO_METERS_FACTOR));
            assertEquals(2, memGetInt(d + FfxStructs.OFF_FFX_DISPATCH_DESC_UPSCALE_FLAGS));
        }
    }
}
