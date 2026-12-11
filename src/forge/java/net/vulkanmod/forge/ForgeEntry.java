package net.vulkanmod.forge;

import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.ModContainer;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLDedicatedServerSetupEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.fml.loading.FMLEnvironment;
import net.vulkanmod.Initializer;
import net.vulkanmod.ServerInitializer;

/**
 * Forge's entry point. 2026-11-02: a dedicated server constructs this class too, so it names no client type (InitializerDistTest);
 * the client's registrations are ForgeClientEntry's.
 */
@Mod("vulkanmod")
public class ForgeEntry {

	// Forge 47's FMLModContainer only tries (FMLJavaModLoadingContext) and (); NeoForge uses the constructor below.
	public ForgeEntry(FMLJavaModLoadingContext context) {
		this(context.getModEventBus(), ModLoadingContext.get().getActiveContainer());
	}

	public ForgeEntry(IEventBus modEventBus, ModContainer modContainer) {
		Initializer.setVersion(modContainer.getModInfo().getVersion().toString());
		if (FMLEnvironment.dist.isClient()) {
			ForgeClientEntry.register(modEventBus, modContainer);
		} else {
			Initializer.LOGGER.info("VulkanMod renders on the client; on a dedicated server only Distant Horizons' world generation fixes run");
			modEventBus.addListener((FMLDedicatedServerSetupEvent event) -> ServerInitializer.onDedicatedServerSetup());
		}
	}
}
