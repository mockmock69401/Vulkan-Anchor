package net.vulkanmod.fabric;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;
import net.minecraft.network.chat.Component;
import net.vulkanmod.config.gui.VOptionScreen;

/** Mod Menu's config button (Forge's ConfigScreenFactory): Mod Menu loads this entry point only when it is installed. */
public final class ModMenuEntry implements ModMenuApi {
	@Override
	public ConfigScreenFactory<?> getModConfigScreenFactory() {
		return parent -> new VOptionScreen(Component.literal("VulkanMod Settings"), parent);
	}
}
