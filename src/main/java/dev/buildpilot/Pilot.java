package dev.buildpilot;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import java.util.*;
import java.util.function.Predicate;

public final class Pilot {
    private record Target(int id, BlockPos pos, boolean dig) {}
    private record ScanRegion(int id, int minX, int maxX, int minY, int maxY, int minZ, int maxZ) {}

    /** Persistent schematic scan cursor; block checks are spread over multiple client ticks. */
    private static final class ScanState {
        final String dimension;
        final BlockPos center;
        final List<ScanRegion> regions = new ArrayList<>();
        long totalCells;
        long scannedCells;
        int regionIndex;
        int x, y, z;
        final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        Target best;
        double bestScore = Double.POSITIVE_INFINITY;
        Item lacking;

        ScanState(Minecraft mc, BlockPos center) {
            this.center = center.immutable();
            this.dimension = mc.level.dimension().identifier().toString();
            for (int id : BuildPrint.ids()) {
                if (!dimension.equals(BuildPrint.dimension(id))) continue;
                int[] b = BuildPrint.bounds(id);
                if (b == null || b.length < 6) continue;
                int minX = Math.max(b[0], center.getX() - CONFIG.searchWide);
                int maxX = Math.min(b[3], center.getX() + CONFIG.searchWide);
                int minY = Math.max(b[1], center.getY() - CONFIG.searchHigh);
                int maxY = Math.min(b[4], center.getY() + CONFIG.searchHigh);
                int minZ = Math.max(b[2], center.getZ() - CONFIG.searchWide);
                int maxZ = Math.min(b[5], center.getZ() + CONFIG.searchWide);
                if (minX > maxX || minY > maxY || minZ > maxZ) continue;
                regions.add(new ScanRegion(id, minX, maxX, minY, maxY, minZ, maxZ));
                totalCells += (long) (maxX - minX + 1) * (maxY - minY + 1) * (maxZ - minZ + 1);
            }
            selectRegion();
        }

        private void selectRegion() {
            if (regionIndex >= regions.size()) return;
            ScanRegion r = regions.get(regionIndex);
            x = r.minX();
            y = r.minY();
            z = r.minZ();
        }

        boolean hasCell() { return regionIndex < regions.size(); }

        ScanRegion region() { return regions.get(regionIndex); }

        void advance() {
            ScanRegion r = region();
            if (z < r.maxZ()) {
                z++;
            } else if (y < r.maxY()) {
                z = r.minZ();
                y++;
            } else if (x < r.maxX()) {
                z = r.minZ();
                y = r.minY();
                x++;
            } else {
                regionIndex++;
                selectRegion();
            }
            scannedCells++;
        }
    }

    static final Config CONFIG = Config.load();
    static String status = "Idle";
    private static boolean running;
    private static boolean digging;
    private static boolean startedWithTool;
    private static Object world;
    private static Target target;
    /** Last completed block; used to keep nearby work grouped into a coherent pass. */
    private static BlockPos lastWorked;
    private static Deque<PathFinder.Step> path;
    private static PathFinder.Search pathSearch;
    private static ScanState scan;
    private static int workTicks, stuckTicks;
    private static final int PATH_NODES_PER_TICK = 128;
    private static final int SCAN_MAX_CELLS_PER_TICK = 768;
    private static final long SCAN_TIME_BUDGET_NANOS = 1_500_000L;
    private static Vec3 lastPos = Vec3.ZERO;
    private static final Set<BlockPos> skipped = new HashSet<>();
    private static final Set<BlockPos> redone = new HashSet<>();
    /** Moves made since the first temporary block; undone in reverse to clean up. */
    private static final Deque<PathFinder.Step> trail = new ArrayDeque<>();
    private static boolean retreating, aligned;
    private static PathFinder.Step current;
    private static int stepTicks;
    private static int done, doneAtRetry;
    private static int pause, clickCooldown, placingTicks;
    /** A temporary block that was right-clicked and has not been seen yet. */
    private static PathFinder.Step placing;
    private static final int NONE = -1, WAIT = 0, READY = 1;

    public static void frame() {
        Minecraft mc = Minecraft.getInstance();
        if (!running || mc.player == null) return;
        if (Backpack.active()) Backpack.frame(mc);
        else if (mc.gui.screen() == null) Head.frame(mc.player, CONFIG.turnSpeed);
    }

