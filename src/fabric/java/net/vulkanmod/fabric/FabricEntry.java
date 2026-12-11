package net.vulkanmod.fabric;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import net.vulkanmod.ClientInitializer;
import net.vulkanmod.Initializer;
import net.vulkanmod.ServerInitializer;

/**
 * Fabric's entry points: the client's setup (Forge runs it at FMLClientSetupEvent) and the dedicated server's (Distant Horizons' world
 * generation fixes). Fabric Loader calls only the one for its side, so neither names the other side's types.
 */
public final class FabricEntry implements ClientModInitializer, DedicatedServerModInitializer {
	@Override
	public void onInitializeClient() {
		setVersion();
		ClientInitializer.onInitializeClient();
	}

	@Override
	public void onInitializeServer() {
		setVersion();
		Initializer.LOGGER.info("VulkanMod renders on the client; on a dedicated server only Distant Horizons' world generation fixes run");
		ServerInitializer.onDedicatedServerSetup();
	}

	private static void setVersion() {
		FabricLoader.getInstance().getModContainer("vulkanmod")
				.ifPresent(mod -> Initializer.setVersion(mod.getMetadata().getVersion().getFriendlyString()));
	}
}
