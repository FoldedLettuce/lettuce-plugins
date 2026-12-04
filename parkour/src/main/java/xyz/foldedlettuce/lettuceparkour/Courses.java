package xyz.foldedlettuce.lettuceparkour;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Courses (courses.yml) and best times (times.yml). */
final class Courses {
    record Time(UUID id, String name, long millis) {}

    private final Plugin plugin;
    private final File courseFile, timeFile;
    private final YamlConfiguration times;
    final Map<String, Course> all = new LinkedHashMap<>();

    Courses(Plugin plugin) {
        this.plugin = plugin;
        courseFile = new File(plugin.getDataFolder(), "courses.yml");
        timeFile = new File(plugin.getDataFolder(), "times.yml");
        YamlConfiguration y = YamlConfiguration.loadConfiguration(courseFile);
        for (String n : y.getKeys(false)) {
            ConfigurationSection s = y.getConfigurationSection(n);
            if (s != null) all.put(n, Course.load(n, s));
        }
        times = YamlConfiguration.loadConfiguration(timeFile);
    }

    void saveCourses() {
        YamlConfiguration y = new YamlConfiguration();
        for (Course c : all.values()) c.save(y.createSection(c.name));
        write(y, courseFile);
    }

    private void write(YamlConfiguration y, File f) {
        try {
            y.save(f);
        } catch (IOException e) {
            plugin.getLogger().warning("Couldn't save " + f.getName() + ": " + e.getMessage());
        }
    }

    /** Best time in milliseconds, or -1. */
    long best(String course, UUID id) {
        return times.getLong(course + "." + id + ".millis", -1);
    }

    /** @return true if this beat their old best (or is their first finish) */
    boolean submit(String course, UUID id, String name, long millis) {
        long old = best(course, id);
        if (old >= 0 && old <= millis) return false;
        times.set(course + "." + id + ".millis", millis);
        times.set(course + "." + id + ".name", name);
        write(times, timeFile);
        return true;
    }

    List<Time> top(String course, int count) {
        List<Time> out = new ArrayList<>();
        ConfigurationSection s = times.getConfigurationSection(course);
        if (s == null) return out;
        for (String id : s.getKeys(false)) {
            out.add(new Time(UUID.fromString(id), s.getString(id + ".name", "?"), s.getLong(id + ".millis")));
        }
        out.sort((a, b) -> Long.compare(a.millis(), b.millis()));
        return out.size() > count ? out.subList(0, count) : out;
    }

    void clearTimes(String course) {
        times.set(course, null);
        write(times, timeFile);
    }

    static String format(long millis) {
        return String.format("%02d:%02d.%03d", millis / 60000, millis / 1000 % 60, millis % 1000);
    }
}
