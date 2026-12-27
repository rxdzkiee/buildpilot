package dev.buildpilot;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;

/**
 * Works through the blocks of each loaded blueprint in order: bottom layer first, row by row,
 * turning back at the end of each row. Each blueprint is read from BuildPrint once, and cells
 * that are right are remembered, so later passes only look at what is left.
 */
final class Plan {
    /** Most blocks compared when working out how a blueprint is turned. */
    private static final int SAMPLES = 256;

    private static final class Build {
        int id, version;
        /** Steps already seen to be right, so later passes go straight past them. */
        final BitSet finished = new BitSet();
        int[] box, size, blocks;
        String[] palette;
        /** How blueprint x and z lie in the world. */
        boolean swap, reverseX, reverseZ;

        int count() { return blocks.length; }

        /** Index into blocks of the cell visited at this step; rows alternate direction. */
        int index(int step) {
            int w = size[0];
            int inRow = step % w;
            return (step / w) % size[2] % 2 == 0 ? step : step - inRow + (w - 1 - inRow);
        }

        BlockPos pos(int index) {
            int w = size[0], l = size[2];
            int x = index % w, z = index / w % l, y = index / (w * l);
            int a = swap ? z : x, b = swap ? x : z;
            return new BlockPos(reverseX ? box[3] - a : box[0] + a, box[1] + y,
                    reverseZ ? box[5] - b : box[2] + b);
        }

        boolean wantsAir(int index) { return air(palette[blocks[index]]); }
    }

    private final List<Build> builds = new ArrayList<>();
    private final String dimension;
    /** Every build seen in this dimension and its version, readable or not. */
    private final Map<Integer, Integer> seen;
    private int build, step, digBuild, digStep;
    private Pilot.Target result;
    private String problem;

    Plan(Minecraft mc) {
        dimension = mc.level.dimension().identifier().toString();
        seen = versions(dimension);
        for (int id : seen.keySet()) {
            Build b = read(id);
            if (b != null) builds.add(b);
        }
    }

    boolean hasBuild() { return !builds.isEmpty(); }

    /** True if a build was loaded, removed or moved since it was read. */
    boolean stale(Minecraft mc) {
        return !dimension.equals(mc.level.dimension().identifier().toString()) || !versions(dimension).equals(seen);
    }

    private static Map<Integer, Integer> versions(String dimension) {
        Map<Integer, Integer> out = new LinkedHashMap<>();
        for (int id : BuildPrint.ids()) {
            if (dimension.equals(BuildPrint.dimension(id))) out.put(id, BuildPrint.version(id));
        }
        return out;
    }

    void rewind() {
        build = 0;
        step = 0;
        digBuild = 0;
        digStep = 0;
    }

    /** True if BuildPrint counts work left while some cells are remembered as finished. */
    boolean disagrees() {
        return builds.stream().anyMatch(b -> !b.finished.isEmpty() && BuildPrint.unfinished(b.id) > 0);
    }

    void forget() {
        builds.forEach(b -> b.finished.clear());
        rewind();
    }

    /** Why a loaded build could not be read, or null. */
    String problem() { return problem; }

    Pilot.Target result() { return result; }

    /**
     * Lists, once a pass, every block in range that has to be broken.
     * False if this tick's time ran out first; call again to carry on.
     */
    boolean collectDigs(Minecraft mc, long budgetNanos, List<Pilot.Target> into) {
        long deadline = System.nanoTime() + budgetNanos;
        BlockPos player = mc.player.blockPosition();
        int checked = 0;
        while (digBuild < builds.size()) {
            Build b = builds.get(digBuild);
            digStep = b.finished.nextClearBit(digStep);
            if (digStep >= b.count()) {
                digBuild++;
                digStep = 0;
                continue;
            }
            if ((++checked & 31) == 0 && System.nanoTime() >= deadline) return false;
            int index = b.index(digStep);
            BlockPos pos = b.pos(index);
            if (Pilot.inRange(player, pos)) {
                if (b.wantsAir(index) && mc.level.getBlockState(pos).isAir()) {
                    b.finished.set(digStep);
                } else {
                    Pilot.Target t = Pilot.evaluate(mc, b.id, pos);
                    if (t != null && t.dig()) into.add(t);
                }
            }
            digStep++;
        }
        return true;
    }

