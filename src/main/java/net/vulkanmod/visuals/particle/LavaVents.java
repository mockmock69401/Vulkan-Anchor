package net.vulkanmod.visuals.particle;

import net.minecraft.client.Minecraft;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.DimensionSpecialEffects;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.vulkanmod.visuals.config.VisualsConfig;
import net.vulkanmod.visuals.render.DimensionSkies;
import net.vulkanmod.visuals.render.DimensionUniforms;
import net.vulkanmod.visuals.render.LavaBubbleMath;
import net.vulkanmod.vulkan.util.ColorUtil;
import org.joml.Matrix4fc;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Random;

/**
 * 2026-12-03 (the user, with a video of a toon lava lake: "용암 버블, 불꽃이 튀는 것, 용암에서 나오는 김 ... 잘 보고 만들어줘"): what rises off the
 * Anime Nether's lava (the look netherlook.glsl draws). The shader draws a bubble's dome on the surface; when it pops, this throws the
 * flame tongue and the sparks there. Steam wisps and embers rise from the lava around the camera. LavaEffectMath gives each one's look.
 *
 * <p><b>Where and when a bubble pops.</b> The same sites as the shader (LavaBubbleMath, its hash bit for bit), on the same clock. Updated
 * once a frame by VisualsRenderer (captureAtmosphere) with the flow clock, the one the composite's lava gets (DimensionUniforms wraps it the
 * same way). A site pops when its local time passes GROW between the last frame and this one.
 *
 * <p><b>Finding the lava.</b> For each cell near the camera, its centre column is looked through for lava tops (lava with air above, as
 * vanilla's LavaFluid.animateTick asks) within SCAN_UP / SCAN_DOWN of the camera. The result is kept and looked at again every RESCAN
 * seconds, at most SCANS columns a frame.
 *
 * <p><b>How they are drawn.</b> Drawn after the post-process (DeferredParticles), with the particle atlas's images: the tongue's frames
 * (particle.fsh's cel flame), the wisps (lava row) and the ember dot. Why not vanilla particles drawn with the level: the composite's shore
 * search (netherlook.glsl) would take a flame or a wisp standing on the lava for a shore and draw the turquoise band round its foot. A
 * deferred quad never reaches the composite. They are no vanilla particles, so neither the particle engine's limits nor the look's
 * groups touch them.
 *
 * <p><b>How many.</b> The vanilla Particles setting scales them (Decreased: fewer, Minimal: none), and so do the look's amounts: flames for
 * the tongue, embers for the sparks and embers, smoke for the steam. Nothing runs outside the Anime Nether (DimensionUniforms.netherLook
 * with the visuals on).
 */
public final class LavaVents {
    private LavaVents() {
    }

    /** Blocks around the camera (across) a pop throws its flame and sparks, and steam and embers rise. */
    static final double POP_RANGE = 32, AMBIENT_RANGE = 24;
    /** A column is looked through this far above and below the camera for lava tops (blocks). */
    static final int SCAN_UP = 16, SCAN_DOWN = 40;
    /** A column is looked at again after this long (flow seconds); at most SCANS columns a frame. */
    static final double RESCAN = 1.0;
    static final int SCANS = 32;
    /** A frame step longer than this (seconds) spawns nothing: a stall or a world loading. */
    static final double MAX_STEP = 0.5;
    /** At most this many effects alive. */
    static final int MAX_EFFECTS = 600;
    /** The Particles setting's share at Decreased. */
    static final float DECREASED = 0.4f;
    /** The brightest light (block and sky 15): the effects are lit by the lava under them. */
    private static final int FULL_LIGHT = 0x00F000F0;
    /** The colours (display, 0..1): a spark hot and cooled, an ember, a wisp. */
    private static final float[] SPARK_HOT = {1f, 0.82f, 0.45f}, SPARK_COOL = {1f, 0.5f, 0.2f}, EMBER = {1f, 0.66f, 0.24f},
            WISP = {0.93f, 0.91f, 0.89f};

    private static final class Column {
        final int[] levels = new int[2];
        final float[] surfaces = new float[2];
        int count;
        double scanned;
        boolean seen;
    }

    private static final class Effect {
        int kind, seed;
        double born, x, y, z;
        float life, a, b, c, d;
    }

    private static final Map<Long, Column> COLUMNS = new HashMap<>();
    private static final ArrayList<Effect> EFFECTS = new ArrayList<>();
    private static final Random RANDOM = new Random();
    private static final BlockPos.MutableBlockPos POS = new BlockPos.MutableBlockPos();
    private static final Vector3f RIGHT = new Vector3f(), UP = new Vector3f();
    private static final float[] CORNERS = new float[12];
    private static ClientLevel level;
    private static double lastFlow = Double.NaN;

