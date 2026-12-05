package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Bukkit;
import org.bukkit.DyeColor;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;
import xyz.foldedlettuce.lettucegames.LettuceGames;
import xyz.foldedlettuce.lettucegames.Mode;
import xyz.foldedlettuce.lettucegames.Msg;
import xyz.foldedlettuce.lettucegames.Stats.Stat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** One Party Games match: a run of minigames, stars for the top three of each, most stars wins. */
public class PartyGame {
    static final String TAG = "§d§lPARTY §8» §7";
    /** blocks between arenas: further than anyone can see (32 chunks) plus the longest arena */
    private static final int SPACING = 1600;
    private static final int INTRO = 100, RESULTS = 100, FINAL = 200;
    private static final DyeColor[] COLORS = {DyeColor.RED, DyeColor.BLUE, DyeColor.LIME, DyeColor.YELLOW, DyeColor.ORANGE,
            DyeColor.PURPLE, DyeColor.CYAN, DyeColor.MAGENTA, DyeColor.PINK, DyeColor.LIGHT_BLUE, DyeColor.GREEN,
            DyeColor.BROWN, DyeColor.BLACK, DyeColor.GRAY, DyeColor.LIGHT_GRAY};

    enum Phase { LOADING, INTRO, PLAY, RESULTS, FINAL, OVER }

    final LettuceGames plugin;
    final PartyGamesManager manager;
    World world;
    final String id = Long.toString(System.currentTimeMillis() % 1_000_000_000L, 36);
    /** stars per player, in join order */
    final Map<UUID, Integer> stars = new LinkedHashMap<>();
    final Map<UUID, Integer> roundWins = new HashMap<>();
    private final Map<UUID, String> names = new HashMap<>();
    private final Map<UUID, DyeColor> colors = new HashMap<>();
    final List<Kind> lineup;
    /** solo admin test: the round doesn't end just because one player is left */
    final boolean test;
    int round = -1;
    MiniGame current;
    Phase phase = Phase.LOADING;
    private int phaseTicks;
    private int timeLeft;
    private BukkitTask task;
    private final long startedAt = System.currentTimeMillis();
    private final int starters;

    PartyGame(LettuceGames plugin, PartyGamesManager manager, List<Player> joining, List<Kind> lineup, boolean test) {
        this.plugin = plugin;
        this.manager = manager;
        this.lineup = lineup;
        this.test = test;
        int i = 0;
        for (Player p : joining) {
            stars.put(p.getUniqueId(), 0);
            names.put(p.getUniqueId(), p.getName());
            colors.put(p.getUniqueId(), COLORS[i++ % COLORS.length]);
        }
        starters = joining.size();
    }

    // ------------------------------------------------------------------ players

    DyeColor color(UUID id) {
        return colors.getOrDefault(id, DyeColor.WHITE);
    }

    String chat(UUID id) {
        return switch (color(id)) {
            case RED -> "§c";
            case BLUE -> "§9";
            case LIME -> "§a";
            case YELLOW -> "§e";
            case ORANGE -> "§6";
            case PURPLE -> "§5";
            case CYAN -> "§3";
            case MAGENTA, PINK -> "§d";
            case LIGHT_BLUE -> "§b";
            case GREEN -> "§2";
            case BROWN, GRAY -> "§8";
            case BLACK -> "§0";
            default -> "§7";
        };
    }

    String name(UUID id) {
        return chat(id) + names.getOrDefault(id, "?");
    }

