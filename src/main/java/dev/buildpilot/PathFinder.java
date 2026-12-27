package dev.buildpilot;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import java.util.*;
import java.util.function.Predicate;

/** A* search: walk, step, drop, and pillar, bridge or stair up with temporary blocks. */
final class PathFinder {
    enum Move { WALK, PILLAR, BRIDGE, STAIR }

    /** One move. For all but WALK, a temporary block goes at place, clicked onto face of support. */
    record Step(BlockPos from, BlockPos to, Move move, BlockPos place, BlockPos support, Direction face) {}

    private record Node(BlockPos pos, Node parent, Step step, int cost, int placed, double score) {}

    /** A placed block costs as much as this many steps, so walking is preferred. */
    private static final int PLACE_COST = 3;
    private static final int MAX_VISITED = 8000;

    /**
     * Incremental A*: a bounded number of nodes are expanded each client tick. The previous
     * synchronous implementation could evaluate thousands of world positions in one tick.
     */
    static final class Search {
        private final Level level;
        private final BlockPos start;
        private final BlockPos target;
        private final Predicate<BlockPos> goal;
        private final int blocks;
        private final Predicate<BlockPos> keepFree;
        private final boolean reversible;
        private final PriorityQueue<Node> open = new PriorityQueue<>(Comparator.comparingDouble(Node::score));
        private final Map<BlockPos, Integer> best = new HashMap<>();
        private int visited;
        private boolean done;
        private Deque<Step> result;

        private Search(Level level, BlockPos start, BlockPos target, Predicate<BlockPos> goal,
                       int blocks, Predicate<BlockPos> keepFree, boolean reversible) {
            this.level = level;
            this.start = start.immutable();
            this.target = target;
            this.goal = goal;
            this.blocks = blocks;
            this.keepFree = keepFree;
            this.reversible = reversible;
            open.add(new Node(start, null, null, 0, 0, 0));
            best.put(start, 0);
        }

        boolean startedAt(BlockPos pos) { return start.equals(pos); }

        /** Returns true when complete; a null result means no route was found. */
        boolean advance(int nodeBudget) {
            if (done) return true;
            int expanded = 0;
            while (!open.isEmpty() && expanded < nodeBudget && visited < MAX_VISITED) {
                Node n = open.poll();
                visited++;
                expanded++;
                BlockPos p = n.pos();
                if (n.cost() > best.get(p)) continue;
                if (goal.test(p)) {
                    Deque<Step> path = new ArrayDeque<>();
                    for (Node c = n; c.parent() != null; c = c.parent()) path.addFirst(c.step());
                    result = path;
                    done = true;
                    return true;
                }
                boolean canPlace = n.placed() < blocks && level.getFluidState(p).isEmpty();

                // Straight up: jump and put a block where the feet were.
                if (canPlace && free(level, n, p, keepFree) && clear(level, p.above()) && clear(level, p.above(2))) {
                    add(open, best, n, new Step(p, p.above(), Move.PILLAR, p, p.below(), Direction.UP), target);
                }
                for (Direction d : Direction.Plane.HORIZONTAL) {
                    BlockPos side = p.relative(d);
                    for (int dy = 1; dy >= -2; dy--) {
                        BlockPos next = side.above(dy);
                        if (dy == -2 && (reversible || n.placed() > 0)) continue;
                        if (!standable(level, next) || occupied(n, next) || occupied(n, next.above())) continue;
                        if (dy == 1 && !clear(level, p.above(2))) continue;
                        if (dy < 0 && (!clear(level, side) || !clear(level, side.above()))) continue;
                        add(open, best, n, new Step(p, next, Move.WALK, null, null, null), target);
                    }
                    if (!canPlace) continue;
                    // Bridge: extend the floor by clicking the side of the block underfoot.
                    if (free(level, n, side.below(), keepFree) && clear(level, side) && clear(level, side.above())) {
                        add(open, best, n, new Step(p, side, Move.BRIDGE, side.below(), p.below(), d), target);
                    }
                    // Stair: put a block in front and jump onto it.
                    if (free(level, n, side, keepFree) && floor(level, side.below()) && clear(level, side.above())
                            && clear(level, side.above(2)) && clear(level, p.above(2))) {
                        add(open, best, n, new Step(p, side.above(), Move.STAIR, side, side.below(), Direction.UP), target);
                    }
                }
            }
            if (open.isEmpty() || visited >= MAX_VISITED) done = true;
            return done;
        }

