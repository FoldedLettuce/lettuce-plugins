package xyz.foldedlettuce.lettuceparkour;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.plugin.Plugin;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Floating labels over the plates, each player's own best over the start, and top time boards. */
final class Holograms {
    private final Plugin plugin;
    private final Courses courses;
    private final Map<String, TextDisplay> shown = new HashMap<>();

    Holograms(Plugin plugin, Courses courses) {
        this.plugin = plugin;
        this.courses = courses;
    }

    void refresh() {
        Set<String> wanted = new HashSet<>();
        for (Course c : courses.all.values()) {
            if (c.start != null) {
                put(wanted, c.name + ":start", c.start, 1.9, "§e§lParkour Challenge\n§a§lStart", null);
                for (Player p : Bukkit.getOnlinePlayers()) {
                    if (!p.getWorld().getName().equals(c.start.world())) continue;
                    long best = courses.best(c.name, p.getUniqueId());
                    put(wanted, c.name + ":best:" + p.getUniqueId(), c.start, 1.55,
                            best < 0 ? "§7No personal best yet" : "§7Your best: §e" + Courses.format(best), p);
                }
            }
            for (int i = 0; i < c.checkpoints.size(); i++) {
                put(wanted, c.name + ":cp" + i, c.checkpoints.get(i), 1.6, "§e§lCheckpoint\n§b§l#" + (i + 1), null);
            }
            if (c.end != null) put(wanted, c.name + ":end", c.end, 1.6, "§e§lParkour Challenge\n§c§lEnd", null);
            if (c.board != null) {
                StringBuilder text = new StringBuilder("§e§lParkour Times\n§7" + c.name);
                List<Courses.Time> top = courses.top(c.name, 10);
                for (int i = 0; i < top.size(); i++) {
                    text.append("\n§e").append(i + 1).append(". §f").append(top.get(i).name())
                            .append(" §7- §a").append(Courses.format(top.get(i).millis()));
                }
                if (top.isEmpty()) text.append("\n§8No times yet");
                put(wanted, c.name + ":board", c.board, 1.0, text.toString(), null);
            }
        }
        shown.entrySet().removeIf(e -> {
            if (wanted.contains(e.getKey())) return false;
            e.getValue().remove();
            return true;
        });
    }

    private void put(Set<String> wanted, String key, Course.Point at, double up, String text, Player only) {
        Location l = at.location();
        if (l == null || !l.getWorld().isChunkLoaded(at.x() >> 4, at.z() >> 4)) return;
        l.add(0, up, 0);
        l.setYaw(0f);
        wanted.add(key);
        TextDisplay d = shown.get(key);
        if (d != null && (!d.isValid() || !d.getWorld().equals(l.getWorld()) || d.getLocation().distanceSquared(l) > 0.01)) {
            d.remove();
            d = null;
        }
        if (d == null) {
            d = l.getWorld().spawn(l, TextDisplay.class, t -> {
                t.setPersistent(false);
                t.setBillboard(Display.Billboard.CENTER);
                if (only != null) t.setVisibleByDefault(false);
                t.setText(text);
            });
            shown.put(key, d);
        }
        d.setText(text);
        if (only != null) only.showEntity(plugin, d);
    }

    void clear() {
        shown.values().forEach(TextDisplay::remove);
        shown.clear();
    }
}
