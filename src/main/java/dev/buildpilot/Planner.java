package dev.buildpilot;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import java.util.*;

/**
 * Scans the schematic once, a little each tick, and keeps a queue of blocks to work on,
 * so that finishing or skipping one block does not start a new scan.
 */
final class Planner {
    private record Region(int id, int minX, int maxX, int minY, int maxY, int minZ, int maxZ) {}
    /** The priority is worked out once, to save calls into BuildPrint. */
    private record Entry(Pilot.Target target, double priority) {}
    private record Ranked(Entry entry, double score) {}

    /** Most blocks remembered from one scan; the rest are found by the next one. */
    private static final int MAX_QUEUE = 1024;
    private static final int MAX_CHECKS_PER_TICK = 64;

    private final BlockPos center;
    private final String dimension;
    private final List<Region> regions = new ArrayList<>();
    private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
    /** Worst first, so the worst is dropped when full. */
    private final PriorityQueue<Ranked> found = new PriorityQueue<>(Comparator.comparingDouble(Ranked::score).reversed());
    private final Map<BlockPos, Entry> queue = new LinkedHashMap<>();
    private long total, scanned;
    private int region, x, y, z;
    private boolean handedOut;

    Planner(Minecraft mc, BlockPos center, int wide, int high) {
        this.center = center.immutable();
        this.dimension = mc.level.dimension().identifier().toString();
        for (int id : BuildPrint.ids()) {
            if (!dimension.equals(BuildPrint.dimension(id))) continue;
            int[] b = BuildPrint.bounds(id);
            if (b == null || b.length < 6) continue;
            Region r = new Region(id,
                    Math.max(b[0], center.getX() - wide), Math.min(b[3], center.getX() + wide),
                    Math.max(b[1], center.getY() - high), Math.min(b[4], center.getY() + high),
                    Math.max(b[2], center.getZ() - wide), Math.min(b[5], center.getZ() + wide));
            Layers.Range layer = Layers.of(id);
            if (layer != null) r = clip(r, layer);
            if (r.minX() > r.maxX() || r.minY() > r.maxY() || r.minZ() > r.maxZ()) continue;
            regions.add(r);
            total += (long) (r.maxX() - r.minX() + 1) * (r.maxY() - r.minY() + 1) * (r.maxZ() - r.minZ() + 1);
        }
        rewind();
    }

    /** Scans only the shown layers. */
    private static Region clip(Region r, Layers.Range l) {
        boolean x = l.axis() == 'x', z = l.axis() == 'z', y = !x && !z;
        return new Region(r.id(),
                x ? Math.max(r.minX(), l.from()) : r.minX(), x ? Math.min(r.maxX(), l.to()) : r.maxX(),
                y ? Math.max(r.minY(), l.from()) : r.minY(), y ? Math.min(r.maxY(), l.to()) : r.maxY(),
                z ? Math.max(r.minZ(), l.from()) : r.minZ(), z ? Math.min(r.maxZ(), l.to()) : r.maxZ());
    }

    private void rewind() {
        if (region >= regions.size()) return;
        Region r = regions.get(region);
        x = r.minX();
        y = r.minY();
        z = r.minZ();
    }

    boolean empty() { return total == 0; }
    boolean scanning() { return region < regions.size(); }
    boolean hasQueued() { return !queue.isEmpty(); }
    boolean handedOut() { return handedOut; }
    long percent() { return total == 0 ? 100 : scanned * 100 / total; }

    /** Walking a few blocks keeps the queue; only a real change of place needs a new scan. */
    boolean stale(Minecraft mc, BlockPos now) {
        return !dimension.equals(mc.level.dimension().identifier().toString())
                || Math.abs(now.getX() - center.getX()) > 8 || Math.abs(now.getZ() - center.getZ()) > 8
                || Math.abs(now.getY() - center.getY()) > 4;
    }

    void scan(Minecraft mc, BlockPos now, BlockPos last, int maxCells, long budgetNanos) {
        long deadline = System.nanoTime() + budgetNanos;
        for (int n = 0; scanning() && n < maxCells && System.nanoTime() < deadline; n++) {
            Region r = regions.get(region);
            Pilot.Target t = Pilot.evaluate(mc, r.id(), cursor.set(x, y, z));
            if (t != null) {
                Entry entry = entry(t);
                found.add(new Ranked(entry, score(entry, now, last)));
                if (found.size() > MAX_QUEUE) found.poll();
            }
            advance(r);
        }
        if (!scanning()) {
            for (Ranked ranked : found) queue.put(ranked.entry().target().pos(), ranked.entry());
            found.clear();
        }
    }

    private void advance(Region r) {
        scanned++;
        if (z < r.maxZ()) z++;
        else if (y < r.maxY()) { z = r.minZ(); y++; }
        else if (x < r.maxX()) { z = r.minZ(); y = r.minY(); x++; }
        else { region++; rewind(); }
    }

    /** A finished block can make itself or its neighbours workable. */
    void refresh(Minecraft mc, int id, BlockPos pos) {
        if (id < 0) return;
        offer(mc, id, pos);
        for (Direction d : Direction.values()) offer(mc, id, pos.relative(d));
    }

    private void offer(Minecraft mc, int id, BlockPos pos) {
        Pilot.Target t = Pilot.evaluate(mc, id, pos);
        if (t != null) queue.put(t.pos(), entry(t));
    }

    /** The best queued block that still needs work, or null if none was confirmed this tick. */
    Pilot.Target next(Minecraft mc, BlockPos now, BlockPos last) {
        List<Integer> ids = BuildPrint.ids();
        for (int n = 0; n < MAX_CHECKS_PER_TICK && !queue.isEmpty(); n++) {
            Pilot.Target best = null;
            double bestScore = Double.POSITIVE_INFINITY;
            for (Entry entry : queue.values()) {
                double s = score(entry, now, last);
                if (s < bestScore) { best = entry.target(); bestScore = s; }
            }
            queue.remove(best.pos());
            // The world may have changed since the scan.
            Pilot.Target fresh = ids.contains(best.id()) ? Pilot.evaluate(mc, best.id(), best.pos()) : null;
            if (fresh != null) {
                handedOut = true;
                return fresh;
            }
        }
        return null;
    }

    /** Fix wrong blocks first, then fill gaps, and leave clearing extras until later. */
    private static Entry entry(Pilot.Target t) {
        BlockPos p = t.pos();
        double priority = !t.dig() ? 5.0
                : "EXTRA".equals(BuildPrint.status(t.id(), p.getX(), p.getY(), p.getZ())) ? 13.0 : 0.0;
        return new Entry(t, priority);
    }

    private static double score(Entry entry, BlockPos now, BlockPos last) {
        BlockPos p = entry.target().pos();
        double score = entry.priority() + Math.sqrt(p.distSqr(now));
        if (last != null) score += Math.sqrt(p.distSqr(last)) * 0.40;
        if (!entry.target().dig()) score += Math.max(0, p.getY() - now.getY()) * 1.25;
        return score;
    }
}