    /** On leaving a world (Visuals.levelChanged), or with the look off: nothing kept. */
    public static void forget() {
        COLUMNS.clear();
        EFFECTS.clear();
        level = null;
        lastFlow = Double.NaN;
    }

    /** Whether the Anime Nether's look is on in this level (VisualsRenderer.dimension's test). */
    public static boolean on(ClientLevel lvl) {
        if (lvl == null) return false;
        VisualsConfig c = DimensionSkies.current();
        if (c == null || !c.enabled) return false;
        DimensionUniforms.Kind kind = lvl.effects().skyType() == DimensionSpecialEffects.SkyType.END ? DimensionUniforms.Kind.END
                : lvl.dimensionType().ultraWarm() ? DimensionUniforms.Kind.HOT : DimensionUniforms.Kind.OTHER;
        return DimensionUniforms.netherLook(kind, c.colourPreset);
    }

    /** The vanilla Particles setting's share. */
    static float setting() {
        ParticleStatus s = Minecraft.getInstance().options.particles().get();
        return s == ParticleStatus.ALL ? 1f : s == ParticleStatus.DECREASED ? DECREASED : 0f;
    }

    /**
     * One frame at the flow clock's seconds, the camera (absolute) and the level's model-view (the camera's turn: the corners are
     * camera relative): spawns what popped or rose since the last frame, then records every live effect's quad for this frame.
     */
    public static void update(ClientLevel lvl, double flow, double camX, double camY, double camZ, Matrix4fc modelView) {
        if (lvl == null || !on(lvl)) {
            if (level != null || !EFFECTS.isEmpty()) forget();
            return;
        }
        if (lvl != level) {
            forget();
            level = lvl;
        }
        //The flow clock starts again at 0 when Visuals.recreate builds a new renderer (WorldRenderer.allChanged: the render distance, F3+A,
        // a resource reload) in the same level: the columns' scan times and the effects' births are on the old clock, so none is kept
        if (!Double.isNaN(lastFlow) && flow < lastFlow) {
            COLUMNS.clear();
            EFFECTS.clear();
        }
        double step = flow - lastFlow;
        float t0 = LavaBubbleMath.shaderSeconds(Double.isNaN(lastFlow) ? flow : lastFlow);
        float t1 = LavaBubbleMath.shaderSeconds(flow);
        lastFlow = flow;
        VisualsConfig c = DimensionSkies.current();
        float share = setting();
        if (step > 0 && step <= MAX_STEP && share > 0) {
            visit(lvl, flow, t0, t1, (float) step, camX, camY, camZ, share, c);
        }
        draw(flow, camX, camY, camZ, modelView);
    }

    private static long key(int cx, int cz) {
        return (long) cx << 32 | (cz & 0xFFFFFFFFL);
    }

