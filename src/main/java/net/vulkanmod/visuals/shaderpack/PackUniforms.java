package net.vulkanmod.visuals.shaderpack;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.BiomeTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.material.FogType;
import net.minecraft.world.phys.Vec3;
import net.vulkanmod.loader.Loader;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector4f;

import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The values of a pack's uniforms (spec 5.2), worked out once a frame from the game, then written into each program's
 * uniform block at the offsets the translator gave ({@link PackGlslTranslator.Uniform}). Values are doubles by name: a
 * scalar, a vector, or a matrix as 16 (or 9) column-major numbers. Custom uniforms of {@code shaders.properties} are
 * evaluated over them ({@link PackExpressions}). A uniform no source knows keeps its declared value, else zero.
 */
public final class PackUniforms {
    private final Map<String, double[]> values = new HashMap<>();
    private final PackExpressions custom;
    private final float sunPathRotation;
    private final float shadowDistance;
    private final float shadowIntervalSize;
    private long lastNanos;
    private double counterSeconds;
    private int frameCounter;
    private double wetness;
    private double[] eyeBrightnessSmooth;
    private Matrix4f previousModelView, previousProjection;
    /** 2026-12-10: the last LOD frame's near and far planes, and DH's projection of the frame before (Iris's dhPreviousProjection). */
    private float dhNear, dhFar;
    private Matrix4f previousDhProjection;
    private Vec3 previousCamera;
    /** The names custom uniforms may compare {@code biome} and {@code biome_precipitation} with, for the level's biome registry. */
    private final Map<String, double[]> biomeNames = new HashMap<>();
    private Registry<Biome> biomeNamesFor;

    public PackUniforms(PackExpressions custom, Map<String, String> settings) {
        this.custom = custom;
        this.sunPathRotation = parseFloat(settings.get("sunPathRotation"), 0);
        this.shadowDistance = parseFloat(settings.get("shadowDistance"), 160);
        this.shadowIntervalSize = parseFloat(settings.get("shadowIntervalSize"), 2);
    }

    /** The pack's sunPathRotation, degrees. */
    float sunPathRotation() {
        return this.sunPathRotation;
    }

