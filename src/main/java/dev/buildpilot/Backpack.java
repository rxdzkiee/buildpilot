package dev.buildpilot;

import dev.buildpilot.mixin.ContainerScreenAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Predicate;

/** Restocks the hotbar like a player: open inventory, point at a stack, press a number key, close. */
final class Backpack {
    private enum Phase { IDLE, OPENING, PICK, POINTING, CLOSING }

    private static Phase phase = Phase.IDLE;
    /** Inventory slots (9 to 35) still to be moved to the hotbar. */
    private static final Deque<Integer> wanted = new ArrayDeque<>();
    private static final long[] lastUsed = new long[9];
    private static final boolean[] filled = new boolean[9];
    private static int source, destination, wait, age;
    private static double goalX, goalY;
    private static long lastFrame;
    private static boolean toOffhand;

    static boolean active() { return phase != Phase.IDLE; }

    static void used(int hotbarSlot) { lastUsed[hotbarSlot] = System.nanoTime(); }

    /** Fetches one slot, and tops up a temporary block and missing tools while the inventory is open. */
    static void fetch(Minecraft mc, int slot, List<Predicate<ItemStack>> extras) {
        List<ItemStack> items = mc.player.getInventory().getNonEquipmentItems();
        wanted.clear();
        toOffhand = false;
        wanted.add(slot);
        for (Predicate<ItemStack> extra : extras) {
            if (items.subList(0, 9).stream().anyMatch(extra)) continue;
            for (int i = 9; i < 36; i++) {
                if (extra.test(items.get(i)) && !wanted.contains(i)) {
                    wanted.add(i);
                    break;
                }
            }
        }
        java.util.Arrays.fill(filled, false);
        Input.tap(mc.options.keyInventory);
        next(Phase.OPENING);
    }

    /** Moves one stack from the inventory (slots 9 to 35) into the off hand. */
    static void fetchOffhand(Minecraft mc, int slot) {
        wanted.clear();
        wanted.add(slot);
        toOffhand = true;
        Input.tap(mc.options.keyInventory);
        next(Phase.OPENING);
    }

    private static void next(Phase p) {
        phase = p;
        age = 0;
        wait = 3 + ThreadLocalRandom.current().nextInt(4);
    }

    static void reset(Minecraft mc) {
        if (active() && mc.gui.screen() instanceof InventoryScreen) Input.screenPress(mc.options.keyInventory);
        phase = Phase.IDLE;
        wanted.clear();
    }

    static void tick(Minecraft mc) {
        age++;
        if (phase == Phase.OPENING) {
            if (mc.gui.screen() instanceof InventoryScreen) next(Phase.PICK);
            else if (age > 20 || mc.gui.screen() != null) phase = Phase.IDLE;
            return;
        }
        // Closed by the player, or replaced by another screen: leave it alone.
        if (!(mc.gui.screen() instanceof InventoryScreen screen)) {
            phase = Phase.IDLE;
            return;
        }
        if (age > 60 && phase != Phase.CLOSING) next(Phase.CLOSING);
        if (wait > 0) { wait--; return; }

        switch (phase) {
            case PICK -> {
                Integer slot = wanted.pollFirst();
                if (slot == null) { next(Phase.CLOSING); return; }
                source = slot;
                destination = toOffhand ? -1 : slotToReplace(mc);
                Slot s = mc.player.inventoryMenu.getSlot(source);
                ContainerScreenAccessor at = (ContainerScreenAccessor) screen;
                double scale = (double) mc.getWindow().getScreenWidth() / mc.getWindow().getGuiScaledWidth();
                goalX = (at.buildpilot$left() + s.x + 5 + ThreadLocalRandom.current().nextInt(7)) * scale;
                goalY = (at.buildpilot$top() + s.y + 5 + ThreadLocalRandom.current().nextInt(7)) * scale;
                lastFrame = 0;
                next(Phase.POINTING);
            }
            case POINTING -> {
                Slot over = ((ContainerScreenAccessor) screen).buildpilot$hovered();
                if (over == null || over.index != source) return;
                // Number key over a slot swaps it with that hotbar slot; the swap key, with the off hand.
                if (destination < 0) {
                    Input.screenPress(mc.options.keySwapOffhand);
                } else {
                    Input.screenPress(mc.options.keyHotbarSlots[destination]);
                    filled[destination] = true;
                    used(destination);
                }
                next(Phase.PICK);
            }
            case CLOSING -> {
                Input.screenPress(mc.options.keyInventory);
                wait = 5;
            }
            default -> { }
        }
    }

    /** Glides the cursor toward the stack; called every frame. */
    static void frame(Minecraft mc) {
        if (phase != Phase.POINTING || !(mc.gui.screen() instanceof InventoryScreen)) return;
        long now = System.nanoTime();
        double dt = lastFrame == 0 ? 0.016 : Math.min((now - lastFrame) / 1.0e9, 0.05);
        lastFrame = now;
        double step = 1 - Math.exp(-dt * 12);
        double x = mc.mouseHandler.xpos(), y = mc.mouseHandler.ypos();
        if (Math.hypot(goalX - x, goalY - y) < 0.5) return;
        Input.moveMouse(x + (goalX - x) * step, y + (goalY - y) * step);
    }

    /** Empty first, then spare items, keeping tools and the last temporary block; oldest used wins. */
    private static int slotToReplace(Minecraft mc) {
        List<ItemStack> items = mc.player.getInventory().getNonEquipmentItems();
        long temps = items.subList(0, 9).stream().filter(Pilot::isTempBlock).count();
        int best = 0, bestRank = Integer.MAX_VALUE;
        for (int i = 0; i < 9; i++) {
            ItemStack s = items.get(i);
            int rank = filled[i] ? 9 : s.isEmpty() ? 0 : s.isDamageableItem() ? 5
                    : Pilot.isTempBlock(s) && temps <= 1 ? 4 : 1;
            if (rank < bestRank || rank == bestRank && lastUsed[i] < lastUsed[best]) {
                best = i;
                bestRank = rank;
            }
        }
        return best;
    }
}
