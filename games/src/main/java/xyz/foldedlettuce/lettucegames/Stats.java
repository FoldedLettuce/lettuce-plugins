package xyz.foldedlettuce.lettucegames;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Player stats, kept per game mode so new modes just add their own section.
 * "all" combines every mode. Stored in stats.yml (easy to move to MariaDB later if we want stats across servers).
 */
public class Stats implements CommandExecutor {

    /** Stats sections to show: everything except archived modes. */
    public static List<String> shownModes() {
        List<String> out = new ArrayList<>(MODES.keySet());
        for (Mode m : Mode.values()) if (m.hidden()) out.remove(m.key);
        return out;
    }

    /** Raw counters saved per player per mode. */
    public enum Stat {
        GAMES, WINS, KILLS, DEATHS, TOP3, BEST_KILLS, WIN_STREAK, BEST_STREAK, TIME, DROPS, PLACE_SUM, BEST_TIME,
        // zombies
        BEST_ROUND, HEADSHOTS, DOWNS, REVIVES,
        // football
        TOUCHDOWNS, PASS_YARDS, REC_YARDS, TACKLES, INTERCEPTIONS,
        // baseball
        RUNS, HITS, HOME_RUNS, STRIKEOUTS,
        // hide and seek
        SURVIVED, TAUNTS,
        // party games
        STARS, MINIGAME_WINS, BEST_STARS,
        // chaos survival
        BLOCKS;

        /** these take the max across modes instead of adding up */
        boolean isMax() {
            return this == BEST_KILLS || this == BEST_STREAK || this == WIN_STREAK || this == BEST_ROUND || this == BEST_STARS;
        }
    }

    /** Modes that exist so far. Add new ones here. */
    public static final Map<String, String> MODES = new LinkedHashMap<>();

    static {
        MODES.put("all", "All Games");
        MODES.put("ric", "Random Items Challenge");
        MODES.put("deathswap", "Death Swap");
        MODES.put("blockshuffle", "Block Shuffle");
        MODES.put("manhunt", "Manhunt");
        MODES.put("hitman", "Hitman");
        MODES.put("speedrun", "Speedrun");
        MODES.put("chaos", "Chaos Survival");
        MODES.put("bingo", "Bingo");
        MODES.put("deathshuffle", "Death Shuffle");
        MODES.put("survivalgames", "Survival Games");
        MODES.put("copsandrobbers", "Cops and Robbers");
        MODES.put("oneinthechamber", "One in the Chamber");
        MODES.put("zombies", "Zombies");
        MODES.put("football", "Football");
        MODES.put("hideandseek", "Hide and Seek");
        MODES.put("partygames", "Party Games");
        MODES.put("baseball", "Baseball");
    }

    public static class Entry {
        public String name;
        public final Map<String, Map<Stat, Long>> modes = new HashMap<>();

        public long get(String mode, Stat s) {
            if (mode.equals("all")) {
                long v = 0;
                for (Map.Entry<String, Map<Stat, Long>> en : modes.entrySet()) {
                    // zombie mobs would swamp the player kill totals
                    if (en.getKey().equals("zombies") && (s == Stat.KILLS || s == Stat.BEST_KILLS)) continue;
                    Map<Stat, Long> m = en.getValue();
                    long x = m.getOrDefault(s, 0L);
                    v = s.isMax() ? Math.max(v, x) : v + x;
                }
                return v;
            }
            Map<Stat, Long> m = modes.get(mode);
            return m == null ? 0 : m.getOrDefault(s, 0L);
        }

        /** Games that could be won. Zombies is co-op with no winner, so it doesn't drag down the overall numbers. */
        long versusGames(String mode) {
            return get(mode, Stat.GAMES) - (mode.equals("all") ? get("zombies", Stat.GAMES) : 0);
        }

        void add(String mode, Stat s, long amt) {
            modes.computeIfAbsent(mode, k -> new HashMap<>()).merge(s, amt, Long::sum);
        }

        void set(String mode, Stat s, long v) {
            modes.computeIfAbsent(mode, k -> new HashMap<>()).put(s, v);
        }
    }