    static float parseFloat(String s, float fallback) {
        if (s == null) return fallback;
        try {
            return Float.parseFloat(s.trim().replaceAll("[fF]$", ""));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    public Map<String, double[]> values() {
        return this.values;
    }

    /**
     * This frame's values. {@code projection} and {@code modelView} are the level's GL projection and view rotation, as the
     * world renderer drew with them.
     */
    public void update(Minecraft mc, Matrix4fc projection, Matrix4fc modelView, int width, int height) {
        ClientLevel level = mc.level;
        LocalPlayer player = mc.player;
        Camera camera = mc.gameRenderer.getMainCamera();
        float partial = mc.getFrameTime();
        long now = System.nanoTime();
        double frameSeconds = this.lastNanos == 0 ? 1.0 / 60 : Math.min(1.0, (now - this.lastNanos) / 1e9);
        this.lastNanos = now;
        this.counterSeconds = (this.counterSeconds + frameSeconds) % 3600.0;
        this.frameCounter = (this.frameCounter + 1) % 720720;
        Map<String, double[]> v = this.values;
        v.clear();

        put("viewWidth", width);
        put("viewHeight", height);
        put("aspectRatio", (double) width / height);
        put("near", 0.05);
        put("far", mc.options.getEffectiveRenderDistance() * 16.0);
        put("frameTimeCounter", this.counterSeconds);
        put("frameTime", frameSeconds);
        put("frameCounter", this.frameCounter);
        put("screenBrightness", mc.options.gamma().get());
        put("hideGUI", mc.options.hideGui ? 1 : 0);
        put("renderStage", 0);
        put("atlasSize", 1024, 1024);

        Vec3 cam = camera.getPosition();
        if (this.previousCamera == null) this.previousCamera = cam;
        put("cameraPosition", cam.x, cam.y, cam.z);
        put("previousCameraPosition", this.previousCamera.x, this.previousCamera.y, this.previousCamera.z);
        put("cameraPositionInt", Math.floor(cam.x), Math.floor(cam.y), Math.floor(cam.z));
        put("cameraPositionFract", cam.x - Math.floor(cam.x), cam.y - Math.floor(cam.y), cam.z - Math.floor(cam.z));
        put("previousCameraPositionInt", Math.floor(this.previousCamera.x), Math.floor(this.previousCamera.y), Math.floor(this.previousCamera.z));
        put("previousCameraPositionFract", this.previousCamera.x - Math.floor(this.previousCamera.x),
                this.previousCamera.y - Math.floor(this.previousCamera.y), this.previousCamera.z - Math.floor(this.previousCamera.z));
        put("eyeAltitude", cam.y);
        this.previousCamera = cam;

        Matrix4f[] split = withoutBobbing(projection);
        // Vanilla's far plane (VulkanMod's is infinite): Iris gives packs this one
        Matrix4f proj = withFar(split[0], mc.gameRenderer.getRenderDistance() * 4.0f), mv = split[1].mul(modelView);
        put("hz_GameDepthScale", depthScale(split[0], proj));
        if (this.previousModelView == null) {
            this.previousModelView = new Matrix4f(mv);
            this.previousProjection = new Matrix4f(proj);
        }
        putMatrix("gbufferModelView", mv);
        putMatrix("gbufferModelViewInverse", new Matrix4f(mv).invert());
        putMatrix("gbufferProjection", proj);
        putMatrix("gbufferProjectionInverse", new Matrix4f(proj).invert());
        putMatrix("gbufferPreviousModelView", this.previousModelView);
        putMatrix("gbufferPreviousProjection", this.previousProjection);
        this.previousModelView = mv;
        this.previousProjection = proj;
        putDistantHorizons(split[0]);

        if (level != null) {
            long dayTime = level.getDayTime();
            put("worldTime", Math.floorMod(dayTime, 24000L));
            put("worldDay", Math.floorDiv(dayTime, 24000L));
            put("moonPhase", level.getMoonPhase());
            float skyAngle = level.getTimeOfDay(partial);
            double sunAngle = skyAngle < 0.75f ? skyAngle + 0.25f : skyAngle - 0.75f;
            put("sunAngle", sunAngle);
            put("shadowAngle", sunAngle <= 0.5 ? sunAngle : sunAngle - 0.5);
            Vector4f sun = celestial(mv, skyAngle, 100), moon = celestial(mv, skyAngle, -100);
            put("sunPosition", sun.x, sun.y, sun.z);
            put("moonPosition", moon.x, moon.y, moon.z);
            Vector4f light = sunAngle <= 0.5 ? sun : moon;
            put("shadowLightPosition", light.x, light.y, light.z);
            Vector4f up = new Matrix4f(mv).rotateY((float) Math.toRadians(-90)).transform(new Vector4f(0, 100, 0, 0));
            put("upPosition", up.x, up.y, up.z);
            shadowMatrices(skyAngle, sunAngle, cam);

            float rain = level.getRainLevel(partial);
            put("rainStrength", rain);
            put("thunderStrength", level.getThunderLevel(partial));
            this.wetness += (rain - this.wetness) * (1 - Math.exp(-frameSeconds / 30.0));
            put("wetness", this.wetness);
            Vec3 sky = level.getSkyColor(cam, partial);
            put("skyColor", sky.x, sky.y, sky.z);

            BlockPos eye = BlockPos.containing(cam);
            biomes(level, eye);
            double block = level.getBrightness(LightLayer.BLOCK, eye) * 16.0, skyLight = level.getBrightness(LightLayer.SKY, eye) * 16.0;
            put("eyeBrightness", block, skyLight);
            if (this.eyeBrightnessSmooth == null) this.eyeBrightnessSmooth = new double[]{block, skyLight};
            double k = 1 - Math.exp(-frameSeconds / 0.5);
            this.eyeBrightnessSmooth[0] += (block - this.eyeBrightnessSmooth[0]) * k;
            this.eyeBrightnessSmooth[1] += (skyLight - this.eyeBrightnessSmooth[1]) * k;
            put("eyeBrightnessSmooth", Math.round(this.eyeBrightnessSmooth[0]), Math.round(this.eyeBrightnessSmooth[1]));
        }
        float[] fog = RenderSystem.getShaderFogColor();
        put("fogColor", fog[0], fog[1], fog[2]);
        put("fogStart", RenderSystem.getShaderFogStart());
        put("fogEnd", RenderSystem.getShaderFogEnd());
        put("fogDensity", 1.0 / Math.max(1.0, RenderSystem.getShaderFogEnd()));
        // gl_Fog (hz_Fog: color, density, start, end, scale) as the compatibility profile gives it; all zero, Solas's modded fog
        // (strength from gl_Fog.end) filled the whole picture with the fog colour
        double fogStart = RenderSystem.getShaderFogStart(), fogEnd = RenderSystem.getShaderFogEnd();
        v.put("hz_Fog", new double[]{fog[0], fog[1], fog[2], fog[3], 1.0 / Math.max(1.0, fogEnd), fogStart, fogEnd,
                1.0 / Math.max(1e-4, fogEnd - fogStart)});
        FogType fluid = camera.getFluidInCamera();
        put("isEyeInWater", switch (fluid) {
            case WATER -> 1;
            case LAVA -> 2;
            case POWDER_SNOW -> 3;
            default -> 0;
        });
        if (player != null) {
            MobEffectInstance blindness = player.getEffect(MobEffects.BLINDNESS);
            put("blindness", blindness == null ? 0 : Math.min(1.0, blindness.getDuration() / 20.0));
            MobEffectInstance darkness = player.getEffect(MobEffects.DARKNESS);
            put("darknessFactor", darkness == null ? 0 : darkness.getFactorData().map(d -> (double) d.getFactor(player, partial)).orElse(0.0));
            put("nightVision", player.hasEffect(MobEffects.NIGHT_VISION) ? GameRenderer.getNightVisionScale(player, partial) : 0);
            put("playerMood", player.getCurrentMood());
            put("isSneaking", player.isCrouching() ? 1 : 0);
            put("isSprinting", player.isSprinting() ? 1 : 0);
            put("is_on_ground", player.onGround() ? 1 : 0);
            irisPlayer(mc, player, cam, partial);
        }
        put("firstPersonCamera", mc.options.getCameraType().isFirstPerson() ? 1 : 0);
        put("lightningBoltPosition", 0, 0, 0, 0);
        put("isRightHanded", mc.options.mainHand().get() == net.minecraft.world.entity.HumanoidArm.RIGHT ? 1 : 0);
        if (level != null) {
            // Iris's dimension uniforms (BSL 10 under IS_IRIS sets its cloud layer at cloudHeight and fades the sky by bedrockLevel)
            put("bedrockLevel", level.getMinBuildHeight());
            put("heightLimit", level.getHeight());
            put("logicalHeightLimit", level.dimensionType().logicalHeight());
            put("cloudHeight", level.effects().getCloudHeight());
            put("hasCeiling", level.dimensionType().hasCeiling() ? 1 : 0);
            put("hasSkylight", level.dimensionType().hasSkyLight() ? 1 : 0);
            put("ambientLight", level.dimensionType().ambientLight());
            for (net.minecraft.world.entity.Entity e : level.entitiesForRendering()) {
                if (e instanceof net.minecraft.world.entity.LightningBolt bolt) {
                    put("lightningBoltPosition", bolt.getX() - cam.x, bolt.getY() - cam.y, bolt.getZ() - cam.z, 1);
                    break;
                }
            }
        }

        // The composite quad (spec OQ-6): identity view, orthographic projection of (0,0)..(1,1).
        Matrix4f ortho = new Matrix4f().setOrtho(0, 1, 0, 1, -1, 1);
        putMatrix("hz_ModelViewMatrix", new Matrix4f());
        putMatrix("hz_ModelViewMatrixInverse", new Matrix4f());
        putMatrix("hz_ProjectionMatrix", ortho);
        putMatrix("hz_ProjectionMatrixInverse", new Matrix4f(ortho).invert());
        putMatrix("hz_ModelViewProjectionMatrix", ortho);
        double[] identity3 = {1, 0, 0, 0, 1, 0, 0, 0, 1};
        v.put("hz_NormalMatrix", identity3);
        double[] tex = new double[48];
        for (int m = 0; m < 3; m++) for (int c = 0; c < 4; c++) tex[m * 16 + c * 4 + c] = 1;
        v.put("hz_TextureMatrix", tex);
        putMatrix("modelViewMatrix", new Matrix4f());
        putMatrix("projectionMatrix", ortho);
        put("colorModulator", 1, 1, 1, 1);

        if (this.custom != null) v.putAll(this.custom.evaluate(name -> {
            double[] value = v.get(name);
            return value != null ? value : this.biomeNames.get(name);
        }, frameSeconds));
    }

    /**
     * Iris's player uniforms (packs read them under IS_IRIS): health, hunger, armour and air as fractions of their maximum, -1 outside
     * survival and adventure as Iris gives them (Bliss takes a health of 0 for death and paints the screen red), and the state flags.
     */
    private void irisPlayer(Minecraft mc, LocalPlayer player, Vec3 cam, float partial) {
        boolean survival = mc.gameMode != null && mc.gameMode.getPlayerMode().isSurvival();
        put("currentPlayerHealth", survival ? player.getHealth() / player.getMaxHealth() : -1);
        put("maxPlayerHealth", survival ? player.getMaxHealth() : -1);
        put("currentPlayerHunger", survival ? player.getFoodData().getFoodLevel() / 20.0 : -1);
        put("maxPlayerHunger", survival ? 20 : -1);
        put("currentPlayerArmor", survival ? player.getArmorValue() / 50.0 : -1);
        put("maxPlayerArmor", survival ? 50 : -1);
        put("currentPlayerAir", survival ? (double) Math.max(0, player.getAirSupply()) / player.getMaxAirSupply() : -1);
        put("maxPlayerAir", survival ? player.getMaxAirSupply() : -1);
        put("isSpectator", player.isSpectator() ? 1 : 0);
        put("is_sneaking", player.isCrouching() ? 1 : 0);
        put("is_sprinting", player.isSprinting() ? 1 : 0);
        put("is_hurt", player.hurtTime > 0 ? 1 : 0);
        put("is_invisible", player.isInvisible() ? 1 : 0);
        put("is_burning", player.isOnFire() ? 1 : 0);
        Vec3 eye = player.getEyePosition(partial);
        put("eyePosition", eye.x, eye.y, eye.z);
        put("relativeEyePosition", cam.x - eye.x, cam.y - eye.y, cam.z - eye.z);
        Vec3 look = player.getViewVector(partial);
        put("playerLookVector", look.x, look.y, look.z);
        Vec3 body = Vec3.directionFromRotation(0, player.yBodyRot);
        put("playerBodyVector", body.x, body.y, body.z);
    }

    /**
     * Iris's biome uniforms: {@code biome} is the camera's biome's ID in the level's biome registry, {@code biome_precipitation}
     * what falls there (0 none, 1 rain, 2 snow), {@code biome_category} its old OptiFine category ({@link #category}),
     * {@code temperature} its base temperature and {@code rainfall} its downfall. Custom uniforms compare them with
     * {@code BIOME_<NAME>} (every registered biome by its path, a vanilla one before a modded one of the same path),
     * {@code PPT_NONE}, {@code PPT_RAIN}, {@code PPT_SNOW} and {@code CAT_<CATEGORY>} (Noble, Photon and Arc pick their
     * sandstorms, dry skies and water colours by category).
     */
    private void biomes(ClientLevel level, BlockPos eye) {
        Registry<Biome> registry = level.registryAccess().registryOrThrow(Registries.BIOME);
        if (registry != this.biomeNamesFor) {
            this.biomeNames.clear();
            this.biomeNames.put("PPT_NONE", new double[]{0});
            this.biomeNames.put("PPT_RAIN", new double[]{1});
            this.biomeNames.put("PPT_SNOW", new double[]{2});
            for (int i = 0; i < CATEGORIES.size(); i++) this.biomeNames.put("CAT_" + CATEGORIES.get(i), new double[]{i});
            for (Biome b : registry) {
                ResourceLocation key = registry.getKey(b);
                if (key == null) continue;
                String name = "BIOME_" + key.getPath().toUpperCase(Locale.ROOT).replace('/', '_');
                double[] id = {registry.getId(b)};
                if (key.getNamespace().equals("minecraft")) this.biomeNames.put(name, id);
                else this.biomeNames.putIfAbsent(name, id);
            }
            this.biomeNamesFor = registry;
        }
        Holder<Biome> here = level.getBiome(eye);
        Biome biome = here.value();
        put("biome", registry.getId(biome));
        put("biome_precipitation", switch (biome.getPrecipitationAt(eye)) {
            case NONE -> 0;
            case RAIN -> 1;
            case SNOW -> 2;
        });
        put("biome_category", category(here));
        put("temperature", biome.getBaseTemperature());
        put("rainfall", Loader.biomeDownfall(biome));
    }

    /** The loader's common biome tags the categories ask for (Forge's forge:is_*, Fabric's c:*). */
    private static final TagKey<Biome> LOADER_IS_MUSHROOM = Loader.biomeTag("is_mushroom", "mushroom");
    private static final TagKey<Biome> LOADER_IS_SWAMP = Loader.biomeTag("is_swamp", "swamp");
    private static final TagKey<Biome> LOADER_IS_DESERT = Loader.biomeTag("is_desert", "desert");
    private static final TagKey<Biome> LOADER_IS_UNDERGROUND = Loader.biomeTag("is_underground", "underground");
    private static final TagKey<Biome> LOADER_IS_SNOWY = Loader.biomeTag("is_snowy", "snowy");
    private static final TagKey<Biome> LOADER_IS_PLAINS = Loader.biomeTag("is_plains", "plains");

    /** Iris's biome categories, in the order of their values (CAT_NONE 0 ... CAT_UNDERGROUND 18). */
    static final List<String> CATEGORIES = List.of("NONE", "TAIGA", "EXTREME_HILLS", "JUNGLE", "MESA", "PLAINS", "SAVANNA", "ICY",
            "THE_END", "BEACH", "FOREST", "OCEAN", "DESERT", "RIVER", "SWAMP", "MUSHROOM", "NETHER", "MOUNTAIN", "UNDERGROUND");

    /**
     * A biome's category (an index of {@link #CATEGORIES}) from its tags, vanilla's and the loader's, so modded biomes tagged like
     * vanilla ones get theirs too. The tags are asked most particular first: a snowy taiga is a taiga, a windswept forest
     * extreme hills, a snowy plain icy.
     */
    static int category(Holder<Biome> b) {
        String name;
        if (b.is(BiomeTags.IS_NETHER)) name = "NETHER";
        else if (b.is(BiomeTags.IS_END)) name = "THE_END";
        else if (b.is(LOADER_IS_MUSHROOM)) name = "MUSHROOM";
        else if (b.is(BiomeTags.IS_OCEAN)) name = "OCEAN";
        else if (b.is(BiomeTags.IS_RIVER)) name = "RIVER";
        else if (b.is(BiomeTags.IS_BEACH)) name = "BEACH";
        else if (b.is(BiomeTags.IS_BADLANDS)) name = "MESA";
        else if (b.is(BiomeTags.IS_JUNGLE)) name = "JUNGLE";
        else if (b.is(BiomeTags.IS_SAVANNA)) name = "SAVANNA";
        else if (b.is(BiomeTags.IS_TAIGA)) name = "TAIGA";
        else if (b.is(LOADER_IS_SWAMP)) name = "SWAMP";
        else if (b.is(LOADER_IS_DESERT)) name = "DESERT";
        else if (b.is(LOADER_IS_UNDERGROUND)) name = "UNDERGROUND";
        else if (b.is(BiomeTags.IS_HILL)) name = "EXTREME_HILLS";
        else if (b.is(BiomeTags.IS_MOUNTAIN)) name = "MOUNTAIN";
        else if (b.is(BiomeTags.IS_FOREST)) name = "FOREST";
        else if (b.is(LOADER_IS_SNOWY)) name = "ICY";
        else if (b.is(LOADER_IS_PLAINS)) name = "PLAINS";
        else name = "NONE";
        return CATEGORIES.indexOf(name);
    }

    /**
     * 2026-12-07 (the user: Complementary's water reflections slid about while walking): the level's projection split into a plain
     * perspective and what vanilla put after it (GameRenderer.renderLevel: the hurt tilt, the view bobbing and nausea, P T Rz Rx),
     * {plain, rest}, plain times rest being the projection. Packs take gbufferProjection for a plain perspective (Complementary's
     * ScreenToView reads only its inverse's diagonal and last column), so the rest goes into gbufferModelView, as Iris does. The
     * perspective's a, b, c and d are read off the rows: each of the rest's rows has length 1, its last row is (0, 0, 0, 1).
     * A projection that is not a perspective stays whole, with nothing after it.
     */
    static Matrix4f[] withoutBobbing(Matrix4fc projection) {
        Matrix4f m = new Matrix4f(projection);
        //JOML's mCR is column C, row R
        double r3 = m.m03() * m.m03() + m.m13() * m.m13() + m.m23() * m.m23();
        double a = Math.sqrt(m.m00() * m.m00() + m.m10() * m.m10() + m.m20() * m.m20());
        double b = Math.sqrt(m.m01() * m.m01() + m.m11() * m.m11() + m.m21() * m.m21());
        if (!(r3 > 1e-6) || !(a > 1e-6) || !(b > 1e-6)) return new Matrix4f[]{m, new Matrix4f()};
        double c = -(m.m02() * m.m03() + m.m12() * m.m13() + m.m22() * m.m23()) / r3;
        double d = m.m32() + c * m.m33();
        Matrix4f plain = new Matrix4f().zero().m00((float) a).m11((float) b).m22((float) c).m32((float) d).m23(-1);
        Matrix4f rest = new Matrix4f(plain).invert().mul(m);
        if (!rest.isFinite()) return new Matrix4f[]{m, new Matrix4f()};
        return new Matrix4f[]{plain, rest};
    }

    /**
     * 2026-12-08 (Noble's noon sky was grey): VulkanMod overwrites GameRenderer.getDepthFar with infinity, so the level's projection
     * has no far plane; a pack reconstructing the sky (depth 1) divides by 1/far, which float rounding made a tiny negative number,
     * and every sky direction came out turned round (Noble sampled its atmosphere below the horizon). This is the GL perspective
     * with its far plane at far, its near plane and the rest kept; anything else is returned as it is.
     */
    /**
     * 2026-12-10: Iris's Distant Horizons uniforms while the pack draws DH's LODs (PackRuntime.drawsLodTerrain): DH's projection (the
     * game's, bobbing left out as for gbufferProjection, with the near and far planes of DH's frame, GL's depth range) and its
     * inverse and last frame's, the planes, and DH's render distance in blocks.
     */
    private void putDistantHorizons(Matrix4fc projection) {
        if (!PackRuntime.drawsLodTerrain()) {
            this.previousDhProjection = null;
            return;
        }
        float near = this.dhNear, far = this.dhFar, lodBlocks;
        try {
            net.vulkanmod.visuals.dh.DhFrameCapture.Frame f = net.vulkanmod.visuals.dh.DhExtension.INSTANCE.packFrame(
                    net.vulkanmod.visuals.vk.VkFrames.serial());
            if (f != null && f.far() > f.near() && f.near() > 0) {
                near = f.near();
                far = f.far();
            }
            lodBlocks = net.vulkanmod.visuals.dh.DhExtension.lodBlocks(far);
        } catch (RuntimeException | LinkageError e) {
            return;
        }
        if (!(far > near && near > 0)) {
            // No LOD frame yet: DH's planes as its projection would have them
            near = 1;
            far = Math.max(lodBlocks, 512) * 1.5f;
        }
        this.dhNear = near;
        this.dhFar = far;
        Matrix4f dh = withPlanes(projection, near, far);
        if (this.previousDhProjection == null) this.previousDhProjection = new Matrix4f(dh);
        putMatrix("dhProjection", dh);
        putMatrix("dhProjectionInverse", new Matrix4f(dh).invert());
        putMatrix("dhPreviousProjection", this.previousDhProjection);
        put("dhNearPlane", near);
        put("dhFarPlane", far);
        put("dhRenderDistance", lodBlocks);
        this.previousDhProjection = dh;
    }

    /** A GL perspective projection with these near and far planes instead of its own (unchanged when it is not one). */
    static Matrix4f withPlanes(Matrix4fc projection, float near, float far) {
        Matrix4f m = new Matrix4f(projection);
        if (m.m23() != -1 || m.m33() != 0 || m.m03() != 0 || m.m13() != 0 || !(near > 0) || !(far > near)) return m;
        return m.m22(-(far + near) / (far - near)).m32(-2 * far * near / (far - near));
    }

    static Matrix4f withFar(Matrix4fc projection, float far) {
        Matrix4f m = new Matrix4f(projection);
        if (m.m23() != -1 || m.m33() != 0 || m.m03() != 0 || m.m13() != 0) return m;
        float near = m.m32() / (m.m22() - 1);
        if (!(near > 0) || !(far > near)) return m;
        return m.m22(-(far + near) / (far - near)).m32(-2 * far * near / (far - near));
    }

    /**
     * What the game's window depth (drawn with original) is multiplied by to be the pack's (drawn with finite) at the same distance:
     * both GL perspectives with one near plane give f / (f - n) (1 - n / distance), so the ratio is (1 - finite.m22) / (1 - original.m22).
     */
    static float depthScale(Matrix4fc original, Matrix4fc finite) {
        float k = (1 - finite.m22()) / (1 - original.m22());
        return Float.isFinite(k) && k > 0 ? k : 1;
    }

    /** A point a hundred blocks away on the sun's (y > 0) or moon's (y < 0) path, in view space (OptiFine's celestial angle). */
    private Vector4f celestial(Matrix4fc modelView, float skyAngle, float y) {
        Matrix4f m = new Matrix4f(modelView).rotateY((float) Math.toRadians(-90)).rotateZ((float) Math.toRadians(this.sunPathRotation))
                .rotateX((float) Math.toRadians(skyAngle * 360.0f));
        return m.transform(new Vector4f(0, y, 0, 0));
    }

    /**
     * OptiFine's shadow camera: 100 blocks towards the sun (the moon at night) from the camera, looking back along the light, its
     * view snapped to a world grid of shadowIntervalSize blocks so that the map does not crawl as the camera moves; an orthographic
     * projection of shadowDistance blocks each way, 0.05 to 256 deep. It maps camera-relative positions (player space).
     */
    private void shadowMatrices(float skyAngle, double sunAngle, Vec3 cam) {
        Matrix4f view = shadowView(skyAngle, sunAngle, this.sunPathRotation, this.shadowIntervalSize, cam.x, cam.y, cam.z);
        Matrix4f shadowProj = new Matrix4f().setOrtho(-this.shadowDistance, this.shadowDistance, -this.shadowDistance, this.shadowDistance, 0.05f, 256f);
        putMatrix("shadowModelView", view);
        putMatrix("shadowModelViewInverse", new Matrix4f(view).invert());
        putMatrix("shadowProjection", shadowProj);
        putMatrix("shadowProjectionInverse", new Matrix4f(shadowProj).invert());
    }

    static Matrix4f shadowView(float skyAngle, double sunAngle, float sunPathRotation, float interval, double camX, double camY, double camZ) {
        float angle = skyAngle * -360.0f + (sunAngle <= 0.5 ? 0 : 180.0f);
        Matrix4f view = new Matrix4f().translate(0, 0, -100).rotateX((float) Math.toRadians(90)).rotateZ((float) Math.toRadians(angle))
                .rotateX((float) Math.toRadians(sunPathRotation));
        if (interval > 0) {
            float half = interval / 2;
            view.translate((float) (floorMod(camX, interval) - half), (float) (floorMod(camY, interval) - half), (float) (floorMod(camZ, interval) - half));
        }
        return view;
    }

    private static double floorMod(double x, double m) {
        return x - Math.floor(x / m) * m;
    }

    /** A matrix as the values hold it: 16 column-major numbers. */
    static double[] matrix(Matrix4fc m) {
        float[] f = new float[16];
        m.get(f);
        double[] d = new double[16];
        for (int i = 0; i < 16; i++) d[i] = f[i];
        return d;
    }

    /** A matrix the values hold, or identity. */
    static Matrix4f matrix(double[] d) {
        Matrix4f m = new Matrix4f();
        if (d == null || d.length < 16) return m;
        float[] f = new float[16];
        for (int i = 0; i < 16; i++) f[i] = (float) d[i];
        return m.set(f);
    }

    private void put(String name, double... v) {
        this.values.put(name, v);
    }

    private void putMatrix(String name, Matrix4fc m) {
        this.values.put(name, matrix(m));
    }

    /** Writes a program's uniform block at {@code base}; the block's size is the last member's end. */
    /**
     * A uniform buffer for the pack's programs, every byte 0. A uniform the game does not give and the pack does not initialise
     * is never written ({@link #write}), so it reads 0 as in GL; without this it read what the memory last held, which after
     * another pack had run was that pack's numbers (Complementary's terrain turned black once BSL or Reimagined 5.10 had run first).
     */
    static net.vulkanmod.visuals.vk.VkGpuBuffer ubo(long size) {
        net.vulkanmod.visuals.vk.VkGpuBuffer buffer = net.vulkanmod.visuals.vk.VkGpuBuffer.host(size, org.lwjgl.vulkan.VK10.VK_BUFFER_USAGE_UNIFORM_BUFFER_BIT);
        ByteBuffer mapped = buffer.mapped();
        org.lwjgl.system.MemoryUtil.memSet(org.lwjgl.system.MemoryUtil.memAddress(mapped), 0, mapped.capacity());
        return buffer;
    }

    public static void write(ByteBuffer buf, int base, List<PackGlslTranslator.Uniform> uniforms, Map<String, double[]> values) {
        for (PackGlslTranslator.Uniform u : uniforms) {
            double[] v = values.get(u.name());
            if (v == null) v = initial(u.initialiser());
            if (v == null) continue;
            writeMember(buf, base + u.offset(), u.type(), u.declarator(), v);
        }
    }

    /** The block size a program's uniforms need, rounded up to 16. */
    public static int size(List<PackGlslTranslator.Uniform> uniforms) {
        int end = 16;
        for (PackGlslTranslator.Uniform u : uniforms) {
            int[] as = PackGlslTranslator.std140(u.type(), u.declarator());
            end = Math.max(end, u.offset() + (as == null ? 16 : as[1]));
        }
        return (end + 15) / 16 * 16;
    }

    private static double[] initial(String init) {
        if (init == null) return null;
        String t = init.trim();
        if (t.equals("true")) return new double[]{1};
        if (t.equals("false")) return new double[]{0};
        try {
            return new double[]{Double.parseDouble(t.replaceAll("[fF]$", ""))};
        } catch (NumberFormatException e) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("^\\w+\\((.*)\\)$").matcher(t);
            if (!m.matches()) return null;
            String[] parts = m.group(1).split(",");
            double[] r = new double[parts.length];
            try {
                for (int i = 0; i < parts.length; i++) r[i] = Double.parseDouble(parts[i].trim().replaceAll("[fF]$", ""));
            } catch (NumberFormatException e2) {
                return null;
            }
            return r;
        }
    }

    private static void writeMember(ByteBuffer buf, int at, String type, String declarator, double[] v) {
        boolean array = declarator.contains("[");
        switch (type) {
            case "float" -> {
                if (array) for (int i = 0; i < v.length; i++) buf.putFloat(at + i * 16, (float) v[i]);
                else buf.putFloat(at, (float) v[0]);
            }
            case "int", "bool", "uint" -> {
                if (array) for (int i = 0; i < v.length; i++) buf.putInt(at + i * 16, (int) v[i]);
                else buf.putInt(at, (int) Math.floor(v[0]));
            }
            case "vec2", "vec3", "vec4" -> {
                int n = type.charAt(3) - '0';
                for (int i = 0; i < n; i++) buf.putFloat(at + i * 4, (float) (v.length == 1 ? v[0] : i < v.length ? v[i] : 0));
            }
            case "ivec2", "ivec3", "ivec4", "uvec2", "uvec3", "uvec4", "bvec2", "bvec3", "bvec4" -> {
                int n = type.charAt(4) - '0';
                for (int i = 0; i < n; i++) buf.putInt(at + i * 4, (int) Math.floor(v.length == 1 ? v[0] : i < v.length ? v[i] : 0));
            }
            case "mat4" -> {
                int count = Math.max(1, v.length / 16);
                for (int i = 0; i < count * 16 && i < v.length; i++) buf.putFloat(at + i * 4, (float) v[i]);
            }
            case "mat3" -> {
                if (v.length == 9) {
                    for (int c = 0; c < 3; c++) for (int r = 0; r < 3; r++) buf.putFloat(at + c * 16 + r * 4, (float) v[c * 3 + r]);
                } else if (v.length == 16) {
                    for (int c = 0; c < 3; c++) for (int r = 0; r < 3; r++) buf.putFloat(at + c * 16 + r * 4, (float) v[c * 4 + r]);
                }
            }
            case "HzFog" -> {
                for (int i = 0; i < 8 && i < v.length; i++) buf.putFloat(at + i * 4, (float) v[i]);
            }
            default -> {
            }
        }
    }
}
