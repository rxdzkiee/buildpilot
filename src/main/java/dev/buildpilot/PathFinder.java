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

/** Incremental A* path search for walking, stepping, dropping, and optionally clearing obstacles. */
final class PathFinder {
    private static final int MINE_COST = 4;
    private static final long SEARCH_BUDGET_NANOS = 1_500_000L;

    private record Node(BlockPos pos, Node parent, int cost, double score) {}

    /**
     * A search is advanced in small batches by the client tick. This avoids doing thousands of
     * block lookups in one frame on low-end systems.
     */
    static final class Search {
        private final Level level;
        private final BlockPos target;
        private final Predicate<BlockPos> goal;
        private final Predicate<BlockPos> breakable;
        private final int visitLimit;
        private final PriorityQueue<Node> open = new PriorityQueue<>(
                Comparator.comparingDouble(Node::score).thenComparingInt(Node::cost));
        private final Map<BlockPos, Integer> best = new HashMap<>();
        private final Map<BlockPos, Boolean> floorCache = new HashMap<>();
        private final Map<BlockPos, Boolean> clearCache = new HashMap<>();
        private int visited;
        private boolean finished;
        private Deque<BlockPos> result;

        private Search(Level level, BlockPos start, BlockPos target, Predicate<BlockPos> goal,
                       Predicate<BlockPos> breakable) {
            this.level = level;
            this.target = target;
            this.goal = goal;
            this.breakable = breakable;
            this.visitLimit = breakable == null ? 5000 : 8000;
            open.add(new Node(start, null, 0, 0));
            best.put(start, 0);
        }

        /** Returns true when the search has completed; otherwise more work remains next tick. */
        boolean advance(int nodeBudget) {
            if (finished) return true;
            int processed = 0;
            long started = System.nanoTime();
            while (!open.isEmpty() && processed < nodeBudget && visited < visitLimit
                    && System.nanoTime() - started < SEARCH_BUDGET_NANOS) {
                Node node = open.poll();
                processed++;
                Integer known = best.get(node.pos());
                if (known == null || node.cost() > known) continue;

                visited++;
                BlockPos pos = node.pos();
                if (goal.test(pos)) {
                    result = buildPath(node);
                    finished = true;
                    return true;
                }

                for (Direction direction : Direction.Plane.HORIZONTAL) {
                    BlockPos side = pos.relative(direction);
                    for (int dy = 1; dy >= -2; dy--) {
                        BlockPos next = side.above(dy);
                        if (!floorCache.computeIfAbsent(next, p -> PathFinder.floor(level, p))) continue;

                        int passageCost = passageCost(pos, next);
                        if (passageCost < 0) continue;
                        int nextCost = node.cost() + 1 + passageCost;
                        if (nextCost >= best.getOrDefault(next, Integer.MAX_VALUE)) continue;

                        best.put(next, nextCost);
                        double score = nextCost + Math.sqrt(next.distSqr(target));
                        open.add(new Node(next, node, nextCost, score));
                    }
                }
            }

            if (open.isEmpty() || visited >= visitLimit) finished = true;
            return finished;
        }

        boolean isFinished() { return finished; }
        Deque<BlockPos> result() { return result == null ? null : new ArrayDeque<>(result); }

        private int passageCost(BlockPos from, BlockPos to) {
            int cost = 0;
            if (to.getY() > from.getY()) {
                int cellCost = cellCost(from.above(2));
                if (cellCost < 0) return -1;
                cost += cellCost;
            }
            for (int y = from.getY() + 1; y > to.getY() + 1; y--) {
                int cellCost = cellCost(new BlockPos(to.getX(), y, to.getZ()));
                if (cellCost < 0) return -1;
                cost += cellCost;
            }
            int headCost = cellCost(to.above());
            if (headCost < 0) return -1;
            cost += headCost;
            int feetCost = cellCost(to);
            if (feetCost < 0) return -1;
            return cost + feetCost;
        }

        private int cellCost(BlockPos pos) {
            boolean clear = clearCache.computeIfAbsent(pos, p -> PathFinder.clear(level, p));
            if (clear) return 0;
            return breakable != null && breakable.test(pos) ? MINE_COST : -1;
        }

        private static Deque<BlockPos> buildPath(Node node) {
            Deque<BlockPos> path = new ArrayDeque<>();
            for (Node current = node; current.parent() != null; current = current.parent()) {
                path.addFirst(current.pos());
            }
            return path;
        }
    }

    static Search search(Level level, BlockPos start, BlockPos target, Predicate<BlockPos> breakable) {
        return search(level, start, target,
                p -> inReach(p, target) && !p.equals(target)
                        && !p.above().equals(target) && !p.below().equals(target), breakable);
    }

    static Search search(Level level, BlockPos start, BlockPos target, Predicate<BlockPos> goal,
                         Predicate<BlockPos> breakable) {
        return new Search(level, start, target, goal, breakable);
    }

    static boolean inReach(BlockPos feet, BlockPos target) {
        return new Vec3(feet.getX() + 0.5, feet.getY() + 1.62, feet.getZ() + 0.5)
                .distanceTo(Vec3.atCenterOf(target)) <= 4.0;
    }

    static boolean clear(Level level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        if (!state.getFluidState().isEmpty() || state.is(Blocks.FIRE)
                || state.is(Blocks.COBWEB) || state.is(Blocks.POWDER_SNOW)) return false;
        VoxelShape shape = state.getCollisionShape(level, pos);
        return shape.isEmpty() || shape.max(Direction.Axis.Y) <= 0.2;
    }

    /** True when a cell has a safe supporting block underneath it. */
    static boolean floor(Level level, BlockPos pos) {
        BlockPos below = pos.below();
        BlockState floor = level.getBlockState(below);
        if (floor.is(Blocks.MAGMA_BLOCK) || floor.is(Blocks.CAMPFIRE)
                || floor.getFluidState().is(FluidTags.LAVA)) return false;
        VoxelShape shape = floor.getCollisionShape(level, below);
        return !shape.isEmpty() && shape.max(Direction.Axis.Y) <= 1.0;
    }

    static boolean standable(Level level, BlockPos pos) {
        return floor(level, pos) && clear(level, pos) && clear(level, pos.above());
    }

    /** The cells a player passes through while moving between adjacent route nodes. */
    static List<BlockPos> passage(BlockPos from, BlockPos to) {
        List<BlockPos> cells = new ArrayList<>(4);
        if (to.getY() > from.getY()) cells.add(from.above(2));
        for (int y = from.getY() + 1; y > to.getY() + 1; y--) {
            cells.add(new BlockPos(to.getX(), y, to.getZ()));
        }
        cells.add(to.above());
        cells.add(to);
        return cells;
    }

}