    /**
     * Moves to the next block that needs work. The place is kept, so the same block is checked
     * again next time, for example to place the right block after breaking a wrong one.
     * False if this tick's time ran out first.
     */
    boolean advance(Minecraft mc, long budgetNanos) {
        result = null;
        long deadline = System.nanoTime() + budgetNanos;
        BlockPos player = mc.player.blockPosition();
        int checked = 0;
        while (build < builds.size()) {
            Build b = builds.get(build);
            step = b.finished.nextClearBit(step);
            if (step >= b.count()) {
                build++;
                step = 0;
                continue;
            }
            if ((++checked & 31) == 0 && System.nanoTime() >= deadline) return false;
            int index = b.index(step);
            BlockPos pos = b.pos(index);
            if (Pilot.inRange(player, pos)) {
                if (b.wantsAir(index) && mc.level.getBlockState(pos).isAir()) {
                    b.finished.set(step);
                } else {
                    result = Pilot.evaluate(mc, b.id, pos);
                    if (result != null) return true;
                    if ("CORRECT".equals(BuildPrint.status(b.id, pos.getX(), pos.getY(), pos.getZ()))) {
                        b.finished.set(step);
                    }
                }
            }
            step++;
        }
        return true;
    }

    private Build read(int id) {
        Build b = new Build();
        b.id = id;
        b.version = BuildPrint.version(id);
        b.box = BuildPrint.bounds(id);
        var data = BuildPrint.snapshot(id);
        if (b.box == null || data == null) {
            problem = "BuildPrint could not give the blocks of a build (it may be too large)";
            return null;
        }
        b.size = (int[]) data.get("size");
        b.palette = (String[]) data.get("palette");
        b.blocks = (int[]) data.get("blocks");
        if (!orient(b)) {
            problem = "could not match a blueprint to its place in the world";
            return null;
        }
        return b;
    }

    /**
     * The blueprint is stored before turning. Try the eight ways it can lie in its bounds
     * and keep the one that agrees with what BuildPrint expects at each place.
     */
    private static boolean orient(Build b) {
        int width = b.box[3] - b.box[0] + 1, length = b.box[5] - b.box[2] + 1;
        int stride = Math.max(1, b.count() / SAMPLES) | 1;
        int bestScore = -1, bestShape = 0, best = 0, samples = 0;
        for (int way = 0; way < 8; way++) {
            b.swap = (way & 4) != 0;
            if ((b.swap ? b.size[2] : b.size[0]) != width || (b.swap ? b.size[0] : b.size[2]) != length) continue;
            b.reverseX = (way & 1) != 0;
            b.reverseZ = (way & 2) != 0;
            int score = 0, shape = 0, n = 0;
            for (int i = 0; i < b.count(); i += stride, n++) {
                BlockPos p = b.pos(i);
                String want = BuildPrint.expected(b.id, p.getX(), p.getY(), p.getZ());
                String stored = b.palette[b.blocks[i]];
                if (air(want) == air(stored)) { shape++; score++; }
                if (want != null && name(want).equals(name(stored))) score++;
            }
            if (score > bestScore) {
                bestScore = score;
                bestShape = shape;
                best = way;
                samples = n;
            }
        }
        b.swap = (best & 4) != 0;
        b.reverseX = (best & 1) != 0;
        b.reverseZ = (best & 2) != 0;
        // Names can differ after a material swap; solid and empty cells should still agree.
        return bestScore >= 0 && bestShape * 10 >= samples * 9;
    }

    private static String name(String state) {
        int bracket = state.indexOf('[');
        return bracket < 0 ? state : state.substring(0, bracket);
    }

    private static boolean air(String state) {
        return state == null || state.endsWith(":air") || state.endsWith("_air")
                || state.endsWith(":structure_void");
    }
}
