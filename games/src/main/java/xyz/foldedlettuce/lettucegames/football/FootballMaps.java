package xyz.foldedlettuce.lettucegames.football;

import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;
import xyz.foldedlettuce.lettucegames.LettuceGames;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Saved football fields, kept in football.yml. Separate from every other mode's maps. */
class FootballMaps {
    static final List<String> BOXES = List.of("field", "endzone1", "endzone2", "goal1", "goal2");
    static final List<String> POINTS = List.of("ten1", "fifty", "ten2");
    /** Not needed to play: without it the middle of the field stands in for the space between the hash marks. */
    static final String HASHES = "hashes";

    private final LettuceGames plugin;
    private final File file;
    final YamlConfiguration data;

    FootballMaps(LettuceGames plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "football.yml");
        this.data = YamlConfiguration.loadConfiguration(file);
    }

    void save() {
        try {
            data.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("Couldn't save football.yml: " + e.getMessage());
        }
    }

    List<String> names() {
        org.bukkit.configuration.ConfigurationSection s = data.getConfigurationSection("maps");
        return s == null ? new ArrayList<>() : new ArrayList<>(s.getKeys(false));
    }

    static String key(String map, String what) {
        return "maps." + map + "." + what;
    }

    String folder(String map) {
        return data.getString(key(map, "folder"), "");
    }

    private double[] numbers(String map, String what, int n) {
        String s = data.getString(key(map, what), "");
        String[] a = s.split(",");
        if (a.length != n) return null;
        double[] out = new double[n];
        try {
            for (int i = 0; i < n; i++) out[i] = Double.parseDouble(a[i]);
        } catch (NumberFormatException e) {
            return null;
        }
        return out;
    }

    private BoundingBox box(String map, String what) {
        double[] n = numbers(map, what, 6);
        return n == null ? null : new BoundingBox(n[0], n[1], n[2], n[3], n[4], n[5]);
    }

    private Vector point(String map, String what) {
        double[] n = numbers(map, what, 3);
        return n == null ? null : new Vector(n[0], n[1], n[2]);
    }

    /** What's still missing, empty if the field can be played. */
    List<String> problems(String map) {
        List<String> out = new ArrayList<>();
        if (map.equals(data.getString("editing", ""))) out.add("open for editing");
        String f = folder(map);
        if (f.isEmpty() || !new File(f).isDirectory()) out.add("not saved");
        for (String b : BOXES) if (box(map, b) == null) out.add("no " + b);
        for (String p : POINTS) if (point(map, p) == null) out.add("no " + p);
        Vector a = point(map, "ten1"), m = point(map, "fifty"), b = point(map, "ten2");
        if (a != null && m != null && b != null) {
            double one = Math.hypot(a.getX() - m.getX(), a.getZ() - m.getZ());
            double two = Math.hypot(b.getX() - m.getX(), b.getZ() - m.getZ());
            if (one < 8 || two < 8 || Math.abs(one - two) > 2) out.add("the 10 yard marks aren't evenly spaced around the 50");
        }
        if (out.stream().allMatch(s -> s.equals("open for editing") || s.equals("not saved"))) {
            Field built = field(map);
            for (int side = 1; side <= 2; side++) {
                if (!onSide(built, box(map, "endzone" + side), side)) out.add("endzone " + side + " isn't past side " + side + "'s 10");
                if (!onSide(built, box(map, "goal" + side), side)) out.add("goal " + side + " isn't past side " + side + "'s 10");
            }
        }
        return out;
    }

    /** End zone and posts 1 belong beyond goal line 1, and 2 beyond goal line 2. */
    private static boolean onSide(Field f, BoundingBox b, int side) {
        double yard = f.yard(new org.bukkit.Location(null, b.getCenterX(), b.getCenterY(), b.getCenterZ()));
        return side == 1 ? yard < 5 : yard > 95;
    }

    Field field(String map) {
        return new Field(box(map, "field"), box(map, "endzone1"), box(map, "endzone2"), box(map, "goal1"),
                box(map, "goal2"), point(map, "ten1"), point(map, "fifty"), point(map, "ten2"), box(map, HASHES));
    }

    String pick(String wanted) {
        List<String> ready = names();
        ready.removeIf(n -> !problems(n).isEmpty());
        if (ready.isEmpty()) return null;
        if (ready.contains(wanted)) return wanted;
        return ready.get((int) (Math.random() * ready.size()));
    }
}