    /** What a leaderboard can be sorted by. */
    public enum Board {
        WINS("Wins", Material.GOLD_INGOT, 0, (e, m) -> e.get(m, Stat.WINS), false),
        KILLS("Kills", Material.IRON_SWORD, 0, (e, m) -> e.get(m, Stat.KILLS), false),
        WINRATE("Win %", Material.EMERALD, 3, (e, m) -> 100.0 * e.get(m, Stat.WINS) / Math.max(1, e.versusGames(m)), true),
        GAMES("Games Played", Material.MAP, 0, (e, m) -> e.get(m, Stat.GAMES), false),
        TOP3("Top 3 Finishes", Material.IRON_INGOT, 0, (e, m) -> e.get(m, Stat.TOP3), false),
        BEST_STREAK("Best Win Streak", Material.BLAZE_POWDER, 0, (e, m) -> e.get(m, Stat.BEST_STREAK), false),
        BEST_KILLS("Most Kills in a Game", Material.DIAMOND_SWORD, 0, (e, m) -> e.get(m, Stat.BEST_KILLS), false),
        TIME("Time Played", Material.CLOCK, 0, (e, m) -> e.get(m, Stat.TIME), false),
        BEST_ROUND("Highest Zombies Round", Material.ZOMBIE_HEAD, 0, (e, m) -> e.get(m, Stat.BEST_ROUND), false, false, true),
        // speedrun and chaos: the fastest dragon kill, lower is better
        BEST_TIME("Fastest Run", Material.ENDER_EYE, 0, (e, m) -> e.get(m, Stat.BEST_TIME), false, true, true),
        BLOCKS("Blocks Broken", Material.DIAMOND_PICKAXE, 0, (e, m) -> e.get(m, Stat.BLOCKS), false, false, true),
        // zombies
        HEADSHOTS("Headshots", Material.BOW, 0, (e, m) -> e.get(m, Stat.HEADSHOTS), false, false, true),
        REVIVES("Revives", Material.TOTEM_OF_UNDYING, 0, (e, m) -> e.get(m, Stat.REVIVES), false, false, true),
        // football
        TOUCHDOWNS("Touchdowns", Material.GOLD_BLOCK, 0, (e, m) -> e.get(m, Stat.TOUCHDOWNS), false, false, true),
        PASS_YARDS("Passing Yards", Material.PAPER, 0, (e, m) -> e.get(m, Stat.PASS_YARDS), false, false, true),
        REC_YARDS("Receiving Yards", Material.LEATHER_BOOTS, 0, (e, m) -> e.get(m, Stat.REC_YARDS), false, false, true),
        TACKLES("Tackles", Material.SHIELD, 0, (e, m) -> e.get(m, Stat.TACKLES), false, false, true),
        // baseball
        RUNS("Runs", Material.RED_BANNER, 0, (e, m) -> e.get(m, Stat.RUNS), false, false, true),
        HITS("Hits", Material.STICK, 0, (e, m) -> e.get(m, Stat.HITS), false, false, true),
        HOME_RUNS("Home Runs", Material.FIREWORK_ROCKET, 0, (e, m) -> e.get(m, Stat.HOME_RUNS), false, false, true),
        STRIKEOUTS("Strikeouts", Material.BARRIER, 0, (e, m) -> e.get(m, Stat.STRIKEOUTS), false, false, true),
        // hide and seek
        SURVIVED("Survived as Hider", Material.BOOKSHELF, 0, (e, m) -> e.get(m, Stat.SURVIVED), false, false, true),
        TAUNTS("Taunts", Material.NOTE_BLOCK, 0, (e, m) -> e.get(m, Stat.TAUNTS), false, false, true),
        // party games
        STARS("Total Stars", Material.NETHER_STAR, 0, (e, m) -> e.get(m, Stat.STARS), false, false, true),
        BEST_STARS("Most Stars in a Game", Material.GOLD_NUGGET, 0, (e, m) -> e.get(m, Stat.BEST_STARS), false, false, true),
        MINIGAME_WINS("Minigames Won", Material.CAKE, 0, (e, m) -> e.get(m, Stat.MINIGAME_WINS), false, false, true);

        public final String display;
        public final Material icon;
        public final int minGames;
        final java.util.function.ToDoubleBiFunction<Entry, String> value;
        public final boolean decimal;
        /** lower is better (fastest times) */
        public final boolean ascending;
        /** players on 0 aren't listed */
        public final boolean hideZero;

