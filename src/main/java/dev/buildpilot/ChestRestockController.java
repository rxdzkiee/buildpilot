package dev.buildpilot;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.tags.ItemTags;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Pulls only useful supplies from an open chest-style container.
 * Transfers are normal menu QUICK_MOVE actions and are deliberately rate-limited.
 */
final class ChestRestockController {
    private static final int MAX_BUILD_CHECKS_PER_TICK = 320;
    private static final long BUILD_SCAN_BUDGET_NANOS = 1_200_000L;
    private static final int BLOCK_TARGET = 64;
    private static final int FOOD_TARGET = 16;
    private static final int GAP_TARGET = 4;
    private static final int TOTEM_TARGET = 2;

    private static int activeMenuId = -1;
    private static long nextTransferTick;
    private static boolean completed;
    private static int movedStacks;
    private static boolean requestPending;
    private static boolean setupSession;
    private static BuildDemandScan buildScan;

    private ChestRestockController() {}

    /** Force another pass through the currently open chest, or the next chest opened. */
    static void request() {
        requestPending = true;
    }

    static boolean isActive() { return activeMenuId != -1; }

    static void tick(Minecraft mc) {
        if (mc == null || mc.player == null || mc.level == null || mc.gameMode == null) {
            clearSession(false, mc);
            return;
        }
        if (!Pilot.CONFIG.autoRestock && !Pilot.isStartupSetupPending()) {
            clearSession(false, mc);
            return;
        }
        LocalPlayer player = mc.player;
        if (player.hasInfiniteMaterials() && !Pilot.isStartupSetupPending()) {
            clearSession(false, mc);
            return;
        }
        if (!(mc.gui.screen() instanceof ContainerScreen)
                || !(player.containerMenu instanceof ChestMenu menu)) {
            clearSession(activeMenuId != -1, mc);
            return;
        }

        if (activeMenuId != menu.containerId || requestPending) {
            beginSession(mc, menu);
            requestPending = false;
        }
        if (completed || !menu.getCarried().isEmpty()) return;

        if (buildScan != null && !buildScan.finished()) buildScan.advance(mc);
        long gameTick = mc.level.getGameTime();
        if (gameTick < nextTransferTick) return;

        int chestSlots = menu.getRowCount() * 9;
        int bestSlot = -1;
        int bestPriority = Integer.MAX_VALUE;

        for (int slot = 0; slot < chestSlots; slot++) {
            ItemStack stack = menu.getSlot(slot).getItem();
            if (stack.isEmpty() || !canFit(player, stack)) continue;
            int priority = priority(player, stack, buildScan != null && buildScan.finished()
                    ? buildScan.neededItems() : Set.of());
            if (priority >= 0 && priority < bestPriority) {
                bestPriority = priority;
                bestSlot = slot;
            }
        }

        if (bestSlot >= 0) {
            // One shift-click per two ticks gives the server time to acknowledge the transfer
            // and prevents repeated clicks against a stale chest slot on slower connections.
            mc.gameMode.handleContainerInput(menu.containerId, bestSlot, 0,
                    ContainerInput.QUICK_MOVE, player);
            movedStacks++;
            nextTransferTick = gameTick + 2;
            Pilot.status = "Restocking useful supplies from chest";
            return;
        }

        // Emergency/survival supplies can be moved while the schematic demand scan is still in
        // progress. Do not declare completion until the nearby building-item scan is finished.
        if (buildScan != null && !buildScan.finished()) return;
        completed = true;
        Pilot.status = Pilot.isStartupSetupPending()
                ? "Supply check complete - close chest to start"
                : movedStacks > 0 ? "Chest restock complete" : "No needed supplies in chest";
        if (movedStacks > 0) Pilot.say("Restocked " + movedStacks + " stack(s) from the chest.");
    }

    private static void beginSession(Minecraft mc, ChestMenu menu) {
        activeMenuId = menu.containerId;
        nextTransferTick = mc.level.getGameTime();
        completed = false;
        movedStacks = 0;
        setupSession = Pilot.isStartupSetupPending();
        buildScan = new BuildDemandScan(mc);
        Pilot.status = setupSession ? "Startup setup: collecting supplies" : "Checking chest supplies";
    }

    private static void clearSession(boolean finishSetup, Minecraft mc) {
        boolean shouldFinishSetup = finishSetup && setupSession;
        int stacks = movedStacks;
        activeMenuId = -1;
        nextTransferTick = 0;
        completed = false;
        movedStacks = 0;
        setupSession = false;
        buildScan = null;
        if (shouldFinishSetup) Pilot.completeStartupSetup(mc, stacks);
    }

