package dev.buildpilot;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Picks the next block the way a player tends to work: carry on beside the last block,
 * otherwise choose something close by. Fills from the bottom, clears from the top, and
 * picks at random among the sensible choices. Looks further only when nothing is close.
 */
final class Picker {
    private record Box(int id, int[] b, Layers.Range layer) {
        boolean contains(BlockPos p) {
            return p.getX() >= b[0] && p.getY() >= b[1] && p.getZ() >= b[2]
                    && p.getX() <= b[3] && p.getY() <= b[4] && p.getZ() <= b[5]
                    && (layer == null || layer.contains(p));
        }
    }

    /** How much further than the first hit to collect other choices. */
    private static final double MARGIN = 2;

    /** Every offset in the search range, sorted by distance; rebuilt only if the range changes. */
    private static int[] offsets;
    private static int offsetsWide, offsetsHigh;

    private final BlockPos center;
    private final List<Box> boxes = new ArrayList<>();
    private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
    private int index;
    private final List<Pilot.Target> choices = new ArrayList<>();
    private Pilot.Target picked;
    private boolean triedBeside;
    private double limit = Double.POSITIVE_INFINITY;

    Picker(Minecraft mc, BlockPos center, int wide, int high) {
        this.center = center.immutable();
        String dimension = mc.level.dimension().identifier().toString();
        for (int id : BuildPrint.ids()) {
            if (!dimension.equals(BuildPrint.dimension(id))) continue;
            int[] b = BuildPrint.bounds(id);
            if (b != null && b.length >= 6) boxes.add(new Box(id, b, Layers.of(id)));
        }
        if (offsets == null || offsetsWide != wide || offsetsHigh != high) {
            offsets = sortedOffsets(wide, high);
            offsetsWide = wide;
            offsetsHigh = high;
        }
    }

    /** True if any build is loaded in this dimension. */
    boolean hasBuild() { return !boxes.isEmpty(); }

    Pilot.Target result() { return picked; }

    /** Looks for a short slice of this tick. True when a block is picked or none is left. */
    boolean advance(Minecraft mc, BlockPos last, long budgetNanos) {
        if (boxes.isEmpty()) return true;
        if (!triedBeside) {
            triedBeside = true;
            if (last != null) beside(mc, last);
            if (!choices.isEmpty()) {
                picked = choose(last);
                return true;
            }
        }
        long deadline = System.nanoTime() + budgetNanos;
        while (index < offsets.length) {
            if ((index & 63) == 0 && System.nanoTime() >= deadline) return false;
            int o = offsets[index++];
            int dx = (o & 255) - 128, dy = (o >> 8 & 255) - 128, dz = (o >> 16 & 255) - 128;
            double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (distance > limit) break;
            cursor.set(center.getX() + dx, center.getY() + dy, center.getZ() + dz);
            if (consider(mc, cursor)) limit = Math.min(limit, distance + MARGIN);
        }
        picked = choose(last == null ? center : last);
        return true;
    }

    /** The blocks touching the last one, as far as they are still within reach. */
    private void beside(Minecraft mc, BlockPos last) {
        for (BlockPos p : BlockPos.betweenClosed(last.offset(-1, -1, -1), last.offset(1, 1, 1))) {
            if (p.distSqr(center) <= Faces.REACH * Faces.REACH) consider(mc, p);
        }
    }

    private boolean consider(Minecraft mc, BlockPos p) {
        for (Box box : boxes) {
            if (!box.contains(p)) continue;
            Pilot.Target t = Pilot.evaluate(mc, box.id(), p);
            if (t == null) continue;
            choices.add(t);
            return true;
        }
        return false;
    }

    /** 0: fix a wrong block, 1: fill a gap, 2: clear an extra block. */
    private static int kind(Pilot.Target t) {
        if (!t.dig()) return 1;
        BlockPos p = t.pos();
        return "EXTRA".equals(BuildPrint.status(t.id(), p.getX(), p.getY(), p.getZ())) ? 2 : 0;
    }

    private Pilot.Target choose(BlockPos from) {
        if (choices.isEmpty()) return null;
        int[] kinds = new int[choices.size()];
        int kind = 2;
        for (int i = 0; i < kinds.length; i++) {
            kinds[i] = kind(choices.get(i));
            kind = Math.min(kind, kinds[i]);
        }
        // Fill the lowest gap first; clear the highest extra first.
        int level = kind == 2 ? Integer.MIN_VALUE : Integer.MAX_VALUE;
        for (int i = 0; i < kinds.length; i++) {
            if (kinds[i] != kind) continue;
            int y = choices.get(i).pos().getY();
            level = kind == 2 ? Math.max(level, y) : Math.min(level, y);
        }
        List<Pilot.Target> best = new ArrayList<>();
        for (int i = 0; i < kinds.length; i++) {
            Pilot.Target t = choices.get(i);
            if (kinds[i] == kind && (kind == 0 || t.pos().getY() == level)) best.add(t);
        }
        best.sort(java.util.Comparator.comparingDouble(t -> t.pos().distSqr(from)));
        if (!Pilot.CONFIG.natural) return best.get(0);
        // Usually the closest, sometimes the second or third.
        double roll = ThreadLocalRandom.current().nextDouble();
        int rank = roll < 0.6 ? 0 : roll < 0.85 ? 1 : 2;
        return best.get(Math.min(rank, best.size() - 1));
    }

    /** A counting sort by whole distance, then exact order inside each ring. */
    private static int[] sortedOffsets(int wide, int high) {
        List<List<Integer>> rings = new ArrayList<>();
        for (int dy = -high; dy <= high; dy++) {
            for (int dx = -wide; dx <= wide; dx++) {
                for (int dz = -wide; dz <= wide; dz++) {
                    int ring = (int) Math.sqrt(dx * dx + dy * dy + dz * dz);
                    while (rings.size() <= ring) rings.add(new ArrayList<>());
                    rings.get(ring).add(dx + 128 | dy + 128 << 8 | dz + 128 << 16);
                }
            }
        }
        int[] out = new int[(2 * wide + 1) * (2 * wide + 1) * (2 * high + 1)];
        int n = 0;
        for (List<Integer> ring : rings) {
            ring.sort(java.util.Comparator.comparingInt(Picker::squared));
            for (int o : ring) out[n++] = o;
        }
        return out;
    }

    private static int squared(int o) {
        int dx = (o & 255) - 128, dy = (o >> 8 & 255) - 128, dz = (o >> 16 & 255) - 128;
        return dx * dx + dy * dy + dz * dz;
    }
}
