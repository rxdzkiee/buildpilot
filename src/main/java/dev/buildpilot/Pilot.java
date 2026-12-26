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
import net.minecraft.tags.ItemTags;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import java.util.*;

public final class Pilot {
    private record Target(int id, BlockPos pos, boolean dig) {}

    static final Config CONFIG = Config.load();
    static String status = "Idle";
    private static boolean running;
    private static boolean digging;
    private static boolean startedWithTool;
    private static Object world;
    private static Target target;
    private static Deque<BlockPos> path;
    private static int workTicks, stuckTicks;
    private static Vec3 lastPos = Vec3.ZERO;
    private static final Set<BlockPos> skipped = new HashSet<>();

    public static boolean isDigging() { return digging; }
    static boolean isRunning() { return running; }

    static void start() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;
        if (mc.player.hasInfiniteMaterials() || mc.player.isSpectator()) { say("Survival mode only."); return; }
        skipped.clear();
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
    }

    static void say(String text) {
        LocalPlayer p = Minecraft.getInstance().player;
        if (p != null) p.sendSystemMessage(Component.literal("[BuildPilot] " + text));
    }

    private static void release() {
        Minecraft mc = Minecraft.getInstance();
        mc.options.keyUp.setDown(false);
        mc.options.keyJump.setDown(false);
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
        }
        if (target == null) {
            target = nextTarget(mc);
            path = null;
            workTicks = 0;
            stuckTicks = 0;
            if (target == null) return;
        }

        BlockPos feet = BlockPos.containing(player.getX(), player.getY() + 0.2, player.getZ());
        if (path == null) {
            path = PathFinder.find(mc.level, feet, target.pos());
            if (path == null) { skip(); return; }
        }
        if (!path.isEmpty()) {
            walk(mc, player);
        } else {
            mc.options.keyUp.setDown(false);
            mc.options.keyJump.setDown(false);
            work(mc, player);
        }
    }

    private static void skip() {
        skipped.add(target.pos());
        release();
        target = null;
    }

    private static void walk(Minecraft mc, LocalPlayer player) {
        if (digging) release();
        BuildPrint.setPrinter(CONFIG.build);
        BlockPos next = path.peekFirst();
        double dx = next.getX() + 0.5 - player.getX();
        double dz = next.getZ() + 0.5 - player.getZ();
        if (dx * dx + dz * dz < 0.09 && Math.abs(next.getY() - player.getY()) < 0.8) {
            path.pollFirst();
            return;
        }
        player.setYRot((float) Math.toDegrees(Math.atan2(dz, dx)) - 90f);
        mc.options.keyUp.setDown(true);
        mc.options.keyJump.setDown(player.isInWater() || next.getY() > player.getY() + 0.6);
        stuckTicks = player.position().distanceToSqr(lastPos) < 0.001 ? stuckTicks + 1 : 0;
        lastPos = player.position();
        if (stuckTicks > 60) skip();
    }

    private static void work(Minecraft mc, LocalPlayer player) {
        Vec3 d = Vec3.atCenterOf(target.pos()).subtract(player.getEyePosition());
        if (d.length() > 4.5) { path = null; return; }
        player.setYRot((float) Math.toDegrees(Math.atan2(d.z, d.x)) - 90f);
        player.setXRot((float) -Math.toDegrees(Math.atan2(d.y, Math.hypot(d.x, d.z))));
        if (++workTicks > (target.dig() ? 600 : 100)) { skip(); return; }

        if (!target.dig()) {
            BuildPrint.setPrinter(true);
            return;
        }
        BuildPrint.setPrinter(false);
        BlockState state = mc.level.getBlockState(target.pos());
        if (!equipTool(mc, player, state)) { stop("no usable tool for " + state.getBlock().getName().getString()); return; }
        Direction face = Direction.getApproximateNearest(-d.x, -d.y, -d.z);
        if (!digging) {
            digging = true;
            mc.gameMode.startDestroyBlock(target.pos(), face);
        } else {
            mc.gameMode.continueDestroyBlock(target.pos(), face);
        }
        player.swing(InteractionHand.MAIN_HAND, player.getMainHandItem().getAttackAnimation(), true);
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

    private static boolean stillNeeded(Minecraft mc, Target t) {
        if (!BuildPrint.ids().contains(t.id())) return false;
        BlockPos p = t.pos();
        String s = BuildPrint.status(t.id(), p.getX(), p.getY(), p.getZ());
        if (t.dig()) return ("EXTRA".equals(s) || "WRONG_BLOCK".equals(s)) && safeToDig(mc, p);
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
                        if (skipped.contains(p)) continue;
                        String s = BuildPrint.status(id, x, y, z);
                        boolean dig = CONFIG.breaking && ("EXTRA".equals(s) || "WRONG_BLOCK".equals(s));
                        boolean place = CONFIG.build && "MISSING".equals(s);
                        if (!dig && !place) continue;
                        if (dig && !safeToDig(mc, p)) continue;
                        if (place) {
                            Item item = itemFor(BuildPrint.expected(id, x, y, z));
                            if (item == Items.AIR) continue;
                            if (!has(player, item)) { lacking = item; continue; }
                        }
                        double score = p.distSqr(c) + (dig ? -(y - c.getY()) * 4 : (y - c.getY()) * 4 + 1000);
                        if (score < bestScore) { bestScore = score; best = new Target(id, p, dig); }
                    }
                }
            }
        }
        if (best == null) {
            if (lacking != null) stop("no blocks left, need " + new ItemStack(lacking).getHoverName().getString());
            else stop("nothing reachable left nearby (" + skipped.size() + " skipped)");
        }
        return best;
    }
}
