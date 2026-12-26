package dev.buildpilot;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Predicate;

public final class Pilot {
    private record Target(int id, BlockPos pos, boolean dig) {}

    static final Config CONFIG = Config.load();
    static String status = "Idle";
    private static boolean running;
    private static boolean digging;
    private static boolean startedWithTool;
    private static Object world;
    private static Target target;
    private static Deque<PathFinder.Step> path;
    private static int workTicks, stuckTicks;
    private static Vec3 lastPos = Vec3.ZERO;
    private static final Set<BlockPos> skipped = new HashSet<>();
    private static final Set<BlockPos> redone = new HashSet<>();
    /** Moves made since the first temporary block; undone in reverse to clean up. */
    private static final Deque<PathFinder.Step> trail = new ArrayDeque<>();
    private static boolean retreating, aligned;
    private static PathFinder.Step current;
    private static int stepTicks;
    private static int done, doneAtRetry;
    private static int pause, clickCooldown;

    public static void frame() {
        Minecraft mc = Minecraft.getInstance();
        if (running && mc.player != null && mc.gui.screen() == null) Head.frame(mc.player, CONFIG.turnSpeed);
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
        done = 0;
        doneAtRetry = 0;
        pause = 0;
        clickCooldown = 0;
        Head.rest();
        target = null;
        path = null;
        world = mc.level;
        startedWithTool = hasTool(mc.player);
        running = true;
        status = "Running";
        say("Started. Open any menu to pause.");
    }

