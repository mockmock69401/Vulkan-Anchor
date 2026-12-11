package net.vulkanmod.forge.mixin;

import net.minecraft.client.Minecraft;
import net.vulkanmod.compat.ExternalClientFaultBoundary;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** MinecraftMixin's Forge half: Forge's client tick events, which Forge's patch calls from Minecraft.tick. */
@Mixin(Minecraft.class)
public class ForgeMinecraftMixin {

    /**
     * 2026-11-30 (audit): a failing external listener of the client tick events (ExternalClientFaultBoundary's list) is contained at the
     * event, so vanilla's tick body (the GUI, the game mode and its connection, the level and its entities) still runs. Caught only
     * around the whole tick (guardClientTick, kept for failures from elsewhere), a throw from the start event cut every tick short.
     */
    @Redirect(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraftforge/event/ForgeEventFactory;onPreClientTick()V", remap = false),
            require = 0)
    private void vulkanmod$guardPreClientTick() {
        ExternalClientFaultBoundary.runGuarded(net.minecraftforge.event.ForgeEventFactory::onPreClientTick, "client tick start event");
    }

    @Redirect(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraftforge/event/ForgeEventFactory;onPostClientTick()V", remap = false),
            require = 0)
    private void vulkanmod$guardPostClientTick() {
        ExternalClientFaultBoundary.runGuarded(net.minecraftforge.event.ForgeEventFactory::onPostClientTick, "client tick end event");
    }
}
