package xyz.foldedlettuce.lettucegames.zombies;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import xyz.foldedlettuce.lettucegames.LettuceGames;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Saved Zombies maps, kept in zombies.yml. Separate from the other modes' maps. */
class ZombieMaps {
    /** the zone that's open from the start */
    static final String START = "start";

    private final LettuceGames plugin;
    private final File file;
    final YamlConfiguration data;

    ZombieMaps(LettuceGames plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "zombies.yml");
        this.data = YamlConfiguration.loadConfiguration(file);
    }

    void save() {
        try {
            data.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("Couldn't save zombies.yml: " + e.getMessage());
        }
    }

    List<String> names() {
        ConfigurationSection s = data.getConfigurationSection("maps");
        return s == null ? new ArrayList<>() : new ArrayList<>(s.getKeys(false));
    }

    static String key(String map, String what) {
        return "maps." + map + "." + what;
    }

    List<String> list(String map, String what) {
        return new ArrayList<>(data.getStringList(key(map, what)));
    }

    String folder(String map) {
        return data.getString(key(map, "folder"), "");
    }

    /** What's still missing, empty if the map can be played. */
    List<String> problems(String map) {
        List<String> out = new ArrayList<>();
        if (map.equals(data.getString("editing", ""))) out.add("open for editing");
        String f = folder(map);
        if (f.isEmpty() || !new File(f).isDirectory()) out.add("not saved");
        if (list(map, "spawns").isEmpty()) out.add("no player spawns");
        boolean startSpawner = false;
        for (String s : list(map, "spawners")) startSpawner |= s.split(";")[1].equals(START);
        for (String s : list(map, "windows")) startSpawner |= s.split(";")[2].equals(START);
        if (!startSpawner) out.add("no spawner or window in the start zone");
        if (!list(map, "windows").isEmpty() && list(map, "spawners").isEmpty()) out.add("windows need spawners behind them");
        return out;
    }

    String pick(String wanted) {
        List<String> ready = names();
        ready.removeIf(n -> !problems(n).isEmpty());
        if (ready.isEmpty()) return null;
        if (ready.contains(wanted)) return wanted;
        return ready.get((int) (Math.random() * ready.size()));
    }

    static String write(Location l) {
        return (l.getBlockX() + 0.5) + "," + l.getY() + "," + (l.getBlockZ() + 0.5);
    }

    static Location read(World w, String s) {
        String[] a = s.split(",");
        return new Location(w, Double.parseDouble(a[0]), Double.parseDouble(a[1]), Double.parseDouble(a[2]));
    }
}
