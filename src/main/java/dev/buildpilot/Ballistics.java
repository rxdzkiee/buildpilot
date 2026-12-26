package dev.buildpilot;

/** Low-arc aim for arrows and tridents: gravity 0.05 and drag 0.99 per tick. */
final class Ballistics {
    /** Returns { yaw, pitch, flight ticks } in Minecraft angles, or null if out of range. */
    static double[] solve(double x, double y, double z, double tx, double ty, double tz, double speed) {
        double flat = Math.hypot(tx - x, tz - z);
        double rise = ty - y;
        double low = -89, high = 45;
        for (int i = 0; i < 30; i++) {
            double mid = (low + high) / 2;
            double[] at = fly(Math.toRadians(mid), speed, flat);
            if (at == null || at[0] < rise) low = mid;
            else high = mid;
        }
        double[] at = fly(Math.toRadians(high), speed, flat);
        if (at == null || Math.abs(at[0] - rise) > 0.5) return null;
        double yaw = Math.toDegrees(Math.atan2(tz - z, tx - x)) - 90;
        return new double[]{yaw, -high, at[1]};
    }

    /** Height and time on reaching the given horizontal distance. */
    private static double[] fly(double angle, double speed, double distance) {
        double vx = Math.cos(angle) * speed, vy = Math.sin(angle) * speed, x = 0, y = 0;
        for (int tick = 0; tick < 100; tick++) {
            if (x + vx >= distance) {
                double part = vx == 0 ? 0 : (distance - x) / vx;
                return new double[]{y + vy * part, tick + part};
            }
            x += vx;
            y += vy;
            vx *= 0.99;
            vy = vy * 0.99 - 0.05;
        }
        return null;
    }
}