    public static boolean isDigging() { return digging; }
    static boolean isRunning() { return running; }

    static void start() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;
        if (mc.player.hasInfiniteMaterials() || mc.player.isSpectator()) { say("Survival mode only."); return; }
        skipped.clear();
        redone.clear();
        trail.clear();
        retreating = false;
        current = null;
        placing = null;
        done = 0;
        doneAtRetry = 0;
        pause = 0;
        clickCooldown = 0;
        Head.rest();
        Defense.reset();
        Eat.reset();
        Restock.reset(mc);
        target = null;
        lastWorked = null;
        path = null;
        pathSearch = null;
        scan = null;
        world = mc.level;
        startedWithTool = hasTool(mc.player);
        running = true;
        status = "Running";
        say("Started. Open any menu to pause.");
    }

    static void stop(String reason) {
        if (!running) return;
        running = false;
        scan = null;
        pathSearch = null;
        Backpack.reset(Minecraft.getInstance());
        Defense.reset();
        Eat.reset();
        Restock.reset(Minecraft.getInstance());
        status = "Stopped: " + reason;
        release();
        try { BuildPrint.setPrinter(false); } catch (RuntimeException e) { System.err.println("[BuildPilot] " + e); }
        say(status);
        if (!trail.isEmpty()) say("Some temporary blocks are still placed.");
    }

    static void say(String text) {
        LocalPlayer p = Minecraft.getInstance().player;
        if (p != null) p.sendSystemMessage(Component.literal("[BuildPilot] " + text));
    }

    static void release() {
        Minecraft mc = Minecraft.getInstance();
        mc.options.keyUp.setDown(false);
        mc.options.keyDown.setDown(false);
        mc.options.keyJump.setDown(false);
        mc.options.keyShift.setDown(false);
        Head.rest();
        Input.release(mc.options.keyUse);
        stopDigging(mc);
    }

    static boolean onScaffold() { return !trail.isEmpty(); }

    /** Plans afresh after a fight, since the player may have moved. */
    static void resume() {
        path = null;
        pathSearch = null;
        current = null;
        placing = null;
        workTicks = 0;
        stepTicks = 0;
        aligned = false;
    }

    private static void stopDigging(Minecraft mc) {
        if (digging) Input.release(mc.options.keyAttack);
        digging = false;
    }

    static void tick(Minecraft mc) {
        Input.endTaps();
        if (!running) return;
        try {
            run(mc);
        } catch (RuntimeException e) {
            e.printStackTrace();
            stop("error, see the game log (" + e.getMessage() + ")");
        }
    }

    private static void run(Minecraft mc) {
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null || mc.gameMode == null || mc.level != world) { stop("left the world"); return; }
        if (!player.isAlive()) { stop("you died"); return; }
        if (Restock.active() && Restock.tick(mc, player)) return;
        if (Eat.tick(mc, player)) return;
        // Before the food and health stops: stopping in the middle of a fight would leave you undefended.
        if (Defense.tick(mc, player)) return;
        if (player.getFoodData().getFoodLevel() <= CONFIG.minFood && !Eat.canFeed(player) && !Backpack.active()) {
            if (!Restock.request(mc, Eat::edible)) stop("you are hungry and have no food");
            return;
        }
        if (player.getHealth() + player.getAbsorptionAmount() <= CONFIG.minHealth) {
            if (!Eat.recovering(player)) { stop("low health"); return; }
            // Wait here until healed, then carry on.
            if (Backpack.active()) Backpack.tick(mc);
            else release();
            status = "Recovering";
            return;
        }
        if ("Recovering".equals(status)) { status = "Running"; resume(); }
        if (CONFIG.breaking && startedWithTool && !hasTool(player)) { stop("no usable tools left"); return; }
        if (CONFIG.build && !BuildPrint.allows("PRINTER")) { stop("this server turned the printer off"); return; }
        if (CONFIG.breaking && !BuildPrint.allows("EASY_DESTROY")) { stop("this server turned breaking off"); return; }
        if (Backpack.active()) { Backpack.tick(mc); return; }
        if (mc.gui.screen() != null) { release(); return; }

        if (placing != null) {
            if (!mc.level.getBlockState(placing.place()).canBeReplaced()) {
                trail.addLast(placing);
                String key = Spots.key(mc.level, placing.place());
                if (!CONFIG.leftovers.contains(key)) {
                    CONFIG.leftovers.add(key);
                    CONFIG.save();
                }
                placing = null;
                stepTicks = 0;
                mc.options.keyDown.setDown(false);
                mc.options.keyJump.setDown(false);
            } else if (--placingTicks <= 0) {
                placing = null;
            }
        }
        if (target != null && !stillNeeded(mc, target)) {
            release();
            pathSearch = null;
            scan = null;
            if (target.id() < 0 && mc.level.getBlockState(target.pos()).canBeReplaced()) forget(mc, target.pos());
            lastWorked = target.pos();
            target = null;
            done++;
            pause = 1;
        }
        if (clickCooldown > 0) clickCooldown--;
        if (retreating) {
            retreat(mc, player);
            return;
        }
        if (target == null) {
            if (pause > 0) { pause--; return; }
            target = nextTarget(mc);
            path = null;
            pathSearch = null;
            workTicks = 0;
            stuckTicks = 0;
            if (target == null) return;
            BlockPos at = target.pos();
            if (target.dig() && target.id() >= 0 && "WRONG_STATE".equals(BuildPrint.status(target.id(), at.getX(), at.getY(), at.getZ()))) {
                redone.add(at);
            }
        }

        BlockPos feet = BlockPos.containing(player.getX(), player.getY() + 0.2, player.getZ());
        // Sneaking over an edge, the feet can be past the block that holds us up.
        if (!trail.isEmpty() && !PathFinder.standable(mc.level, feet)) feet = trail.peekLast().from();
        if (path == null) {
            if (pathSearch == null || !pathSearch.startedAt(feet)) pathSearch = findPath(mc, player, feet);
            if (!pathSearch.advance(PATH_NODES_PER_TICK)) {
                status = "Finding path...";
                return;
            }
            path = pathSearch.result();
            pathSearch = null;
            current = null;
            if (path == null) {
                if (trail.isEmpty()) {
                    skip();
                } else {
                    // Try again from the ground.
                    release();
                    target = null;
                    retreating = true;
                }
                return;
            }
        }
        if (!path.isEmpty()) {
            follow(mc, player);
        } else {
            mc.options.keyUp.setDown(false);
            mc.options.keyDown.setDown(false);
            mc.options.keyJump.setDown(false);
            work(mc, player);
        }
    }

    /** A route to a spot from which the wanted face can actually be seen. */
    private static PathFinder.Search findPath(Minecraft mc, LocalPlayer player, BlockPos feet) {
        BlockPos t = target.pos();
        String want = target.id() < 0 ? null : BuildPrint.expected(target.id(), t.getX(), t.getY(), t.getZ());
        boolean dig = target.dig();
        boolean byEye = dig || CONFIG.handPlace && Faces.byHand(want);
        Predicate<BlockPos> goal = p -> {
            if (!PathFinder.inReach(p, t) || p.equals(t) || p.above().equals(t) || p.below().equals(t)) return false;
            if (!byEye) return true;
            Vec3 eye = new Vec3(p.getX() + 0.5, p.getY() + 1.62, p.getZ() + 0.5);
            return (dig ? Faces.toBreak(mc.level, player, eye, t)
                    : Faces.toPlace(mc.level, player, eye, t, want)) != null;
        };
        int blocks = CONFIG.scaffold ? Math.min(CONFIG.maxTemp, player.getInventory().getNonEquipmentItems().stream()
                .filter(Pilot::isTempBlock).mapToInt(ItemStack::getCount).sum()) : 0;
        // The search asks about the same cells many times, so remember the answers.
        Map<BlockPos, Boolean> inBuild = new HashMap<>();
        List<Integer> buildIds = BuildPrint.ids();
        return PathFinder.search(mc.level, feet, t, goal, blocks,
                p -> p.equals(t) || inBuild.computeIfAbsent(p, q -> partOfBuild(q, buildIds)), !trail.isEmpty());
    }

    static boolean isTempBlock(ItemStack s) {
        return !s.isEmpty() && CONFIG.tempBlocks.contains(BuiltInRegistries.ITEM.getKey(s.getItem()).toString());
    }

    private static boolean partOfBuild(BlockPos p) {
        return partOfBuild(p, BuildPrint.ids());
    }

    private static boolean partOfBuild(BlockPos p, List<Integer> ids) {
        for (int id : ids) {
            if (itemFor(BuildPrint.expected(id, p.getX(), p.getY(), p.getZ())) != Items.AIR) return true;
        }
        return false;
    }

    private static double flatDistance(LocalPlayer player, BlockPos p) {
        return Math.hypot(p.getX() + 0.5 - player.getX(), p.getZ() + 0.5 - player.getZ());
    }

    /** Turns toward a cell and steps into it. True once standing there. */
    static boolean moveTo(Minecraft mc, LocalPlayer player, BlockPos to, boolean careful) {
        mc.options.keyDown.setDown(false);
        if (!Doors.pass(mc, player, to)) {
            mc.options.keyUp.setDown(false);
            mc.options.keyJump.setDown(false);
            return false;
        }
        boolean higher = to.getY() > player.getY() + 0.6;
        if (flatDistance(player, to) < 0.3 && Math.abs(to.getY() - player.getY()) < 0.8 && (player.onGround() || player.isInWater())) {
            mc.options.keyUp.setDown(false);
            mc.options.keyJump.setDown(false);
            return true;
        }
        Head.look((float) Math.toDegrees(Math.atan2(to.getZ() + 0.5 - player.getZ(),
                to.getX() + 0.5 - player.getX())) - 90f, 15f);
        // Turn first, then step, so a sharp corner does not send the player off the path.
        boolean facing = Head.yawError(player) < 30f;
        // Sneaking stops falls, but it would also stop an intended step down.
        mc.options.keyShift.setDown(careful && to.getY() > player.getY() - 0.5);
        mc.options.keyUp.setDown(facing && flatDistance(player, to) > 0.15);
        mc.options.keyJump.setDown(player.isInWater() || facing && higher);
        return false;
    }

    /** Carries out the next move of the route, placing its temporary block if it has one. */
    private static void follow(Minecraft mc, LocalPlayer player) {
        if (digging) release();
        // In hand mode nothing is placed on the move; the printer would place without looking.
        BuildPrint.setPrinter(CONFIG.build && !CONFIG.handPlace && trail.isEmpty());
        PathFinder.Step step = path.peekFirst();
        if (step != current) {
            current = step;
            stepTicks = 0;
            aligned = false;
        }
        if (++stepTicks > 200) {
            skip();
            retreating = !trail.isEmpty();
            return;
        }
        boolean needsBlock = step.place() != null && mc.level.getBlockState(step.place()).canBeReplaced();
        if (needsBlock) {
            placeTemp(mc, player, step);
            return;
        }
        if (moveTo(mc, player, step.to(), !trail.isEmpty() || step.place() != null)) {
            if (step.move() == PathFinder.Move.WALK && !trail.isEmpty()) trail.addLast(step);
            path.pollFirst();
        }
    }

    private static void placeTemp(Minecraft mc, LocalPlayer player, PathFinder.Step step) {
        // Start each placement from the middle of the block we are leaving.
        if (!aligned) {
            if (!moveTo(mc, player, step.from(), !trail.isEmpty())) return;
            aligned = true;
        }
        mc.options.keyUp.setDown(false);
        int ready = equip(mc, player, Pilot::isTempBlock);
        if (ready == NONE) { stop("no temporary blocks left"); return; }
        if (ready == WAIT) { mc.options.keyDown.setDown(false); return; }

        switch (step.move()) {
            case PILLAR -> {
                Head.look(player.getYRot(), 90f);
                if (player.getXRot() < 80f) return;
                mc.options.keyJump.setDown(true);
                if (player.getY() < step.place().getY() + 1.0) return;
            }
            case BRIDGE -> {
                // As a player would: sneak backwards to the edge, looking down at the side of the floor.
                mc.options.keyShift.setDown(true);
                Head.look(step.face().getOpposite().toYRot(), 81f);
                boolean lined = player.isShiftKeyDown() && Head.yawError(player) < 8f && player.getXRot() > 77f;
                BlockHitResult seen = Faces.crosshair(player);
                boolean onFace = Faces.on(seen, new Faces.Spot(step.support(), step.face(), seen.getLocation()));
                mc.options.keyDown.setDown(lined && !onFace);
                if (!lined) return;
            }
            default -> {
                mc.options.keyShift.setDown(Faces.needsSneak(mc.level, step.support()));
                Head.lookAt(player, Vec3.atCenterOf(step.support()).add(0, 0.5, 0));
            }
        }
        BlockHitResult hit = Faces.crosshair(player);
        if (clickCooldown > 0 || !Faces.on(hit, new Faces.Spot(step.support(), step.face(), hit.getLocation()))) return;
        Input.tap(mc.options.keyUse);
        clickCooldown = 5;
        placing = step;
        placingTicks = 10;
    }

    /** Goes back the way we came, mining each temporary block once we are off it. */
    private static void retreat(Minecraft mc, LocalPlayer player) {
        BuildPrint.setPrinter(false);
        PathFinder.Step step = trail.peekLast();
        if (step == null) {
            release();
            retreating = false;
            path = null;
            return;
        }
        if (step != current) {
            current = step;
            stepTicks = 0;
        }
        boolean fell = Math.min(flatDistance(player, step.from()), flatDistance(player, step.to())) > 1.6
                || player.getY() < Math.min(step.from().getY(), step.to().getY()) - 1.5;
        if (fell) {
            trail.clear();
            say("Lost the way back; some temporary blocks are still placed.");
            return;
        }
        if (++stepTicks > 300) {
            trail.pollLast();
            release();
            say("Could not clean up one step.");
            return;
        }
        boolean pillar = step.move() == PathFinder.Move.PILLAR;
        BlockPos stand = pillar ? step.to() : step.from();
        // On a pillar we stay put and mine underneath; otherwise walk back first.
        if (!digging && (!pillar || flatDistance(player, stand) > 0.45)) {
            if (!moveTo(mc, player, stand, true)) return;
        }
        BlockPos block = step.place();
        if (block == null || mc.level.getBlockState(block).canBeReplaced()) {
            if (block != null) forget(mc, block);
            release();
            trail.pollLast();
            return;
        }
        if (!player.onGround()) return;
        breakBlock(mc, player, block, false);
    }

    /** Presses the number key for a hotbar slot; the game switches on its next tick. */
    static int select(Minecraft mc, LocalPlayer player, int slot) {
        Backpack.used(slot);
        if (player.getInventory().getSelectedSlot() == slot) return READY;
        Input.tap(mc.options.keyHotbarSlots[slot]);
        return WAIT;
    }

    /** Hotbar items are picked with number keys; others are first moved there through the inventory screen. */
    private static int bringToHand(Minecraft mc, LocalPlayer player, int slot) {
        if (slot < 9) return select(mc, player, slot);
        release();
        List<Predicate<ItemStack>> extras = new ArrayList<>();
        if (CONFIG.scaffold) extras.add(Pilot::isTempBlock);
        if (CONFIG.breaking) {
            extras.add(x -> x.is(ItemTags.PICKAXES) && usable(x));
            extras.add(x -> x.is(ItemTags.AXES) && usable(x));
            extras.add(x -> x.is(ItemTags.SHOVELS) && usable(x));
        }
        Backpack.fetch(mc, slot, extras);
        return WAIT;
    }

    private static int equip(Minecraft mc, LocalPlayer player, Predicate<ItemStack> wanted) {
        List<ItemStack> items = player.getInventory().getNonEquipmentItems();
        if (wanted.test(items.get(player.getInventory().getSelectedSlot()))) return READY;
        for (int i = 0; i < items.size(); i++) {
            if (wanted.test(items.get(i))) return bringToHand(mc, player, i);
        }
        return NONE;
    }

    private static void skip() {
        if (target != null) skipped.add(target.pos());
        release();
        target = null;
        path = null;
        pathSearch = null;
    }

    private static void work(Minecraft mc, LocalPlayer player) {
        BlockPos pos = target.pos();
        status = (target.dig() ? "Breaking " : "Placing ") + pos.getX() + ", " + pos.getY() + ", " + pos.getZ();
        if (++workTicks > (target.dig() ? 600 : 120)) { skip(); return; }
        if (Vec3.atCenterOf(pos).distanceTo(player.getEyePosition()) > 5.0) { path = null; return; }
        if (target.dig()) breakBlock(mc, player, pos, true);
        else place(mc, player, pos);
    }

    private static void breakBlock(Minecraft mc, LocalPlayer player, BlockPos pos, boolean needTool) {
        BuildPrint.setPrinter(false);
        BlockHitResult hit = Faces.crosshair(player);
        boolean aimed = hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(pos);
        // Keep looking where we are while the block is still under the crosshair.
        if (!aimed || !digging) {
            Faces.Spot spot = Faces.toBreak(mc.level, player, player.getEyePosition(), pos);
            if (spot == null) { release(); path = null; return; }
            mc.options.keyUp.setDown(false);
            Head.lookAt(player, spot.point());
        }
        if (!aimed) {
            stopDigging(mc);
            return;
        }
        BlockState state = mc.level.getBlockState(pos);
        int ready = equipTool(mc, player, state);
        if (ready == NONE && needTool) { stop("no usable tool for " + state.getBlock().getName().getString()); return; }
        if (ready == WAIT) { stopDigging(mc); return; }
        // Hold the attack button; the game does the mining and the arm swing.
        digging = true;
        Input.hold(mc.options.keyAttack);
    }

    private static void place(Minecraft mc, LocalPlayer player, BlockPos pos) {
        String want = BuildPrint.expected(target.id(), pos.getX(), pos.getY(), pos.getZ());
        if (!CONFIG.handPlace || !Faces.byHand(want)) {
            // Stairs, doors and other turned blocks: look at them, then let BuildPrint orient them.
            Head.lookAt(player, Vec3.atCenterOf(pos));
            BuildPrint.setPrinter(Head.yawError(player) < 10f);
            return;
        }
        BuildPrint.setPrinter(false);
        Faces.Spot spot = Faces.toPlace(mc.level, player, player.getEyePosition(), pos, want);
        if (spot == null) { path = null; return; }
        Head.lookAt(player, spot.point());

        BlockHitResult hit = Faces.crosshair(player);
        if (!Faces.on(hit, spot) || !Faces.rightHalf(hit, want)) return;
        if (Faces.needsSneak(mc.level, spot.block())) {
            mc.options.keyShift.setDown(true);
            if (!player.isShiftKeyDown()) return;
        }
        if (clickCooldown > 0) return;

        Item item = itemFor(want);
        int ready = equip(mc, player, s -> s.is(item));
        if (ready == NONE) {
            // Only in the off hand: an empty main hand lets the right click fall through to it.
            if (!player.getOffhandItem().is(item)) { skip(); return; }
            ready = equip(mc, player, ItemStack::isEmpty);
            if (ready == NONE) { skip(); return; }
        }
        if (ready == WAIT) return;
        Input.tap(mc.options.keyUse);
        // If the block did not appear, try again after a moment; the next tick checks the result.
        clickCooldown = 5;
    }

    static boolean usable(ItemStack s) {
        return !s.isDamageableItem() || s.getMaxDamage() - s.getDamageValue() > CONFIG.toolReserve;
    }

    private static boolean hasTool(LocalPlayer p) {
        return p.getInventory().getNonEquipmentItems().stream().anyMatch(s -> (s.is(ItemTags.PICKAXES) || s.is(ItemTags.AXES)
                        || s.is(ItemTags.SHOVELS) || s.is(ItemTags.HOES)) && usable(s));
    }

    private static int equipTool(Minecraft mc, LocalPlayer player, BlockState state) {
        List<ItemStack> items = player.getInventory().getNonEquipmentItems();
        int best = -1;
        float speed = 1f;
        for (int i = 0; i < items.size(); i++) {
            ItemStack s = items.get(i);
            if (!usable(s) || (state.requiresCorrectToolForDrops() && !s.isCorrectToolForDrops(state))) continue;
            float v = s.getDestroySpeed(state);
            if (v > speed || (best == -1 && state.requiresCorrectToolForDrops())) { best = i; speed = v; }
        }
        if (best == -1) {
            if (state.requiresCorrectToolForDrops()) return NONE;
            if (!items.get(player.getInventory().getSelectedSlot()).isDamageableItem()) return READY;
            for (int i = 0; i < 9; i++) {
                if (!items.get(i).isDamageableItem()) return select(mc, player, i);
            }
            return NONE;
        }
        return bringToHand(mc, player, best);
    }

    private static Item itemFor(String state) {
        if (state == null) return Items.AIR;
        int bracket = state.indexOf('[');
        String id = bracket < 0 ? state : state.substring(0, bracket);
        return BuiltInRegistries.BLOCK.getValue(Identifier.parse(id)).asItem();
    }

    private static boolean has(LocalPlayer p, Item item) {
        return p.getInventory().getNonEquipmentItems().stream().anyMatch(s -> s.is(item)) || p.getOffhandItem().is(item);
    }

    static String property(String state, String name) {
        if (state == null) return null;
        int open = state.lastIndexOf('[');
        if (open < 0 || !state.endsWith("]")) return null;
        for (String pair : state.substring(open + 1, state.length() - 1).split(",")) {
            if (pair.startsWith(name + "=")) return pair.substring(name.length() + 1);
        }
        return null;
    }

    /** True if the right block is there but turned the wrong way. */
    private static boolean wrongWay(Minecraft mc, int id, BlockPos p, String status) {
        if (!CONFIG.breaking || !CONFIG.build || !"WRONG_STATE".equals(status)) return false;
        String want = BuildPrint.expected(id, p.getX(), p.getY(), p.getZ());
        if (!has(mc.player, itemFor(want))) return false;
        String got = mc.level.getBlockState(p).toString();
        for (String name : new String[]{"facing", "axis", "half", "face", "rotation"}) {
            String a = property(want, name);
            if (a != null && !a.equals(property(got, name))) return true;
        }
        return false;
    }

    private static boolean safeToDig(Minecraft mc, BlockPos pos) {
        BlockState s = mc.level.getBlockState(pos);
        if (s.isAir() || s.hasBlockEntity() && (!CONFIG.breakContainers
                || CONFIG.chests.contains(Spots.key(mc.level, pos))) || !s.getFluidState().isEmpty() || s.getDestroySpeed(mc.level, pos) < 0) return false;
        BlockPos feet = mc.player.blockPosition();
        if (pos.equals(feet.below()) || pos.equals(BlockPos.containing(mc.player.getX(), mc.player.getY() - 0.2, mc.player.getZ()))) return false;
        for (Direction d : Direction.values()) {
            var fluid = mc.level.getFluidState(pos.relative(d));
            // Lava is never opened up; water only if chosen.
            if (!fluid.isEmpty() && !(CONFIG.breakNearWater && fluid.is(FluidTags.WATER))) return false;
        }
        return true;
    }

    private static boolean hasSupport(Minecraft mc, BlockPos pos) {
        for (Direction d : Direction.values()) {
            if (!mc.level.getBlockState(pos.relative(d)).canBeReplaced()) return true;
        }
        return false;
    }

    private static void forget(Minecraft mc, BlockPos p) {
        if (CONFIG.leftovers.remove(Spots.key(mc.level, p))) CONFIG.save();
    }

    private static boolean isTempState(BlockState s) {
        return isTempBlock(new ItemStack(s.getBlock().asItem()));
    }

    /** The nearest temporary block an earlier run left behind, as a block to mine. */
    private static Target leftover(Minecraft mc, BlockPos center) {
        Target best = null;
        for (String key : List.copyOf(CONFIG.leftovers)) {
            BlockPos p = Spots.here(mc.level, key);
            if (p == null || Math.abs(p.getX() - center.getX()) > CONFIG.searchWide
                    || Math.abs(p.getZ() - center.getZ()) > CONFIG.searchWide
                    || Math.abs(p.getY() - center.getY()) > CONFIG.searchHigh) continue;
            // Already gone, replaced, or now part of the build.
            if (!isTempState(mc.level.getBlockState(p)) || partOfBuild(p)) { forget(mc, p); continue; }
            if (isReserved(p) || !safeToDig(mc, p)) continue;
            if (best == null || p.distSqr(center) < best.pos().distSqr(center)) best = new Target(-1, p, true);
        }
        return best;
    }

    private static boolean stillNeeded(Minecraft mc, Target t) {
        if (t.id() < 0) return isTempState(mc.level.getBlockState(t.pos())) && safeToDig(mc, t.pos());
        if (!BuildPrint.ids().contains(t.id())) return false;
        BlockPos p = t.pos();
        String s = BuildPrint.status(t.id(), p.getX(), p.getY(), p.getZ());
        if (t.dig()) return ("EXTRA".equals(s) || "WRONG_BLOCK".equals(s) || wrongWay(mc, t.id(), p, s))
                && safeToDig(mc, p);
        return "MISSING".equals(s) && has(mc.player, itemFor(BuildPrint.expected(t.id(), p.getX(), p.getY(), p.getZ())));
    }

    /** Selects a nearby task without doing the whole schematic scan in a single client tick. */
    private static Target nextTarget(Minecraft mc) {
        LocalPlayer player = mc.player;
        BlockPos center = player.blockPosition();
        String dimension = mc.level.dimension().identifier().toString();
        if (scan == null || !scan.center.equals(center) || !scan.dimension.equals(dimension)) {
            scan = new ScanState(mc, center);
        }

        long deadline = System.nanoTime() + SCAN_TIME_BUDGET_NANOS;
        int processed = 0;
        while (scan.hasCell() && processed < SCAN_MAX_CELLS_PER_TICK && System.nanoTime() < deadline) {
            ScanRegion region = scan.region();
            int id = region.id();
            int x = scan.x;
            int y = scan.y;
            int z = scan.z;
            scan.advance();
            processed++;

            BlockPos pos = scan.cursor.set(x, y, z);
            if (isReserved(pos)) continue;

            String state = BuildPrint.status(id, x, y, z);
            boolean turned = !redone.contains(pos) && wrongWay(mc, id, pos, state);
            boolean wrongBlock = "WRONG_BLOCK".equals(state);
            boolean extra = "EXTRA".equals(state);
            boolean dig = turned || CONFIG.breaking && (wrongBlock || extra);
            boolean place = CONFIG.build && "MISSING".equals(state);
            if (!dig && !place) continue;
            if (dig && !safeToDig(mc, pos)) continue;

            String expected = null;
            if (place) {
                expected = BuildPrint.expected(id, x, y, z);
                Item item = itemFor(expected);
                if (item == Items.AIR) continue;
                if (!has(player, item)) {
                    if (scan.lacking == null) scan.lacking = item;
                    continue;
                }
                if (CONFIG.handPlace && Faces.byHand(expected) && !hasSupport(mc, pos)) continue;
            }

            // Correct wrong blocks first, fill nearby missing cells next, and leave
            // unrelated EXTRA cleanup until the active build work is mostly done.
            double actionPriority = turned || wrongBlock ? 0.0 : place ? 5.0 : 13.0;
            double playerDistance = Math.sqrt(pos.distSqr(center));
            double continuityDistance = lastWorked == null
                    ? 0.0
                    : Math.sqrt(pos.distSqr(lastWorked));
            double buildUpPenalty = place ? Math.max(0, y - center.getY()) * 1.25 : 0.0;
            double score = actionPriority + playerDistance
                    + continuityDistance * 0.40 + buildUpPenalty;

            if (isBetterTarget(score, pos, id, scan.bestScore, scan.best)) {
                scan.bestScore = score;
                // Keep the target immutable; the scan cursor is reused next tick.
                scan.best = new Target(id, pos.immutable(), dig);
            }
        }

        if (scan.hasCell()) {
            long percent = scan.totalCells == 0 ? 99 : Math.min(99, scan.scannedCells * 100 / scan.totalCells);
            status = "Scanning build: " + percent + "%";
            return null;
        }

        ScanState completed = scan;
        scan = null;
        Target best = completed.best;
        if (best == null && trail.isEmpty() && CONFIG.breaking) best = leftover(mc, center);
        if (best == null && !trail.isEmpty()) {
            retreating = true;
        } else if (best == null && !skipped.isEmpty() && done > doneAtRetry) {
            skipped.clear();
            doneAtRetry = done;
        } else if (best == null) {
            Item need = completed.lacking;
            if (need != null && Restock.request(mc, item -> item.is(need))) return null;
            if (completed.lacking != null) stop("no blocks left, need " + new ItemStack(completed.lacking).getHoverName().getString());
            else stop("nothing reachable left nearby (" + skipped.size() + " skipped)");
        }
        return best;
    }

    private static boolean isReserved(BlockPos pos) {
        if (skipped.contains(pos)) return true;
        for (PathFinder.Step step : trail) {
            if (pos.equals(step.place()) || pos.equals(step.from()) || pos.equals(step.from().above())) {
                return true;
            }
        }
        return false;
    }

    /** Stable tie-breaking keeps equal-priority work in a repeatable coordinate order. */
    private static boolean isBetterTarget(double score, BlockPos candidate, int id,
                                          double bestScore, Target best) {
        if (best == null || score < bestScore - 1.0e-6) return true;
        if (Math.abs(score - bestScore) > 1.0e-6) return false;

        BlockPos current = best.pos();
        if (candidate.getY() != current.getY()) return candidate.getY() < current.getY();
        if (candidate.getX() != current.getX()) return candidate.getX() < current.getX();
        if (candidate.getZ() != current.getZ()) return candidate.getZ() < current.getZ();
        return id < best.id();
    }

}
