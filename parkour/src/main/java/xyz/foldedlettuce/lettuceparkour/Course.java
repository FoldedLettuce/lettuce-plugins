package xyz.foldedlettuce.lettuceparkour;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.List;

/** One course: a start plate, checkpoint plates in order and an end plate. */
final class Course {
    /** A plate's block, plus the way the player was facing when it was set. */
    record Point(String world, int x, int y, int z, float yaw) {
        static Point of(Location l) {
            return new Point(l.getWorld().getName(), l.getBlockX(), l.getBlockY(), l.getBlockZ(), l.getYaw());
        }

        static Point parse(String s) {
            if (s == null) return null;
            String[] a = s.split(",");
            return new Point(a[0], Integer.parseInt(a[1]), Integer.parseInt(a[2]), Integer.parseInt(a[3]), Float.parseFloat(a[4]));
        }

        String write() {
            return world + "," + x + "," + y + "," + z + "," + yaw;
        }

        /** Where a player is put when sent back here. Null if the world isn't loaded. */
        Location location() {
            World w = Bukkit.getWorld(world);
            return w == null ? null : new Location(w, x + 0.5, y + 0.1, z + 0.5, yaw, 0f);
        }

        /** Feet actually on the plate, not just jumping over it. */
        boolean touches(Location l) {
            return l.getBlockX() == x && l.getBlockZ() == z && l.getY() >= y && l.getY() - y < 0.35
                    && l.getWorld().getName().equals(world);
        }

        boolean sameBlock(Point o) {
            return o != null && world.equals(o.world) && x == o.x && y == o.y && z == o.z;
        }
    }

    final String name;
    Point start, end, board;
    /** where reset sends you, behind the start plate so you can run onto it. Null means the plate itself. */
    Point respawn;
    final List<Point> checkpoints = new ArrayList<>();

    Course(String name) {
        this.name = name;
    }

    boolean ready() {
        return start != null && end != null;
    }

    static Course load(String name, ConfigurationSection s) {
        Course c = new Course(name);
        c.start = Point.parse(s.getString("start"));
        c.end = Point.parse(s.getString("end"));
        c.board = Point.parse(s.getString("board"));
        c.respawn = Point.parse(s.getString("respawn"));
        for (String p : s.getStringList("checkpoints")) c.checkpoints.add(Point.parse(p));
        return c;
    }

    void save(ConfigurationSection s) {
        if (start != null) s.set("start", start.write());
        if (end != null) s.set("end", end.write());
        if (board != null) s.set("board", board.write());
        if (respawn != null) s.set("respawn", respawn.write());
        List<String> out = new ArrayList<>();
        for (Point p : checkpoints) out.add(p.write());
        s.set("checkpoints", out);
    }
}
