package dev.buildpilot;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.ItemStack;

/** Small, bounded inventory operations using the normal player inventory menu. */
final class InventoryHelper {
    private InventoryHelper() {}

    static int menuSlotForInventoryIndex(int index) {
        return index < 9 ? 36 + index : index;
    }

    static boolean swapInventoryItemToSelectedHotbar(Minecraft mc, LocalPlayer player, int inventoryIndex) {
        if (inventoryIndex < 0 || inventoryIndex >= player.getInventory().getNonEquipmentItems().size()
                || !player.inventoryMenu.getCarried().isEmpty()) return false;
        if (inventoryIndex < 9) {
            player.getInventory().setSelectedSlot(inventoryIndex);
        } else {
            mc.gameMode.handleContainerInput(player.inventoryMenu.containerId, inventoryIndex,
                    player.getInventory().getSelectedSlot(), ContainerInput.SWAP, player);
        }
        return true;
    }

    static boolean swapIntoOffhand(Minecraft mc, LocalPlayer player, int inventoryIndex) {
        if (inventoryIndex < 0 || inventoryIndex >= player.getInventory().getNonEquipmentItems().size()
                || !player.inventoryMenu.getCarried().isEmpty()) return false;
        int source = menuSlotForInventoryIndex(inventoryIndex);
        int offhand = InventoryMenu.SHIELD_SLOT;
        click(mc, player, source, ContainerInput.PICKUP);
        click(mc, player, offhand, ContainerInput.PICKUP);
        click(mc, player, source, ContainerInput.PICKUP);
        return true;
    }

    static boolean equipArmor(Minecraft mc, LocalPlayer player, int inventoryIndex, int armorSlot) {
        if (inventoryIndex < 0 || inventoryIndex >= player.getInventory().getNonEquipmentItems().size()
                || !player.inventoryMenu.getCarried().isEmpty()) return false;
        int source = menuSlotForInventoryIndex(inventoryIndex);
        click(mc, player, source, ContainerInput.PICKUP);
        click(mc, player, armorSlot, ContainerInput.PICKUP);
        click(mc, player, source, ContainerInput.PICKUP);
        return true;
    }

    static void restoreSwap(Minecraft mc, LocalPlayer player, int sourceInventoryIndex, int selectedSlot) {
        if (sourceInventoryIndex >= 9 && sourceInventoryIndex < 36
                && player.inventoryMenu.getCarried().isEmpty()) {
            mc.gameMode.handleContainerInput(player.inventoryMenu.containerId, sourceInventoryIndex,
                    selectedSlot, ContainerInput.SWAP, player);
        }
    }

    private static void click(Minecraft mc, LocalPlayer player, int slot, ContainerInput input) {
        mc.gameMode.handleContainerInput(player.inventoryMenu.containerId, slot, 0, input, player);
    }

    static ItemStack inventoryStack(LocalPlayer player, int index) {
        return player.getInventory().getNonEquipmentItems().get(index);
    }
}
