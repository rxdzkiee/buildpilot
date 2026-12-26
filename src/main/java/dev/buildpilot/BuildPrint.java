package dev.buildpilot;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/** Calls BuildPrint's public API by reflection, so no BuildPrint jar is needed to compile. */
final class BuildPrint {
    private BuildPrint() {}

    private static Object call(String type, String name, Class<?>[] types, Object... args) {
        try {
            Method m = Class.forName("com.buildprint.api." + type).getMethod(name, types);
            return m.invoke(null, args);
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
