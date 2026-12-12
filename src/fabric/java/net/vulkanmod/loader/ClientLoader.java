package net.vulkanmod.loader;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.datafixers.util.Pair;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.CoreShaderRegistrationCallback;
import net.fabricmc.fabric.api.client.rendering.v1.DimensionRenderingRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.impl.client.rendering.FabricShaderProgram;
import net.fabricmc.fabric.impl.command.client.ClientCommandInternals;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.server.packs.resources.ResourceProvider;
import org.joml.Matrix3f;
import org.joml.Vector3f;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.DoubleUnaryOperator;

/**
 * Loader's client half, the Fabric build's side. The frame, camera and field-of-view hooks have no Fabric API event: the Fabric-only
 * mixins (net.vulkanmod.fabric.mixin) call them where Forge fires its events. Call it on the client only.
 */
public final class ClientLoader {
    private static final List<Runnable> RENDER_TICK_START = new CopyOnWriteArrayList<>();
    private static final List<Runnable> RENDER_TICK_END = new CopyOnWriteArrayList<>();
    private static final List<DoubleUnaryOperator> CAMERA_YAW = new CopyOnWriteArrayList<>();
    private static final List<DoubleUnaryOperator> CONFIGURED_FOV = new CopyOnWriteArrayList<>();

    private ClientLoader() {
    }

    // Frames and the HUD

    /** At the start of every rendered frame, before GameRenderer.render (where Forge fires RenderTickEvent START). */
    public static void onRenderTickStart(Runnable action) {
        RENDER_TICK_START.add(action);
    }

    /** At the end of every rendered frame, after GameRenderer.render. */
    public static void onRenderTickEnd(Runnable action) {
        RENDER_TICK_END.add(action);
    }

    /** After the HUD is drawn (Fabric's HudRenderCallback, at the end of Gui.render). */
    public static void onHudRendered(Consumer<GuiGraphics> action) {
        HudRenderCallback.EVENT.register((graphics, tickDelta) -> action.accept(graphics));
    }

    // The camera

    /** Every frame: the camera's yaw, which the hook may change. */
    public static void onCameraYaw(DoubleUnaryOperator yaw) {
        CAMERA_YAW.add(yaw);
    }

    /** Every frame the field of view comes from the options: the field of view, which the hook may change. */
    public static void onConfiguredFov(DoubleUnaryOperator fov) {
        CONFIGURED_FOV.add(fov);
    }

    // Called by the Fabric-only mixins

    public static void renderTickStart() {
        for (Runnable r : RENDER_TICK_START) r.run();
    }

    public static void renderTickEnd() {
        for (Runnable r : RENDER_TICK_END) r.run();
    }

    public static boolean changesCameraYaw() {
        return !CAMERA_YAW.isEmpty();
    }

    public static double cameraYaw(double yaw) {
        for (DoubleUnaryOperator op : CAMERA_YAW) yaw = op.applyAsDouble(yaw);
        return yaw;
    }

    public static double configuredFov(double fov) {
        for (DoubleUnaryOperator op : CONFIGURED_FOV) fov = op.applyAsDouble(fov);
        return fov;
    }

    // Commands and keys

    /** Runs a client command (no slash) through Fabric API's client command dispatcher; false when there is no such command. */
    public static boolean runClientCommand(String command) {
        return ClientCommandInternals.executeCommand(command);
    }

    public static InputConstants.Key boundKey(KeyMapping mapping) {
        return KeyBindingHelper.getBoundKeyOf(mapping);
    }

    // Rendering