    List<Player> online() {
        List<Player> l = new ArrayList<>();
        for (UUID id : stars.keySet()) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) l.add(p);
        }
        return l;
    }

    boolean has(UUID id) {
        return stars.containsKey(id);
    }

    void broadcast(String msg) {
        for (Player p : online()) p.sendMessage(TAG + msg);
    }

    private void title(String a, String b, int stay) {
        for (Player p : online()) p.sendTitle(a, b, 5, stay, 10);
    }

    private void sound(String key, float pitch) {
        for (Player p : online()) p.playSound(p.getLocation(), "minecraft:" + key, 1f, pitch);
    }

    boolean ended() {
        return phase == Phase.OVER || phase == Phase.FINAL;
    }

    String status() {
        String what = current == null ? "starting" : current.kind().display;
        return "§d" + id + " §7game " + (round + 1) + "/" + lineup.size() + " §f" + what + " §7players §f" + stars.size();
    }

    /** Leaving early counts as a finished game in last place. */
    void remove(Player p) {
        UUID uid = p.getUniqueId();
        if (!stars.containsKey(uid)) return;
        if (phase != Phase.OVER && phase != Phase.FINAL) {
            record(uid, names.get(uid), false, Math.max(starters, stars.size()));
            plugin.stats().gameDone();
            broadcast(name(uid) + " §7left the game.");
        }
        if (current != null) current.drop(uid);
        stars.remove(uid);
        BossBar bar = bars.remove(uid);
        if (bar != null) bar.removeAll();
        p.leaveVehicle();
        if (phase == Phase.LOADING || phase == Phase.OVER) return;
        if (stars.isEmpty()) {
            stop();
            manager.close(this);
        } else if (stars.size() == 1 && !test && phase != Phase.FINAL) {
            broadcast("§eEveryone else left.");
            if (current != null) current.end();
            showFinal();
        }
    }

    // ------------------------------------------------------------------ flow

    void begin() {
        Scoreboard b = Bukkit.getScoreboardManager().getNewScoreboard();
        board = b;
        Team t = b.registerNewTeam("pg");
        t.setOption(Team.Option.COLLISION_RULE, Team.OptionStatus.NEVER);
        for (UUID uid : stars.keySet()) t.addEntry(names.get(uid));
        broadcast("§d§lParty Games! §7" + lineup.size() + " games, stars for the top 3 of each.");
        broadcast("§73 stars for 1st, 2 for 2nd, 1 for 3rd. Most stars at the end wins. §c/leave §7to quit.");
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::run, 1L, 1L);
        nextRound();
    }

    private Scoreboard board;

    void stop() {
        if (task != null) task.cancel();
        task = null;
        bars.values().forEach(BossBar::removeAll);
        bars.clear();
    }

    /** The big timer and score across the top of the screen. */
    private final Map<UUID, BossBar> bars = new HashMap<>();
    private int roundTime = 1;

    private void bars() {
        for (Player p : online()) {
            UUID id = p.getUniqueId();
            BossBar bar = bars.computeIfAbsent(id, k -> Bukkit.createBossBar("", BarColor.PINK, BarStyle.SOLID));
            if (!bar.getPlayers().contains(p)) bar.addPlayer(p);
            String star = "§6§l" + stars.getOrDefault(id, 0) + "★";
            if (current == null || phase == Phase.FINAL) {
                bar.setTitle("§d§lPARTY GAMES §8| " + star);
                bar.setProgress(1);
                continue;
            }
            StringBuilder s = new StringBuilder("§d§l" + current.kind().display);
            double progress = 1;
            BarColor color = BarColor.PINK;
            if (phase == Phase.PLAY) {
                int left = Math.max(0, timeLeft);
                s.append(" §8| §f§lTIME ").append(left <= 10 ? "§c§l" : "§e§l").append(Msg.time(left));
                String you = current.yourLine(id);
                if (you != null) s.append(" §8| §l").append(you);
                else if (current.style() == MiniGame.Style.SURVIVE) s.append(" §8| §f§lALIVE §a§l").append(current.live().size());
                progress = Math.max(0, Math.min(1, left / (double) roundTime));
                color = left <= 10 ? BarColor.RED : left <= 30 ? BarColor.YELLOW : BarColor.GREEN;
            }
            bar.setTitle(s.append(" §8| ").append(star).toString());
            bar.setProgress(progress);
            bar.setColor(color);
        }
    }

    private void nextRound() {
        if (current != null) current.cleanup();
        round++;
        if (round >= lineup.size()) {
            showFinal();
            return;
        }
        Kind k = lineup.get(round);
        current = k.factory.make(this, (round + 1) * SPACING, 100, 0);
        List<UUID> roster = new ArrayList<>();
        for (Player p : online()) roster.add(p.getUniqueId());
        try {
            current.start(roster);
        } catch (RuntimeException e) {
            plugin.getLogger().severe("Party Games couldn't build " + k.display + ": " + e);
            e.printStackTrace();
            broadcast("§cCouldn't set up " + k.display + ", skipping it.");
            current = null;
            nextRound();
            return;
        }
        phase = Phase.INTRO;
        phaseTicks = 0;
        int n = roster.size();
        for (int i = 0; i < n; i++) {
            Player p = Bukkit.getPlayer(roster.get(i));
            if (p == null) continue;
            p.leaveVehicle();
            plugin.resetPlayer(p, current.mode());
            p.setInvisible(false);
            Location spawn = current.spawn(i, n);
            p.teleport(spawn);
            p.setScoreboard(board);
        }
        broadcast(" ");
        broadcast("§d§lGame " + (round + 1) + "/" + lineup.size() + ": §f§l" + k.display);
        for (String line : k.howTo) broadcast("§7" + line);
        title("§d§l" + k.display, "§7Game " + (round + 1) + " of " + lineup.size(), 50);
        sound("block.note_block.chime", 1.2f);
    }

    private void startPlay() {
        phase = Phase.PLAY;
        phaseTicks = 0;
        timeLeft = current.seconds() * manager.timeScale() / 100;
        roundTime = Math.max(1, timeLeft);
        for (UUID uid : current.players) {
            Player p = Bukkit.getPlayer(uid);
            if (p == null) continue;
            current.begin(p);
            p.sendTitle("§a§lGO!", "§7" + current.kind().howTo[0], 0, 25, 5);
        }
        sound("entity.firework_rocket.blast", 1f);
    }

    private void endRound() {
        current.end();
        phase = Phase.RESULTS;
        phaseTicks = 0;
        List<List<UUID>> rank = current.ranking();
        int pos = 1;
        broadcast(" ");
        broadcast("§d§l" + current.kind().display + " results");
        for (List<UUID> group : rank) {
            int earn = Math.max(0, 4 - pos);
            for (UUID uid : group) {
                if (!stars.containsKey(uid)) continue;
                stars.merge(uid, earn, Integer::sum);
                if (pos == 1) roundWins.merge(uid, 1, Integer::sum);
                if (pos <= 3) {
                    String pts = current.style() == MiniGame.Style.SCORE ? " §8(" + MiniGame.fmt(current.score.getOrDefault(uid, 0.0)) + ")" : "";
                    broadcast("§e" + MiniGame.ordinal(pos) + " " + name(uid) + pts + " §6+" + earn + "★");
                }
                Player p = Bukkit.getPlayer(uid);
                if (p != null) {
                    p.sendTitle(pos <= 3 ? "§6§l+" + earn + "★" : "§7" + MiniGame.ordinal(pos),
                            "§7" + MiniGame.ordinal(pos) + " in " + current.kind().display, 5, 50, 10);
                }
            }
            pos += group.size();
        }
        if (rank.isEmpty()) broadcast("§7Nobody placed.");
        for (Player p : online()) {
            p.leaveVehicle();
            if (p.getGameMode() != GameMode.SPECTATOR) p.setGameMode(GameMode.ADVENTURE);
            p.getInventory().clear();
            p.setFireTicks(0);
            p.setAllowFlight(true);
            p.setFlying(true);
        }
        sound("entity.player.levelup", 1f);
    }

    private void showFinal() {
        if (phase == Phase.FINAL || phase == Phase.OVER) return;
        phase = Phase.FINAL;
        phaseTicks = 0;
        if (current != null) current.cleanup();
        List<Map.Entry<UUID, Integer>> order = new ArrayList<>(stars.entrySet());
        order.sort((a, b) -> b.getValue() - a.getValue());
        broadcast(" ");
        broadcast("§d§lFinal standings");
        int place = 0, prev = Integer.MIN_VALUE;
        Map<UUID, Integer> places = new HashMap<>();
        for (int i = 0; i < order.size(); i++) {
            Map.Entry<UUID, Integer> e = order.get(i);
            if (e.getValue() != prev) place = i + 1;
            prev = e.getValue();
            places.put(e.getKey(), place);
            broadcast("§e" + MiniGame.ordinal(place) + " " + name(e.getKey()) + " §6" + e.getValue() + "★"
                    + " §8(" + roundWins.getOrDefault(e.getKey(), 0) + " won)");
        }
        List<String> winners = new ArrayList<>();
        for (UUID uid : stars.keySet()) if (places.get(uid) == 1) winners.add(name(uid));
        String who = String.join("§7, ", winners);
        title("§6§l" + (winners.size() > 1 ? "TIE!" : "WINNER!"), who, 80);
        broadcast("§6§lWinner: " + who);
        sound("ui.toast.challenge_complete", 1f);
        boolean counts = !test;
        for (UUID uid : stars.keySet()) {
            Player p = Bukkit.getPlayer(uid);
            if (p != null) {
                p.leaveVehicle();
                p.setGameMode(GameMode.ADVENTURE);
                p.getInventory().clear();
                p.teleport(world.getSpawnLocation());
            }
            if (counts) record(uid, names.get(uid), places.get(uid) == 1, places.get(uid));
        }
        if (counts) plugin.stats().gameDone();
        else broadcast("§7Test game, stats weren't saved.");
    }

    private void record(UUID uid, String name, boolean won, int place) {
        if (test) return;
        var s = plugin.stats();
        String key = Mode.PARTYGAMES.key;
        s.add(uid, name, key, Stat.GAMES, 1);
        s.finishGame(uid, name, key, won, place, 0, (int) ((System.currentTimeMillis() - startedAt) / 1000));
        s.add(uid, name, key, Stat.STARS, stars.getOrDefault(uid, 0));
        s.add(uid, name, key, Stat.MINIGAME_WINS, roundWins.getOrDefault(uid, 0));
        s.max(uid, name, key, Stat.BEST_STARS, stars.getOrDefault(uid, 0));
    }

    private void run() {
        phaseTicks++;
        switch (phase) {
            case INTRO -> {
                if (phaseTicks == 5 && current != null) {
                    for (int i = 0; i < current.players.size(); i++) {
                        Player p = Bukkit.getPlayer(current.players.get(i));
                        if (p != null) current.ready(p, i);
                    }
                }
                int left = (INTRO - phaseTicks + 19) / 20;
                if (phaseTicks >= INTRO - 60 && (INTRO - phaseTicks) % 20 == 0 && left > 0) {
                    title("§e§l" + left, "§7" + current.kind().display, 15);
                    sound("block.note_block.pling", 1f);
                }
                if (phaseTicks >= INTRO) startPlay();
            }
            case PLAY -> {
                try {
                    current.doTick();
                } catch (RuntimeException e) {
                    plugin.getLogger().severe("Party Games error in " + current.kind().display + ": " + e);
                    e.printStackTrace();
                    current.end();
                }
                if (phaseTicks % 20 == 0) {
                    timeLeft--;
                    if (timeLeft > 0 && timeLeft <= 5) sound("block.note_block.hat", 1.4f);
                    bars();
                }
                if (current.over || timeLeft <= 0) endRound();
            }
            case RESULTS -> {
                if (phaseTicks >= RESULTS) nextRound();
            }
            case FINAL -> {
                if (phaseTicks >= FINAL) {
                    phase = Phase.OVER;
                    stop();
                    manager.close(this);
                }
            }
            default -> {
            }
        }
        if (phaseTicks % 10 == 0 && phase != Phase.OVER) {
            sidebar();
            bars();
        }
    }

    // ------------------------------------------------------------------ sidebar

    private void sidebar() {
        for (Player p : online()) {
            Scoreboard b = Bukkit.getScoreboardManager().getNewScoreboard();
            Team t = b.registerNewTeam("pg");
            t.setOption(Team.Option.COLLISION_RULE, Team.OptionStatus.NEVER);
            for (UUID uid : stars.keySet()) t.addEntry(names.get(uid));
            Objective o = b.registerNewObjective("pg", org.bukkit.scoreboard.Criteria.DUMMY, "§d§lPARTY GAMES");
            o.setDisplaySlot(DisplaySlot.SIDEBAR);
            try {
                o.numberFormat(io.papermc.paper.scoreboard.numbers.NumberFormat.blank());
            } catch (Throwable ignored) {
            }
            List<String> lines = new ArrayList<>();
            lines.add("§7Game " + Math.min(round + 1, lineup.size()) + "/" + lineup.size());
            if (current != null && phase != Phase.FINAL) {
                lines.add("§f" + current.kind().display);
                if (phase == Phase.PLAY) {
                    lines.add("  ");
                    lines.add("§f§lTIME: §e§l" + Msg.time(Math.max(0, timeLeft)));
                }
                String you = current.yourLine(p.getUniqueId());
                if (you != null && phase == Phase.PLAY) lines.add("§l" + you);
            }
            lines.add(" ");
            List<Map.Entry<UUID, Integer>> order = new ArrayList<>(stars.entrySet());
            order.sort((a, c) -> c.getValue() - a.getValue());
            for (int i = 0; i < Math.min(9, order.size()); i++) {
                Map.Entry<UUID, Integer> e = order.get(i);
                String me = e.getKey().equals(p.getUniqueId()) ? "§l" : "";
                lines.add(chat(e.getKey()) + me + names.get(e.getKey()) + " §6" + e.getValue() + "★");
            }
            int score = lines.size();
            java.util.Set<String> seen = new java.util.HashSet<>();
            for (String line : lines) {
                String l = line;
                while (!seen.add(l)) l = l + "§r";
                o.getScore(l).setScore(score--);
            }
            p.setScoreboard(b);
        }
    }
}