    private static void visit(ClientLevel lvl, double flow, float t0, float t1, float step, double camX, double camY, double camZ,
            float share, VisualsConfig c) {
        int top = Math.min((int) Math.floor(camY) + SCAN_UP, lvl.getMaxBuildHeight() - 2);
        int bottom = Math.max((int) Math.floor(camY) - SCAN_DOWN, lvl.getMinBuildHeight());
        float flames = share * Math.max(0, c.particleFlamesAmount) / 100f;
        float embers = share * Math.max(0, c.particleEmbersAmount) / 100f;
        float smoke = share * Math.max(0, c.particleSmokeAmount) / 100f;
        int x0 = LavaBubbleMath.cell(camX - POP_RANGE), x1 = LavaBubbleMath.cell(camX + POP_RANGE);
        int z0 = LavaBubbleMath.cell(camZ - POP_RANGE), z1 = LavaBubbleMath.cell(camZ + POP_RANGE);
        int scans = 0;
        for (int cx = x0; cx <= x1; cx++) {
            for (int cz = z0; cz <= z1; cz++) {
                double sx = LavaBubbleMath.centreX(cx, cz), sz = LavaBubbleMath.centreZ(cx, cz);
                double d2 = (sx - camX) * (sx - camX) + (sz - camZ) * (sz - camZ);
                if (d2 > POP_RANGE * POP_RANGE) continue;
                long k = key(cx, cz);
                Column col = COLUMNS.get(k);
                if (col == null || flow - col.scanned > RESCAN) {
                    if (scans >= SCANS) {
                        if (col == null) continue;
                    } else {
                        if (col == null) {
                            col = new Column();
                            COLUMNS.put(k, col);
                        }
                        scan(lvl, col, (int) Math.floor(sx), (int) Math.floor(sz), top, bottom);
                        col.scanned = flow;
                        scans++;
                    }
                }
                col.seen = true;
                for (int i = 0; i < col.count; i++) {
                    int y = col.levels[i];
                    if (LavaBubbleMath.hasSite(cx, cz, y)) {
                        float period = LavaBubbleMath.period(cx, cz, y);
                        if (LavaBubbleMath.popsBetween(t0, t1, period, LavaBubbleMath.offset(cx, cz, y))) {
                            pop(flow, sx, col.surfaces[i], sz, LavaBubbleMath.radius(cx, cz), flames, embers, smoke, camX, camY, camZ);
                        }
                    }
                    if (d2 <= AMBIENT_RANGE * AMBIENT_RANGE) {
                        if (RANDOM.nextFloat() < LavaEffectMath.EMBER_RATE * step * embers) ambient(lvl, flow, LavaEffectMath.EMBER, cx, cz, y);
                        if (RANDOM.nextFloat() < LavaEffectMath.WISP_RATE * step * smoke) ambient(lvl, flow, LavaEffectMath.WISP, cx, cz, y);
                    }
                }
            }
        }
        for (Iterator<Column> it = COLUMNS.values().iterator(); it.hasNext(); ) {
            Column col = it.next();
            if (!col.seen) it.remove();
            else col.seen = false;
        }
    }

    /** The column's lava tops between top and bottom, from the top down (at most two). */
    private static void scan(ClientLevel lvl, Column col, int bx, int bz, int top, int bottom) {
        col.count = 0;
        boolean airAbove = lvl.getBlockState(POS.set(bx, top + 1, bz)).isAir();
        for (int y = top; y >= bottom && col.count < col.levels.length; y--) {
            BlockState s = lvl.getBlockState(POS.set(bx, y, bz));
            if (airAbove) {
                FluidState f = s.getFluidState();
                if (f.is(FluidTags.LAVA)) {
                    col.levels[col.count] = y;
                    col.surfaces[col.count] = y + f.getHeight(lvl, POS);
                    col.count++;
                }
            }
            airAbove = s.isAir();
        }
    }

    private static Effect add(int kind, double flow, double x, double y, double z) {
        Effect e = new Effect();
        e.kind = kind;
        e.born = flow;
        e.x = x;
        e.y = y;
        e.z = z;
        e.seed = RANDOM.nextInt(1 << 16);
        e.life = LavaEffectMath.life(kind, RANDOM.nextFloat());
        EFFECTS.add(e);
        return e;
    }

    /**
     * A bubble popped at (x, surface, z): its flame tongue standing on the dome's top, a few sparks where the flame breaks up near its end
     * (born later, from its top as the camera at (camX, camY, camZ) sees it), now and then a wisp.
     */
    private static void pop(double flow, double x, double surface, double z, float radius, float flames, float embers, float smoke,
            double camX, double camY, double camZ) {
        if (EFFECTS.size() >= MAX_EFFECTS) return;
        if (RANDOM.nextFloat() < flames) {
            Effect t = add(LavaEffectMath.TONGUE, flow, x, surface, z);
            t.a = radius;
        }
        int n = LavaEffectMath.SPARKS_MIN + RANDOM.nextInt(LavaEffectMath.SPARKS_MAX - LavaEffectMath.SPARKS_MIN + 1);
        for (int i = 0; i < n; i++) {
            if (RANDOM.nextFloat() >= embers) continue;
            float at = LavaEffectMath.SPARK_AT * LavaEffectMath.TONGUE_LIFE;
            Effect s = add(LavaEffectMath.SPARK, flow + at, x, surface + LavaBubbleMath.shownApex(at, radius, (float) (camX - x),
                    (float) (camY - surface), (float) (camZ - z)) + LavaEffectMath.tongueHeight(at, radius), z);
            double turn = RANDOM.nextDouble() * Math.PI * 2;
            float spread = LavaEffectMath.mix(LavaEffectMath.SPARK_SPREAD_MIN, LavaEffectMath.SPARK_SPREAD_MAX, RANDOM.nextFloat());
            s.a = LavaEffectMath.mix(LavaEffectMath.SPARK_RISE_MIN, LavaEffectMath.SPARK_RISE_MAX, RANDOM.nextFloat());
            s.b = (float) Math.cos(turn) * spread;
            s.c = (float) Math.sin(turn) * spread;
        }
        if (RANDOM.nextFloat() < LavaEffectMath.WISP_AT_POP * smoke) wisp(add(LavaEffectMath.WISP, flow, x, surface, z));
    }

