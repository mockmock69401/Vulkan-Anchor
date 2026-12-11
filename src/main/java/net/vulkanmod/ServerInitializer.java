package net.vulkanmod;

import net.vulkanmod.visuals.dh.DhPresence;
import net.vulkanmod.visuals.dh.DhWorldGenGuard;

/**
 * The dedicated server half of Initializer (2026-11-02): only Distant Horizons' world generation fixes, for a server that generates its
 * players' LODs. The isolation mixins are common mixins; this holds DH's generator mode with Lost Cities (DhWorldGenGuard).
 */
public final class ServerInitializer {
	private ServerInitializer() {}

	/** The dedicated server's setup, once the loader has constructed the mods. */
	public static void onDedicatedServerSetup() {
		// DhWorldGenGuard names DH types, so it must not load without DH
		if (DhPresence.current() != DhPresence.State.ABSENT) DhWorldGenGuard.installServer();
	}
}
