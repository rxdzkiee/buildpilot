package dev.buildpilot;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.ChatFormatting;
import net.minecraft.resources.Identifier;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import java.util.*;
import java.util.function.Predicate;

public final class Pilot {
    private record Target(int id, BlockPos pos, boolean dig) {}
    private record PlacementBounds(int id, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {}
    private record SearchCell(int id, BlockPos pos) {}
    private record ClimbCandidate(BlockPos base, int top) {}

    private enum PlanStage { OPEN_ROUTE, OPEN_CLIMB, CLEAR_ROUTE, CLEAR_CLIMB }

    /**
     * Uses the same full player-centred search bounds and target scoring as BuildPilot 26.3.
     * The scan is split across ticks, and a follow-up scan can run while the current target is
     * being approached or worked on.
     */
    private static final class TargetSearch {
        private final BlockPos center;
        private final Target excluded;
        private final String dimension;
        private final List<PlacementBounds> placements = new ArrayList<>();
        private int placementIndex;
        private boolean cursorReady;
        private int x, y, z, minX, minY, minZ, maxX, maxY, maxZ;
        private Target bestDig;
        private Target bestPlace;
        private double bestDigScore = Double.MAX_VALUE;
        private double bestPlaceScore = Double.MAX_VALUE;
        private Item lacking;
        private boolean finished;

        TargetSearch(Minecraft mc) { this(mc, null); }

        TargetSearch(Minecraft mc, Target excluded) {
            center = mc.player.blockPosition();
            this.excluded = excluded;
            dimension = mc.level.dimension().identifier().toString();
            for (int id : BuildPrint.ids()) {
                if (!BuildPrint.visible(id) || !dimension.equals(BuildPrint.dimension(id))) continue;
                int[] b = BuildPrint.bounds(id);
                if (b == null || b.length < 6 || b[0] > b[3] || b[1] > b[4] || b[2] > b[5]) continue;
                placements.add(new PlacementBounds(id, b[0], b[1], b[2], b[3], b[4], b[5]));
            }
        }

        boolean advance(Minecraft mc, int budget) {
            if (finished) return true;
            int checked = 0;
            long started = System.nanoTime();
            while (checked < budget && System.nanoTime() - started < TARGET_SCAN_NANOS) {
                SearchCell cell = nextPosition();
                if (cell == null) {
                    finished = true;
                    return true;
                }
                checked++;
                consider(mc, cell.id(), cell.pos());
            }
            return false;
        }

        private SearchCell nextPosition() {
            while (placementIndex < placements.size()) {
                PlacementBounds b = placements.get(placementIndex);
                if (!cursorReady) {
                    minX = Math.max(b.minX(), center.getX() - 20);
                    maxX = Math.min(b.maxX(), center.getX() + 20);
                    minY = Math.max(b.minY(), center.getY() - 8);
                    maxY = Math.min(b.maxY(), center.getY() + 8);
                    minZ = Math.max(b.minZ(), center.getZ() - 20);
                    maxZ = Math.min(b.maxZ(), center.getZ() + 20);
                    if (minX > maxX || minY > maxY || minZ > maxZ) {
                        placementIndex++;
                        continue;
                    }
                    x = minX;
                    y = minY;
                    z = minZ;
                    cursorReady = true;
                }

                SearchCell result = new SearchCell(b.id(), new BlockPos(x, y, z));
                if (z < maxZ) {
                    z++;
                } else if (y < maxY) {
                    y++;
                    z = minZ;
                } else if (x < maxX) {
                    x++;
                    y = minY;
                    z = minZ;
                } else {
                    placementIndex++;
                    cursorReady = false;
                }
                return result;
            }
            return null;
        }

        private void consider(Minecraft mc, int id, BlockPos pos) {
            if ((excluded != null && excluded.id() == id && excluded.pos().equals(pos))
                    || skipped.contains(pos) || pillar.contains(pos)) return;
            if (!pillar.isEmpty() && !PathFinder.inReach(mc.player.blockPosition(), pos)) return;

            String state = BuildPrint.status(id, pos.getX(), pos.getY(), pos.getZ());
            boolean turned = !redone.contains(pos) && wrongWay(mc, id, pos, state);
            boolean dig = turned || CONFIG.breaking && ("EXTRA".equals(state) || "WRONG_BLOCK".equals(state));
            boolean place = CONFIG.build && "MISSING".equals(state);
            if (!dig && !place) return;
            if (dig && !safeToDig(mc, pos)) return;

            if (place) {
                Item item = itemFor(BuildPrint.expected(id, pos.getX(), pos.getY(), pos.getZ()));
                if (item == Items.AIR) return;
                // Creative players do not need the block in their survival inventory.
                if (!mc.player.hasInfiniteMaterials() && !has(mc.player, item)) {
                    if (lacking == null) lacking = item;
                    return;
                }
            }

            double score = pos.distSqr(center) + (dig
                    ? -(pos.getY() - center.getY()) * 4
                    : (pos.getY() - center.getY()) * 4 + 1000);
            if (dig && score < bestDigScore) {
                bestDigScore = score;
                bestDig = new Target(id, pos, true);
            } else if (!dig && score < bestPlaceScore) {
                bestPlaceScore = score;
                bestPlace = new Target(id, pos, false);
            }
        }

        Target best() {
            // Excavation is a distinct local phase: do not place nearby blocks while safe
            // schematic obstructions remain in the same player-centred search window.
            if (CONFIG.excavateFirst && bestDig != null) return bestDig;
            if (bestDig == null) return bestPlace;
            if (bestPlace == null) return bestDig;
            return bestDigScore <= bestPlaceScore ? bestDig : bestPlace;
        }
        Item lacking() { return lacking; }

        boolean centeredNear(BlockPos player) {
            return Math.abs(player.getX() - center.getX()) <= 4
                    && Math.abs(player.getZ() - center.getZ()) <= 4
                    && Math.abs(player.getY() - center.getY()) <= 3;
        }

        boolean bestWithinPlayerRange(BlockPos player) {
            Target currentBest = best();
            if (currentBest == null) return false;
            BlockPos p = currentBest.pos();
            return Math.abs(p.getX() - player.getX()) <= 20
                    && Math.abs(p.getZ() - player.getZ()) <= 20
                    && Math.abs(p.getY() - player.getY()) <= 8;
        }
    }

    static final Config CONFIG = Config.load();
    static String status = "Idle";
    private static boolean running;
    private static boolean startupSetupPending;
    private static boolean startupSetupComplete;
    private static Object startupSetupWorld;
    private static long lastActionbarTick = Long.MIN_VALUE / 2;
    private static String lastActionbarText = "";
    private static boolean digging;
    private static boolean startedWithTool;
    private static Object world;
    private static Target target;
    private static Deque<BlockPos> path;
    private static int workTicks, stuckTicks;
    private static Vec3 lastPos = Vec3.ZERO;
    private static final Set<BlockPos> skipped = new HashSet<>();
    private static final Set<BlockPos> redone = new HashSet<>();
    /** Ordinary blocks used to climb; they are mined again on the way down. */
    private static final Set<Item> CLIMB_BLOCKS =
            Set.of(Items.DIRT, Items.COBBLESTONE, Items.COBBLED_DEEPSLATE, Items.NETHERRACK);
    private static final Deque<BlockPos> pillar = new ArrayDeque<>();
    private static BlockPos climbBase;
    private static int climbTop, climbTicks;
    private static boolean descending;
    private static int done, doneAtRetry;
    private static long lastPillarUseTick = Long.MIN_VALUE / 2;
    /** The obstacle being mined to open the way, and how long it has taken. */
    private static BlockPos obstacle;
    private static int obstacleTicks, replans;
    private static TargetSearch targetSearch;
    private static boolean planningRoute;
    private static PlanStage planStage;
    private static PathFinder.Search routeSearch;
    private static Predicate<BlockPos> routeBreakable;
    private static List<ClimbCandidate> climbCandidates = List.of();
    private static int climbCandidateIndex;
    private static ClimbCandidate activeClimbCandidate;
    private static final int TARGET_SCAN_BUDGET = 420;
    private static final int PATH_NODE_BUDGET = 240;
    private static final long TARGET_SCAN_NANOS = 2_000_000L;

    public static boolean isDigging() { return digging; }
    static boolean isRunning() { return running; }

    static void start() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;
        if (mc.player.isSpectator()) { say("Spectator mode cannot build. Switch to Creative or Survival first."); return; }
        if (running) { say("BuildPilot is already running."); return; }
        if (startupSetupPending) { say("Startup setup is waiting for a supply chest. Close the chest when restocking finishes, or use /buildpilot setup skip."); return; }
        if (!hasLoadedSchematic(mc)) return;

        if (startupSetupWorld != mc.level) {
            startupSetupWorld = mc.level;
            startupSetupComplete = false;
        }

        // Creative has no hunger, durability, armor, or supply-restock requirement.
        // Survival performs an initial chest pass once per world session before movement starts.
        if (!mc.player.hasInfiniteMaterials() && CONFIG.startupChestSetup && !startupSetupComplete) {
            startupSetupPending = true;
            status = "Setup: open a supply chest";
            say("Survival preparation: open a chest, trapped chest, barrel, or ender chest containing building blocks, tools, armor, food, shields, and totems.");
            sayWithLinks("BuildPilot will collect only useful supplies, then start when you close the container. ",
                    new String[]{"Skip setup", "/buildpilot setup skip"},
                    new String[]{"Settings", "/buildpilot gui"});
            return;
        }
        beginRunning(mc);
    }

