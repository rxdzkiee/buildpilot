package dev.buildpilot;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.Container;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import java.util.*;
import java.util.function.Predicate;

/** Fetches blocks or food from chests the player has marked, and only from those. */
final class Restock {
    private enum Phase { IDLE, WALK, OPEN, TAKE, RETURN }

    private static final int MAX_STACKS = 4;
    private static Phase phase = Phase.IDLE;
    private static Predicate<ItemStack> wanted;
    private static BlockPos chest;
    /** Where building was left off, to walk back to. */
    private static BlockPos home;
    private static Deque<PathFinder.Step> path;
    private static final Set<BlockPos> tried = new HashSet<>();
    private static int age, wait, taken;

    static boolean active() { return phase != Phase.IDLE; }

    /** Marks or unmarks the container under the crosshair. */
    static void mark() {
        Minecraft mc = Minecraft.getInstance();
        if (!(mc.hitResult instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK
                || !(mc.level.getBlockEntity(hit.getBlockPos()) instanceof Container)) {
            Pilot.say("Look at a chest, barrel or shulker box first.");
            return;
        }
        String key = Spots.key(mc.level, hit.getBlockPos());
        boolean removed = Pilot.CONFIG.chests.remove(key);
        if (!removed) Pilot.CONFIG.chests.add(key);
        Pilot.CONFIG.save();
        Pilot.say(removed ? "Chest unmarked." : "Chest marked for restocking.");
    }

    static void reset(Minecraft mc) {
        abandon(mc);
        home = null;
    }

    /** Gives up the current trip but remembers where building was. */
    private static void abandon(Minecraft mc) {
        if ((phase == Phase.OPEN || phase == Phase.TAKE) && chestOpen(mc)) Input.screenPress(mc.options.keyInventory);
        phase = Phase.IDLE;
        tried.clear();
    }

    /** Starts a trip to the nearest marked chest not yet tried. False if there is none. */
    static boolean request(Minecraft mc, Predicate<ItemStack> items) {
        if (!Pilot.CONFIG.restock || Pilot.onScaffold() || mc.player.getInventory().getFreeSlot() < 0) return false;
        BlockPos best = null;
        for (String key : Pilot.CONFIG.chests) {
            BlockPos p = Spots.here(mc.level, key);
            if (p == null || tried.contains(p) || !(mc.level.getBlockEntity(p) instanceof Container)) continue;
            double distance = p.distSqr(mc.player.blockPosition());
            if (distance > 64 * 64 || best != null && distance >= best.distSqr(mc.player.blockPosition())) continue;
            best = p;
        }
        if (best == null) return false;
        Pilot.release();
        BuildPrint.setPrinter(false);
        if (home == null) home = mc.player.blockPosition();
        wanted = items;
        chest = best;
        path = null;
        age = wait = taken = 0;
        phase = Phase.WALK;
        Pilot.status = "Restocking";
        return true;
    }

    private static boolean chestOpen(Minecraft mc) {
        return mc.gui.screen() instanceof AbstractContainerScreen<?> && !(mc.gui.screen() instanceof InventoryScreen);
    }

    /** True if restocking used this tick. */
    static boolean tick(Minecraft mc, LocalPlayer player) {
        boolean danger = player.getHealth() <= Pilot.CONFIG.minHealth
                || Pilot.CONFIG.defense && Defense.threatened(mc, player, 8);
        boolean ourScreen = (phase == Phase.OPEN || phase == Phase.TAKE) && chestOpen(mc);
        // A menu the player opened, or trouble: step aside and let the usual checks run.
        if (danger || mc.gui.screen() != null && !ourScreen) {
            if (phase == Phase.RETURN) path = null;      // carry on home afterwards
            else abandon(mc);
            return false;
        }
        if (++age > 600) {
            if (phase != Phase.RETURN) return next(mc);
            done();
            return true;
        }
        if (wait > 0) { wait--; return true; }
        switch (phase) {
            case WALK -> walk(mc, player);
            case OPEN -> {
                if (chestOpen(mc)) {
                    phase = Phase.TAKE;
                    wait = 10;          // the contents arrive after the screen
                    return true;
                }
                var spot = Faces.toBreak(mc.level, player, player.getEyePosition(), chest);
                if (spot == null) return next(mc);
                Head.lookAt(player, spot.point());
                var hit = Faces.crosshair(player);
                if (hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(chest)) {
                    Input.tap(mc.options.keyUse);
                    wait = 15;
                }
            }
            case TAKE -> {
                if (!chestOpen(mc)) return next(mc);
                if (taken < MAX_STACKS && player.getInventory().getFreeSlot() >= 0) {
                    for (Slot slot : player.containerMenu.slots) {
                        if (slot.container == player.getInventory() || !wanted.test(slot.getItem())) continue;
                        mc.gameMode.handleContainerInput(player.containerMenu.containerId, slot.index, 0,
                                ContainerInput.QUICK_MOVE, player);
                        taken++;
                        wait = 4;
                        return true;
                    }
                }
                Input.screenPress(mc.options.keyInventory);
                if (taken == 0) return next(mc);
                tried.clear();
                path = null;
                age = 0;
                wait = 5;
                phase = Phase.RETURN;
            }
            case RETURN -> walkHome(mc, player);
            default -> { }
        }
        return true;
    }

    private static void walkHome(Minecraft mc, LocalPlayer player) {
        if (path == null) {
            BlockPos feet = BlockPos.containing(player.getX(), player.getY() + 0.2, player.getZ());
            path = PathFinder.find(mc.level, feet, home, p -> p.distSqr(home) <= 2, 0, p -> false, true);
        }
        if (path == null || path.isEmpty()) done();
        else if (Pilot.moveTo(mc, player, path.peekFirst().to(), false)) path.pollFirst();
    }

    private static void done() {
        phase = Phase.IDLE;
        home = null;
        Pilot.release();
        Pilot.resume();
        Pilot.status = "Running";
    }

    /** This chest was no help; try another, or give up so the usual stop applies. */
    private static boolean next(Minecraft mc) {
        if (chestOpen(mc)) Input.screenPress(mc.options.keyInventory);
        tried.add(chest);
        phase = Phase.IDLE;
        Pilot.release();
        Pilot.resume();
        return false;
    }

    private static void walk(Minecraft mc, LocalPlayer player) {
        if (path == null) {
            BlockPos feet = BlockPos.containing(player.getX(), player.getY() + 0.2, player.getZ());
            path = PathFinder.find(mc.level, feet, chest, p -> PathFinder.inReach(p, chest)
                    && Faces.toBreak(mc.level, player, new Vec3(p.getX() + 0.5, p.getY() + 1.62, p.getZ() + 0.5),
                    chest) != null, 0, p -> false, true);
            if (path == null) { next(mc); return; }
        }
        if (path.isEmpty()) {
            Pilot.release();
            phase = Phase.OPEN;
            wait = 3;
        } else if (Pilot.moveTo(mc, player, path.peekFirst().to(), false)) {
            path.pollFirst();
        }
    }
}
