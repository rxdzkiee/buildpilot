package dev.buildpilot;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Calls BuildPrint's public API by reflection, so no BuildPrint jar is needed to compile. */
final class BuildPrint {
    private BuildPrint() {}

    private static final Map<String, Method> METHODS = new ConcurrentHashMap<>();
    private static final String P = "BuildprintPlacements";

    private static Object call(String type, String name, Class<?>[] types, Object... args) {
        String key = type + '#' + name + java.util.Arrays.toString(types);
        try {
            Method method = METHODS.get(key);
            if (method == null) {
                method = Class.forName("com.buildprint.api." + type).getMethod(name, types);
                Method previous = METHODS.putIfAbsent(key, method);
                if (previous != null) method = previous;
            }
            return method.invoke(null, args);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("BuildPrint API " + type + "." + name + " unavailable", e);
        }
    }

    static List<Integer> ids() {
        Object result = call(P, "ids", new Class<?>[0]);
        List<Integer> out = new ArrayList<>();
        if (result instanceof int[] array) {
            for (int id : array) out.add(id);
        } else if (result instanceof Iterable<?> list) {
            for (Object value : list) out.add((Integer) value);
        }
        return out;
    }

    static boolean visible(int id) {
        return (Boolean) call(P, "visible", new Class<?>[]{int.class}, id);
    }

    static String dimension(int id) {
        return (String) call(P, "dimension", new Class<?>[]{int.class}, id);
    }

    static int[] bounds(int id) {
        return (int[]) call(P, "bounds", new Class<?>[]{int.class}, id);
    }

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
        Object current = call("BuildprintActions", "isOn", new Class<?>[]{String.class}, "buildprint:printer");
        if (current instanceof Boolean enabled && enabled != on) {
            call("BuildprintActions", "run", new Class<?>[]{String.class}, "buildprint:printer");
        }
    }
}
