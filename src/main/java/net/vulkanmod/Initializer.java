package net.vulkanmod;

import net.vulkanmod.config.Config;
import net.vulkanmod.loader.Loader;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * The mod's version, logger and config. The loader's entry point (ForgeEntry, the Fabric build's own) sets the version and calls
 * ClientInitializer or ServerInitializer. 2026-11-02: a dedicated server loads this class too, so it names no client type
 * (InitializerDistTest).
 */
public class Initializer {
	public static final Logger LOGGER = LogManager.getLogger("VulkanMod");

	private static String VERSION = "0.4.9-dev";
	public static Config CONFIG;

	static {
		// The window mixins reach CONFIG before the mod is constructed; a dedicated server has no GLFW and never reads it
		if (Loader.isClient()) CONFIG = ClientInitializer.bootConfig();
	}

	/** The loader's entry point, with the version from the mod's metadata. */
	public static void setVersion(String version) {
		VERSION = version;
	}

	public static String getVersion() {
		return VERSION;
	}
}
