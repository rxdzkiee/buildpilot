package dev.buildpilot;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import java.util.Set;

/** Finds which block face to look at, and checks what the crosshair is really on. */
final class Faces {
    record Spot(BlockPos block, Direction face, Vec3 point) {}

    static final double REACH = 4.5;

    /** Blocks whose direction depends on more than the clicked face; these are left to the printer. */
    private static final Set<String> COMPLEX = Set.of("facing", "face", "rotation", "half", "hinge", "part",
            "attachment", "hanging", "orientation", "shape", "vertical_direction", "layers", "candles",
            "pickles", "eggs", "flower_amount", "segment_amount");

    static boolean byHand(String want) {
        if (want == null) return false;
        if ("double".equals(Pilot.property(want, "type"))) return false;
        return COMPLEX.stream().noneMatch(name -> Pilot.property(want, name) != null);
    }

    /** The game's own crosshair target: exactly what a mouse click would act on. */
    static BlockHitResult crosshair(LocalPlayer player) {
        if (Minecraft.getInstance().hitResult instanceof BlockHitResult hit) return hit;
        Vec3 eye = player.getEyePosition();
        return BlockHitResult.miss(eye, Direction.UP, BlockPos.containing(eye));
    }

    private static BlockHitResult clip(Level level, LocalPlayer player, Vec3 from, Vec3 to) {
        return level.clip(new ClipContext(from, to, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
    }

    /** A visible face selected by the smallest required camera adjustment. */
    static Spot toBreak(Level level, LocalPlayer player, Vec3 eye, BlockPos pos) {
        Spot best = null;
        double bestScore = Double.POSITIVE_INFINITY;
        for (Direction face : Direction.values()) {
            Spot candidate = visible(level, player, eye, pos, face, 0);
            if (candidate == null) continue;

            double score = aimCost(player, eye, candidate.point());
            if (score < bestScore) {
                best = candidate;
                bestScore = score;
            }
        }
        return best;
    }

    /** A visible face of a neighbouring block which, when clicked, puts the wanted block at pos. */
    static Spot toPlace(Level level, LocalPlayer player, Vec3 eye, BlockPos pos, String want) {
        String axis = Pilot.property(want, "axis");
        String type = Pilot.property(want, "type");
        String id = want.split("\\[", 2)[0];
        Spot best = null;
        double bestScore = Double.POSITIVE_INFINITY;
        for (Direction side : Direction.values()) {
            BlockPos support = pos.relative(side);
            BlockState state = level.getBlockState(support);
            if (state.canBeReplaced()) continue;
            Direction face = side.getOpposite();
            if (axis != null && !face.getAxis().getName().equals(axis)) continue;
            // A bottom slab goes on a floor or low on a wall; a top slab under a ceiling or high on a wall.
            double lift = 0;
            if ("bottom".equals(type)) {
                if (face == Direction.DOWN) continue;
                if (face != Direction.UP) lift = -0.25;
            } else if ("top".equals(type)) {
                if (face == Direction.UP) continue;
                if (face != Direction.DOWN) lift = 0.25;
            }
            // Clicking the top or bottom of the same slab would make a double slab instead.
            if (type != null && face.getAxis() == Direction.Axis.Y && id.equals(
                    BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString())) continue;
            // A standing torch clicked onto a wall would turn into a wall torch.
            if (id.endsWith("torch") && face != Direction.UP) continue;
            Spot candidate = visible(level, player, eye, support, face, lift);
            if (candidate == null) continue;

            double score = aimCost(player, eye, candidate.point());
            if (score < bestScore) {
                best = candidate;
                bestScore = score;
            }
        }
        return best;
    }

    /** Prefer a visible face already near the current view, avoiding arbitrary side changes. */
    private static double aimCost(LocalPlayer player, Vec3 eye, Vec3 point) {
        Vec3 delta = point.subtract(eye);
        double horizontal = Math.hypot(delta.x, delta.z);
        float yaw = horizontal < 0.001
                ? player.getYRot()
                : (float) Math.toDegrees(Math.atan2(delta.z, delta.x)) - 90.0f;
        float pitch = (float) -Math.toDegrees(Math.atan2(delta.y, horizontal));
        double yawChange = Math.abs(Mth.wrapDegrees(yaw - player.getYRot()));
        double pitchChange = Math.abs(pitch - player.getXRot());
        return yawChange * 1.25 + pitchChange + eye.distanceTo(point) * 0.05;
    }

    /** True if a click on this hit would give the wanted slab half. */
    static boolean rightHalf(BlockHitResult hit, String want) {
        String type = Pilot.property(want, "type");
        if (type == null || hit.getDirection().getAxis() == Direction.Axis.Y) return true;
        boolean upper = hit.getLocation().y - hit.getBlockPos().getY() > 0.5;
        return upper ? "top".equals(type) : "bottom".equals(type);
    }

    static boolean on(BlockHitResult hit, Spot spot) {
        return hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(spot.block())
                && hit.getDirection() == spot.face();
    }

    /** Sneak when clicking the support would otherwise open or use it. */
    static boolean needsSneak(Level level, BlockPos support) {
        BlockState s = level.getBlockState(support);
        return s.hasBlockEntity() || s.getMenuProvider(level, support) != null
                || !s.isCollisionShapeFullBlock(level, support);
    }

    private static Spot visible(Level level, LocalPlayer player, Vec3 eye, BlockPos pos, Direction face, double lift) {
        VoxelShape shape = level.getBlockState(pos).getShape(level, pos);
        if (shape.isEmpty()) return null;
        AABB box = shape.bounds().move(pos);
        Vec3 c = box.getCenter();
        double x = c.x, y = c.y, z = c.z;
        switch (face.getAxis()) {
            case X -> {
                x = face.getStepX() > 0 ? box.maxX : box.minX;
                y += lift != 0 ? lift * box.getYsize() : 0;
            }
            case Y -> {
                y = face.getStepY() > 0 ? box.maxY : box.minY;
            }
            case Z -> {
                z = face.getStepZ() > 0 ? box.maxZ : box.minZ;
                y += lift != 0 ? lift * box.getYsize() : 0;
            }
        }
        Vec3 point = new Vec3(x, y, z);
        Vec3 ray = point.subtract(eye);
        if (ray.length() > REACH) return null;
        BlockHitResult hit = clip(level, player, eye, point.add(ray.normalize().scale(0.05)));
        Spot spot = new Spot(pos, face, point);
        return on(hit, spot) ? spot : null;
    }
}