        Deque<Step> result() {
            return result == null ? null : new ArrayDeque<>(result);
        }
    }

    static Search search(Level level, BlockPos start, BlockPos target, Predicate<BlockPos> goal,
                         int blocks, Predicate<BlockPos> keepFree, boolean reversible) {
        return new Search(level, start, target, goal, blocks, keepFree, reversible);
    }

    /** Retained for callers that need a synchronous search; BuildPilot uses Search.advance instead. */
    static Deque<Step> find(Level level, BlockPos start, BlockPos target, Predicate<BlockPos> goal,
                            int blocks, Predicate<BlockPos> keepFree, boolean reversible) {
        Search search = search(level, start, target, goal, blocks, keepFree, reversible);
        while (!search.advance(512)) { /* synchronous compatibility path */ }
        return search.result();
    }

    static boolean inReach(BlockPos feet, BlockPos target) {
        return new Vec3(feet.getX() + 0.5, feet.getY() + 1.62, feet.getZ() + 0.5)
                .distanceTo(Vec3.atCenterOf(target)) <= 4.0;
    }

    static boolean clear(Level level, BlockPos p) {
        BlockState s = level.getBlockState(p);
        if (Pilot.CONFIG.doors && Doors.openable(s)) return true;
        if (!s.getFluidState().isEmpty() || s.is(Blocks.FIRE) || s.is(Blocks.COBWEB) || s.is(Blocks.POWDER_SNOW)) return false;
        VoxelShape shape = s.getCollisionShape(level, p);
        return shape.isEmpty() || shape.max(Direction.Axis.Y) <= 0.2;
    }

    private static boolean floor(Level level, BlockPos p) {
        BlockState s = level.getBlockState(p);
        if (s.is(Blocks.MAGMA_BLOCK) || s.is(Blocks.CAMPFIRE) || s.getFluidState().is(FluidTags.LAVA)) return false;
        if (Doors.openable(s)) return false;
        VoxelShape shape = s.getCollisionShape(level, p);
        return !shape.isEmpty() && shape.max(Direction.Axis.Y) <= 1.0;
    }

    static boolean standable(Level level, BlockPos p) {
        return floor(level, p.below()) && clear(level, p) && clear(level, p.above()) || swimSpot(level, p);
    }

    /** Water with air above, so the head stays out. */
    private static boolean swimSpot(Level level, BlockPos p) {
        return Pilot.CONFIG.swim && level.getFluidState(p).is(FluidTags.WATER)
                && level.getBlockState(p).getCollisionShape(level, p).isEmpty() && clear(level, p.above())
                && !level.getBlockState(p.below()).is(Blocks.MAGMA_BLOCK);
    }

    private static void add(PriorityQueue<Node> open, Map<BlockPos, Integer> best, Node n, Step step, BlockPos target) {
        int placing = step.move() == Move.WALK ? 0 : 1;
        int cost = n.cost() + 1 + placing * PLACE_COST;
        if (cost >= best.getOrDefault(step.to(), Integer.MAX_VALUE)) return;
        best.put(step.to(), cost);
        open.add(new Node(step.to(), n, step, cost, n.placed() + placing,
                cost + estimate(step.to(), target)));
    }

    /**
     * Counts the climb that temporary blocks will have to cover, so the search heads upwards
     * instead of using up its limit walking around below a high target.
     */
    private static double estimate(BlockPos from, BlockPos target) {
        double flat = Math.hypot(target.getX() - from.getX(), target.getZ() - from.getZ());
        int climb = Math.max(0, target.getY() - from.getY() - 3);
        return flat + climb * (1 + PLACE_COST);
    }

    private static boolean free(Level level, Node n, BlockPos p, Predicate<BlockPos> keepFree) {
        BlockState s = level.getBlockState(p);
        return s.canBeReplaced() && s.getFluidState().isEmpty() && !occupied(n, p) && !keepFree.test(p);
    }

    /** True if an earlier move on this route puts a block there. */
    private static boolean occupied(Node n, BlockPos p) {
        for (Node c = n; c.parent() != null; c = c.parent()) {
            if (p.equals(c.step().place())) return true;
        }
        return false;
    }
}