    private static void beginRunning(Minecraft mc) {
        if (mc == null || mc.player == null || mc.level == null || mc.player.isSpectator()) return;
        if (!hasLoadedSchematic(mc)) return;
        skipped.clear();
        redone.clear();
        pillar.clear();
        done = 0;
        doneAtRetry = 0;
        climbBase = null;
        descending = false;
        obstacle = null;
        obstacleTicks = 0;
        replans = 0;
        target = null;
        targetSearch = null;
        path = null;
        resetRoutePlanning();
        world = mc.level;
        lastPos = mc.player.position();
        startedWithTool = mc.player.hasInfiniteMaterials() || hasTool(mc.player);
        running = true;
        status = mc.player.hasInfiniteMaterials() ? "Creative build running" : "Survival build running";
        SiteScanner.start(mc);
        say(mc.player.hasInfiniteMaterials()
                ? "Creative mode enabled. Survival supply checks are bypassed; BuildPrint still controls schematic placement."
                : "Started. Nearby excavation is prioritised before placement. Open a container to pause building.");
    }

    static boolean isStartupSetupPending() { return startupSetupPending; }

    static void completeStartupSetup(Minecraft mc, int movedStacks) {
        if (!startupSetupPending) return;
        if (mc == null || mc.player == null || mc.level == null || mc.level != startupSetupWorld) {
            startupSetupPending = false;
            status = "Setup cancelled: world changed";
            return;
        }
        startupSetupPending = false;
        startupSetupComplete = true;
        status = "Supply setup complete";
        say(movedStacks > 0
                ? "Survival setup complete: collected " + movedStacks + " useful stack(s). Starting the nearby build."
                : "Survival setup complete: no additional supplies were needed or found. Starting the nearby build.");
        beginRunning(mc);
    }