    static void stop(String reason) {
        if (!running) return;
        running = false;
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

    private static void release() {
        Minecraft mc = Minecraft.getInstance();
        mc.options.keyUp.setDown(false);
        mc.options.keyDown.setDown(false);
        mc.options.keyJump.setDown(false);
        mc.options.keyShift.setDown(false);
        Head.rest();
        if (digging && mc.gameMode != null) mc.gameMode.stopDestroyBlock();
        digging = false;
    }

    static void tick(Minecraft mc) {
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
        if (player.getFoodData().getFoodLevel() <= CONFIG.minFood) { stop("you are hungry"); return; }
        if (player.getHealth() <= CONFIG.minHealth) { stop("low health"); return; }
        if (CONFIG.breaking && startedWithTool && !hasTool(player)) { stop("no usable tools left"); return; }
        if (CONFIG.build && !BuildPrint.allows("PRINTER")) { stop("this server turned the printer off"); return; }
        if (CONFIG.breaking && !BuildPrint.allows("EASY_DESTROY")) { stop("this server turned breaking off"); return; }
        if (mc.gui.screen() != null) { release(); return; }

        if (target != null && !stillNeeded(mc, target)) {
            release();
            target = null;
            done++;
            // A short, uneven breath between blocks.
            pause = 1 + ThreadLocalRandom.current().nextInt(4);
        }
        if (clickCooldown > 0) clickCooldown--;
        if (retreating) {
            retreat(mc, player);
            return;
        }
        if (target == null) {
            if (pause > 0) { pause--; return; }
            Faces.newJitter();
            target = nextTarget(mc);
            path = null;
            workTicks = 0;
            stuckTicks = 0;
            if (target == null) return;
            BlockPos at = target.pos();
            if (target.dig() && "WRONG_STATE".equals(BuildPrint.status(target.id(), at.getX(), at.getY(), at.getZ()))) {
                redone.add(at);
            }
        }

        BlockPos feet = BlockPos.containing(player.getX(), player.getY() + 0.2, player.getZ());
        // Sneaking over an edge, the feet can be past the block that holds us up.
        if (!trail.isEmpty() && !PathFinder.standable(mc.level, feet)) feet = trail.peekLast().from();
        if (path == null) {
            path = findPath(mc, player, feet);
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
    private static Deque<PathFinder.Step> findPath(Minecraft mc, LocalPlayer player, BlockPos feet) {
        BlockPos t = target.pos();
        String want = BuildPrint.expected(target.id(), t.getX(), t.getY(), t.getZ());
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
        return PathFinder.find(mc.level, feet, t, goal, blocks,
                p -> p.equals(t) || inBuild.computeIfAbsent(p, Pilot::partOfBuild), !trail.isEmpty());
    }

    private static boolean isTempBlock(ItemStack s) {
        return !s.isEmpty() && CONFIG.tempBlocks.contains(BuiltInRegistries.ITEM.getKey(s.getItem()).toString());
    }

    private static boolean partOfBuild(BlockPos p) {
        return BuildPrint.ids().stream().anyMatch(id ->
                itemFor(BuildPrint.expected(id, p.getX(), p.getY(), p.getZ())) != Items.AIR);
    }

    private static double flatDistance(LocalPlayer player, BlockPos p) {
        return Math.hypot(p.getX() + 0.5 - player.getX(), p.getZ() + 0.5 - player.getZ());
    }

    /** Turns toward a cell and steps into it. True once standing there. */
    private static boolean moveTo(Minecraft mc, LocalPlayer player, BlockPos to, boolean careful) {
        mc.options.keyDown.setDown(false);
        boolean higher = to.getY() > player.getY() + 0.6;
        if (flatDistance(player, to) < 0.3 && Math.abs(to.getY() - player.getY()) < 0.8 && player.onGround()) {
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
        if (!equip(mc, player, Pilot::isTempBlock)) { stop("no temporary blocks left"); return; }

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
                boolean ready = player.isShiftKeyDown() && Head.yawError(player) < 8f && player.getXRot() > 77f;
                BlockHitResult seen = Faces.crosshair(player);
                boolean onFace = Faces.on(seen, new Faces.Spot(step.support(), step.face(), seen.getLocation()));
                mc.options.keyDown.setDown(ready && !onFace);
                if (!ready) return;
            }
            default -> {
                mc.options.keyShift.setDown(Faces.needsSneak(mc.level, step.support()));
                Head.lookAt(player, Vec3.atCenterOf(step.support()).add(0, 0.5, 0));
            }
        }
        BlockHitResult hit = Faces.crosshair(player);
        if (clickCooldown > 0 || !Faces.on(hit, new Faces.Spot(step.support(), step.face(), hit.getLocation()))) return;
        mc.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, hit);
        player.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, false);
        clickCooldown = 4;
        if (!mc.level.getBlockState(step.place()).canBeReplaced()) {
            trail.addLast(step);
            mc.options.keyDown.setDown(false);
            mc.options.keyJump.setDown(false);
            stepTicks = 0;
        }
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
            release();
            trail.pollLast();
            return;
        }
        if (!player.onGround()) return;
        breakBlock(mc, player, block, false);
    }

    private static boolean equip(Minecraft mc, LocalPlayer player, Predicate<ItemStack> wanted) {
        List<ItemStack> items = player.getInventory().getNonEquipmentItems();
        if (wanted.test(items.get(player.getInventory().getSelectedSlot()))) return true;
        for (int i = 0; i < items.size(); i++) {
            if (!wanted.test(items.get(i))) continue;
            if (i < 9) {
                player.getInventory().setSelectedSlot(i);
            } else {
                mc.gameMode.handleContainerInput(player.inventoryMenu.containerId, i,
                        player.getInventory().getSelectedSlot(), ContainerInput.SWAP, player);
            }
            return true;
        }
        return false;
    }

    private static void skip() {
        skipped.add(target.pos());
        release();
        target = null;
    }

    private static void work(Minecraft mc, LocalPlayer player) {
        BlockPos pos = target.pos();
        if (++workTicks > (target.dig() ? 600 : 120)) { skip(); return; }
        if (Vec3.atCenterOf(pos).distanceTo(player.getEyePosition()) > 5.0) { path = null; return; }
        if (target.dig()) breakBlock(mc, player, pos, true);
        else place(mc, player, pos);
    }

    private static void breakBlock(Minecraft mc, LocalPlayer player, BlockPos pos, boolean needTool) {
        BuildPrint.setPrinter(false);
        BlockHitResult hit = Faces.crosshair(player);
        boolean aimed = hit.getBlockPos().equals(pos);
        // Keep looking where we are while the block is still under the crosshair.
        if (!aimed || !digging) {
            Faces.Spot spot = Faces.toBreak(mc.level, player, player.getEyePosition(), pos);
            if (spot == null) { release(); path = null; return; }
            mc.options.keyUp.setDown(false);
            Head.lookAt(player, spot.point());
        }
        if (!aimed) {
            if (digging) {
                mc.gameMode.stopDestroyBlock();
                digging = false;
            }
            return;
        }
        BlockState state = mc.level.getBlockState(pos);
        if (!equipTool(mc, player, state) && needTool) { stop("no usable tool for " + state.getBlock().getName().getString()); return; }
        dig(mc, player, pos, hit.getDirection());
    }

    private static void dig(Minecraft mc, LocalPlayer player, BlockPos pos, Direction face) {
        if (!digging) {
            digging = true;
            mc.gameMode.startDestroyBlock(pos, face);
        } else {
            mc.gameMode.continueDestroyBlock(pos, face);
        }
        player.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, false);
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
        InteractionHand hand = InteractionHand.MAIN_HAND;
        if (!equip(mc, player, s -> s.is(item))) {
            if (!player.getOffhandItem().is(item)) { skip(); return; }
            hand = InteractionHand.OFF_HAND;
        }
        mc.gameMode.useItemOn(player, hand, hit);
        player.swing(hand, SwingAnimation.DEFAULT, false);
        // If the block did not appear, try again after a moment; the next tick checks the result.
        clickCooldown = 5 + ThreadLocalRandom.current().nextInt(3);
    }

    private static boolean usable(ItemStack s) {
        return !s.isDamageableItem() || s.getMaxDamage() - s.getDamageValue() > CONFIG.toolReserve;
    }

    private static boolean hasTool(LocalPlayer p) {
        return p.getInventory().getNonEquipmentItems().stream().anyMatch(s -> (s.is(ItemTags.PICKAXES) || s.is(ItemTags.AXES)
                        || s.is(ItemTags.SHOVELS) || s.is(ItemTags.HOES)) && usable(s));
    }

    private static boolean equipTool(Minecraft mc, LocalPlayer player, BlockState state) {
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
            if (state.requiresCorrectToolForDrops()) return false;
            for (int i = 0; i < 9; i++) {
                if (!items.get(i).isDamageableItem()) { player.getInventory().setSelectedSlot(i); return true; }
            }
            return false;
        }
        if (best < 9) {
            player.getInventory().setSelectedSlot(best);
        } else {
            mc.gameMode.handleContainerInput(player.inventoryMenu.containerId, best,
                    player.getInventory().getSelectedSlot(), ContainerInput.SWAP, player);
        }
        return true;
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
        if (s.isAir() || s.hasBlockEntity() || !s.getFluidState().isEmpty() || s.getDestroySpeed(mc.level, pos) < 0) return false;
        BlockPos feet = mc.player.blockPosition();
        if (pos.equals(feet.below()) || pos.equals(BlockPos.containing(mc.player.getX(), mc.player.getY() - 0.2, mc.player.getZ()))) return false;
        for (Direction d : Direction.values()) {
            if (!mc.level.getFluidState(pos.relative(d)).isEmpty()) return false;
        }
        return true;
    }

    private static boolean hasSupport(Minecraft mc, BlockPos pos) {
        for (Direction d : Direction.values()) {
            if (!mc.level.getBlockState(pos.relative(d)).canBeReplaced()) return true;
        }
        return false;
    }

    private static boolean stillNeeded(Minecraft mc, Target t) {
        if (!BuildPrint.ids().contains(t.id())) return false;
        BlockPos p = t.pos();
        String s = BuildPrint.status(t.id(), p.getX(), p.getY(), p.getZ());
        if (t.dig()) return ("EXTRA".equals(s) || "WRONG_BLOCK".equals(s) || wrongWay(mc, t.id(), p, s))
                && safeToDig(mc, p);
        return "MISSING".equals(s) && has(mc.player, itemFor(BuildPrint.expected(t.id(), p.getX(), p.getY(), p.getZ())));
    }

    /** Nearest job within 20 blocks sideways and 8 up or down: lowest placing first, highest digging first. */
    private static Target nextTarget(Minecraft mc) {
        LocalPlayer player = mc.player;
        String dim = mc.level.dimension().identifier().toString();
        BlockPos c = player.blockPosition();
        Target best = null;
        double bestScore = Double.MAX_VALUE;
        Item lacking = null;
        for (int id : BuildPrint.ids()) {
            if (!BuildPrint.visible(id) || !dim.equals(BuildPrint.dimension(id))) continue;
            int[] b = BuildPrint.bounds(id);
            for (int x = Math.max(b[0], c.getX() - 20); x <= Math.min(b[3], c.getX() + 20); x++) {
                for (int y = Math.max(b[1], c.getY() - 8); y <= Math.min(b[4], c.getY() + 8); y++) {
                    for (int z = Math.max(b[2], c.getZ() - 20); z <= Math.min(b[5], c.getZ() + 20); z++) {
                        BlockPos p = new BlockPos(x, y, z);
                        // Keep temporary blocks, and do not build into the way back.
                        if (skipped.contains(p) || trail.stream().anyMatch(t -> p.equals(t.place())
                                || p.equals(t.from()) || p.equals(t.from().above()))) continue;
                        String s = BuildPrint.status(id, x, y, z);
                        boolean turned = !redone.contains(p) && wrongWay(mc, id, p, s);
                        boolean dig = turned || CONFIG.breaking && ("EXTRA".equals(s) || "WRONG_BLOCK".equals(s));
                        boolean place = CONFIG.build && "MISSING".equals(s);
                        if (!dig && !place) continue;
                        if (dig && !safeToDig(mc, p)) continue;
                        if (place) {
                            Item item = itemFor(BuildPrint.expected(id, x, y, z));
                            if (item == Items.AIR) continue;
                            if (!has(player, item)) { lacking = item; continue; }
                            // Nothing to click on yet: come back once a neighbour has been built.
                            String want = BuildPrint.expected(id, x, y, z);
                            if (CONFIG.handPlace && Faces.byHand(want) && !hasSupport(mc, p)) continue;
                        }
                        double score = p.distSqr(c) + (dig ? -(y - c.getY()) * 4 : (y - c.getY()) * 4 + 1000);
                        // While up on temporary blocks, finish what is within reach first.
                        if (!trail.isEmpty() && !PathFinder.inReach(c, p)) score += 10000;
                        if (score < bestScore) { bestScore = score; best = new Target(id, p, dig); }
                    }
                }
            }
        }
        if (best == null && !trail.isEmpty()) {
            retreating = true;
        } else if (best == null && !skipped.isEmpty() && done > doneAtRetry) {
            // Blocks that failed before may work now that others are finished.
            skipped.clear();
            doneAtRetry = done;
        } else if (best == null) {
            if (lacking != null) stop("no blocks left, need " + new ItemStack(lacking).getHoverName().getString());
            else stop("nothing reachable left nearby (" + skipped.size() + " skipped)");
        }
        return best;
    }
}