    /**
     * Hands the core shaders just loaded to the mods that add their own (Fabric API's CoreShaderRegistrationCallback, which Fabric fires
     * from GameRenderer.reloadShaders: GameRendererMixin replaces that method, so it is fired here). Namespaced shaders are Fabric's
     * FabricShaderProgram, as Fabric API makes them. Then the other mods' own hooks there that add to the list (ReloadShadersHooks).
     */
    public static void registerModShaders(GameRenderer renderer, ResourceProvider provider,
                                          List<Pair<ShaderInstance, Consumer<ShaderInstance>>> shaders) throws IOException {
        CoreShaderRegistrationCallback.EVENT.invoker().registerShaders((id, format, loaded) ->
                shaders.add(Pair.of(new FabricShaderProgram(provider, id, format), loaded)));
        ReloadShadersHooks.addShaders(renderer, provider, shaders);
    }

    /** The shaders are in place: the other mods' hooks at the end of GameRenderer.reloadShaders (ReloadShadersHooks). */
    public static void shadersReloaded(GameRenderer renderer, ResourceProvider provider) {
        ReloadShadersHooks.afterReload(renderer, provider);
    }

    /** Whether a level's dimension draws its own clouds (a cloud renderer registered with Fabric API). */
    public static boolean drawsOwnClouds(ClientLevel level) {
        return DimensionRenderingRegistry.getCloudRenderer(level.dimension()) != null;
    }

    /**
     * Whether the current level's dimension draws its own sky, weather or clouds (a renderer registered with Fabric API's
     * DimensionRenderingRegistry), so the visuals' takeovers at the start of vanilla's methods leave them to Fabric API's hooks.
     */
    public static boolean levelDrawsOwnSky() {
        net.minecraft.client.multiplayer.ClientLevel level = net.minecraft.client.Minecraft.getInstance().level;
        return level != null && DimensionRenderingRegistry.getSkyRenderer(level.dimension()) != null;
    }

    public static boolean levelDrawsOwnWeather() {
        net.minecraft.client.multiplayer.ClientLevel level = net.minecraft.client.Minecraft.getInstance().level;
        return level != null && DimensionRenderingRegistry.getWeatherRenderer(level.dimension()) != null;
    }

    public static boolean levelDrawsOwnClouds() {
        net.minecraft.client.multiplayer.ClientLevel level = net.minecraft.client.Minecraft.getInstance().level;
        return level != null && drawsOwnClouds(level);
    }

    private static java.lang.reflect.Field worldRenderContext;
    private static boolean noWorldRenderContext;

    /**
     * After LevelRendererMixin has set the terrain up in place of setupRender: Fabric API's WorldRenderEvents.AFTER_SETUP, which its own
     * hook at the end of setupRender fires and the takeover skips. The event's context is the one Fabric API keeps on the LevelRenderer
     * (its WorldRendererMixin's field "context"), with the frame's frustum, as Fabric API sets it.
     */
    public static void afterTerrainSetup(net.minecraft.client.renderer.LevelRenderer levelRenderer, net.minecraft.client.renderer.culling.Frustum frustum) {
        if (noWorldRenderContext) return;
        Object context;
        try {
            if (worldRenderContext == null) {
                worldRenderContext = net.minecraft.client.renderer.LevelRenderer.class.getDeclaredField("context");
                worldRenderContext.setAccessible(true);
            }
            context = worldRenderContext.get(levelRenderer);
        } catch (ReflectiveOperationException | RuntimeException e) {
            noWorldRenderContext = true;
            net.vulkanmod.Initializer.LOGGER.warn("Fabric API's world render context not found; WorldRenderEvents.AFTER_SETUP is not fired", e);
            return;
        }
        if (!(context instanceof net.fabricmc.fabric.impl.client.rendering.WorldRenderContextImpl impl)) return;
        impl.setFrustum(frustum);
        net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents.AFTER_SETUP.invoker().afterSetup(impl);
    }

    /** A baked quad's vertex light as the consumer takes it: vanilla's, the light given. */
    public static int bakedLight(VertexConsumer consumer, int light, ByteBuffer vertex) {
        return light;
    }

    /** A baked quad's vertex normal as the consumer takes it: vanilla's, the face's. */
    public static void bakedNormal(VertexConsumer consumer, Vector3f normal, ByteBuffer vertex, Matrix3f normalMatrix) {
    }
}
