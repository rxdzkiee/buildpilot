package dev.buildpilot;

import net.minecraft.core.BlockPos;
import java.util.HashMap;
import java.util.Map;

/** BuildPrint's layer view, read once a tick so that block checks stay cheap. */
final class Layers {
    private Layers() {}

    /** The shown layers of one build as world coordinates, both ends included. */
    record Range(char axis, int from, int to) {
        boolean contains(BlockPos p) {
            int v = axis == 'x' ? p.getX() : axis == 'z' ? p.getZ() : p.getY();
            return v >= from && v <= to;
        }

        @Override
        public String toString() {
            String name = String.valueOf(Character.toUpperCase(axis));
            return from == to ? name + "=" + from : name + "=" + from + ".." + to;
        }
    }

    /** Only builds with the layer view on are listed. */
    private static Map<Integer, Range> shown = new HashMap<>();

    /** Reads the layer view again. True if it differs from last time. */
    static boolean refresh() {
        Map<Integer, Range> now = new HashMap<>();
        for (int id : BuildPrint.ids()) {
            Range r = BuildPrint.layers(id);
            if (r != null) now.put(id, r);
        }
        if (now.equals(shown)) return false;
        shown = now;
        return true;
    }

    /** Null when the whole build is shown. */
    static Range of(int id) { return shown.get(id); }

    static boolean allows(int id, BlockPos p) {
        Range r = shown.get(id);
        return r == null || r.contains(p);
    }

    static boolean any() { return !shown.isEmpty(); }

    static String describe() {
        return String.join(", ", shown.values().stream().map(Range::toString).distinct().sorted().toList());
    }
}
