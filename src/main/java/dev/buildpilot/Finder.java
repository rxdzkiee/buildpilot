package dev.buildpilot;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import java.util.ArrayList;
import java.util.List;

/**
 * Looks for the next block to work on, nearest first, and stops as soon as it has one.
 * There is no separate scan of the build and nothing is stored between searches.
 */
final class Finder {
    private record Box(int id, int[] b, Layers.Range layer) {
        boolean contains(BlockPos p) {
            return p.getX() >= b[0] && p.getY() >= b[1] && p.getZ() >= b[2]
                    && p.getX() <= b[3] && p.getY() <= b[4] && p.getZ() <= b[5]
                    && (layer == null || layer.contains(p));
        }
    }

    /** How much further than the first hit to look for a better block. */
    private static final double MARGIN = 3;

    /** Every offset in the search range, sorted by distance; rebuilt only if the range changes. */
    private static int[] offsets;
    private static int offsetsWide, offsetsHigh;

    private final BlockPos center;
    private final List<Box> boxes = new ArrayList<>();
    private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
    private int index;
    private Pilot.Target best;
    private double bestScore = Double.POSITIVE_INFINITY;
    private double limit = Double.POSITIVE_INFINITY;

    Finder(Minecraft mc, BlockPos center, int wide, int high) {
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

    Pilot.Target result() { return best; }

    /** Searches for a short slice of this tick. True when the search is over. */
    boolean advance(Minecraft mc, BlockPos last, long budgetNanos) {
        if (boxes.isEmpty()) return true;
        long deadline = System.nanoTime() + budgetNanos;
        while (index < offsets.length) {
            if ((index & 63) == 0 && System.nanoTime() >= deadline) return false;
            int o = offsets[index++];
            int dx = (o & 255) - 128, dy = (o >> 8 & 255) - 128, dz = (o >> 16 & 255) - 128;
            double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (distance > limit) return true;
            cursor.set(center.getX() + dx, center.getY() + dy, center.getZ() + dz);
            for (Box box : boxes) {
                if (!box.contains(cursor)) continue;
                Pilot.Target t = Pilot.evaluate(mc, box.id(), cursor);
                if (t == null) continue;
                double score = score(t, distance, dy, last);
                if (score < bestScore) {
                    best = t;
                    bestScore = score;
                }
                limit = Math.min(limit, distance + MARGIN);
            }
        }
        return true;
    }

    /** Fix wrong blocks first, then fill gaps from the bottom, and clear extras last. */
    private static double score(Pilot.Target t, double distance, int dy, BlockPos last) {
        BlockPos p = t.pos();
        double priority = !t.dig() ? 5
                : "EXTRA".equals(BuildPrint.status(t.id(), p.getX(), p.getY(), p.getZ())) ? 13 : 0;
        double score = priority + distance;
        if (last != null) score += Math.sqrt(p.distSqr(last)) * 0.4;
        if (!t.dig()) score += Math.max(0, dy) * 1.25;
        return score;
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
            ring.sort(java.util.Comparator.comparingInt(Finder::squared));
            for (int o : ring) out[n++] = o;
        }
        return out;
    }

    private static int squared(int o) {
        int dx = (o & 255) - 128, dy = (o >> 8 & 255) - 128, dz = (o >> 16 & 255) - 128;
        return dx * dx + dy * dy + dz * dz;
    }
}
