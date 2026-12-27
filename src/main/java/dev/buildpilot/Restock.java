package dev.buildpilot;

import dev.buildpilot.mixin.ContainerScreenAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.Container;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import java.util.*;
import java.util.function.Predicate;

/** Fetches supplies from chests the player has marked, and only from those. */
final class Restock {
    private enum Phase { IDLE, WALK, OPEN, TAKE, RETURN }

    private static final int MAX_STACKS = 12;
    private static Phase phase = Phase.IDLE;
    private static BlockPos chest;
    /** Where building was left off, to walk back to. */
    private static BlockPos home;
    private static Deque<PathFinder.Step> path;
    private static final Set<BlockPos> tried = new HashSet<>();
    /** Supplies the chests could not fill; not asked for again until the next start. */
    private static final Set<String> unavailable = new HashSet<>();
    private static int age, wait, taken;
    /** The slot the cursor is heading for in an open chest. */
    private static Slot aim;
    private static double goalX, goalY;
    private static int aimAge;
    private static long lastFrame;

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
        unavailable.clear();
    }

    /** Gives up the current trip but remembers where building was. */
    private static void abandon(Minecraft mc) {
        if ((phase == Phase.OPEN || phase == Phase.TAKE) && chestOpen(mc)) Input.screenPress(mc.options.keyInventory);
        phase = Phase.IDLE;
        tried.clear();
    }

    /** Starts a trip if anything is running low and a marked chest is near. */
    static boolean request(Minecraft mc) {
        if (!Pilot.CONFIG.restock || Pilot.onScaffold() || mc.player.getInventory().getFreeSlot() < 0) return false;
        List<Supplies.Need> low = Supplies.all(mc.player).stream()
                .filter(n -> !unavailable.contains(n.name()) && n.count(mc.player) < n.low()).toList();
        if (low.isEmpty() || !headFor(mc)) return false;
        if (home == null) home = mc.player.blockPosition();
        taken = 0;
        Pilot.say("Restocking: " + String.join(", ", low.stream().map(Supplies.Need::name).toList()));
        return true;
    }

    /** Sets off to the nearest marked chest not yet tried. False if there is none. */
    private static boolean headFor(Minecraft mc) {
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
        chest = best;
        path = null;
        age = wait = 0;
        phase = Phase.WALK;
        Pilot.status = "Restocking";
        return true;
    }

    /** True while any wanted supply is not yet full. */
    private static boolean anyShort(LocalPlayer player) {
        return Supplies.all(player).stream()
                .anyMatch(n -> !unavailable.contains(n.name()) && n.count(player) < n.full());
    }

    /**
     * Moves stacks with the mouse: one click picks a stack up, the next puts it in an empty slot.
     * False once this chest has nothing more for us.
     */
    private static boolean takeStep(Minecraft mc, LocalPlayer player) {
        if (!(mc.gui.screen() instanceof AbstractContainerScreen<?> screen)) return false;
        boolean carrying = !player.containerMenu.getCarried().isEmpty();
        if (aim == null) {
            aim = carrying ? emptySlot(player) : wantedSlot(player);
            if (aim == null) return false;
            ContainerScreenAccessor at = (ContainerScreenAccessor) screen;
            double scale = (double) mc.getWindow().getScreenWidth() / mc.getWindow().getGuiScaledWidth();
            goalX = (at.buildpilot$left() + aim.x + 8) * scale;
            goalY = (at.buildpilot$top() + aim.y + 8) * scale;
            aimAge = 0;
            lastFrame = 0;
        } else if (((ContainerScreenAccessor) screen).buildpilot$hovered() == aim) {
            Input.click();
            if (carrying) taken++;
            aim = null;
            wait = 4;
        } else if (++aimAge > 40) {
            aim = null;
        }
        return true;
    }

    private static Slot wantedSlot(LocalPlayer player) {
        if (taken >= MAX_STACKS || emptySlot(player) == null) return null;
        for (Supplies.Need need : Supplies.all(player)) {
            if (need.count(player) >= need.full()) continue;
            for (Slot slot : player.containerMenu.slots) {
                if (slot.container != player.getInventory() && !slot.getItem().isEmpty()
                        && need.item().test(slot.getItem())) return slot;
            }
        }
        return null;
    }

    private static Slot emptySlot(LocalPlayer player) {
        for (Slot slot : player.containerMenu.slots) {
            if (slot.container == player.getInventory() && slot.getContainerSlot() < 36
                    && slot.getItem().isEmpty()) return slot;
        }
        return null;
    }

    /** Glides the cursor in an open chest; called every frame. */
    static void frame(Minecraft mc) {
        if (phase != Phase.TAKE || aim == null || !chestOpen(mc)) return;
        long now = System.nanoTime();
        double dt = lastFrame == 0 ? 0.016 : Math.min((now - lastFrame) / 1.0e9, 0.05);
        lastFrame = now;
        double step = 1 - Math.exp(-dt * 12);
        double x = mc.mouseHandler.xpos(), y = mc.mouseHandler.ypos();
        if (Math.hypot(goalX - x, goalY - y) >= 0.5) Input.moveMouse(x + (goalX - x) * step, y + (goalY - y) * step);
    }

    /** No more chests to try: note what is missing and walk back. */
    private static void goHome(Minecraft mc) {
        List<String> missing = Supplies.all(mc.player).stream()
                .filter(n -> !unavailable.contains(n.name()) && n.count(mc.player) < n.low())
                .map(Supplies.Need::name).toList();
        unavailable.addAll(missing);
        if (!missing.isEmpty()) Pilot.say("Not found in your chests: " + String.join(", ", missing));
        tried.clear();
        path = null;
        age = 0;
        wait = 5;
        phase = Phase.RETURN;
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
                    aim = null;
                    age = 0;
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
                if (takeStep(mc, player)) return true;
                Input.screenPress(mc.options.keyInventory);
                tried.add(chest);
                if (!anyShort(player) || taken >= MAX_STACKS || !headFor(mc)) goHome(mc);
                wait = 5;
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

    /** This chest was no help; try another, or go back. */
    private static boolean next(Minecraft mc) {
        if (chestOpen(mc)) Input.screenPress(mc.options.keyInventory);
        tried.add(chest);
        if (!headFor(mc)) goHome(mc);
        wait = 5;
        return true;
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
