package xyz.foldedlettuce.lettucegames.baseball;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.util.Vector;
import xyz.foldedlettuce.lettucegames.LettuceGames;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Saved baseball fields, kept in baseball.yml. Separate from every other mode's maps.
 * A field is a world folder plus a few marked spots: the four bases, the mound and the scoreboard wall.
 */
class BaseballMaps {
    /** Spots set by standing on them. Home plate is the middle of the plate, the bases are the middle of each bag. */
    static final List<String> POINTS = List.of("home", "first", "second", "third", "mound");
    /** Not required: where the batting team waits. Without it they wait behind home plate. */
    static final String BENCH = "bench";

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
        return new Diamond(home, first, second, third, mound, point(map, BENCH));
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
    }
}
