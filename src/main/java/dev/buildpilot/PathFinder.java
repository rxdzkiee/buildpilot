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

/** Small A* search: walk, step up one block, drop up to two. */
final class PathFinder {
    private record Node(BlockPos pos, Node parent, int cost, double score) {}

    static boolean inReach(BlockPos feet, BlockPos target) {
        return new Vec3(feet.getX() + 0.5, feet.getY() + 1.62, feet.getZ() + 0.5)
                .distanceTo(Vec3.atCenterOf(target)) <= 4.0;
    }

    private static boolean clear(Level level, BlockPos p) {
        BlockState s = level.getBlockState(p);
        if (!s.getFluidState().isEmpty() || s.is(Blocks.FIRE) || s.is(Blocks.COBWEB) || s.is(Blocks.POWDER_SNOW)) return false;
        VoxelShape shape = s.getCollisionShape(level, p);
        return shape.isEmpty() || shape.max(Direction.Axis.Y) <= 0.2;
    }

    private static boolean standable(Level level, BlockPos p) {
        BlockState floor = level.getBlockState(p.below());
        if (floor.is(Blocks.MAGMA_BLOCK) || floor.is(Blocks.CAMPFIRE) || floor.getFluidState().is(FluidTags.LAVA)) return false;
        VoxelShape shape = floor.getCollisionShape(level, p.below());
        return !shape.isEmpty() && shape.max(Direction.Axis.Y) <= 1.0 && clear(level, p) && clear(level, p.above());
    }

    /** Returns the steps to a spot within reach of the target, or null if there is none. */
    static Deque<BlockPos> find(Level level, BlockPos start, BlockPos target) {
        PriorityQueue<Node> open = new PriorityQueue<>(Comparator.comparingDouble(Node::score));
        Set<BlockPos> seen = new HashSet<>();
        open.add(new Node(start, null, 0, 0));
        seen.add(start);
        int visited = 0;
        while (!open.isEmpty() && visited++ < 5000) {
            Node n = open.poll();
            BlockPos p = n.pos();
            if (inReach(p, target) && !p.equals(target) && !p.above().equals(target) && !p.below().equals(target)) {
                Deque<BlockPos> path = new ArrayDeque<>();
                for (Node c = n; c.parent() != null; c = c.parent()) path.addFirst(c.pos());
                return path;
            }
            for (Direction d : Direction.Plane.HORIZONTAL) {
                BlockPos side = p.relative(d);
                for (int dy = 1; dy >= -2; dy--) {
                    BlockPos next = side.above(dy);
                    if (!standable(level, next)) continue;
                    if (dy == 1 && !clear(level, p.above(2))) continue;
                    if (dy < 0 && (!clear(level, side) || !clear(level, side.above()))) continue;
                    if (seen.add(next)) {
                        double score = n.cost() + 1 + Math.sqrt(next.distSqr(target));
                        open.add(new Node(next, n, n.cost() + 1, score));
                    }
                }
            }
        }
        return null;
    }
}
