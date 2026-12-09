package xyz.foldedlettuce.lettucegames.baseball;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.util.Vector;
import xyz.foldedlettuce.lettucegames.LettuceGames;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Saved baseball fields, kept in baseball.yml. Separate from every other mode's maps.
 * A field is a world folder plus a few marked spots: the four bases, the mound and the scoreboard wall. Optional on top
 * of that: a spawn for each fielding position, the outfield wall (a radius, or points along the fence) and a strike zone.
 */
class BaseballMaps {
    /** Spots set by standing on them. Home plate is the middle of the plate, the bases are the middle of each bag. */
    static final List<String> POINTS = List.of("home", "first", "second", "third", "mound");
    /** Not required: where the batting team waits. Without it they wait behind home plate. */
    static final String BENCH = "bench";
    /** Optional spawns, set with /lg baseball spawn. The pitcher spawns on the mound. */
    static final List<String> SPAWNS = List.of("batter", "bench", "catcher", "first-base", "second-base", "shortstop",
            "third-base", "left-field", "center-field", "right-field");

    /** Where the scoreboard goes: x,y,z of the middle of the wall's face, which way the face points, and its size. */
    record BoardSpot(double x, double y, double z, float yaw, double width, double height) { }

    private final LettuceGames plugin;
    private final File file;
    final YamlConfiguration data;