        Board(String display, Material icon, int minGames, java.util.function.ToDoubleBiFunction<Entry, String> value, boolean decimal) {
            this(display, icon, minGames, value, decimal, false, false);
        }

        Board(String display, Material icon, int minGames, java.util.function.ToDoubleBiFunction<Entry, String> value, boolean decimal,
              boolean ascending, boolean hideZero) {
            this.display = display;
            this.icon = icon;
            this.minGames = minGames;
            this.value = value;
            this.decimal = decimal;
            this.ascending = ascending;
            this.hideZero = hideZero;
        }

        public double of(Entry e, String mode) {
            return value.applyAsDouble(e, mode);
        }

        public String format(double v) {
            if (this == TIME || this == BEST_TIME) return Msg.time((int) v);
            if (this == WINRATE) return String.format(Locale.ROOT, "%.1f%%", v);
            if (decimal) return String.format(Locale.ROOT, "%.2f", v);
            return String.valueOf((long) v);
        }
    }

    /** The five boards every hologram role starts from. The waiting area holograms are placed in this order. */
    public static final List<Board> GENERIC = List.of(Board.WINS, Board.WINRATE, Board.BEST_STREAK, Board.KILLS, Board.BEST_KILLS);

    /**
     * The five boards that make sense for a mode, lined up with {@link #GENERIC} (position 1 replaces Wins, position 2
     * replaces Win %, and so on). Modes with no kills or no winner swap in the stats they actually record.
     */
    public static List<Board> boardsFor(String mode) {
        return switch (mode) {
            case "speedrun" -> List.of(Board.BEST_TIME, Board.WINS, Board.WINRATE, Board.BEST_STREAK, Board.GAMES);
            case "chaos" -> List.of(Board.WINS, Board.BEST_TIME, Board.BLOCKS, Board.WINRATE, Board.GAMES);
            case "bingo", "blockshuffle", "deathshuffle" -> List.of(Board.WINS, Board.WINRATE, Board.BEST_STREAK, Board.TOP3, Board.GAMES);
            case "zombies" -> List.of(Board.BEST_ROUND, Board.KILLS, Board.BEST_KILLS, Board.HEADSHOTS, Board.REVIVES);
            case "football" -> List.of(Board.WINS, Board.TOUCHDOWNS, Board.PASS_YARDS, Board.REC_YARDS, Board.TACKLES);
            case "baseball" -> List.of(Board.WINS, Board.RUNS, Board.HITS, Board.HOME_RUNS, Board.STRIKEOUTS);
            case "hideandseek" -> List.of(Board.WINS, Board.KILLS, Board.SURVIVED, Board.BEST_KILLS, Board.TAUNTS);
            case "partygames" -> List.of(Board.WINS, Board.STARS, Board.BEST_STARS, Board.MINIGAME_WINS, Board.TOP3);
            default -> GENERIC;
        };
    }

    /** What a board is called in a mode ("Hiders Found" instead of "Kills" in Hide and Seek). */
    public static String boardName(Board b, String mode) {
        return switch (b) {
            case BEST_TIME -> mode.equals("chaos") ? "Fastest Dragon" : b.display;
            case KILLS -> mode.equals("hideandseek") ? "Hiders Found" : mode.equals("zombies") ? "Zombie Kills" : b.display;
            case BEST_KILLS -> mode.equals("hideandseek") ? "Most Finds in a Game" : b.display;
            default -> b.display;
        };
    }

    /** The board a hologram placed as `configured` shows while this mode is on. */
    public Board resolve(Board configured, String mode) {
        if (!plugin.getConfig().getBoolean("leaderboard-dynamic", true)) return configured;
        int role = GENERIC.indexOf(configured);
        return role < 0 ? configured : boardsFor(mode).get(role);
    }

    private final LettuceGames plugin;
    private final File file;
    private final Map<UUID, Entry> data = new HashMap<>();
    private boolean dirty = false;

