package dev.buildpilot.mixin;

import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Accesses vanilla container-screen geometry for mouse events dispatched through the UI. */
@Mixin(value = AbstractContainerScreen.class, remap = false)
public interface AbstractContainerScreenAccessor {
    @Accessor(value = "leftPos", remap = false)
    int buildPilotGetLeftPos();

    @Accessor(value = "topPos", remap = false)
    int buildPilotGetTopPos();
}
