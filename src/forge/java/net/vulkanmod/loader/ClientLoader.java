package net.vulkanmod.loader;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.datafixers.util.Pair;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.server.packs.resources.ResourceProvider;
import net.minecraftforge.client.ClientCommandHandler;
import net.minecraftforge.client.event.RegisterShadersEvent;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.client.extensions.IForgeDimensionSpecialEffects;
import net.minecraftforge.client.extensions.IForgeVertexConsumer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.fml.ModLoader;
import net.vulkanmod.visuals.render.FarClouds;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.DoubleUnaryOperator;

/** Loader's client half, the Forge build's side: the client's events and the client APIs Forge adds. Call it on the client only. */
public final class ClientLoader {
    private ClientLoader() {
    }

    // Frames and the HUD

    /** At the start of every rendered frame (Forge's RenderTickEvent START). */
    public static void onRenderTickStart(Runnable action) {
        MinecraftForge.EVENT_BUS.addListener((TickEvent.RenderTickEvent e) -> {
            if (e.phase == TickEvent.Phase.START) action.run();
        });
    }

    /** At the end of every rendered frame (Forge's RenderTickEvent END). */
    public static void onRenderTickEnd(Runnable action) {
        MinecraftForge.EVENT_BUS.addListener((TickEvent.RenderTickEvent e) -> {
            if (e.phase == TickEvent.Phase.END) action.run();
        });
    }

    /** After the HUD is drawn (Forge's RenderGuiEvent.Post). */
    public static void onHudRendered(Consumer<GuiGraphics> action) {
        MinecraftForge.EVENT_BUS.addListener((RenderGuiEvent.Post e) -> action.accept(e.getGuiGraphics()));
    }

    // The camera

    /** Every frame: the camera's yaw, which the hook may change. */
    public static void onCameraYaw(DoubleUnaryOperator yaw) {
        MinecraftForge.EVENT_BUS.addListener((ViewportEvent.ComputeCameraAngles e) -> e.setYaw((float) yaw.applyAsDouble(e.getYaw())));
    }

    /** Every frame the field of view comes from the options (not a spyglass or a menu's): the field of view, which the hook may change. */
    public static void onConfiguredFov(DoubleUnaryOperator fov) {
        MinecraftForge.EVENT_BUS.addListener((ViewportEvent.ComputeFov e) -> {
            if (e.usedConfiguredFov()) e.setFOV(fov.applyAsDouble(e.getFOV()));
        });
    }

    // Commands and keys

    /** Runs a client command (no slash); false when there is no such command. */
    public static boolean runClientCommand(String command) {
        return ClientCommandHandler.runCommand(command);
    }

    /** The key a mapping is bound to. */
    public static InputConstants.Key boundKey(KeyMapping mapping) {
        return mapping.getKey();
    }

    // Rendering

    /** Hands the core shaders just loaded to the mods that add their own (Forge's RegisterShadersEvent). */
    public static void registerModShaders(GameRenderer renderer, ResourceProvider provider,
                                          List<Pair<ShaderInstance, Consumer<ShaderInstance>>> shaders) {
        ModLoader.get().postEvent(new RegisterShadersEvent(provider, shaders));
    }

    /** The shaders are in place. Forge mods add theirs through RegisterShadersEvent: nothing left to call. */
    public static void shadersReloaded(GameRenderer renderer, ResourceProvider provider) {
    }

    /** Whether a level's dimension draws its own clouds (overrides Forge's renderClouds hook). */
    public static boolean drawsOwnClouds(ClientLevel level) {
        return OWN_CLOUDS.get(level.effects().getClass());
    }

    private static final OwnClouds OWN_CLOUDS = new OwnClouds();

    private static final class OwnClouds extends ClassValue<Boolean> {
        @Override
        protected Boolean computeValue(Class<?> type) {
            return FarClouds.overrides(type, IForgeDimensionSpecialEffects.class, "renderClouds", ClientLevel.class, int.class, float.class,
                    PoseStack.class, double.class, double.class, double.class, Matrix4f.class);
        }
    }

    /**
     * Whether the current level's dimension draws its own sky, weather or clouds in place of vanilla's, so the visuals leave vanilla's
     * method to it. On Forge the dimension effects' hooks run inside vanilla's methods and are not asked here (false).
     */
    public static boolean levelDrawsOwnSky() {
        return false;
    }

    public static boolean levelDrawsOwnWeather() {
        return false;
    }

    public static boolean levelDrawsOwnClouds() {
        return false;
    }

    /** After LevelRendererMixin has set the terrain up in place of setupRender: nothing on Forge (no event there). */
    public static void afterTerrainSetup(net.minecraft.client.renderer.LevelRenderer levelRenderer, net.minecraft.client.renderer.culling.Frustum frustum) {
    }

    /** A baked quad's vertex light as the consumer takes it (Forge lets a consumer add the quad's own light). */
    public static int bakedLight(VertexConsumer consumer, int light, ByteBuffer vertex) {
        return ((IForgeVertexConsumer) consumer).applyBakedLighting(light, vertex);
    }

    /** A baked quad's vertex normal as the consumer takes it (Forge reads the quad's own normal). */
    public static void bakedNormal(VertexConsumer consumer, Vector3f normal, ByteBuffer vertex, Matrix3f normalMatrix) {
        ((IForgeVertexConsumer) consumer).applyBakedNormals(normal, vertex, normalMatrix);
    }
}
