package dev.buildpilot.mixin;

import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.world.item.CreativeModeTab;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Minimal access to the vanilla Creative search tab; all item moves still use its UI handlers. */
@Mixin(value = CreativeModeInventoryScreen.class, remap = false)
public interface CreativeInventoryScreenAccessor {
    @Accessor(value = "searchBox", remap = false)
    EditBox buildPilotGetSearchBox();

    @Invoker(value = "getTabX", remap = false)
    int buildPilotGetTabX(CreativeModeTab tab);

    @Invoker(value = "getTabY", remap = false)
    int buildPilotGetTabY(CreativeModeTab tab);
}
