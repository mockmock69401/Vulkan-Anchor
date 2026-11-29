package net.vulkanmod.config.gui;

import it.unimi.dsi.fastutil.objects.ObjectArraySet;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.vulkanmod.Initializer;
import net.vulkanmod.config.option.Options;

import java.util.Set;

public class ModSettingsRegistry {

    /** The settings screen's mod icon (branding/icon-mark-512.png's anchor on a transparent ground). */
    public static final ResourceLocation ANCHOR_ICON = ResourceLocation.fromNamespaceAndPath("vulkanmod", "anchor_icon.png");

    public static final ModSettingsRegistry INSTANCE = new ModSettingsRegistry();

    private final Set<ModSettingsEntry> modEntries = new ObjectArraySet<>();

    ModSettingsRegistry() {
        //2026-11-29 (the user): the fork's own name and anchor mark, not VulkanMod Reforged's
        ModSettingsEntry vulkanModSettings = new ModSettingsEntry(Component.literal("Vulkan Anchor").withStyle(ChatFormatting.DARK_RED),
                                                                  () -> ANCHOR_ICON,
                                                                  Options::getOptionPages,
                                                                  () -> Initializer.CONFIG.write());
        this.addModEntry(vulkanModSettings);
    }

    public void addModEntry(ModSettingsEntry entry) {
        this.modEntries.add(entry);
    }

    public Set<ModSettingsEntry> getModEntries() {
        return modEntries;
    }
}
