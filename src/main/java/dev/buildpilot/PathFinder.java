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
    private static final int PLACE_COST = 6;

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

    /**
     * Returns the moves to the first spot that satisfies the goal, or null.
     * blocks is how many temporary blocks may be used; reversible forbids drops that cannot be climbed back.
     */
    static Deque<Step> find(Level level, BlockPos start, BlockPos target, Predicate<BlockPos> goal,
                            int blocks, Predicate<BlockPos> keepFree, boolean reversible) {
        PriorityQueue<Node> open = new PriorityQueue<>(Comparator.comparingDouble(Node::score));
        Map<BlockPos, Integer> best = new HashMap<>();
        open.add(new Node(start, null, null, 0, 0, 0));
        best.put(start, 0);
        int visited = 0;
        while (!open.isEmpty() && visited++ < 8000) {
            Node n = open.poll();
            BlockPos p = n.pos();
            if (n.cost() > best.get(p)) continue;
            if (goal.test(p)) {
                Deque<Step> path = new ArrayDeque<>();
                for (Node c = n; c.parent() != null; c = c.parent()) path.addFirst(c.step());
                return path;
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
        return null;
    }

    private static void add(PriorityQueue<Node> open, Map<BlockPos, Integer> best, Node n, Step step, BlockPos target) {
        int placing = step.move() == Move.WALK ? 0 : 1;
        int cost = n.cost() + 1 + placing * PLACE_COST;
        if (cost >= best.getOrDefault(step.to(), Integer.MAX_VALUE)) return;
        best.put(step.to(), cost);
        open.add(new Node(step.to(), n, step, cost, n.placed() + placing,
                cost + Math.sqrt(step.to().distSqr(target))));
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
