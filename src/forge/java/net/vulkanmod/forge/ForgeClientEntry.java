package net.vulkanmod.forge;

import net.minecraft.network.chat.Component;
import net.minecraftforge.client.ConfigScreenHandler;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.ModContainer;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import net.vulkanmod.ClientInitializer;
import net.vulkanmod.config.gui.VOptionScreen;

/** ForgeEntry's client half: the client setup, Forge-only model fixes and the mod list's config screen. Called only on the client. */
final class ForgeClientEntry {
	private ForgeClientEntry() {}

	static void register(IEventBus modEventBus, ModContainer modContainer) {
		modEventBus.addListener((FMLClientSetupEvent event) -> ClientInitializer.onInitializeClient());
		//2026-10-29: Refueled's road markers off the road's depth (RoadMarkerLift)
		modEventBus.addListener(net.vulkanmod.compat.render.RoadMarkerLift::onModifyBakingResult);
		modContainer.registerExtensionPoint(ConfigScreenHandler.ConfigScreenFactory.class,
				() -> new ConfigScreenHandler.ConfigScreenFactory(
						(minecraft, parent) -> new VOptionScreen(Component.literal("VulkanMod Settings"), parent)));
	}
}
