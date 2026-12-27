package dev.buildpilot;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Calls BuildPrint's public API by reflection, so no BuildPrint jar is needed to compile. */
final class BuildPrint {
    private BuildPrint() {}

    /*
     * Target scanning and pathfinding ask the API for status/expected-state many times.
     * Resolving the class and method on every block was needlessly expensive and caused
     * client tick spikes. Resolve each public API method once and reuse it.
     */
    private static final Map<String, Class<?>> CLASSES = new HashMap<>();
    private static final Map<String, Method> METHODS = new HashMap<>();

    private static Method method(String type, String name, Class<?>[] types) throws ReflectiveOperationException {
        StringBuilder key = new StringBuilder(type).append('#').append(name);
        for (Class<?> parameter : types) key.append(':').append(parameter.getName());
        String cacheKey = key.toString();
        Method cached = METHODS.get(cacheKey);
        if (cached != null) return cached;

        Class<?> api = CLASSES.get(type);
        if (api == null) {
            api = Class.forName("com.buildprint.api." + type);
            CLASSES.put(type, api);
        }
        Method resolved = api.getMethod(name, types);
        METHODS.put(cacheKey, resolved);
        return resolved;
    }

    private static Object call(String type, String name, Class<?>[] types, Object... args) {
        try {
            return method(type, name, types).invoke(null, args);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("BuildPrint API " + type + "." + name + " unavailable", e);
        }
    }

    private static final String P = "BuildprintPlacements";

    static List<Integer> ids() {
        Object r = call(P, "ids", new Class<?>[0]);
        List<Integer> out = new ArrayList<>();
        if (r instanceof int[] array) for (int i : array) out.add(i);
        else if (r instanceof Iterable<?> list) for (Object o : list) out.add((Integer) o);
        return out;
    }

    static boolean visible(int id) { return (Boolean) call(P, "visible", new Class<?>[]{int.class}, id); }
    static String dimension(int id) { return (String) call(P, "dimension", new Class<?>[]{int.class}, id); }
    static int[] bounds(int id) { return (int[]) call(P, "bounds", new Class<?>[]{int.class}, id); }

    static String status(int id, int x, int y, int z) {
        return (String) call(P, "statusIn", new Class<?>[]{int.class, int.class, int.class, int.class}, id, x, y, z);
    }

    static String expected(int id, int x, int y, int z) {
        return (String) call(P, "expectedIn", new Class<?>[]{int.class, int.class, int.class, int.class}, id, x, y, z);
    }

    private static boolean layersMissing;

    /** True if this BuildPrint is too old to report its layer view (added in 0.1.41). */
    static boolean layersUnsupported() { return layersMissing; }

    /** The shown layers, or null when the layer view is off. */
    static Layers.Range layers(int id) {
        if (layersMissing) return null;
        Object r;
        try {
            r = call(P, "layers", new Class<?>[]{int.class}, id);
        } catch (IllegalStateException e) {
            if (!(e.getCause() instanceof NoSuchMethodException)) throw e;
            layersMissing = true;
            return null;
        }
        if (r == null || !Boolean.TRUE.equals(part(r, "on"))) return null;
        char axis = String.valueOf(part(r, "axis")).charAt(0);
        int[] box = bounds(id);
        // from and to are counted from the build's low side.
        int low = box[axis == 'x' ? 0 : axis == 'z' ? 2 : 1];
        return new Layers.Range(axis, low + ((Number) part(r, "from")).intValue(),
                low + ((Number) part(r, "to")).intValue());
    }

    /** One value of the result, whether BuildPrint returns a map or a record. */
    private static Object part(Object result, String name) {
        if (result instanceof Map<?, ?> map) return map.get(name);
        try {
            return result.getClass().getMethod(name).invoke(result);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("BuildPrint layer view has no " + name, e);
        }
    }

    /** The blueprint before turning: size, palette and one palette index per block. */
    static Map<?, ?> snapshot(int id) {
        return (Map<?, ?>) call(P, "snapshot", new Class<?>[]{int.class}, id);
    }

    /** Changes when a build is moved, turned or flipped. */
    static int version(int id) { return ((Number) call(P, "version", new Class<?>[]{int.class}, id)).intValue(); }

    /** Blocks BuildPrint still counts as missing, wrong or extra. */
    static int unfinished(int id) {
        Object r = call(P, "counts", new Class<?>[]{int.class}, id);
        // Documented order: required, placed, missing, wrongBlock, wrongState, extra, unknown.
        if (r instanceof int[] n) return n[2] + n[3] + n[5];
        int total = 0;
        for (String name : new String[]{"missing", "wrongBlock", "extra"}) total += ((Number) part(r, name)).intValue();
        return total;
    }

    static boolean allows(String feature) {
        return (Boolean) call("BuildprintRules", "allows", new Class<?>[]{String.class}, feature);
    }

    static void setPrinter(boolean on) {
        Object now = call("BuildprintActions", "isOn", new Class<?>[]{String.class}, "buildprint:printer");
        if (now instanceof Boolean b && b != on) {
            call("BuildprintActions", "run", new Class<?>[]{String.class}, "buildprint:printer");
        }
    }
}
