package dev.buildpilot;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Opens wooden doors and fence gates that are in the way. */
final class Doors {
    private static int clickedAt;

    static boolean openable(BlockState s) {
        return s.is(BlockTags.WOODEN_DOORS) || s.is(BlockTags.FENCE_GATES);
    }

    /** True if the way to the next cell is free; otherwise works on opening what blocks it. */
    static boolean pass(Minecraft mc, LocalPlayer player, BlockPos to) {
        if (!Pilot.CONFIG.doors) return true;
        BlockPos here = BlockPos.containing(player.getX(), player.getY() + 0.2, player.getZ());
        Vec3 from = new Vec3(player.getX(), to.getY() + 0.5, player.getZ());
        Vec3 end = new Vec3(to.getX() + 0.5, to.getY() + 0.5, to.getZ() + 0.5);
        for (BlockPos cell : new BlockPos[]{here, to, here.above(), to.above()}) {
            BlockState state = mc.level.getBlockState(cell);
            if (!openable(state)) continue;
            VoxelShape shape = state.getCollisionShape(mc.level, cell);
            double lift = cell.getY() - to.getY();
            if (shape.isEmpty() || shape.clip(from.add(0, lift, 0), end.add(0, lift, 0), cell) == null) continue;
            mc.options.keyShift.setDown(false);
            Head.lookAt(player, shape.bounds().move(cell).getCenter());
            var hit = Faces.crosshair(player);
            if (hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(cell)
                    && Math.abs(player.tickCount - clickedAt) > 10) {
                Input.tap(mc.options.keyUse);
                clickedAt = player.tickCount;
            }
            return false;
        }
        return true;
    }
}
