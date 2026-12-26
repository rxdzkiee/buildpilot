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
