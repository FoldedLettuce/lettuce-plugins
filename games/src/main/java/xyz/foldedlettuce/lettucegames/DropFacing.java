package xyz.foldedlettuce.lettucegames;

import java.util.LinkedHashMap;
import java.util.Map;

/** Saved view directions for dropper entrances, so a map that has to be dropped facing one way always respawns that way. */
final class DropFacing {
    static final String KEY = "dropper-facings";
    /** a saved facing covers respawn spots this many blocks around where it was set */
    private static final double RADIUS = 8;

    private DropFacing() {}

    static Map<String, Object> entry(double x, double y, double z, float yaw, float pitch) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("x", x);
        m.put("y", y);
        m.put("z", z);
        m.put("yaw", (double) yaw);
        m.put("pitch", (double) pitch);
        return m;
    }

    static double num(Map<?, ?> m, String key) {
        return m.get(key) instanceof Number n ? n.doubleValue() : 0;
    }

    static double distanceSquared(Map<?, ?> m, double x, double y, double z) {
        double dx = num(m, "x") - x, dy = num(m, "y") - y, dz = num(m, "z") - z;
        return dx * dx + dy * dy + dz * dz;
    }

    static boolean near(Map<?, ?> m, double x, double y, double z) {
        return distanceSquared(m, x, y, z) <= RADIUS * RADIUS;
    }

    static String describe(Map<?, ?> m) {
        return String.format("%.0f, %.0f, %.0f (yaw %.0f, pitch %.0f)",
                num(m, "x"), num(m, "y"), num(m, "z"), num(m, "yaw"), num(m, "pitch"));
    }
}
