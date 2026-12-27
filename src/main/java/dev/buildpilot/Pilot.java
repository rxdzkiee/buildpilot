package dev.buildpilot;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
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
    record Target(int id, BlockPos pos, boolean dig) {}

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
    private static Plan plan;
    /** Blocks waiting to be broken; they are all done before placing carries on. */
    private static final List<Target> digs = new ArrayList<>();
    private static boolean digsListed;
    /** Changes made before this pass through the blueprint. */
    private static int doneAtPass;
    private static boolean newPass = true, verified;
    /** Skip reasons already told to the player. */
    private static final Set<String> reasons = new HashSet<>();
    private static boolean warned;
    /** Fixed flying waypoint for the active Creative-mode target. */
    private static BlockPos flyingGoal;
    private static int workTicks, replans, barTicks;
    /** The target's block when it was chosen, to tell real progress from a target that just lapsed. */
    private static BlockState targetBefore;
    /** Blocks the build needs that are not in the inventory. */
    static final Set<Item> lacking = new HashSet<>();
    /** Blocks that should be broken but are protected (water, lava, containers, underfoot). */
    private static final Set<BlockPos> protectedBlocks = new HashSet<>();
    /** Missing blocks with no neighbour to click against. */
    private static final Set<BlockPos> unsupported = new HashSet<>();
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
        else Restock.frame(mc);
    }

    public static boolean isDigging() { return digging; }
    static boolean isRunning() { return running; }

    /** Creative players have infinite materials; spectator is handled separately. */
    private static boolean creative(LocalPlayer player) { return player.hasInfiniteMaterials(); }

    static void start() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;
        if (running) { Chat.send("Already running.", ChatFormatting.YELLOW, Chat.stop(), Chat.status()); return; }
        if (mc.player.isSpectator()) { say("Spectator mode is not supported."); return; }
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
        plan = null;
        newPass = true;
        verified = false;
        reasons.clear();
        Gear.reset();
        lacking.clear();
        warned = false;
        flyingGoal = null;
        barTicks = 0;
        protectedBlocks.clear();
        unsupported.clear();
        world = mc.level;
        startedWithTool = !creative(mc.player) && hasTool(mc.player);
        Layers.refresh();
        running = true;
        status = "Running";
        Chat.send("Started in " + (creative(mc.player) ? "Creative" : "Survival") + " mode. Open any menu to pause.", ChatFormatting.GREEN, Chat.stop(), Chat.status(), Chat.menu());
        announceLayers();
        if (!CONFIG.breaking) Chat.send("Breaking is OFF, so no blocks will be broken.", ChatFormatting.YELLOW, Chat.menu());
    }

    private static void announceLayers() {
        if (Layers.any()) Chat.send("Layer view on: working only in " + Layers.describe(), ChatFormatting.AQUA);
        else if (BuildPrint.layersUnsupported()) {
            Chat.send("Update BuildPrint to 0.1.41 or newer for layer support.", ChatFormatting.YELLOW);
        }
    }

    /** Drops all plans when the player changes the layer view. */
    private static void followLayers() {
        if (!Layers.refresh()) return;
        plan = null;
        newPass = true;
        lacking.clear();
        protectedBlocks.clear();
        unsupported.clear();
        flyingGoal = null;
        target = null;
        lastWorked = null;
        skipped.clear();
        release();
        BuildPrint.setPrinter(false);
        // Go back down temporary blocks before looking at the new layers.
        retreating = !trail.isEmpty();
        resume();
        if (Layers.any()) announceLayers();
        else Chat.send("Layer view off: working on the whole build.", ChatFormatting.AQUA);
    }

    static void stop(String reason) {
        if (!running) return;
        running = false;
        plan = null;
        flyingGoal = null;
        pathSearch = null;
        Backpack.reset(Minecraft.getInstance());
        Defense.reset();
        Eat.reset();
        Restock.reset(Minecraft.getInstance());
        status = "Stopped: " + reason;
        release();
        try { BuildPrint.setPrinter(false); } catch (RuntimeException e) { System.err.println("[BuildPilot] " + e); }
        Chat.bar(status, ChatFormatting.RED);
        Chat.send(status, reason.startsWith("finished") ? ChatFormatting.GREEN : ChatFormatting.RED, Chat.start(), Chat.menu());
        if (!trail.isEmpty()) say("Some temporary blocks are still placed.");
    }

    static void say(String text) {
        Chat.send(text, ChatFormatting.YELLOW);
    }

    static void report() {
        if (running) Chat.send(status + " (" + done + " changes, " + skipped.size() + " skipped)",
                ChatFormatting.AQUA, Chat.stop(), Chat.menu());
        else Chat.send(status, ChatFormatting.GRAY, Chat.start(), Chat.menu());
    }

    private static void showBar() {
        if (!running || ++barTicks % 10 != 0) return;
        ChatFormatting color = status.startsWith("Breaking") ? ChatFormatting.RED
                : status.startsWith("Placing") ? ChatFormatting.GREEN : ChatFormatting.AQUA;
        Minecraft mc = Minecraft.getInstance();
        String mode = mc.player != null && creative(mc.player) ? "Creative" : "Survival";
        Chat.bar(mode + " | " + status + " | " + done + " done" + (Layers.any() ? " | " + Layers.describe() : ""), color);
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
        flyingGoal = null;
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
            showBar();
        } catch (RuntimeException e) {
            e.printStackTrace();
            stop("error, see the game log (" + e.getMessage() + ")");
        }
    }

    private static void run(Minecraft mc) {
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null || mc.gameMode == null || mc.level != world) { stop("left the world"); return; }
        if (!player.isAlive()) { stop("you died"); return; }
        if (player.isSpectator()) { stop("spectator mode is not supported"); return; }
        followLayers();
        boolean isCreative = creative(player);
        if (isCreative) {
            // Creative mode does not need food, healing, combat handling or tool restocking.
            if (Backpack.active()) Backpack.reset(mc);
            Restock.reset(mc);
            Eat.reset();
            Defense.reset();
        } else {
            if (Restock.active() && Restock.tick(mc, player)) return;
            if (Eat.tick(mc, player)) return;
            // Before the food and health stops: stopping in the middle of a fight would leave you undefended.
            if (Defense.tick(mc, player)) return;
            if (player.getFoodData().getFoodLevel() <= CONFIG.minFood && !Eat.canFeed(player) && !Backpack.active()) {
                if (!Restock.request(mc)) stop("you are hungry and have no food");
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
            if (CONFIG.breaking && startedWithTool && !hasTool(player) && !Backpack.active()) {
                if (!Restock.request(mc)) stop("no usable tools left");
                return;
            }
        }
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
            if (target.id() < 0 && mc.level.getBlockState(target.pos()).canBeReplaced()) forget(mc, target.pos());
            lastWorked = target.pos();
            if (mc.level.getBlockState(target.pos()) != targetBefore) done++;
            target = null;
            flyingGoal = null;
            // No scan or artificial hand-off delay: the next queued task can start immediately.
            pause = 0;
        }
        if (clickCooldown > 0) clickCooldown--;
        if (retreating) {
            retreat(mc, player);
            return;
        }

        if (target == null) {
            if (pause > 0) { pause--; return; }
            // Between blocks is a good moment to top up.
            if (!isCreative && trail.isEmpty() && (Restock.request(mc) || Gear.tick(mc, player))) return;
            target = nextTarget(mc);
            path = null;
            flyingGoal = null;
            pathSearch = null;
            workTicks = 0;
            replans = 0;
            if (target == null) return;
            targetBefore = mc.level.getBlockState(target.pos());
            BlockPos at = target.pos();
            if (target.dig() && target.id() >= 0 && "WRONG_STATE".equals(BuildPrint.status(target.id(), at.getX(), at.getY(), at.getZ()))) {
                redone.add(at);
            }
        }

        BlockPos feet = BlockPos.containing(player.getX(), player.getY() + 0.2, player.getZ());
        // Sneaking over an edge, the feet can be past the block that holds us up.
        if (!trail.isEmpty() && !PathFinder.standable(mc.level, feet)) feet = trail.peekLast().from();
        if (path == null) {
            if (isCreative && player.getAbilities().flying) {
                if (flyingGoal == null) flyingGoal = findFlyingSpot(mc, player, target);
                if (flyingGoal == null) { skip("no clear spot to fly to"); return; }
                if (!flyTo(mc, player, flyingGoal)) {
                    status = "Flying to " + flyingGoal.getX() + ", " + flyingGoal.getY() + ", " + flyingGoal.getZ();
                    return;
                }
                path = new ArrayDeque<>();
                pathSearch = null;
                current = null;
            } else if (canWorkFromHere(mc, player, feet, target)) {
                // Most queued neighbours are already in reach. Do not run A* for them.
                path = new ArrayDeque<>();
                pathSearch = null;
                current = null;
            } else {
                if (pathSearch == null || !pathSearch.startedAt(feet)) pathSearch = findPath(mc, player, feet);
                if (!advancePath()) {
                    status = "Finding path...";
                    return;
                }
                path = pathSearch.result();
                pathSearch = null;
                current = null;
                if (path == null) {
                    if (trail.isEmpty()) {
                        warnNoBlocks(player, target.pos());
                        skip("no route to it");
                    } else {
                        // Try again from the ground.
                        release();
                        target = null;
                        retreating = true;
                    }
                    return;
                }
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

    private static boolean canWorkFromHere(Minecraft mc, LocalPlayer player, BlockPos feet, Target task) {
        BlockPos pos = task.pos();
        if (!PathFinder.inReach(feet, pos) || feet.equals(pos) || feet.above().equals(pos) || feet.below().equals(pos)) return false;
        String expected = task.id() < 0 ? null : BuildPrint.expected(task.id(), pos.getX(), pos.getY(), pos.getZ());
        boolean byEye = task.dig() || CONFIG.handPlace && Faces.byHand(expected);
        if (!byEye) return true;
        return task.dig()
                ? Faces.toBreak(mc.level, player, player.getEyePosition(), pos) != null
                : Faces.toPlace(mc.level, player, player.getEyePosition(), pos, expected) != null;
    }

    /** Find a clear, visible work position within interaction reach for Creative flight. */
    private static BlockPos findFlyingSpot(Minecraft mc, LocalPlayer player, Target task) {
        BlockPos targetPos = task.pos();
        String expected = task.id() < 0 ? null : BuildPrint.expected(task.id(), targetPos.getX(), targetPos.getY(), targetPos.getZ());
        boolean handPlacement = !task.dig() && CONFIG.handPlace && Faces.byHand(expected);
        // Search around the destination, not around the player: the selected build target
        // may be many blocks away from the current flight position.
        BlockPos origin = targetPos;
        BlockPos best = null;
        double bestDistance = Double.POSITIVE_INFINITY;
        for (int dy = -3; dy <= 3; dy++) {
            for (int dx = -4; dx <= 4; dx++) {
                for (int dz = -4; dz <= 4; dz++) {
                    BlockPos candidate = origin.offset(dx, dy, dz);
                    if (candidate.equals(targetPos) || candidate.above().equals(targetPos)
                            || candidate.below().equals(targetPos) || !PathFinder.inReach(candidate, targetPos)
                            || !PathFinder.clear(mc.level, candidate) || !PathFinder.clear(mc.level, candidate.above())) continue;
                    Vec3 eye = new Vec3(candidate.getX() + 0.5, candidate.getY() + 1.62, candidate.getZ() + 0.5);
                    boolean visible;
                    if (task.dig()) visible = Faces.toBreak(mc.level, player, eye, targetPos) != null;
                    else if (handPlacement) visible = Faces.toPlace(mc.level, player, eye, targetPos, expected) != null;
                    else visible = true;
                    if (!visible) continue;
                    double cx = candidate.getX() + 0.5 - player.getX();
                    double cy = candidate.getY() + 0.5 - player.getY();
                    double cz = candidate.getZ() + 0.5 - player.getZ();
                    double distance = cx * cx + cy * cy + cz * cz;
                    if (distance < bestDistance) {
                        bestDistance = distance;
                        best = candidate.immutable();
                    }
                }
            }
        }
        return best;
    }

    /** Uses normal movement keys while already flying; no teleportation or direct world edits. */
    private static boolean flyTo(Minecraft mc, LocalPlayer player, BlockPos goal) {
        double dx = goal.getX() + 0.5 - player.getX();
        double dz = goal.getZ() + 0.5 - player.getZ();
        double dy = goal.getY() + 0.5 - player.getY();
        double horizontal = Math.hypot(dx, dz);
        if (horizontal < 0.35 && Math.abs(dy) < 0.45) {
            mc.options.keyUp.setDown(false);
            mc.options.keyJump.setDown(false);
            mc.options.keyShift.setDown(false);
            Head.rest();
            return true;
        }
        float yaw = horizontal < 0.05 ? player.getYRot()
                : (float) Math.toDegrees(Math.atan2(dz, dx)) - 90f;
        Head.look(yaw, 0f);
        boolean facing = Head.yawError(player) < 12f;
        mc.options.keyUp.setDown(facing && horizontal > 0.35);
        mc.options.keyJump.setDown(dy > 0.35);
        mc.options.keyShift.setDown(dy < -0.35);
        return false;
    }

    /** Searches for a short, bounded slice of this tick. */
    private static boolean advancePath() {
        int max = CONFIG.lowEnd ? 512 : 1024;
        long deadline = System.nanoTime() + (CONFIG.lowEnd ? 4_000_000L : 6_000_000L);
        boolean finished = false;
        for (int n = 0; n < max && !finished && System.nanoTime() < deadline; n += 16) finished = pathSearch.advance(16);
        return finished;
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
            // Where we already stand, test the real eye position, or an unseen block is retried forever.
            Vec3 eye = p.equals(feet) ? player.getEyePosition()
                    : new Vec3(p.getX() + 0.5, p.getY() + 1.62, p.getZ() + 0.5);
            return (dig ? Faces.toBreak(mc.level, player, eye, t)
                    : Faces.toPlace(mc.level, player, eye, t, want)) != null;
        };
        int blocks = tempCount(player);
        // The search asks about the same cells many times, so remember the answers.
        Map<BlockPos, Boolean> inBuild = new HashMap<>();
        List<Integer> buildIds = BuildPrint.ids();
        return PathFinder.search(mc.level, feet, t, goal, blocks,
                p -> p.equals(t) || inBuild.computeIfAbsent(p, q -> partOfBuild(q, buildIds)), !trail.isEmpty());
    }

    /** Temporary blocks available for climbing. Creative can only use the hotbar. */
    private static int tempCount(LocalPlayer player) {
        if (!CONFIG.scaffold) return 0;
        List<ItemStack> items = player.getInventory().getNonEquipmentItems();
        int count = items.stream().limit(creative(player) ? 9 : items.size())
                .filter(Pilot::isTempBlock).mapToInt(ItemStack::getCount).sum();
        // A Creative stack is never used up.
        if (creative(player) && count > 0) return CONFIG.maxTemp;
        return Math.min(CONFIG.maxTemp, count);
    }

    /** Says once why a high block is being passed over. */
    private static void warnNoBlocks(LocalPlayer player, BlockPos pos) {
        if (warned || pos.getY() <= player.getY() + 2 || tempCount(player) > 0) return;
        warned = true;
        say(CONFIG.scaffold ? "Can't reach high blocks: put dirt or cobblestone in your hotbar."
                : "Can't reach high blocks: temporary blocks are turned off.");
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
            skip("got stuck on the way");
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
        clickCooldown = clickDelay();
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

    static int equip(Minecraft mc, LocalPlayer player, Predicate<ItemStack> wanted) {
        List<ItemStack> items = player.getInventory().getNonEquipmentItems();
        if (wanted.test(items.get(player.getInventory().getSelectedSlot()))) return READY;
        int limit = creative(player) ? 9 : items.size();
        for (int i = 0; i < limit; i++) {
            if (wanted.test(items.get(i))) return bringToHand(mc, player, i);
        }
        return NONE;
    }

    /** Passes a block over, saying why the first time each reason comes up. */
    private static void skip(String why) {
        if (target != null) {
            BlockPos p = target.pos();
            skipped.add(p);
            String text = "Skipped " + p.getX() + ", " + p.getY() + ", " + p.getZ() + ": " + why;
            System.out.println("[BuildPilot] " + text);
            if (reasons.add(why)) say(text);
        }
        release();
        target = null;
        flyingGoal = null;
        path = null;
        pathSearch = null;
    }

    private static void work(Minecraft mc, LocalPlayer player) {
        BlockPos pos = target.pos();
        status = (target.dig() ? "Breaking " : "Placing ") + pos.getX() + ", " + pos.getY() + ", " + pos.getZ();
        if (++workTicks > (digging ? 1200 : target.dig() ? 200 : 60)) {
            skip(target.dig() ? "could not break it in time" : "could not click it into place in time");
            return;
        }
        if (Vec3.atCenterOf(pos).distanceTo(player.getEyePosition()) > 5.0) { replan(); return; }
        if (target.dig()) breakBlock(mc, player, pos, true);
        else place(mc, player, pos);
    }

    /** Looks for another spot to work from, but not endlessly. */
    private static void replan() {
        if (++replans > 3) skip("no spot with a clear view of the face");
        else path = null;
    }

    private static void breakBlock(Minecraft mc, LocalPlayer player, BlockPos pos, boolean needTool) {
        BuildPrint.setPrinter(false);
        BlockHitResult hit = Faces.crosshair(player);
        boolean aimed = hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(pos);
        // Keep looking where we are while the block is still under the crosshair.
        if (!aimed || !digging) {
            Faces.Spot spot = Faces.toBreak(mc.level, player, player.getEyePosition(), pos);
            if (spot == null) {
                release();
                if (needTool) replan();
                else path = null;
                return;
            }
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
        if (spot == null) { replan(); return; }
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
            if (!player.getOffhandItem().is(item)) {
                if (creative(player)) { status = "Put " + new ItemStack(item).getHoverName().getString() + " in the hotbar"; return; }
                skip("the block is not in your inventory"); return;
            }
            ready = equip(mc, player, ItemStack::isEmpty);
            if (ready == NONE) { skip("no empty hotbar slot for the off-hand block"); return; }
        }
        if (ready == WAIT) return;
        Input.tap(mc.options.keyUse);
        // If the block did not appear, try again after a moment; the next tick checks the result.
        clickCooldown = clickDelay();
    }

    private static int clickDelay() {
        return CONFIG.natural ? 2 : 1;
    }

    static boolean usable(ItemStack s) {
        return !s.isDamageableItem() || s.getMaxDamage() - s.getDamageValue() > CONFIG.toolReserve;
    }

    private static boolean hasTool(LocalPlayer p) {
        return p.getInventory().getNonEquipmentItems().stream().anyMatch(s -> (s.is(ItemTags.PICKAXES) || s.is(ItemTags.AXES)
                        || s.is(ItemTags.SHOVELS) || s.is(ItemTags.HOES)) && usable(s));
    }

    private static int equipTool(Minecraft mc, LocalPlayer player, BlockState state) {
        if (creative(player)) return READY;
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

    /** What to do at pos, or null if nothing can or should be done there. */
    static Target evaluate(Minecraft mc, int id, BlockPos pos) {
        if (isReserved(pos) || !Layers.allows(id, pos)) return null;
        int x = pos.getX(), y = pos.getY(), z = pos.getZ();
        String state = BuildPrint.status(id, x, y, z);
        boolean turned = !redone.contains(pos) && wrongWay(mc, id, pos, state);
        boolean dig = turned || CONFIG.breaking && ("WRONG_BLOCK".equals(state) || "EXTRA".equals(state));
        boolean place = CONFIG.build && "MISSING".equals(state);
        if (!dig && !place) return null;
        if (dig && !safeToDig(mc, pos)) {
            protectedBlocks.add(pos.immutable());
            return null;
        }
        if (!dig) {
            String expected = BuildPrint.expected(id, x, y, z);
            Item item = itemFor(expected);
            if (item == Items.AIR) return null;
            if (!has(mc.player, item)) {
                lacking.add(item);
                return null;
            }
            if (CONFIG.handPlace && Faces.byHand(expected) && !hasSupport(mc, pos)) {
                unsupported.add(pos.immutable());
                return null;
            }
        }
        return new Target(id, pos.immutable(), dig);
    }

    /** The next block in blueprint order, or null if this tick found none. */
    private static Target nextTarget(Minecraft mc) {
        if (plan == null || plan.stale(mc)) {
            plan = new Plan(mc);
            newPass = true;
        }
        if (newPass) {
            newPass = false;
            protectedBlocks.clear();
            unsupported.clear();
            lacking.clear();
            doneAtPass = done;
            plan.rewind();
            digs.clear();
            digsListed = false;
        }
        if (CONFIG.breaking) {
            if (!digsListed) {
                if (!plan.collectDigs(mc, CONFIG.lowEnd ? 6_000_000L : 10_000_000L, digs)) {
                    status = "Listing blocks to break...";
                    return null;
                }
                digsListed = true;
            }
            Target dig = nextDig(mc);
            if (dig != null) return dig;
        }
        if (!plan.advance(mc, CONFIG.lowEnd ? 6_000_000L : 10_000_000L)) {
            status = "Checking the next blocks...";
            return null;
        }
        Target best = plan.result();
        if (best != null) return best;

        // The end of the blueprint.
        boolean noBuild = !plan.hasBuild();
        String problem = plan.problem();
        newPass = true;
        if (done > doneAtPass) verified = false;
        if (trail.isEmpty() && CONFIG.breaking) best = leftover(mc, mc.player.blockPosition());
        if (best != null) return best;
        if (!trail.isEmpty()) {
            retreating = true;
        } else if (done > doneAtPass) {
            // Something changed, so blocks passed over may be possible now.
            skipped.clear();
        } else if (!verified && plan.disagrees()) {
            // Something finished earlier may have been broken since: look once more before stopping.
            verified = true;
            plan.forget();
        } else if (!lacking.isEmpty()) {
            String names = String.join(", ", lacking.stream()
                    .map(item -> new ItemStack(item).getHoverName().getString()).toList());
            if (creative(mc.player)) stop("Creative hotbar is missing " + names);
            else if (!Restock.request(mc)) stop("no blocks left, need " + names);
        } else if (problem != null) {
            stop(problem);
        } else if (noBuild) {
            stop("no BuildPrint schematic is loaded in this dimension");
        } else if (skipped.isEmpty() && protectedBlocks.isEmpty() && unsupported.isEmpty()) {
            stop("finished" + (Layers.any() ? " layers " + Layers.describe() : "") + " within range, "
                    + done + " changes made");
        } else {
            stop("nothing else reachable (" + skipped.size() + " unreachable, " + protectedBlocks.size()
                    + " left alone: next to fluid, containers or underfoot, "
                    + unsupported.size() + " with nothing to click against)");
        }
        return null;
    }

    static boolean inRange(BlockPos from, BlockPos p) {
        return Math.abs(p.getX() - from.getX()) <= CONFIG.searchWide
                && Math.abs(p.getZ() - from.getZ()) <= CONFIG.searchWide
                && Math.abs(p.getY() - from.getY()) <= CONFIG.searchHigh;
    }

    /**
     * The block with the lowest score: squared distance, minus four for every block of height,
     * so near and high blocks go first. Ties are settled by coordinates, never by chance.
     */
    private static Target nextDig(Minecraft mc) {
        BlockPos feet = mc.player.blockPosition();
        while (true) {
            Target best = null;
            double bestScore = 0;
            for (Target t : digs) {
                BlockPos p = t.pos();
                if (isReserved(p) || !inRange(feet, p)) continue;
                double score = p.distSqr(feet) - (p.getY() - feet.getY()) * 4;
                // While up on temporary blocks, finish what is within reach first.
                if (!trail.isEmpty() && !PathFinder.inReach(feet, p)) score += 10000;
                if (isBetterTarget(score, p, t.id(), bestScore, best)) {
                    best = t;
                    bestScore = score;
                }
            }
            // Drop entries that are already gone or no longer safe, and choose again.
            if (best == null || stillNeeded(mc, best)) return best;
            digs.remove(best);
        }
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
        if (candidate.getY() != current.getY()) return candidate.getY() > current.getY();
        if (candidate.getX() != current.getX()) return candidate.getX() < current.getX();
        if (candidate.getZ() != current.getZ()) return candidate.getZ() < current.getZ();
        return id < best.id();
    }

}