    /** An ember or a wisp rising from a random point of the cell, if the lava's top is there at this level. */
    private static void ambient(ClientLevel lvl, double flow, int kind, int cx, int cz, int y) {
        if (EFFECTS.size() >= MAX_EFFECTS) return;
        double x = (cx + RANDOM.nextDouble()) * LavaBubbleMath.CELL, z = (cz + RANDOM.nextDouble()) * LavaBubbleMath.CELL;
        int bx = (int) Math.floor(x), bz = (int) Math.floor(z);
        FluidState f = lvl.getFluidState(POS.set(bx, y, bz));
        if (!f.is(FluidTags.LAVA) || !lvl.getBlockState(POS.set(bx, y + 1, bz)).isAir()) return;
        double surface = y + f.getHeight(lvl, POS.set(bx, y, bz));
        Effect e = add(kind, flow, x, surface, z);
        if (kind == LavaEffectMath.WISP) {
            wisp(e);
        } else {
            e.a = LavaEffectMath.mix(LavaEffectMath.EMBER_RISE_MIN, LavaEffectMath.EMBER_RISE_MAX, RANDOM.nextFloat());
            e.b = LavaEffectMath.mix(LavaEffectMath.EMBER_SWAY_MIN, LavaEffectMath.EMBER_SWAY_MAX, RANDOM.nextFloat());
            e.c = LavaEffectMath.mix(LavaEffectMath.EMBER_SWAY_RATE_MIN, LavaEffectMath.EMBER_SWAY_RATE_MAX, RANDOM.nextFloat());
            e.d = LavaEffectMath.mix(LavaEffectMath.EMBER_SIZE_MIN, LavaEffectMath.EMBER_SIZE_MAX, RANDOM.nextFloat());
        }
    }

    private static void wisp(Effect e) {
        e.a = LavaEffectMath.mix(LavaEffectMath.WISP_RISE_MIN, LavaEffectMath.WISP_RISE_MAX, RANDOM.nextFloat());
        e.b = LavaEffectMath.mix(LavaEffectMath.WISP_WIDTH_MIN, LavaEffectMath.WISP_WIDTH_MAX, RANDOM.nextFloat());
        e.c = LavaEffectMath.mix(LavaEffectMath.WISP_ALPHA_MIN, LavaEffectMath.WISP_ALPHA_MAX, RANDOM.nextFloat());
    }