    BaseballMaps(LettuceGames plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "baseball.yml");
        this.data = YamlConfiguration.loadConfiguration(file);
    }

    void save() {
        try {
            data.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("Couldn't save baseball.yml: " + e.getMessage());
        }
    }

    List<String> names() {
        ConfigurationSection s = data.getConfigurationSection("maps");
        return s == null ? new ArrayList<>() : new ArrayList<>(s.getKeys(false));
    }

    static String key(String map, String what) {
        return "maps." + map + "." + what;
    }

    String folder(String map) {
        return data.getString(key(map, "folder"), "");
    }

    private double[] numbers(String map, String what, int n) {
        String[] a = data.getString(key(map, what), "").split(",");
        if (a.length != n) return null;
        double[] out = new double[n];
        try {
            for (int i = 0; i < n; i++) out[i] = Double.parseDouble(a[i].trim());
        } catch (NumberFormatException e) {
            return null;
        }
        return out;
    }

    Vector point(String map, String what) {
        double[] n = numbers(map, what, 3);
        return n == null ? null : new Vector(n[0], n[1], n[2]);
    }

    BoardSpot board(String map) {
        double[] n = numbers(map, "board", 6);
        return n == null ? null : new BoardSpot(n[0], n[1], n[2], (float) n[3], n[4], n[5]);
    }

    /** Text sizes for the scoreboard's two displays, this field's own or the defaults in config.yml. */
    float[] scales(String map) {
        double[] n = numbers(map, "board-scale", 2);
        if (n != null) return new float[]{(float) n[0], (float) n[1]};
        return new float[]{(float) plugin.getConfig().getDouble("baseball.board-score-scale", 8.0),
                (float) plugin.getConfig().getDouble("baseball.board-info-scale", 3.5)};
    }

    void setScales(String map, double score, double info) {
        data.set(key(map, "board-scale"), score + "," + info);
    }

    void setPoint(String map, String what, double x, double y, double z) {
        data.set(key(map, what), x + "," + y + "," + z);
    }

    void setBoard(String map, BoardSpot b) {
        data.set(key(map, "board"), b.x() + "," + b.y() + "," + b.z() + "," + b.yaw() + "," + b.width() + "," + b.height());
    }

    // ------------------------------------------------------------------ spawns, wall and zone

    /** Where a spawn is saved. The bench keeps the key older fields already use. */
    private static String spawnKey(String name) {
        return name.equals(BENCH) ? BENCH : "spawn." + name;
    }

    Vector spawn(String map, String name) {
        return point(map, spawnKey(name));
    }

    void setSpawn(String map, String name, double x, double y, double z) {
        setPoint(map, spawnKey(name), x, y, z);
    }

    void clearSpawn(String map, String name) {
        data.set(key(map, spawnKey(name)), null);
    }

    /** Points along the fence from foul pole to foul pole, flat (x and z). */
    List<Vector> wallPoints(String map) {
        List<Vector> out = new ArrayList<>();
        for (String s : data.getStringList(key(map, "wall-points"))) {
            String[] a = s.split(",");
            if (a.length != 2) continue;
            try {
                out.add(new Vector(Double.parseDouble(a[0].trim()), 0, Double.parseDouble(a[1].trim())));
            } catch (NumberFormatException ignored) {
            }
        }
        return out;
    }

    void setWallPoints(String map, List<Vector> pts) {
        List<String> out = new ArrayList<>();
        for (Vector v : pts) out.add(v.getX() + "," + v.getZ());
        data.set(key(map, "wall-points"), out.isEmpty() ? null : out);
    }

    /** Wall distance for fields without fence points, 0 for the default (a multiple of the base path). */
    double wallRadius(String map) {
        return data.getDouble(key(map, "wall-radius"), 0);
    }

    void setWallRadius(String map, double blocks) {
        data.set(key(map, "wall-radius"), blocks <= 0 ? null : blocks);
    }

    void setWallHeight(String map, double blocks) {
        data.set(key(map, "wall-height"), blocks <= 0 ? null : blocks);
    }

    void setZone(String map, double width, double low, double high) {
        data.set(key(map, "zone"), width + "," + low + "," + high);
    }

    void clearZone(String map) {
        data.set(key(map, "zone"), null);
    }

    /** What's still missing, empty if the field can be played. */
    List<String> problems(String map) {
        List<String> out = new ArrayList<>();
        if (map.equals(data.getString("editing", ""))) out.add("open for editing");
        String f = folder(map);
        if (f.isEmpty() || !new File(f).isDirectory()) out.add("not saved");
        for (String p : POINTS) if (point(map, p) == null) out.add("no " + p);
        if (board(map) == null) out.add("no scoreboard");
        Vector home = point(map, "home"), first = point(map, "first"), second = point(map, "second"),
                third = point(map, "third"), mound = point(map, "mound");
        if (home != null && first != null && second != null && third != null && mound != null) {
            double h1 = flat(home, first), h3 = flat(home, third);
            if (h1 < 10 || h3 < 10 || Math.abs(h1 - h3) > 3) out.add("first and third aren't the same distance from home");
            if (flat(home, mound) >= Math.min(h1, h3) * 1.6) out.add("the mound is past the middle of the diamond");
        }
        return out;
    }

    private static double flat(Vector a, Vector b) {
        return Math.hypot(a.getX() - b.getX(), a.getZ() - b.getZ());
    }

    /** The diamond for a field that has all of its spots, otherwise null. */
    Diamond diamond(String map) {
        Vector home = point(map, "home"), first = point(map, "first"), second = point(map, "second"),
                third = point(map, "third"), mound = point(map, "mound");
        if (home == null || first == null || second == null || third == null || mound == null) return null;
        Map<String, Vector> spawns = new HashMap<>();
        for (String s : SPAWNS) {
            Vector v = spawn(map, s);
            if (v != null) spawns.put(s, v);
        }
        double radius = wallRadius(map);
        if (radius <= 0) radius = flat(home, first) * plugin.getConfig().getDouble("baseball.wall-radius-factor", 4.2);
        double height = data.getDouble(key(map, "wall-height"), plugin.getConfig().getDouble("baseball.wall-height", 4.0));
        double[] z = numbers(map, "zone", 3);
        double zw = z != null ? z[0] : plugin.getConfig().getDouble("baseball.zone-width", 1.4);
        double zl = z != null ? z[1] : plugin.getConfig().getDouble("baseball.zone-low", 0.45);
        double zh = z != null ? z[2] : plugin.getConfig().getDouble("baseball.zone-high", 1.75);
        return new Diamond(home, first, second, third, mound, spawns, wallPoints(map), radius, height, zw, zl, zh);
    }

    String pick(String wanted) {
        List<String> ready = names();
        ready.removeIf(n -> !problems(n).isEmpty());
        if (ready.isEmpty()) return null;
        if (ready.contains(wanted)) return wanted;
        return ready.get((int) (Math.random() * ready.size()));
    }

    /**
     * Spots for "Baseball Stadium" by The Optimistic Gamer, measured from the world download (the folder inside the zip,
     * not the .schem). Only coordinates, none of the map. Home plate is the corner of the infield nearest the south-east,
     * the diamond is lined up with the world axes, and the scoreboard is the big black wall in dead center field.
     */
    void applyStadiumPreset(String map) {
        setPoint(map, "home", -2.5, -55, 6.5);
        setPoint(map, "first", -2.5, -55, -35.5);
        setPoint(map, "second", -44.5, -55, -35.5);
        setPoint(map, "third", -44.5, -55, 6.5);
        setPoint(map, "mound", -23.5, -55, -14.5);
        setBoard(map, new BoardSpot(-135.3, -20.5, -125.3, -45f, 44, 27));
        // the foul lines come from the bases. The fence isn't measured, so it's an arc just in front of the scoreboard
        // until someone walks it with /lg baseball wall add
        setWallRadius(map, 175);
    }
}