    static void skipStartupSetup() {
        if (!startupSetupPending) {
            say("No startup chest setup is pending.");
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        startupSetupPending = false;
        startupSetupComplete = true;
        say("Startup chest setup skipped.");
        beginRunning(mc);
    }

    static void stop(String reason) {
        if (startupSetupPending && !running) {
            startupSetupPending = false;
            status = "Setup cancelled: " + reason;
            say(status);
            return;
        }
        if (!running) return;
        running = false;
        status = "Stopped: " + reason;
        targetSearch = null;
        resetRoutePlanning();
        SiteScanner.stop();
        release();
        SurvivalController.release(Minecraft.getInstance());
        CombatController.release(Minecraft.getInstance());
        try { BuildPrint.setPrinter(false); } catch (RuntimeException e) { System.err.println("[BuildPilot] " + e); }
        say(status);
        if (!pillar.isEmpty()) say("You are still on a temporary pillar.");
    }

    static void say(String text) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) return;
        ChatFormatting color = messageColor(text);
        Component message = Component.literal("[BuildPilot] ")
                .withStyle(style -> style.withColor(ChatFormatting.GOLD).withBold(true))
                .append(Component.literal(text).withStyle(style -> style.withColor(color)));
        player.sendSystemMessage(message);
    }

    private static ChatFormatting messageColor(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        // Classify by warning/error intent, not merely by keywords such as "cave" or "hole";
        // successful messages like "no nearby cave was detected" should not appear red.
        if (lower.contains("warning") || lower.contains("could not") || lower.contains("failed")
                || lower.contains("error") || lower.contains("stopped") || lower.contains("cancelled")
                || lower.contains("no blocks")) return ChatFormatting.RED;
        if (lower.contains("complete") || lower.contains("started") || lower.contains("restocked")
                || lower.contains("enabled") || lower.contains("collected") || lower.startsWith("no nearby")) {
            return ChatFormatting.GREEN;
        }
        return ChatFormatting.AQUA;
    }

    private static Component commandLink(String label, String command) {
        return Component.literal("[" + label + "]")
                .withStyle(style -> style.withColor(ChatFormatting.AQUA).withUnderlined(true)
                        .withClickEvent(new ClickEvent.RunCommand(command))
                        .withHoverEvent(new HoverEvent.ShowText(Component.literal("Click to run " + command))));
    }

    private static void sayWithLinks(String text, String[]... links) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) return;
        MutableComponent message = Component.literal("[BuildPilot] ")
                .withStyle(style -> style.withColor(ChatFormatting.GOLD).withBold(true))
                .append(Component.literal(text).withStyle(ChatFormatting.WHITE));
        for (String[] link : links) {
            if (link != null && link.length >= 2) {
                message = message.append(Component.literal(" ")).append(commandLink(link[0], link[1]));
            }
        }
        player.sendSystemMessage(message);
    }

    static void showHelp() {
        sayWithLinks("Quick actions:",
                new String[]{"Start", "/buildpilot start"},
                new String[]{"Stop", "/buildpilot stop"},
                new String[]{"Settings", "/buildpilot gui"},
                new String[]{"Status", "/buildpilot status"});
        sayWithLinks("Survival first-start setup:",
                new String[]{"Skip chest setup", "/buildpilot setup skip"},
                new String[]{"Chest setup toggle", "/buildpilot setupchest true"});
        sayWithLinks("Creative loadout:",
                new String[]{"Enable", "/buildpilot creativeloadout true"},
                new String[]{"Disable", "/buildpilot creativeloadout false"});
    }

    static void updateActionbar(Minecraft mc) {
        if (mc == null || mc.player == null || mc.gui == null) return;
        if (!running && !startupSetupPending && !ChestRestockController.isActive()) return;
        long tick = mc.level == null ? System.currentTimeMillis() / 50L : mc.level.getGameTime();
        if (status.equals(lastActionbarText) && tick - lastActionbarTick < 6) return;
        ChatFormatting color = messageColor(status);
        Component line = Component.literal("BuildPilot  ")
                .withStyle(style -> style.withColor(ChatFormatting.GOLD).withBold(true))
                .append(Component.literal(status).withStyle(color));
        mc.gui.hud.setOverlayMessage(line, false);
        lastActionbarText = status;
        lastActionbarTick = tick;
    }

    private static void release() {
        Minecraft mc = Minecraft.getInstance();
        mc.options.keyUp.setDown(false);
        mc.options.keyDown.setDown(false);
        mc.options.keySprint.setDown(false);
        mc.options.keyJump.setDown(false);
        mc.options.keyLeft.setDown(false);
        mc.options.keyRight.setDown(false);
        NativeInput.releaseAttack(mc);
        NativeInput.releaseUse(mc);
        digging = false;
    }

    /** Pause builder movement while a consumable is being used; keep native right-click held. */
    static void pauseForSurvival(Minecraft mc) {
        mc.options.keyUp.setDown(false);
        mc.options.keyDown.setDown(false);
        mc.options.keySprint.setDown(false);
        mc.options.keyJump.setDown(false);
        mc.options.keyLeft.setDown(false);
        mc.options.keyRight.setDown(false);
        NativeInput.releaseAttack(mc);
        digging = false;
        try { BuildPrint.setPrinter(false); } catch (RuntimeException e) { System.err.println("[BuildPilot] " + e); }
    }

    /** Let the combat controller own movement and attack input while building is paused. */
    static void pauseForCombat(Minecraft mc) {
        NativeInput.releaseAttack(mc);
        digging = false;
        try { BuildPrint.setPrinter(false); } catch (RuntimeException e) { System.err.println("[BuildPilot] " + e); }
    }

    static void tick(Minecraft mc) {
        if (startupSetupPending) {
            if (mc == null || mc.player == null || mc.level == null || mc.level != startupSetupWorld) {
                startupSetupPending = false;
                status = "Setup cancelled: world changed";
            } else if (mc.player.hasInfiniteMaterials()) {
                // If the player switches to Creative while the setup prompt is pending, skip
                // Survival-only chest preparation and begin immediately.
                startupSetupPending = false;
                startupSetupComplete = true;
                say("Creative mode detected. Skipping Survival chest preparation.");
                beginRunning(mc);
            } else if (!ChestRestockController.isActive()) {
                status = "Setup: open a supply chest or use /buildpilot setup skip";
            }
        }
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
        if (CreativeInventoryController.isPreparing()) {
            release();
            CombatController.release(mc);
            SurvivalController.release(mc);
            try { BuildPrint.setPrinter(false); } catch (RuntimeException e) { System.err.println("[BuildPilot] " + e); }
            return;
        }
        SiteScanner.tick(mc);
        if (mc.gui.screen() != null) {
            release();
            SurvivalController.release(mc);
            CombatController.release(mc);
            try { BuildPrint.setPrinter(false); } catch (RuntimeException e) { System.err.println("[BuildPilot] " + e); }
            return;
        }

        // Survival automation is bypassed in Creative: no food, health, armor, tool, or chest setup is needed.
        if (!player.hasInfiniteMaterials()) {
            // Equipment checks are deliberately throttled to keep inventory work light on slower PCs.
            CombatController.maintainEquipment(mc);
            if (SurvivalController.tick(mc)) return;
            if (CombatController.tick(mc)) return;
        } else {
            SurvivalController.release(mc);
            CombatController.release(mc);
        }
        if (SiteScanner.isScanning()) {
            release();
            try { BuildPrint.setPrinter(false); } catch (RuntimeException e) { System.err.println("[BuildPilot] " + e); }
            status = "Inspecting nearby cave and hole hazards";
            return;
        }

        if (!player.hasInfiniteMaterials()) {
            if (player.getFoodData().getFoodLevel() <= CONFIG.minFood) { stop("you are hungry (no suitable food available)"); return; }
            if (player.getHealth() <= CONFIG.minHealth) { stop("low health (no golden apple available)"); return; }
            if (CONFIG.breaking && startedWithTool && !hasTool(player)) { stop("no usable tools left"); return; }
        }
        if (CONFIG.build && !BuildPrint.allows("PRINTER")) { stop("this server turned the printer off"); return; }
        if (CONFIG.breaking && !BuildPrint.allows("EASY_DESTROY")) { stop("this server turned breaking off"); return; }

        if (target != null && !stillNeeded(mc, target)) {
            release();
            target = null;
            done++;
        }
        // Prepare the next nearby job while the current one is being approached or completed.
        // This keeps the next target scan off the critical hand-off between jobs.
        if (target != null) {
            if (targetSearch == null) targetSearch = new TargetSearch(mc, target);
            targetSearch.advance(mc, TARGET_SCAN_BUDGET);
        }
        if (descending) {
            descend(mc, player);
            return;
        }
        if (target == null && climbBase != null) {
            climbBase = null;
            if (!pillar.isEmpty()) {
                descending = true;
                return;
            }
        }
        if (target == null) {
            if (targetSearch == null) {
                targetSearch = new TargetSearch(mc);
                mc.options.keyUp.setDown(false);
                mc.options.keyJump.setDown(false);
                status = "Searching nearby";
            }
            if (!targetSearch.advance(mc, TARGET_SCAN_BUDGET)) return;

            TargetSearch completedSearch = targetSearch;
            targetSearch = null;
            if (!completedSearch.centeredNear(player.blockPosition())
                    && !completedSearch.bestWithinPlayerRange(player.blockPosition())) {
                targetSearch = new TargetSearch(mc);
                status = "Refreshing nearby search";
                return;
            }
            target = completedSearch.best();
            if (target != null && !stillNeeded(mc, target)) {
                target = null;
                targetSearch = new TargetSearch(mc);
                status = "Refreshing nearby search";
                return;
            }
            if (target == null) {
                if (!pillar.isEmpty()) {
                    descending = true;
                    return;
                }
                if (!skipped.isEmpty() && done > doneAtRetry) {
                    skipped.clear();
                    doneAtRetry = done;
                    status = "Retrying nearby blocks";
                    return;
                }
                if (completedSearch.lacking() != null) {
                    stop("no blocks left, need " + new ItemStack(completedSearch.lacking()).getHoverName().getString());
                } else {
                    stop("nothing reachable left nearby (" + skipped.size() + " skipped)");
                }
                return;
            }
            path = null;
            workTicks = 0;
            stuckTicks = 0;
            replans = 0;
            obstacle = null;
            obstacleTicks = 0;
            lastPos = player.position();
            resetRoutePlanning();
            status = target.dig()
                    ? (CONFIG.excavateFirst ? "Clearing nearby schematic space before building" : "Preparing to break a block")
                    : "Preparing to place a block";
            BlockPos at = target.pos();
            if (target.dig() && "WRONG_STATE".equals(BuildPrint.status(target.id(), at.getX(), at.getY(), at.getZ()))) {
                redone.add(at);
            }
        }

        BlockPos feet = BlockPos.containing(player.getX(), player.getY() + 0.2, player.getZ());
        if (climbBase != null) {
            climb(mc, player, feet);
            return;
        }
        if (path == null && !pillar.isEmpty()) {
            if (!PathFinder.inReach(feet, target.pos())) {
                descending = true;
                return;
            }
            path = new ArrayDeque<>();
        }
        if (path == null) {
            if (!planningRoute) beginRoutePlanning(mc, feet);
            if (!advanceRoutePlanning(mc, feet)) return;
            if (target == null) return;
        }
        if (climbBase != null) {
            climb(mc, player, feet);
            return;
        }
        if (!path.isEmpty()) {
            walk(mc, player, feet);
        } else {
            mc.options.keyUp.setDown(false);
            mc.options.keyJump.setDown(false);
            work(mc, player);
        }
    }

    private static boolean hasLoadedSchematic(Minecraft mc) {
        try {
            String dimension = mc.level.dimension().identifier().toString();
            BlockPos player = mc.player.blockPosition();
            boolean loaded = false;
            boolean nearby = false;
            for (int id : BuildPrint.ids()) {
                if (!BuildPrint.visible(id) || !dimension.equals(BuildPrint.dimension(id))) continue;
                int[] b = BuildPrint.bounds(id);
                if (b == null || b.length < 6 || b[0] > b[3] || b[1] > b[4] || b[2] > b[5]) continue;
                loaded = true;
                boolean intersects = b[3] >= player.getX() - 20 && b[0] <= player.getX() + 20
                        && b[4] >= player.getY() - 8 && b[1] <= player.getY() + 8
                        && b[5] >= player.getZ() - 20 && b[2] <= player.getZ() + 20;
                if (intersects) {
                    nearby = true;
                    break;
                }
            }
            if (!loaded) {
                say("No visible, valid BuildPrint schematic was found in this dimension. Load and show a schematic before starting.");
                return false;
            }
            if (!nearby) {
                say("A schematic is loaded, but it is outside the nearby work range. Stand within 20 blocks horizontally and 8 blocks vertically, then start again.");
                return false;
            }
            return true;
        } catch (RuntimeException e) {
            say("BuildPrint is not ready or its schematic data could not be read. Check that a compatible BuildPrint version is installed and the schematic is loaded.");
            System.err.println("[BuildPilot] Schematic preflight failed: " + e);
            return false;
        }
    }

    private static boolean isClimbBlock(ItemStack s) {
        return CLIMB_BLOCKS.contains(s.getItem());
    }

    private static boolean partOfBuild(BlockPos p, List<Integer> ids) {
        for (int id : ids) {
            if (itemFor(BuildPrint.expected(id, p.getX(), p.getY(), p.getZ())) != Items.AIR) return true;
        }
        return false;
    }

    private static void resetRoutePlanning() {
        planningRoute = false;
        planStage = null;
        routeSearch = null;
        routeBreakable = null;
        climbCandidates = List.of();
        climbCandidateIndex = 0;
        activeClimbCandidate = null;
    }

    private static void beginRoutePlanning(Minecraft mc, BlockPos feet) {
        planningRoute = true;
        planStage = PlanStage.OPEN_ROUTE;
        routeBreakable = null;
        routeSearch = PathFinder.search(mc.level, feet, target.pos(), null);
        status = "Finding a nearby route";
    }

    /** Advances route planning by a bounded amount each tick. */
    private static boolean advanceRoutePlanning(Minecraft mc, BlockPos feet) {
        switch (planStage) {
            case OPEN_ROUTE -> {
                if (!routeSearch.advance(PATH_NODE_BUDGET)) return false;
                path = routeSearch.result();
                routeSearch = null;
                if (path != null) {
                    planningRoute = false;
                    return true;
                }
                prepareClimbCandidates(mc, feet, null, 12);
                planStage = PlanStage.OPEN_CLIMB;
                status = "Checking nearby climb routes";
                return false;
            }
            case OPEN_CLIMB -> {
                int result = advanceClimbCandidate(mc, feet);
                if (result < 0) return false;
                if (result > 0) {
                    planningRoute = false;
                    return true;
                }
                if (CONFIG.clearPath && CONFIG.breaking) {
                    routeBreakable = clearing(mc);
                    if (routeBreakable != null) {
                        routeSearch = PathFinder.search(mc.level, feet, target.pos(), routeBreakable);
                        planStage = PlanStage.CLEAR_ROUTE;
                        status = "Finding a clearable route";
                        return false;
                    }
                }
                failRoutePlanning();
                return true;
            }
            case CLEAR_ROUTE -> {
                if (!routeSearch.advance(PATH_NODE_BUDGET)) return false;
                path = routeSearch.result();
                routeSearch = null;
                if (path != null) {
                    planningRoute = false;
                    status = "Clearing a way";
                    return true;
                }
                prepareClimbCandidates(mc, feet, routeBreakable, 6);
                planStage = PlanStage.CLEAR_CLIMB;
                status = "Checking a clearable climb route";
                return false;
            }
            case CLEAR_CLIMB -> {
                int result = advanceClimbCandidate(mc, feet);
                if (result < 0) return false;
                if (result > 0) {
                    planningRoute = false;
                    status = "Clearing a way";
                    return true;
                }
                failRoutePlanning();
                return true;
            }
        }
        failRoutePlanning();
        return true;
    }

    /** Returns -1 while searching, 0 when no candidate works, and 1 on success. */
    private static int advanceClimbCandidate(Minecraft mc, BlockPos feet) {
        if (routeSearch == null) {
            if (climbCandidateIndex >= climbCandidates.size()) return 0;
            activeClimbCandidate = climbCandidates.get(climbCandidateIndex);
            routeSearch = PathFinder.search(mc.level, feet, activeClimbCandidate.base(),
                    activeClimbCandidate.base()::equals, routeBreakable);
        }
        if (!routeSearch.advance(PATH_NODE_BUDGET)) return -1;

        Deque<BlockPos> found = routeSearch.result();
        routeSearch = null;
        if (found != null) {
            path = found;
            climbBase = activeClimbCandidate.base();
            climbTop = activeClimbCandidate.top();
            climbTicks = 0;
            return 1;
        }

        climbCandidateIndex++;
        return climbCandidateIndex >= climbCandidates.size() ? 0 : -1;
    }

    /** Collects a small set of safe pillar bases, closest to the player first. */
    private static void prepareClimbCandidates(Minecraft mc, BlockPos feet,
                                                Predicate<BlockPos> breakable, int limit) {
        climbCandidates = new ArrayList<>();
        climbCandidateIndex = 0;
        routeSearch = null;
        activeClimbCandidate = null;

        BlockPos t = target.pos();
        int blocks = mc.player.getInventory().getNonEquipmentItems().stream()
                .filter(Pilot::isClimbBlock).mapToInt(ItemStack::getCount).sum();
        if (blocks == 0 || t.getY() <= feet.getY()) return;

        int[][] offsets = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1},
                {2, 0}, {-2, 0}, {0, 2}, {0, -2}};
        List<Integer> ids = BuildPrint.ids();
        List<ClimbCandidate> candidates = new ArrayList<>();
        for (int[] offset : offsets) {
            for (int y = feet.getY() + 2; y >= feet.getY() - 4; y--) {
                BlockPos base = new BlockPos(t.getX() + offset[0], y, t.getZ() + offset[1]);
                if (!PathFinder.floor(mc.level, base)) continue;
                int top = y;
                while (top - y < Math.min(blocks, 32) && !PathFinder.inReach(base.atY(top), t)) top++;
                if (top == y || !PathFinder.inReach(base.atY(top), t)) continue;

                candidates.add(new ClimbCandidate(base, top));
            }
        }
        candidates.sort(Comparator.comparingDouble((ClimbCandidate c) -> c.base().distSqr(feet)));
        List<ClimbCandidate> safeCandidates = new ArrayList<>();
        for (ClimbCandidate candidate : candidates) {
            boolean free = true;
            for (int cy = candidate.base().getY(); cy <= candidate.top() + 1 && free; cy++) {
                BlockPos cell = candidate.base().atY(cy);
                boolean open = PathFinder.clear(mc.level, cell)
                        || breakable != null && breakable.test(cell);
                free = open && (cy >= candidate.top() || !partOfBuild(cell, ids));
            }
            if (free) safeCandidates.add(candidate);
            if (safeCandidates.size() >= limit) break;
        }
        climbCandidates = safeCandidates;
    }

    private static void failRoutePlanning() {
        planningRoute = false;
        routeSearch = null;
        routeBreakable = null;
        skip();
    }

    private static void climb(Minecraft mc, LocalPlayer player, BlockPos feet) {
        status = "Climbing to a block";
        if (!path.isEmpty()) {
            walk(mc, player, feet);
            return;
        }
        BuildPrint.setPrinter(false);
        mc.options.keyUp.setDown(false);
        // Open the headroom before jumping.
        BlockPos placeAt = climbBase.atY(pillar.isEmpty() ? climbBase.getY() : pillar.peekLast().getY() + 1);
        for (BlockPos cell : new BlockPos[]{placeAt.above(), placeAt.above(2)}) {
            if (placeAt.getY() >= climbTop || PathFinder.clear(mc.level, cell)) continue;
            mc.options.keyJump.setDown(false);
            if (!player.onGround()) return;
            Predicate<BlockPos> breakable = clearing(mc);
            if (breakable != null && breakable.test(cell)) {
                mine(mc, player, cell);
            } else {
                climbBase = null;
                descending = !pillar.isEmpty();
                skip();
            }
            return;
        }
        if (digging) release();
        if (player.onGround() && feet.getY() >= climbTop) {
            mc.options.keyJump.setDown(false);
            climbBase = null;
            return;
        }
        if (++climbTicks > 60) {
            descending = true;
            climbBase = null;
            skip();
            return;
        }
        if (!equipClimbBlock(mc, player)) { stop("no blocks left to climb with"); return; }
        BlockPos cell = climbBase.atY(pillar.isEmpty() ? climbBase.getY() : pillar.peekLast().getY() + 1);
        BlockPos support = cell.below();
        Vec3 top = new Vec3(support.getX() + 0.5, support.getY() + 1.0, support.getZ() + 0.5);
        AimController.lookAt(player, top, 10.0f, 8.0f);
        mc.options.keyJump.setDown(true);
        if (player.getY() >= cell.getY() + 1.0 && mc.level.getBlockState(cell).isAir()
                && isAimingAt(mc, support) && mc.level.getGameTime() - lastPillarUseTick >= 4) {
            NativeInput.clickUse(mc);
            lastPillarUseTick = mc.level.getGameTime();
        }
        if (!mc.level.getBlockState(cell).isAir()) {
            pillar.addLast(cell);
            climbTicks = 0;
        }
    }

    private static boolean equipClimbBlock(Minecraft mc, LocalPlayer player) {
        List<ItemStack> items = player.getInventory().getNonEquipmentItems();
        for (int i = 0; i < items.size(); i++) {
            if (!isClimbBlock(items.get(i))) continue;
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

    /** Mines the pillar from the top, one block at a time. */
    private static void descend(Minecraft mc, LocalPlayer player) {
        mc.options.keyUp.setDown(false);
        mc.options.keyJump.setDown(false);
        BuildPrint.setPrinter(false);
        if (!player.onGround()) return;
        BlockPos top = pillar.peekLast();
        if (top == null || mc.level.getBlockState(top).isAir()) {
            pillar.pollLast();
            release();
            if (pillar.isEmpty()) {
                descending = false;
                target = null;
            }
            return;
        }
        if (top.getX() != player.getBlockX() || top.getZ() != player.getBlockZ()) {
            stop("moved off the pillar");
            return;
        }
        AimController.lookAt(player, Vec3.atCenterOf(top), 10.0f, 8.0f);
        equipTool(mc, player, mc.level.getBlockState(top));
        if (isAimingAt(mc, top)) {
            NativeInput.holdAttack(mc);
            digging = true;
        } else {
            NativeInput.releaseAttack(mc);
            digging = false;
        }
    }

    private static void skip() {
        if (target != null) skipped.add(target.pos());
        release();
        target = null;
        path = null;
        targetSearch = null;
        resetRoutePlanning();
    }

    private static void walk(Minecraft mc, LocalPlayer player, BlockPos feet) {
        BlockPos next = path.peekFirst();
        // Recheck the supporting block because the world may change while a route is planned.
        if (!PathFinder.floor(mc.level, next)) {
            replan();
            return;
        }
        // Anything in the way of this step is mined first. This also catches fallen gravel.
        for (BlockPos cell : PathFinder.passage(feet, next)) {
            if (PathFinder.clear(mc.level, cell)) continue;
            mc.options.keyUp.setDown(false);
            mc.options.keyJump.setDown(false);
            Predicate<BlockPos> breakable = clearing(mc);
            if (breakable != null && breakable.test(cell)) mine(mc, player, cell);
            else replan();
            return;
        }
        obstacle = null;
        if (digging) release();
        BuildPrint.setPrinter(CONFIG.build);
        double dx = next.getX() + 0.5 - player.getX();
        double dz = next.getZ() + 0.5 - player.getZ();
        if (dx * dx + dz * dz < 0.09 && Math.abs(next.getY() - player.getY()) < 0.8) {
            path.pollFirst();
            replans = 0;
            stuckTicks = 0;
            obstacle = null;
            return;
        }
        float wantedYaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90f;
        AimController.lookYaw(player, wantedYaw, 12.0f);
        mc.options.keyUp.setDown(true);
        mc.options.keyJump.setDown(player.isInWater() || next.getY() > player.getY() + 0.6);
        stuckTicks = player.position().distanceToSqr(lastPos) < 0.001 ? stuckTicks + 1 : 0;
        lastPos = player.position();
        if (stuckTicks > 40) {
            stuckTicks = 0;
            replan();
        }
    }

    /** Looks for another route a few times before giving the block up. */
    private static void replan() {
        release();
        if (++replans > 3) {
            skip();
            if (climbBase != null) {
                climbBase = null;
                descending = !pillar.isEmpty();
            }
            return;
        }
        path = null;
        climbBase = null;
        obstacle = null;
        obstacleTicks = 0;
        resetRoutePlanning();
    }

    /** Which blocks may be mined to make a way, or null if that is switched off. */
    private static Predicate<BlockPos> clearing(Minecraft mc) {
        if (!CONFIG.clearPath || !CONFIG.breaking) return null;
        // A search asks about the same cells many times, so remember the answers.
        Map<BlockPos, Boolean> known = new HashMap<>();
        List<Integer> ids = BuildPrint.ids();
        return p -> known.computeIfAbsent(p, q -> mayClear(mc, q, ids));
    }

    /**
     * Never containers, anything next to water or lava, or a block the build wants that is
     * not wrong. Also not blocks that would need a tool we do not have.
     */
    private static boolean mayClear(Minecraft mc, BlockPos pos, List<Integer> ids) {
        if (pillar.contains(pos) || !safeToDig(mc, pos)) return false;
        for (int id : ids) {
            String want = BuildPrint.expected(id, pos.getX(), pos.getY(), pos.getZ());
            if (want == null || want.split("\\[", 2)[0].endsWith("air")) continue;
            if (!"WRONG_BLOCK".equals(BuildPrint.status(id, pos.getX(), pos.getY(), pos.getZ()))) return false;
        }
        BlockState state = mc.level.getBlockState(pos);
        return !state.requiresCorrectToolForDrops() || mc.player.getInventory().getNonEquipmentItems().stream()
                .anyMatch(s -> usable(s) && s.isCorrectToolForDrops(state));
    }

    private static void mine(Minecraft mc, LocalPlayer player, BlockPos pos) {
        status = "Clearing a way";
        if (!pos.equals(obstacle)) {
            release();
            obstacle = pos;
            obstacleTicks = 0;
        }
        if (++obstacleTicks > 600) { replan(); return; }
        BuildPrint.setPrinter(false);
        AimController.lookAt(player, Vec3.atCenterOf(pos), 9.0f, 7.0f);
        BlockState state = mc.level.getBlockState(pos);
        if (!equipTool(mc, player, state)) { replan(); return; }
        if (isAimingAt(mc, pos)) {
            NativeInput.holdAttack(mc);
            digging = true;
        } else {
            NativeInput.releaseAttack(mc);
            digging = false;
        }
    }

    private static void work(Minecraft mc, LocalPlayer player) {
        Vec3 d = Vec3.atCenterOf(target.pos()).subtract(player.getEyePosition());
        if (d.length() > 4.5) { path = null; return; }
        AimController.lookAt(player, Vec3.atCenterOf(target.pos()), 9.0f, 7.0f);
        if (++workTicks > (target.dig() ? 1200 : 600)) { skip(); return; }

        if (!target.dig()) {
            status = "Placing block";
            // Keep BuildPrint's supported printer integration for schematic-aware placement.
            BuildPrint.setPrinter(true);
            return;
        }
        status = "Breaking block";
        BuildPrint.setPrinter(false);
        BlockState state = mc.level.getBlockState(target.pos());
        if (!equipTool(mc, player, state)) { stop("no usable tool for " + state.getBlock().getName().getString()); return; }
        if (isAimingAt(mc, target.pos())) {
            NativeInput.holdAttack(mc);
            digging = true;
        } else {
            NativeInput.releaseAttack(mc);
            digging = false;
        }
    }

    private static boolean isAimingAt(Minecraft mc, BlockPos pos) {
        return mc.hitResult instanceof BlockHitResult hit && hit.getBlockPos().equals(pos);
    }

    private static boolean usable(ItemStack s) {
        return !s.isDamageableItem() || s.getMaxDamage() - s.getDamageValue() > CONFIG.toolReserve;
    }

    private static boolean hasTool(LocalPlayer p) {
        return p.getInventory().getNonEquipmentItems().stream().anyMatch(s -> (s.is(ItemTags.PICKAXES) || s.is(ItemTags.AXES)
                        || s.is(ItemTags.SHOVELS) || s.is(ItemTags.HOES)) && usable(s));
    }

    private static boolean equipTool(Minecraft mc, LocalPlayer player, BlockState state) {
        if (player.hasInfiniteMaterials()) return true;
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

    static Item itemFor(String state) {
        if (state == null) return Items.AIR;
        int bracket = state.indexOf('[');
        String id = bracket < 0 ? state : state.substring(0, bracket);
        return BuiltInRegistries.BLOCK.getValue(Identifier.parse(id)).asItem();
    }

    private static boolean has(LocalPlayer p, Item item) {
        return p.getInventory().getNonEquipmentItems().stream().anyMatch(s -> s.is(item)) || p.getOffhandItem().is(item);
    }

    private static String property(String state, String name) {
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

    private static boolean stillNeeded(Minecraft mc, Target t) {
        if (!BuildPrint.ids().contains(t.id())) return false;
        BlockPos p = t.pos();
        String s = BuildPrint.status(t.id(), p.getX(), p.getY(), p.getZ());
        if (t.dig()) return CONFIG.breaking
                && ("EXTRA".equals(s) || "WRONG_BLOCK".equals(s) || wrongWay(mc, t.id(), p, s))
                && safeToDig(mc, p);
        return CONFIG.build && "MISSING".equals(s)
                && (mc.player.hasInfiniteMaterials()
                    || has(mc.player, itemFor(BuildPrint.expected(t.id(), p.getX(), p.getY(), p.getZ()))));
    }

}