    public Stats(LettuceGames plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "stats.yml");
        load();
        // save every 2 minutes if anything changed, refresh holograms every minute
        Bukkit.getScheduler().runTaskTimer(plugin, () -> { if (dirty) save(); }, 2400L, 2400L);
        Bukkit.getScheduler().runTaskTimer(plugin, this::updateHologramTexts, 100L, 1200L);
        // leaderboards flip through the modes that have been played (unless a mode is picked, then they stay on it)
        long cycle = Math.max(0, plugin.getConfig().getInt("leaderboard-cycle-seconds", 8));
        if (cycle > 0) Bukkit.getScheduler().runTaskTimer(plugin, () -> { holoFrame++; updateHologramTexts(); }, 100L + cycle * 20L, cycle * 20L);
    }

    // ------------------------------------------------------------------ storage

    private void load() {
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection ps = y.getConfigurationSection("players");
        if (ps == null) return;
        for (String key : ps.getKeys(false)) {
            UUID id;
            try {
                id = UUID.fromString(key);
            } catch (IllegalArgumentException ex) {
                continue;
            }
            ConfigurationSection p = ps.getConfigurationSection(key);
            if (p == null) continue;
            Entry e = new Entry();
            e.name = p.getString("name", "?");
            for (String mode : p.getKeys(false)) {
                if (mode.equals("name")) continue;
                ConfigurationSection m = p.getConfigurationSection(mode);
                if (m == null) continue;
                for (Stat s : Stat.values()) {
                    String k = s.name().toLowerCase(Locale.ROOT);
                    if (m.contains(k)) e.set(mode, s, m.getInt(k));
                }
            }
            data.put(id, e);
        }
    }

    /** After a game: save, refresh floating boards right away. */
    public void gameDone() {
        save();
        updateHologramTexts();
    }

    public void save() {
        YamlConfiguration y = new YamlConfiguration();
        for (Map.Entry<UUID, Entry> en : data.entrySet()) {
            String base = "players." + en.getKey();
            y.set(base + ".name", en.getValue().name);
            for (Map.Entry<String, Map<Stat, Long>> m : en.getValue().modes.entrySet()) {
                for (Map.Entry<Stat, Long> s : m.getValue().entrySet()) {
                    y.set(base + "." + m.getKey() + "." + s.getKey().name().toLowerCase(Locale.ROOT), s.getValue());
                }
            }
        }
        dirty = false;
        try {
            y.save(file);
        } catch (IOException ex) {
            plugin.getLogger().warning("Couldn't save stats.yml: " + ex.getMessage());
        }
    }

    public Entry entry(UUID id, String name) {
        Entry e = data.computeIfAbsent(id, k -> new Entry());
        if (name != null) e.name = name;
        return e;
    }

    public Entry find(String name) {
        for (Entry e : data.values()) if (e.name != null && e.name.equalsIgnoreCase(name)) return e;
        return null;
    }

    // ------------------------------------------------------------------ recording

    public void add(UUID id, String name, String mode, Stat s, long amt) {
        entry(id, name).add(mode, s, amt);
        dirty = true;
    }

    public void max(UUID id, String name, String mode, Stat s, long v) {
        Entry e = entry(id, name);
        if (v > e.get(mode, s)) e.set(mode, s, v);
        dirty = true;
    }

    /** Called once per player at the end of a counted game. */
    /** Speedrun personal best (lower is better). */
    public void bestTime(UUID id, String name, String mode, int seconds) {
        Entry e = entry(id, name);
        long cur = e.get(mode, Stat.BEST_TIME);
        if (cur <= 0 || seconds < cur) {
            e.set(mode, Stat.BEST_TIME, seconds);
            Player p = Bukkit.getPlayer(id);
            if (p != null) p.sendMessage("§b§l✦ New personal best: §f" + Msg.time(seconds) + (cur > 0 ? " §7(was " + Msg.time((int) cur) + ")" : ""));
        }
        dirty = true;
    }

    public void finishGame(UUID id, String name, String mode, boolean won, int placement, int kills, int seconds) {
        Entry e = entry(id, name);
        e.add(mode, Stat.TIME, seconds);
        if (placement > 0) {
            e.add(mode, Stat.PLACE_SUM, placement);
            if (placement <= 3) e.add(mode, Stat.TOP3, 1);
        }
        if (kills > e.get(mode, Stat.BEST_KILLS)) e.set(mode, Stat.BEST_KILLS, kills);
        if (won) {
            e.add(mode, Stat.WINS, 1);
            long streak = e.get(mode, Stat.WIN_STREAK) + 1;
            e.set(mode, Stat.WIN_STREAK, streak);
            if (streak > e.get(mode, Stat.BEST_STREAK)) e.set(mode, Stat.BEST_STREAK, streak);
        } else {
            e.set(mode, Stat.WIN_STREAK, 0);
        }
        dirty = true;
    }

    // ------------------------------------------------------------------ leaderboards

    public static class Row {
        public final UUID id;
        public final String name;
        public final double value;

        Row(UUID id, String name, double value) {
            this.id = id;
            this.name = name;
            this.value = value;
        }
    }

    public List<Row> top(Board b, String mode, int limit) {
        List<Row> rows = new ArrayList<>();
        for (Map.Entry<UUID, Entry> en : data.entrySet()) {
            Entry e = en.getValue();
            if (e.get(mode, Stat.GAMES) < Math.max(1, b.minGames)) continue;
            double v = b.of(e, mode);
            if ((b.hideZero || b.ascending) && v <= 0) continue;
            rows.add(new Row(en.getKey(), e.name, v));
        }
        if (b.ascending) rows.sort((a, c) -> Double.compare(a.value, c.value));
        else rows.sort((a, c) -> Double.compare(c.value, a.value));
        return rows.size() > limit ? rows.subList(0, limit) : rows;
    }

    /** 1-based rank, or 0 if not on the board. */
    public int rank(UUID id, Board b, String mode) {
        List<Row> all = top(b, mode, Integer.MAX_VALUE);
        for (int i = 0; i < all.size(); i++) if (all.get(i).id.equals(id)) return i + 1;
        return 0;
    }

    // ------------------------------------------------------------------ /stats

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (cmd.getName().equalsIgnoreCase("leaderboard")) {
            if (sender instanceof Player p) plugin.menus().openLeaderboard(p, boardsFor(menuMode(p)).get(0), menuMode(p));
            return true;
        }
        UUID id;
        Entry e;
        if (args.length > 0) {
            e = find(args[0]);
            if (e == null) {
                sender.sendMessage(Msg.SYS + "§cNo stats for " + args[0] + " yet.");
                return true;
            }
            id = null;
            for (Map.Entry<UUID, Entry> en : data.entrySet()) if (en.getValue() == e) id = en.getKey();
        } else if (sender instanceof Player p) {
            id = p.getUniqueId();
            e = entry(id, p.getName());
        } else {
            sender.sendMessage("Usage: /stats <player>");
            return true;
        }
        sender.sendMessage(" ");
        sender.sendMessage("§a§l" + e.name + "'s Stats");
        for (Map.Entry<String, String> mode : MODES.entrySet()) {
            String m = mode.getKey();
            if (!shownModes().contains(m)) continue;
            long games = e.get(m, Stat.GAMES);
            if (games == 0 && !m.equals("all")) continue;
            sender.sendMessage("§6" + mode.getValue() + "§7:");
            if (m.equals("zombies")) {
                sender.sendMessage("  §fGames §a" + games + " §8• §fHighest Round §a" + e.get(m, Stat.BEST_ROUND));
                sender.sendMessage("  §fKills §a" + e.get(m, Stat.KILLS) + " §8• §fHeadshots §a" + e.get(m, Stat.HEADSHOTS)
                        + " §8• §fBest Kills §a" + e.get(m, Stat.BEST_KILLS));
                sender.sendMessage("  §fDowns §a" + e.get(m, Stat.DOWNS) + " §8• §fRevives §a" + e.get(m, Stat.REVIVES)
                        + " §8• §fDeaths §a" + e.get(m, Stat.DEATHS));
                sender.sendMessage("  §fTime §a" + Msg.time((int) e.get(m, Stat.TIME)));
                continue;
            }
            sender.sendMessage("  §fWins §a" + e.get(m, Stat.WINS) + " §8• §fGames §a" + games
                    + " §8• §fWin % §a" + Board.WINRATE.format(Board.WINRATE.of(e, m)));
            if (m.equals("partygames")) {
                long placeSum = e.get(m, Stat.PLACE_SUM);
                String avg = games <= 0 ? "-" : String.format(Locale.ROOT, "%.1f", (double) placeSum / games);
                sender.sendMessage("  §fStars §6" + e.get(m, Stat.STARS) + "★ §8• §fBest Game §6" + e.get(m, Stat.BEST_STARS)
                        + "★ §8• §fMinigames Won §a" + e.get(m, Stat.MINIGAME_WINS));
                sender.sendMessage("  §fTop 3s §a" + e.get(m, Stat.TOP3) + " §8• §fAvg Place §a" + avg
                        + " §8• §fWin Streak §a" + e.get(m, Stat.WIN_STREAK) + " §7(best " + e.get(m, Stat.BEST_STREAK) + ")");
                sender.sendMessage("  §fTime §a" + Msg.time((int) e.get(m, Stat.TIME)));
                continue;
            }
            if (m.equals("hideandseek")) {
                sender.sendMessage("  §fHiders Found §a" + e.get(m, Stat.KILLS) + " §8• §fTimes Found §a" + e.get(m, Stat.DEATHS)
                        + " §8• §fBest Finds §a" + e.get(m, Stat.BEST_KILLS));
                sender.sendMessage("  §fSurvived as Hider §a" + e.get(m, Stat.SURVIVED) + " §8• §fTaunts §a" + e.get(m, Stat.TAUNTS));
                sender.sendMessage("  §fWin Streak §a" + e.get(m, Stat.WIN_STREAK) + " §7(best " + e.get(m, Stat.BEST_STREAK) + ")"
                        + " §8• §fTime §a" + Msg.time((int) e.get(m, Stat.TIME)));
            } else if (m.equals("football")) {
                sender.sendMessage("  §fTouchdowns §a" + e.get(m, Stat.TOUCHDOWNS) + " §8• §fPass Yds §a" + e.get(m, Stat.PASS_YARDS)
                        + " §8• §fRec Yds §a" + e.get(m, Stat.REC_YARDS));
                sender.sendMessage("  §fTackles §a" + e.get(m, Stat.TACKLES) + " §8• §fInterceptions §a" + e.get(m, Stat.INTERCEPTIONS));
            } else if (m.equals("baseball")) {
                sender.sendMessage("  §fRuns §a" + e.get(m, Stat.RUNS) + " §8• §fHits §a" + e.get(m, Stat.HITS)
                        + " §8• §fHome Runs §a" + e.get(m, Stat.HOME_RUNS) + " §8• §fStrikeouts §a" + e.get(m, Stat.STRIKEOUTS));
            } else {
                sender.sendMessage("  §fKills §a" + e.get(m, Stat.KILLS) + " §8• §fDeaths §a" + e.get(m, Stat.DEATHS)
                        + "");
                long placeSum = e.get(m, Stat.PLACE_SUM);
                // football, baseball, zombies and hide and seek have no finishing places
                long placed = games - (m.equals("all") ? e.get("football", Stat.GAMES) + e.get("zombies", Stat.GAMES)
                        + e.get("hideandseek", Stat.GAMES) + e.get("baseball", Stat.GAMES) : 0);
                String avg = placed <= 0 ? "-" : String.format(Locale.ROOT, "%.1f", (double) placeSum / placed);
                sender.sendMessage("  §fTop 3s §a" + e.get(m, Stat.TOP3) + " §8• §fAvg Place §a" + avg
                        + " §8• §fBest Kills §a" + e.get(m, Stat.BEST_KILLS));
                sender.sendMessage("  §fWin Streak §a" + e.get(m, Stat.WIN_STREAK) + " §7(best " + e.get(m, Stat.BEST_STREAK) + ")"
                        + " §8• §fTime §a" + Msg.time((int) e.get(m, Stat.TIME)));
                if (m.equals("chaos")) sender.sendMessage("  §fBlocks Broken §a" + e.get(m, Stat.BLOCKS));
                if (e.get(m, Stat.BEST_TIME) > 0) sender.sendMessage("  §f" + (m.equals("chaos") ? "Fastest Dragon" : "Best Speedrun") + " §b" + Msg.time((int) e.get(m, Stat.BEST_TIME)));
            }
            if (m.equals("football") || m.equals("baseball")) sender.sendMessage("  §fWin Streak §a" + e.get(m, Stat.WIN_STREAK) + " §7(best "
                    + e.get(m, Stat.BEST_STREAK) + ") §8• §fTime §a" + Msg.time((int) e.get(m, Stat.TIME)));
            if (id != null && m.equals("all")) {
                int r = rank(id, Board.WINS, "all");
                if (r > 0) sender.sendMessage("  §7Rank §e#" + r + " §7in wins");
            }
        }
        sender.sendMessage(" ");
        return true;
    }

    // ------------------------------------------------------------------ waiting area sidebar

    public void lobbyBoard(Player p) {
        Entry e = entry(p.getUniqueId(), p.getName());
        Scoreboard sb = Bukkit.getScoreboardManager().getNewScoreboard();
        Objective o = sb.registerNewObjective("lgstats", "dummy", "§a§lLETTUCE GAMES");
        o.setDisplaySlot(DisplaySlot.SIDEBAR);
        try {
            o.numberFormat(io.papermc.paper.scoreboard.numbers.NumberFormat.blank());
        } catch (Throwable ignored) {
        }
        List<String> lines = new ArrayList<>();
        lines.add(" ");
        lines.add("§6§lYour Stats");
        lines.add("§fWins: §a" + e.get("all", Stat.WINS));
        lines.add("§fKills: §a" + e.get("all", Stat.KILLS));
        lines.add("§fTop 3s: §a" + e.get("all", Stat.TOP3));
        lines.add("§fGames: §a" + e.get("all", Stat.GAMES));
        lines.add("§fWin Streak: §a" + e.get("all", Stat.WIN_STREAK));
        lines.add("  ");
        int r = rank(p.getUniqueId(), Board.WINS, "all");
        lines.add("§fRank: " + (r > 0 ? "§e#" + r : "§7unranked"));
        lines.add("   ");
        lines.add("§e/lb §7leaderboards");
        lines.add("§aplay.foldedlettuce.xyz");
        ChatColor[] cc = ChatColor.values();
        for (int i = 0; i < lines.size(); i++) {
            String entry = cc[i].toString() + "§r";
            Team t = sb.registerNewTeam("l" + i);
            t.addEntry(entry);
            t.setPrefix(lines.get(i));
            o.getScore(entry).setScore(lines.size() - i);
        }
        p.setScoreboard(sb);
    }

    // ------------------------------------------------------------------ holograms

    private static final String HOLO_TAG = "lg_leaderboard";

    public void addHologram(Location l, Board b) {
        List<String> list = new ArrayList<>(plugin.getConfig().getStringList("leaderboard-holograms"));
        list.add(l.getWorld().getName() + "," + l.getX() + "," + (l.getY() + 2.2) + "," + l.getZ() + "," + b.name());
        plugin.getConfig().set("leaderboard-holograms", list);
        plugin.saveConfig();
        refreshHolograms();
    }

    /** Removes holograms within 4 blocks. Returns how many. */
    public int removeHologramsNear(Location l) {
        List<String> keep = new ArrayList<>();
        int removed = 0;
        for (String s : plugin.getConfig().getStringList("leaderboard-holograms")) {
            Location h = parse(s);
            if (h != null && h.getWorld().equals(l.getWorld()) && h.distanceSquared(l) < 36) removed++;
            else keep.add(s);
        }
        plugin.getConfig().set("leaderboard-holograms", keep);
        plugin.saveConfig();
        refreshHolograms();
        return removed;
    }

    private Location parse(String s) {
        String[] p = s.split(",");
        if (p.length < 5) return null;
        World w = Bukkit.getWorld(p[0]);
        if (w == null) return null;
        try {
            return new Location(w, Double.parseDouble(p[1]), Double.parseDouble(p[2]), Double.parseDouble(p[3]));
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private int holoFrame = 0;

    /** "All Games" first, then every mode somebody has actually played. */
    private List<String> playedModes() {
        List<String> out = new ArrayList<>();
        out.add("all");
        for (String m : shownModes()) {
            if (m.equals("all")) continue;
            for (Entry e : data.values()) {
                if (e.get(m, Stat.GAMES) > 0) {
                    out.add(m);
                    break;
                }
            }
        }
        return out;
    }

    /**
     * The stats section for the game mode currently picked in the waiting area, so the boards match what's about to be
     * played. Null when there's no single picked mode (parties on, or nobody has been on yet).
     */
    public String selectedMode() {
        PartyManager pm = plugin.parties();
        Party g = pm == null ? null : pm.global();
        if (g == null) return null;
        return MODES.containsKey(g.mode.key) ? g.mode.key : null;
    }

    /** Where a /lb menu opens for this player: their group's picked mode, or All Games. */
    public String menuMode(Player p) {
        Party party = plugin.parties() == null ? null : plugin.parties().get(p);
        String key = party == null ? selectedMode() : party.mode.key;
        return key != null && shownModes().contains(key) ? key : "all";
    }

    private String holoText(Board role, List<String> modes) {
        String picked = selectedMode();
        // a picked mode pins the boards on it, otherwise they flip through the played modes
        String mode = picked != null ? picked : modes.get(Math.floorMod(holoFrame, modes.size()));
        // each hologram shows the stat that fits the mode: fastest time for Speedrun, touchdowns for Football and so on
        Board b = resolve(role, mode);
        StringBuilder text = new StringBuilder("§6§l" + (b.ascending ? "" : "TOP ") + boardName(b, mode).toUpperCase(Locale.ROOT) + "\n§7" + MODES.get(mode));
        if (picked == null && modes.size() > 1) text.append(" §8(").append(modes.indexOf(mode) + 1).append("/").append(modes.size()).append(")");
        text.append("\n");
        List<Row> rows = top(b, mode, 10);
        if (rows.isEmpty()) text.append("\n§7No data yet");
        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            String c = i == 0 ? "§6" : i == 1 ? "§f" : i == 2 ? "§c" : "§7";
            text.append("\n").append(c).append(i + 1).append(". §f").append(r.name).append(" §8- §e").append(b.format(r.value));
        }
        return text.toString();
    }

    private static Board holoBoard(Iterable<String> tags) {
        for (String tg : tags) {
            if (tg.startsWith("lgb_")) {
                try {
                    return Board.valueOf(tg.substring(4));
                } catch (IllegalArgumentException ignored) {
                }
            }
        }
        return null;
    }

    /** Rewrites the text on the floating boards in place (no flicker). Respawns them if any went missing. */
    public void updateHologramTexts() {
        int want = 0;
        for (String s : plugin.getConfig().getStringList("leaderboard-holograms")) if (parse(s) != null) want++;
        List<TextDisplay> have = new ArrayList<>();
        for (World w : Bukkit.getWorlds()) {
            for (TextDisplay td : w.getEntitiesByClass(TextDisplay.class)) {
                if (td.getScoreboardTags().contains(HOLO_TAG)) have.add(td);
            }
        }
        if (have.size() != want) {
            refreshHolograms();
            return;
        }
        List<String> modes = playedModes();
        for (TextDisplay td : have) {
            Board b = holoBoard(td.getScoreboardTags());
            if (b != null) td.setText(holoText(b, modes));
        }
    }

    public void refreshHolograms() {
        // clear old ones, then spawn fresh (they're not saved with the world)
        for (World w : Bukkit.getWorlds()) {
            for (TextDisplay td : w.getEntitiesByClass(TextDisplay.class)) {
                if (td.getScoreboardTags().contains(HOLO_TAG)) td.remove();
            }
        }
        List<String> modes = playedModes();
        for (String s : plugin.getConfig().getStringList("leaderboard-holograms")) {
            Location l = parse(s);
            if (l == null) continue;
            Board b;
            try {
                b = Board.valueOf(s.substring(s.lastIndexOf(',') + 1));
            } catch (IllegalArgumentException ex) {
                continue;
            }
            l.getWorld().addPluginChunkTicket(l.getBlockX() >> 4, l.getBlockZ() >> 4, plugin);
            TextDisplay td = l.getWorld().spawn(l, TextDisplay.class);
            td.setText(holoText(b, modes));
            td.setBillboard(Display.Billboard.CENTER);
            td.setPersistent(false);
            td.addScoreboardTag(HOLO_TAG);
            td.addScoreboardTag("lgb_" + b.name());
        }
    }
}