    private static int priority(LocalPlayer player, ItemStack stack, Set<Item> buildNeeds) {
        Item item = stack.getItem();

        if (item == Items.TOTEM_OF_UNDYING && Pilot.CONFIG.autoTotem
                && countItem(player, item) < TOTEM_TARGET) return 0;
        if ((item == Items.GOLDEN_APPLE || item == Items.ENCHANTED_GOLDEN_APPLE)
                && Pilot.CONFIG.autoGap && countItem(player, Items.GOLDEN_APPLE)
                + countItem(player, Items.ENCHANTED_GOLDEN_APPLE) < GAP_TARGET) return 1;
        if (Pilot.CONFIG.autoArmor && CombatController.shouldRestockArmor(player, stack)) return 2;
        if (item == Items.SHIELD && Pilot.CONFIG.autoShield && countItem(player, Items.SHIELD) == 0) return 3;
        if (Pilot.CONFIG.autoCombat && CombatController.shouldRestockWeapon(player, stack)) return 4;
        if ((Pilot.CONFIG.breaking || Pilot.CONFIG.clearPath)
                && toolCategory(stack) != 0 && needsTool(player, stack)) return 5;
        if (Pilot.CONFIG.autoEat && isSafeFood(stack) && countFood(player) < FOOD_TARGET) return 6;
        if (Pilot.CONFIG.autoRestockBlocks && buildNeeds.contains(item)
                && countItem(player, item) < BLOCK_TARGET) return 7;
        if (Pilot.CONFIG.autoRestockBlocks && isClimbBlock(item) && countClimbBlocks(player) < 32) return 7;
        if (Pilot.CONFIG.autoRestockUtilities && needsUtility(player, stack)) return 8;
        return -1;
    }

    private static boolean isClimbBlock(Item item) {
        return item == Items.DIRT || item == Items.COBBLESTONE
                || item == Items.COBBLED_DEEPSLATE || item == Items.NETHERRACK;
    }

    private static int countClimbBlocks(LocalPlayer player) {
        int count = 0;
        for (ItemStack stack : player.getInventory().getNonEquipmentItems()) {
            if (isClimbBlock(stack.getItem())) count += stack.getCount();
        }
        return count;
    }

    private static boolean needsTool(LocalPlayer player, ItemStack candidate) {
        int category = toolCategory(candidate);
        if (category == 0) return false;
        int bestDurability = -1;
        for (ItemStack held : player.getInventory().getNonEquipmentItems()) {
            if (toolCategory(held) == category) bestDurability = Math.max(bestDurability, durabilityPercent(held));
        }
        return bestDurability < 25 && durabilityPercent(candidate) > bestDurability + 10;
    }

    private static int toolCategory(ItemStack stack) {
        if (stack.is(ItemTags.PICKAXES)) return 1;
        if (stack.is(ItemTags.AXES)) return 2;
        if (stack.is(ItemTags.SHOVELS)) return 3;
        if (stack.is(ItemTags.HOES)) return 4;
        return 0;
    }

    private static int durabilityPercent(ItemStack stack) {
        if (!stack.isDamageableItem()) return 100;
        return Math.max(0, (stack.getMaxDamage() - stack.getDamageValue()) * 100
                / Math.max(1, stack.getMaxDamage()));
    }

    private static boolean isSafeFood(ItemStack stack) {
        if (stack.isEmpty() || stack.is(Items.GOLDEN_APPLE) || stack.is(Items.ENCHANTED_GOLDEN_APPLE)
                || stack.is(Items.ROTTEN_FLESH) || stack.is(Items.SPIDER_EYE)
                || stack.is(Items.PUFFERFISH) || stack.is(Items.POISONOUS_POTATO)
                || stack.is(Items.CHICKEN) || stack.is(Items.SUSPICIOUS_STEW)) return false;
        FoodProperties food = stack.get(DataComponents.FOOD);
        return food != null && stack.get(DataComponents.CONSUMABLE) != null;
    }

    private static int countFood(LocalPlayer player) {
        int count = 0;
        for (ItemStack stack : player.getInventory().getNonEquipmentItems()) {
            if (isSafeFood(stack)) count += stack.getCount();
        }
        return count;
    }

    private static int countItem(LocalPlayer player, Item item) {
        int count = 0;
        for (ItemStack stack : player.getInventory().getNonEquipmentItems()) {
            if (stack.is(item)) count += stack.getCount();
        }
        if (player.getOffhandItem().is(item)) count += player.getOffhandItem().getCount();
        return count;
    }

