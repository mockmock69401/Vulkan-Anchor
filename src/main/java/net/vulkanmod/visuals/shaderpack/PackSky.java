package net.vulkanmod.visuals.shaderpack;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.DimensionSpecialEffects;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.material.FogType;
import net.minecraft.world.phys.Vec3;
import net.vulkanmod.gl.GlTexture;
import net.vulkanmod.visuals.vk.VkFrames;
import net.vulkanmod.vulkan.texture.VulkanImage;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;

/**
 * The sky for a running pack's gbuffers_skybasic and gbuffers_skytextured (spec 2.1 row 1), in vanilla's entity vertex layout
 * (PackEntityCapture.STRIDE) so the entity passes draw it. LevelRendererPackSkyMixin builds it at renderSky, which Vulkan Anchor's
 * picture then leaves out, and FogRendererPackSkyMixin clears that picture to transparent black, so PackPost's merge lays only what
 * the game draws after (clouds, rain) over the pack's sky.
 * <ul>
 * <li>SKY: a sphere around the camera in the sky colour, as Iris's sky with its horizon covers the whole view (packs work their sky
 * out per pixel from the view direction), then vanilla's 1500 stars (seed 10842, grey: packs tell them by colour) at the star
 * brightness, turned with the sun.</li>
 * <li>SKY_TEXTURED: vanilla's sun and moon quads (sun.png, the moon's phase of moon_phases.png), 100 blocks out on the celestial
 * path with the pack's sunPathRotation (Iris turns the sky by it, as PackUniforms' sunPosition does), at 1 - rain, added.</li>
 * </ul>
 */
public final class PackSky {
    private static final ResourceLocation SUN = new ResourceLocation("textures/environment/sun.png");
    private static final ResourceLocation MOON = new ResourceLocation("textures/environment/moon_phases.png");
    private static final float DOME = 100;
    private static final int RINGS = 12, SEGMENTS = 24;
    private static float[] stars;
    private static ByteBuffer data;
    private static int vertices, batches;
    private static final int[] first = new int[4], count = new int[4], kind = new int[4], blend = new int[4];
    private static final long[] view = new long[4], sampler = new long[4];
    private static long serial = Long.MIN_VALUE;

    private PackSky() {
    }