    /** Records every live effect's quad for this frame (DeferredParticles) and drops the ones that are done. */
    private static void draw(double flow, double camX, double camY, double camZ, Matrix4fc modelView) {
        if (EFFECTS.isEmpty()) return;
        modelView.positiveX(RIGHT);
        modelView.positiveY(UP);
        for (Iterator<Effect> it = EFFECTS.iterator(); it.hasNext(); ) {
            Effect e = it.next();
            float age = (float) (flow - e.born);
            if (age >= e.life || age < -MAX_STEP - LavaEffectMath.TONGUE_LIFE) {
                it.remove();
                continue;
            }
            if (age < 0) continue;
            float x = (float) (e.x - camX), y = (float) (e.y - camY), z = (float) (e.z - camZ);
            switch (e.kind) {
                case LavaEffectMath.TONGUE -> {
                    float h = LavaEffectMath.tongueHeight(age, e.a), w = LavaEffectMath.tongueWidth(age, e.a);
                    float sway = (float) Math.sin(age * 9f + e.seed) * LavaEffectMath.TONGUE_SWAY * h;
                    float[] uv = ParticleSprites.uv(ParticleSprites.tongueTile(LavaEffectMath.tongueFrame(age, e.seed, ParticleSprites.TONGUE_FRAMES)));
                    //On the dome's top as the shader draws it (lower than its true top at a low view)
                    upright(x, y + LavaBubbleMath.shownApex(age, e.a, -x, -y, -z), z, w, h, sway);
                    DeferredParticles.addLevel(modelView, CORNERS, uv[0], uv[1], uv[2], uv[3],
                            ColorUtil.RGBA.pack(1f, 1f, 1f, LavaEffectMath.tongueAlpha(age)),
                            ParticleLookMath.light(FULL_LIGHT, VanillaParticles.Shape.TONGUE.ordinal(), 0), false);
                }
                case LavaEffectMath.SPARK -> {
                    float cool = Math.min(1f, age / e.life);
                    facing(x + e.b * age, y + LavaEffectMath.sparkRise(age, e.a), z + e.c * age, LavaEffectMath.SPARK_SIZE);
                    dot(modelView, LavaEffectMath.mix(SPARK_HOT[0], SPARK_COOL[0], cool), LavaEffectMath.mix(SPARK_HOT[1], SPARK_COOL[1], cool),
                            LavaEffectMath.mix(SPARK_HOT[2], SPARK_COOL[2], cool), LavaEffectMath.sparkAlpha(age, e.life));
                }
                case LavaEffectMath.EMBER -> {
                    double turn = 2 * Math.PI * e.c * age + e.seed;
                    facing(x + e.b * (float) Math.sin(turn), y + 0.1f + e.a * age, z + e.b * (float) Math.cos(turn * 0.7), e.d);
                    dot(modelView, EMBER[0], EMBER[1], EMBER[2], LavaEffectMath.emberAlpha(age, e.life, e.seed));
                }
                default -> {
                    float h = LavaEffectMath.wispHeight(age, e.life);
                    float sway = (float) Math.sin(age * 1.3f + e.seed) * 0.12f * h;
                    float[] uv = ParticleSprites.uv(ParticleSprites.wispTile(e.seed));
                    upright(x, y + e.a * age, z, e.b, h, sway);
                    DeferredParticles.addLevel(modelView, CORNERS, uv[0], uv[1], uv[2], uv[3],
                            ColorUtil.RGBA.pack(WISP[0], WISP[1], WISP[2], LavaEffectMath.wispAlpha(age, e.life, e.c)),
                            ParticleLookMath.light(FULL_LIGHT, VanillaParticles.Shape.PUFF.ordinal(), 0), false);
                }
            }
        }
    }

    /**
     * An upright quad standing at (x, y, z) (camera relative), w wide and h tall, turned about the vertical to face the camera, its top
     * moved sway to the side. Corners in DeferredParticles' order, as vanilla's quad winds them (its back is culled): bottom right, top
     * right, top left, bottom left on screen, so (rx, rz) points to the screen's left.
     */
    private static void upright(float x, float y, float z, float w, float h, float sway) {
        float len = (float) Math.sqrt(x * x + z * z);
        float rx = len > 1e-3f ? z / len : -RIGHT.x, rz = len > 1e-3f ? -x / len : -RIGHT.z;
        float hw = 0.5f * w;
        set(0, x - rx * hw, y, z - rz * hw);
        set(1, x + rx * (sway - hw), y + h, z + rz * (sway - hw));
        set(2, x + rx * (sway + hw), y + h, z + rz * (sway + hw));
        set(3, x + rx * hw, y, z + rz * hw);
    }

    /** A quad facing the camera, centred at (x, y, z) (camera relative), s its half size, wound as upright's. */
    private static void facing(float x, float y, float z, float s) {
        set(0, x + (RIGHT.x - UP.x) * s, y + (RIGHT.y - UP.y) * s, z + (RIGHT.z - UP.z) * s);
        set(1, x + (RIGHT.x + UP.x) * s, y + (RIGHT.y + UP.y) * s, z + (RIGHT.z + UP.z) * s);
        set(2, x + (UP.x - RIGHT.x) * s, y + (UP.y - RIGHT.y) * s, z + (UP.z - RIGHT.z) * s);
        set(3, x - (RIGHT.x + UP.x) * s, y - (RIGHT.y + UP.y) * s, z - (RIGHT.z + UP.z) * s);
    }

    /** The ember image at the corners set, as light. */
    private static void dot(Matrix4fc modelView, float r, float g, float b, float alpha) {
        float[] uv = ParticleSprites.uv(ParticleSprites.SPRITE_ROW * ParticleSprites.COLS + ParticleSprites.EMBER);
        DeferredParticles.addLevel(modelView, CORNERS, uv[0], uv[1], uv[2], uv[3], ColorUtil.RGBA.pack(r, g, b, Math.max(0f, alpha)),
                ParticleLookMath.light(FULL_LIGHT, VanillaParticles.Shape.EMBER.ordinal(), 0), true);
    }

    private static void set(int k, float x, float y, float z) {
        CORNERS[k * 3] = x;
        CORNERS[k * 3 + 1] = y;
        CORNERS[k * 3 + 2] = z;
    }
}