    private static boolean needsUtility(LocalPlayer player, ItemStack stack) {
        Item item = stack.getItem();
        if ((item == Items.ARROW || item == Items.SPECTRAL_ARROW)
                && (hasItem(player, Items.BOW) || hasItem(player, Items.CROSSBOW))) {
            return countItem(player, item) < 32;
        }
        if (item == Items.TORCH || item == Items.SOUL_TORCH) return countItem(player, item) < 32;
        if (item == Items.ENDER_PEARL) return countItem(player, item) < 8;
        if (item == Items.LADDER) return countItem(player, item) < 16;
        if (item == Items.WATER_BUCKET) return countItem(player, item) == 0;
        boolean hasElytra = hasItem(player, Items.ELYTRA)
                || player.inventoryMenu.getSlot(InventoryMenu.ARMOR_SLOT_START + 1).getItem().is(Items.ELYTRA);
        if (item == Items.FIREWORK_ROCKET && hasElytra) return countItem(player, item) < 16;
        return false;
    }

    private static boolean hasItem(LocalPlayer player, Item item) {
        return countItem(player, item) > 0;
    }

    private static boolean canFit(LocalPlayer player, ItemStack incoming) {
        for (ItemStack held : player.getInventory().getNonEquipmentItems()) {
            if (held.isEmpty()) return true;
            if (ItemStack.isSameItemSameComponents(held, incoming)
                    && held.getCount() < held.getMaxStackSize()) return true;
        }
        return false;
    }

    /** Incremental scan for schematic blocks that are still missing near the player. */
    private static final class BuildDemandScan {
        private record Volume(int id, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {}
        private record Cell(int id, int x, int y, int z) {}

        private final List<Volume> volumes = new ArrayList<>();
        private final Set<Item> needed = new HashSet<>();
        private int volumeIndex;
        private int x, y, z;
        private boolean cursorReady;
        private boolean finished;

        BuildDemandScan(Minecraft mc) {
            if (!Pilot.CONFIG.autoRestockBlocks) {
                finished = true;
                return;
            }
            try {
                BlockPos center = mc.player.blockPosition();
                String dimension = mc.level.dimension().identifier().toString();
                for (int id : BuildPrint.ids()) {
                    if (!BuildPrint.visible(id) || !dimension.equals(BuildPrint.dimension(id))) continue;
                    int[] bounds = BuildPrint.bounds(id);
                    if (bounds == null || bounds.length < 6) continue;
                    int minX = Math.max(bounds[0], center.getX() - 20);
                    int maxX = Math.min(bounds[3], center.getX() + 20);
                    int minY = Math.max(bounds[1], center.getY() - 8);
                    int maxY = Math.min(bounds[4], center.getY() + 8);
                    int minZ = Math.max(bounds[2], center.getZ() - 20);
                    int maxZ = Math.min(bounds[5], center.getZ() + 20);
                    if (minX <= maxX && minY <= maxY && minZ <= maxZ) {
                        volumes.add(new Volume(id, minX, minY, minZ, maxX, maxY, maxZ));
                    }
                }
                if (volumes.isEmpty()) finished = true;
            } catch (RuntimeException e) {
                // Restocking emergency items remains available when BuildPrint is absent or its
                // schematic API is unavailable; only schematic-specific block pulls are skipped.
                finished = true;
                System.err.println("[BuildPilot] Could not scan BuildPrint demand for chest restock: " + e);
            }
        }

        void advance(Minecraft mc) {
            if (finished) return;
            long started = System.nanoTime();
            int checked = 0;
            try {
                while (checked < MAX_BUILD_CHECKS_PER_TICK
                        && System.nanoTime() - started < BUILD_SCAN_BUDGET_NANOS) {
                    Cell cell = nextVolumeCell();
                    if (cell == null) {
                        finished = true;
                        break;
                    }
                    checked++;
                    String status = BuildPrint.status(cell.id(), cell.x(), cell.y(), cell.z());
                    if ("MISSING".equals(status)) {
                        Item item = Pilot.itemFor(BuildPrint.expected(cell.id(), cell.x(), cell.y(), cell.z()));
                        if (item != Items.AIR) needed.add(item);
                    }
                }
            } catch (RuntimeException e) {
                finished = true;
                System.err.println("[BuildPilot] Build demand scan stopped: " + e);
            }
        }

        private Cell nextVolumeCell() {
            while (volumeIndex < volumes.size()) {
                Volume v = volumes.get(volumeIndex);
                if (!cursorReady) {
                    x = v.minX();
                    y = v.minY();
                    z = v.minZ();
                    cursorReady = true;
                }

                Cell result = new Cell(v.id(), x, y, z);
                if (z < v.maxZ()) {
                    z++;
                } else if (y < v.maxY()) {
                    y++;
                    z = v.minZ();
                } else if (x < v.maxX()) {
                    x++;
                    y = v.minY();
                    z = v.minZ();
                } else {
                    volumeIndex++;
                    cursorReady = false;
                }
                return result;
            }
            return null;
        }

        boolean finished() { return finished; }
        Set<Item> neededItems() { return needed; }
    }
}
