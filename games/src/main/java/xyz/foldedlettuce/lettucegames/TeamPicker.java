package xyz.foldedlettuce.lettucegames;

import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Picks teams and roles with a memory, so the same few friends don't keep landing in the same split. Plain shuffles
 * repeat a lot with small groups: four players only have three ways to make 2v2.
 *
 * It remembers who was teamed with whom and who got a role (like cop) recently, with older games counting for less,
 * and picks whatever mixes things up the most, with a little randomness so it isn't predictable. Saved in teams.yml so
 * it carries on across restarts.
 */
public class TeamPicker {
    /** how much last game's history still counts after another game */
    private static final double KEEP = 0.5;

    private final LettuceGames plugin;
    private final File file;
    private final YamlConfiguration data;

    TeamPicker(LettuceGames plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "teams.yml");
        this.data = YamlConfiguration.loadConfiguration(file);
    }

    private void save() {
        try {
            data.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("Couldn't save teams.yml: " + e);
        }
    }

    private double get(String path) {
        return data.getDouble(path, 0);
    }

    private static String pair(UUID a, UUID b) {
        String x = a.toString(), y = b.toString();
        return x.compareTo(y) < 0 ? x + "+" + y : y + "+" + x;
    }

    // ------------------------------------------------------------------ roles

    /**
     * Picks {@code count} people for a role (cops, the all-time player...), favoring whoever has had it least lately.
     * Volunteers go first.
     *
     * @param key what the role is, so different modes keep separate history
     */
    public List<UUID> role(String key, Collection<UUID> pool, int count, Set<UUID> volunteers) {
        return role(key, pool, count, volunteers, Set.of());
    }

    /** Same, but anyone in {@code avoid} (picked the other side) only gets the role if there's nobody else. */
    public List<UUID> role(String key, Collection<UUID> pool, int count, Set<UUID> volunteers, Set<UUID> avoid) {
        List<UUID> all = new ArrayList<>(pool);
        Collections.shuffle(all);
        String base = "roles." + key + ".";
        all.sort((a, b) -> {
            int v = Boolean.compare(!volunteers.contains(a), !volunteers.contains(b));
            if (v != 0) return v;
            int av = Boolean.compare(avoid.contains(a), avoid.contains(b));
            if (av != 0) return av;
            return Double.compare(get(base + a), get(base + b));
        });
        List<UUID> picked = new ArrayList<>(all.subList(0, Math.max(0, Math.min(count, all.size()))));
        for (UUID id : all) data.set(base + id, get(base + id) * KEEP + (picked.contains(id) ? 1 : 0));
        save();
        return picked;
    }

    // ------------------------------------------------------------------ two sides

    /**
     * Splits people into two sides (0 and 1) within one player of each other, keeping anyone in {@code fixed} on the
     * side they asked for when it fits. Teammates from recent games are kept apart where possible.
     */
    public Map<UUID, Integer> split(String key, Collection<UUID> pool, Map<UUID, Integer> fixed) {
        List<UUID> people = new ArrayList<>(new LinkedHashSet<>(pool));
        int n = people.size();
        Map<UUID, Integer> best = new HashMap<>();
        if (n == 0) return best;
        String base = "pairs." + key + ".";
        double[][] cost = new double[n][n];
        for (int i = 0; i < n; i++) {
            for (int j = i + 1; j < n; j++) cost[i][j] = cost[j][i] = get(base + pair(people.get(i), people.get(j)));
        }
        int cap = (n + 1) / 2;
        double bestScore = Double.MAX_VALUE;
        ThreadLocalRandom r = ThreadLocalRandom.current();
        // every balanced split for normal group sizes, random samples past that
        boolean exhaustive = n <= 16;
        long tries = exhaustive ? 1L << n : 4000;
        for (long t = 0; t < tries; t++) {
            long mask = exhaustive ? t : r.nextLong() & ((1L << n) - 1);
            int ones = Long.bitCount(mask);
            if (ones > cap || n - ones > cap) continue;
            double score = 0;
            for (int i = 0; i < n; i++) {
                int side = (int) (mask >> i & 1);
                Integer want = fixed.get(people.get(i));
                // a picked side that can't be honored costs more than any amount of repeat teammates
                if (want != null && want != side) score += 1000;
                for (int j = i + 1; j < n; j++) if ((mask >> j & 1) == side) score += cost[i][j];
            }
            score += r.nextDouble() * 0.35;
            if (score < bestScore) {
                bestScore = score;
                best.clear();
                for (int i = 0; i < n; i++) best.put(people.get(i), (int) (mask >> i & 1));
            }
        }
        // nobody asked for a side: which team name each half gets is a coin flip
        if (fixed.isEmpty() && r.nextBoolean()) best.replaceAll((id, side) -> 1 - side);
        for (int i = 0; i < n; i++) {
            for (int j = i + 1; j < n; j++) {
                String k = base + pair(people.get(i), people.get(j));
                double kept = get(k) * KEEP + (best.get(people.get(i)).equals(best.get(people.get(j))) ? 1 : 0);
                data.set(k, kept < 0.01 ? null : kept);
            }
        }
        save();
        return best;
    }
}