    /**
     * Whether the game draws a sky the pack can take this frame: an overworld-type sky, the camera not in lava or powder snow and
     * not blinded (LevelRenderer.renderSky's own tests).
     */
    public static boolean shows(Camera camera) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || level.effects().skyType() != DimensionSpecialEffects.SkyType.NORMAL) return false;
        FogType fluid = camera.getFluidInCamera();
        if (fluid == FogType.POWDER_SNOW || fluid == FogType.LAVA) return false;
        return !(camera.getEntity() instanceof LivingEntity living
                && (living.hasEffect(MobEffects.BLINDNESS) || living.hasEffect(MobEffects.DARKNESS)));
    }

    /** LevelRendererPackSkyMixin and FogRendererPackSkyMixin: whether the running pack draws this frame's sky. */
    public static boolean takes(Camera camera) {
        return PackRuntime.drawsSky() && shows(camera);
    }

    /** LevelRendererPackSkyMixin, at renderSky: this frame's sky geometry. */
    public static void build(Camera camera, float partialTick) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) return;
        VulkanImage sun = image(SUN), moon = image(MOON);
        if (sun == null || moon == null) return;
        if (data == null) data = MemoryUtil.memAlloc(512 * 1024);
        vertices = 0;
        batches = 0;
        serial = VkFrames.serial();

        Vec3 sky = level.getSkyColor(camera.getPosition(), partialTick);
        int skyColour = rgba((float) sky.x, (float) sky.y, (float) sky.z, 1);
        int start = vertices;
        dome(skyColour);
        float rain = 1 - level.getRainLevel(partialTick);
        float spr = PackRuntime.sunPathRotation();
        Matrix4f celestial = new Matrix4f().rotateY((float) Math.toRadians(-90)).rotateZ((float) Math.toRadians(spr))
                .rotateX((float) Math.toRadians(level.getTimeOfDay(partialTick) * 360.0f));
        float brightness = level.getStarBrightness(partialTick) * rain;
        if (brightness > 0) stars(celestial, rgba(brightness, brightness, brightness, brightness));
        batch(start, PackEntityCapture.SKY, PackEntityCapture.ALPHA, sun);

        start = vertices;
        int white = rgba(1, 1, 1, rain);
        quad(celestial, new float[]{-30, 100, -30, 30, 100, -30, 30, 100, 30, -30, 100, 30}, new float[]{0, 0, 1, 0, 1, 1, 0, 1}, white);
        batch(start, PackEntityCapture.SKY_TEXTURED, PackEntityCapture.ADDITIVE, sun);
        start = vertices;
        int phase = level.getMoonPhase();
        float u0 = (phase % 4) / 4f, v0 = (phase / 4 % 2) / 2f, u1 = (phase % 4 + 1) / 4f, v1 = (phase / 4 % 2 + 1) / 2f;
        quad(celestial, new float[]{-20, -100, 20, 20, -100, 20, 20, -100, -20, -20, -100, -20}, new float[]{u1, v1, u0, v1, u0, v0, u1, v0}, white);
        batch(start, PackEntityCapture.SKY_TEXTURED, PackEntityCapture.ADDITIVE, moon);
    }

    /** This frame's (serial) sky; empty for another frame's. */
    static PackEntityCapture.Frame frame(long frameSerial) {
        if (frameSerial != serial || vertices == 0) return PackEntityCapture.Frame.EMPTY;
        return new PackEntityCapture.Frame(MemoryUtil.memAddress(data), vertices, batches, first, count, kind, blend, view, sampler);
    }

    private static VulkanImage image(ResourceLocation location) {
        AbstractTexture texture = Minecraft.getInstance().getTextureManager().getTexture(location);
        GlTexture gl = texture == null ? null : GlTexture.getTexture(texture.getId());
        VulkanImage image = gl == null ? null : gl.getVulkanImage();
        return image == null || image.getImageView() == 0 ? null : image;
    }

    private static void batch(int start, int k, int b, VulkanImage texture) {
        if (vertices == start) return;
        first[batches] = start;
        count[batches] = vertices - start;
        kind[batches] = k;
        blend[batches] = b;
        view[batches] = texture.getImageView();
        sampler[batches] = texture.getSampler();
        batches++;
    }

    /** A sphere of DOME blocks around the camera, as triangles. */
    private static void dome(int colour) {
        for (int r = 0; r < RINGS; r++) {
            double t0 = Math.PI * r / RINGS, t1 = Math.PI * (r + 1) / RINGS;
            for (int s = 0; s < SEGMENTS; s++) {
                double p0 = 2 * Math.PI * s / SEGMENTS, p1 = 2 * Math.PI * (s + 1) / SEGMENTS;
                float[] a = point(t0, p0), b = point(t0, p1), c = point(t1, p1), d = point(t1, p0);
                vertex(a[0], a[1], a[2], 0, 0, colour);
                vertex(b[0], b[1], b[2], 0, 0, colour);
                vertex(c[0], c[1], c[2], 0, 0, colour);
                vertex(c[0], c[1], c[2], 0, 0, colour);
                vertex(d[0], d[1], d[2], 0, 0, colour);
                vertex(a[0], a[1], a[2], 0, 0, colour);
            }
        }
    }

    private static float[] point(double theta, double phi) {
        return new float[]{(float) (DOME * Math.sin(theta) * Math.cos(phi)), (float) (DOME * Math.cos(theta)),
                (float) (DOME * Math.sin(theta) * Math.sin(phi))};
    }

    /** Vanilla's stars (LevelRenderer.drawStars), each a quad of four corners. */
    private static void stars(Matrix4f celestial, int colour) {
        if (stars == null) stars = starCorners();
        Vector3f v = new Vector3f();
        for (int q = 0; q < stars.length / 12; q++) {
            float[] corner = new float[12];
            for (int c = 0; c < 4; c++) {
                v.set(stars[q * 12 + c * 3], stars[q * 12 + c * 3 + 1], stars[q * 12 + c * 3 + 2]);
                celestial.transformPosition(v);
                corner[c * 3] = v.x;
                corner[c * 3 + 1] = v.y;
                corner[c * 3 + 2] = v.z;
            }
            for (int c : new int[]{0, 1, 2, 2, 3, 0}) vertex(corner[c * 3], corner[c * 3 + 1], corner[c * 3 + 2], 0, 0, colour);
        }
    }

    /** LevelRenderer.drawStars' quads, before the sky's rotation: 12 floats each. */
    static float[] starCorners() {
        RandomSource random = RandomSource.create(10842L);
        float[] out = new float[1500 * 12];
        int n = 0;
        for (int i = 0; i < 1500; i++) {
            double x = random.nextFloat() * 2.0F - 1.0F;
            double y = random.nextFloat() * 2.0F - 1.0F;
            double z = random.nextFloat() * 2.0F - 1.0F;
            double size = 0.15F + random.nextFloat() * 0.1F;
            double lengthSq = x * x + y * y + z * z;
            if (lengthSq < 1.0 && lengthSq > 0.01) {
                lengthSq = 1.0 / Math.sqrt(lengthSq);
                x *= lengthSq;
                y *= lengthSq;
                z *= lengthSq;
                double cx = x * 100.0, cy = y * 100.0, cz = z * 100.0;
                double yaw = Math.atan2(x, z), sinYaw = Math.sin(yaw), cosYaw = Math.cos(yaw);
                double pitch = Math.atan2(Math.sqrt(x * x + z * z), y), sinPitch = Math.sin(pitch), cosPitch = Math.cos(pitch);
                double roll = random.nextDouble() * Math.PI * 2.0, sinRoll = Math.sin(roll), cosRoll = Math.cos(roll);
                for (int j = 0; j < 4; j++) {
                    double a = ((j & 2) - 1) * size;
                    double b = ((j + 1 & 2) - 1) * size;
                    double rolledA = a * cosRoll - b * sinRoll;
                    double rolledB = b * cosRoll + a * sinRoll;
                    double up = rolledA * sinPitch + 0.0 * cosPitch;
                    double across = 0.0 * sinPitch - rolledA * cosPitch;
                    double dx = across * sinYaw - rolledB * cosYaw;
                    double dz = rolledB * sinYaw + across * cosYaw;
                    out[n++] = (float) (cx + dx);
                    out[n++] = (float) (cy + up);
                    out[n++] = (float) (cz + dz);
                }
            }
        }
        return java.util.Arrays.copyOf(out, n);
    }

    private static void quad(Matrix4f celestial, float[] corners, float[] uv, int colour) {
        Vector3f v = new Vector3f();
        for (int c : new int[]{0, 1, 2, 2, 3, 0}) {
            v.set(corners[c * 3], corners[c * 3 + 1], corners[c * 3 + 2]);
            celestial.transformPosition(v);
            vertex(v.x, v.y, v.z, uv[c * 2], uv[c * 2 + 1], colour);
        }
    }

    /** One vertex in vanilla's entity layout: no overlay (0, 10), full light, the normal up. */
    private static void vertex(float x, float y, float z, float u, float v, int colour) {
        int bytes = (vertices + 1) * PackEntityCapture.STRIDE;
        if (data.capacity() < bytes) {
            ByteBuffer bigger = MemoryUtil.memAlloc(Math.max(bytes, data.capacity() * 2));
            MemoryUtil.memCopy(MemoryUtil.memAddress(data), MemoryUtil.memAddress(bigger), (long) vertices * PackEntityCapture.STRIDE);
            MemoryUtil.memFree(data);
            data = bigger;
        }
        long a = MemoryUtil.memAddress(data) + (long) vertices * PackEntityCapture.STRIDE;
        MemoryUtil.memPutFloat(a, x);
        MemoryUtil.memPutFloat(a + 4, y);
        MemoryUtil.memPutFloat(a + 8, z);
        MemoryUtil.memPutInt(a + 12, colour);
        MemoryUtil.memPutFloat(a + 16, u);
        MemoryUtil.memPutFloat(a + 20, v);
        MemoryUtil.memPutShort(a + 24, (short) 0);
        MemoryUtil.memPutShort(a + 26, (short) 10);
        MemoryUtil.memPutShort(a + 28, (short) 240);
        MemoryUtil.memPutShort(a + 30, (short) 240);
        MemoryUtil.memPutByte(a + 32, (byte) 0);
        MemoryUtil.memPutByte(a + 33, (byte) 127);
        MemoryUtil.memPutByte(a + 34, (byte) 0);
        MemoryUtil.memPutByte(a + 35, (byte) 0);
        vertices++;
    }

    /** RGBA bytes in memory order (vanilla's colour attribute, little-endian int). */
    private static int rgba(float r, float g, float b, float a) {
        int ri = Math.round(Math.max(0, Math.min(1, r)) * 255), gi = Math.round(Math.max(0, Math.min(1, g)) * 255);
        int bi = Math.round(Math.max(0, Math.min(1, b)) * 255), ai = Math.round(Math.max(0, Math.min(1, a)) * 255);
        return ri | gi << 8 | bi << 16 | ai << 24;
    }
}
