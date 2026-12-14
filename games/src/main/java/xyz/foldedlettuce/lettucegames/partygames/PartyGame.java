package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Bukkit;
import org.bukkit.DyeColor;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.Material;
import org.bukkit.entity.Display;
import org.bukkit.entity.TextDisplay;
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
    private static final int INTRO = 200, RESULTS = 100, FINAL = 280;
    /** z of the arenas built in code, well away from the saved maps */
    private static final int BUILT_Z = 20000;
    private static final String BAR = "§a§l" + "▬".repeat(64);
    private static final String RESULTS_MAP = "results";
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
    private ArenaMaps.Paster paster;
    /** maps already played on, which need placing again before another round */
    private final java.util.Set<Kind> used = java.util.EnumSet.noneOf(Kind.class);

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

    /** A game message with no prefix. */
    void say(String msg) {
        for (Player p : online()) p.sendMessage(msg);
    }

    /** Cuts the clock down to this many seconds. */
    void shorten(int seconds) {
        if (timeLeft > seconds) {
            timeLeft = seconds;
            roundTime = seconds;
        }
    }

    /** Pads a line so it sits in the middle of chat. */
    static String centered(String s) {
        int width = 0;
        boolean bold = false, code = false;
        for (char c : s.toCharArray()) {
            if (c == '§') {
                code = true;
            } else if (code) {
                code = false;
                bold = c == 'l' || bold && "klmno".indexOf(c) >= 0;
            } else {
                int w = "i!.,:;|'".indexOf(c) >= 0 ? 2 : c == 'l' ? 3 : "It[] ".indexOf(c) >= 0 ? 4
                        : "fk\"()<>{}".indexOf(c) >= 0 ? 5 : 6;
                width += bold && c != ' ' ? w + 1 : w;
            }
        }
        return " ".repeat(Math.max(0, (320 - width) / 2 / 4)) + s;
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
        TextDisplay label = labels.remove(uid);
        if (label != null) label.remove();
        stars.remove(uid);
        BossBar bar = bars.remove(uid);
        if (bar != null) bar.removeAll();
        p.leaveVehicle();
        if (phase == Phase.OVER) return;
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
        broadcast("§d§lParty Games! §7" + lineup.size() + " games, stars for the top 3 of each.");
        broadcast("§73 stars for 1st, 2 for 2nd, 1 for 3rd. Most stars at the end wins. §c/leave §7to quit.");
        paster = new ArenaMaps.Paster(plugin, world);
        for (Kind k : lineup) {
            if (!k.usesMap()) continue;
            for (int c = 0; c < k.copies(stars.size()); c++) paster.add(k.id(), c);
        }
        if (ArenaMaps.exists(plugin, RESULTS_MAP)) paster.add(RESULTS_MAP, 0);
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::run, 1L, 1L);
        nextRound();
    }

    void stop() {
        if (task != null) task.cancel();
        task = null;
        if (current != null) online().forEach(current::release);
        bars.values().forEach(BossBar::removeAll);
        bars.clear();
    }

    /** The big timer and score across the top of the screen. */
    private final Map<UUID, BossBar> bars = new HashMap<>();
    private int roundTime = 1;

    private void bars() {
        for (Player p : online()) {
            UUID id = p.getUniqueId();
            String title = null;
            double progress = 1;
            if (current != null && phase == Phase.INTRO) {
                int left = Math.max(1, (INTRO - phaseTicks + 19) / 20);
                title = "§e§l" + current.kind().display + " starts in §c§l" + left + " §e§lsecond" + (left == 1 ? "!" : "s!");
                progress = Math.max(0, Math.min(1, (INTRO - phaseTicks) / (double) INTRO));
            } else if (current != null && phase == Phase.PLAY && current.seconds() > 0) {
                String own = current.barTitle(id, Math.max(0, timeLeft));
                if (own == null) {
                    int value = current.barValue(Math.max(0, timeLeft));
                    title = "§6§l" + current.barLabel() + (value < 0 ? "" : ": §c§l" + value);
                } else if (!own.isEmpty()) {
                    title = own;
                }
                progress = Math.max(0, Math.min(1, timeLeft / (double) roundTime));
            }
            BossBar bar = bars.computeIfAbsent(id, k -> Bukkit.createBossBar("", BarColor.PINK, BarStyle.SOLID));
            if (!bar.getPlayers().contains(p)) bar.addPlayer(p);
            bar.setVisible(title != null);
            if (title == null) continue;
            bar.setTitle(title);
            bar.setProgress(progress);
        }
    }

    private void nextRound() {
        if (current != null) {
            online().forEach(current::release);
            current.cleanup();
            if (current.kind().usesMap()) used.add(current.kind());
            current = null;
        }
        round++;
        if (round >= lineup.size()) {
            showFinal();
            return;
        }
        Kind k = lineup.get(round);
        say("§eThe next game will begin in §c10s§e! Prepare yourselves!");
        phase = Phase.LOADING;
        phaseTicks = 0;
        if (k.usesMap()) {
            for (int c = k.copies(stars.size()) - 1; c >= 0; c--) {
                if (used.contains(k)) paster.redo(k.id(), c);
                else paster.add(k.id(), c);
                paster.hurry(k.id(), c);
            }
        } else {
            intro();
        }
    }

    /** Waits for the round's map to finish being placed. */
    private void loading() {
        if (round < 0 || round >= lineup.size()) return;
        Kind k = lineup.get(round);
        for (int c = 0; c < k.copies(stars.size()); c++) {
            if (paster.failed(k.id(), c)) {
                broadcast("§cCouldn't load the " + k.display + " map, skipping it.");
                nextRound();
                return;
            }
            if (!paster.ready(k.id(), c)) return;
        }
        intro();
    }

    private void intro() {
        Kind k = lineup.get(round);
        current = k.usesMap() ? k.factory.make(this, 0, 0, 0) : k.factory.make(this, (round + 1) * SPACING, 100, BUILT_Z);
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
            p.addPotionEffect(new org.bukkit.potion.PotionEffect(org.bukkit.potion.PotionEffectType.BLINDNESS, 2, 0, false, false, false));
            p.teleport(current.spawn(i, n));
        }
        say(BAR);
        say(centered("§f§l" + k.display));
        say("");
        for (String line : k.howTo) say(centered("§e§l" + line));
        say("");
        say(BAR);
        sidebar();
        bars();
    }

    private void startPlay() {
        phase = Phase.PLAY;
        phaseTicks = 0;
        timeLeft = current.seconds() * manager.timeScale() / 100;
        roundTime = Math.max(1, timeLeft);
        for (UUID uid : current.players) {
            Player p = Bukkit.getPlayer(uid);
            if (p != null) current.begin(p);
        }
        bars();
    }

    private final List<UUID> roundWinners = new ArrayList<>();

    private void endRound() {
        current.end();
        phase = Phase.RESULTS;
        phaseTicks = 0;
        roundWinners.clear();
        List<List<UUID>> rank = current.ranking();
        String[] places = {"  §e1st    §7(§e✮§e✮§e✮§7) - ", "  §62nd    §7(  §e✮§e✮§7) - ", "  §c3rd    §7(    §e✮§7) - "};
        List<List<String>> lines = new ArrayList<>(List.of(new ArrayList<>(), new ArrayList<>(), new ArrayList<>()));
        int pos = 1;
        for (List<UUID> group : rank) {
            int earn = Math.max(0, 4 - pos);
            for (UUID uid : group) {
                if (!stars.containsKey(uid)) continue;
                stars.merge(uid, earn, Integer::sum);
                if (pos == 1) {
                    roundWins.merge(uid, 1, Integer::sum);
                    roundWinners.add(uid);
                }
                if (pos <= 3) lines.get(pos - 1).add(name(uid));
            }
            pos += group.size();
        }
        for (Player p : online()) {
            current.release(p);
            p.leaveVehicle();
            p.setGameMode(GameMode.ADVENTURE);
            p.getInventory().clear();
            p.setFireTicks(0);
            p.setAllowFlight(true);
            p.setFlying(true);
        }
        for (Player p : online()) {
            p.sendMessage(BAR);
            p.sendMessage(centered("§f§l" + current.kind().display));
            p.sendMessage("");
            for (int i = 0; i < 3; i++) {
                if (!lines.get(i).isEmpty()) p.sendMessage(places[i] + String.join("§7, ", lines.get(i)));
            }
            p.sendMessage("");
            p.sendMessage("  §fYou have " + stars.getOrDefault(p.getUniqueId(), 0) + "§8 x §e✮§f.");
            p.sendMessage("");
            p.sendMessage(BAR);
        }
    }

    /** Fireworks, and cats for whoever won the round. */
    private void celebrate() {
        for (UUID uid : roundWinners) {
            Player p = Bukkit.getPlayer(uid);
            if (p == null || !p.getWorld().equals(world)) continue;
            Location l = p.getLocation();
            world.spawn(l, org.bukkit.entity.Firework.class, f -> {
                org.bukkit.inventory.meta.FireworkMeta m = f.getFireworkMeta();
                m.addEffect(org.bukkit.FireworkEffect.builder().withColor(color(uid).getColor()).build());
                m.setPower(1);
                f.setFireworkMeta(m);
            });
            world.spawn(l, org.bukkit.entity.Cat.class, c -> {
                c.setInvulnerable(true);
                c.setRemoveWhenFarAway(false);
                c.setPersistent(false);
            });
            world.playSound(l, "minecraft:entity.cat.ambient", 4f, 1.587f);
        }
    }

    /** Top three on the map's little podium, everyone else spread out in front of it. */
    private void toResultsMap(List<Map.Entry<UUID, Integer>> order) {
        finalSpot = new Location(world, 442.5, 172, 1888.5, 0f, 0f);
        double[][] podium = {{443.5, 173}, {444.5, 172.5}, {442.5, 172.5}};
        int other = 0;
        for (int i = 0; i < order.size(); i++) {
            Player p = Bukkit.getPlayer(order.get(i).getKey());
            if (p == null) continue;
            p.leaveVehicle();
            p.setGameMode(GameMode.ADVENTURE);
            p.getInventory().clear();
            p.setFlying(false);
            p.setAllowFlight(false);
            p.setFallDistance(0f);
            p.setVelocity(new org.bukkit.util.Vector());
            if (i < 3) {
                p.teleport(new Location(world, podium[i][0], podium[i][1], 1894.5, 180f, 0f));
            } else {
                p.teleport(finalSpot.clone().add((other % 5 - 2) * 1.5, 0, -(other / 5) * 1.5));
                other++;
            }
        }
    }

    /** Where players stand once it's all over. */
    Location finalSpot;

    /** A podium far from every arena, so nobody is left falling through the void. */
    private void buildPodium(List<Map.Entry<UUID, Integer>> order) {
        int ox = (lineup.size() + 2) * SPACING, oy = 100;
        for (int x = -12; x <= 12; x++) {
            for (int z = -12; z <= 12; z++) {
                double d = Math.sqrt(x * x + z * z);
                if (d > 12.5) continue;
                world.getBlockAt(ox + x, oy - 1, BUILT_Z + z).setType(d > 10.5 ? Material.PURPUR_BLOCK : Material.SMOOTH_QUARTZ, false);
                if (d > 11.4) for (int y = 0; y < 3; y++) world.getBlockAt(ox + x, oy + y, BUILT_Z + z).setType(y == 0 ? Material.PURPLE_STAINED_GLASS : Material.BARRIER, false);
            }
        }
        int[] xs = {0, 3, -3};
        int[] heights = {3, 2, 1};
        Material[] blocks = {Material.GOLD_BLOCK, Material.IRON_BLOCK, Material.COPPER_BLOCK};
        for (int i = 0; i < 3; i++)
            for (int x = -1; x <= 1; x++)
                for (int z = 3; z <= 5; z++)
                    for (int y = 0; y < heights[i]; y++) world.getBlockAt(ox + xs[i] + x, oy + y, BUILT_Z + z).setType(blocks[i], false);
        finalSpot = new Location(world, ox + 0.5, oy, BUILT_Z - 5.5, 0f, 0f);
        int other = 0;
        for (int i = 0; i < order.size(); i++) {
            Player p = Bukkit.getPlayer(order.get(i).getKey());
            if (p == null) continue;
            p.leaveVehicle();
            p.setGameMode(GameMode.ADVENTURE);
            p.getInventory().clear();
            p.setFlying(false);
            p.setAllowFlight(false);
            p.setFallDistance(0f);
            p.setVelocity(new org.bukkit.util.Vector());
            if (i < 3) p.teleport(new Location(world, ox + xs[i] + 0.5, oy + heights[i], BUILT_Z + 4.5, 180f, 0f));
            else p.teleport(finalSpot.clone().add((other++ % 9) - 4, 0, 0));
        }
    }

    /** Floating score over each player's head. */
    private final Map<UUID, TextDisplay> labels = new HashMap<>();

    private void headLabels() {
        for (UUID id : stars.keySet()) {
            Player p = Bukkit.getPlayer(id);
            TextDisplay d = labels.get(id);
            if (p == null || !p.getWorld().equals(world) || p.isInvisible()) {
                if (d != null) d.remove();
                labels.remove(id);
                continue;
            }
            Location l = p.getLocation().add(0, 2.5, 0);
            l.setYaw(0f);
            l.setPitch(0f);
            if (d == null || !d.isValid()) {
                d = world.spawn(l, TextDisplay.class, t -> {
                    t.setBillboard(Display.Billboard.CENTER);
                    t.setPersistent(false);
                    t.setTeleportDuration(2);
                });
                p.hideEntity(plugin, d);
                labels.put(id, d);
            } else {
                d.teleport(l);
            }
            boolean points = current != null && phase == Phase.PLAY && current.style() == MiniGame.Style.SCORE;
            d.setText(points ? "§a§l" + MiniGame.fmt(current.score.getOrDefault(id, 0.0)) + " pts" : "§6§l" + stars.get(id) + "★");
        }
    }

    private void showFinal() {
        if (phase == Phase.FINAL || phase == Phase.OVER) return;
        phase = Phase.FINAL;
        phaseTicks = 0;
        if (current != null) {
            online().forEach(current::release);
            current.cleanup();
        }
        for (Player p : online()) {
            p.setInvisible(false);
            p.removePotionEffect(org.bukkit.potion.PotionEffectType.NIGHT_VISION);
        }
        List<Map.Entry<UUID, Integer>> order = new ArrayList<>(stars.entrySet());
        order.sort((a, b) -> b.getValue() - a.getValue());
        int place = 0, prev = Integer.MIN_VALUE;
        Map<UUID, Integer> places = new HashMap<>();
        for (int i = 0; i < order.size(); i++) {
            Map.Entry<UUID, Integer> e = order.get(i);
            if (e.getValue() != prev) place = i + 1;
            prev = e.getValue();
            places.put(e.getKey(), place);
        }
        say(BAR);
        say(centered("§f§lParty Games"));
        say("");
        // tied players share a line, and the next line is the next score down
        String[] labels2 = {"§e§l1st Place", "§6§l2nd Place", "§c§l3rd Place"};
        int shown = 0;
        for (int i = 0; i < order.size() && shown < 3; shown++) {
            int total = order.get(i).getValue();
            List<String> who = new ArrayList<>();
            for (; i < order.size() && order.get(i).getValue() == total; i++) who.add(name(order.get(i).getKey()));
            say(centered(labels2[shown] + " §7- " + String.join("§e, ", who) + "§7 - " + total + "§8 x §e✮"));
        }
        say("");
        say(BAR);
        if (ArenaMaps.exists(plugin, RESULTS_MAP) && paster.ready(RESULTS_MAP, 0)) toResultsMap(order);
        else buildPodium(order);
        sidebar();
        bars();
        boolean counts = !test;
        for (UUID uid : stars.keySet()) {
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
        paster.tick();
        headLabels();
        switch (phase) {
            case LOADING -> loading();
            case INTRO -> {
                if (phaseTicks == 5 && current != null) {
                    for (int i = 0; i < current.players.size(); i++) {
                        Player p = Bukkit.getPlayer(current.players.get(i));
                        if (p != null) current.ready(p, i);
                    }
                }
                if (phaseTicks % 20 == 0) {
                    int left = (INTRO - phaseTicks) / 20;
                    if (left >= 1 && current != null) current.introTick(left);
                    if (left >= 1 && left <= 5) {
                        for (Player p : online()) p.playSound(p.getLocation(), "minecraft:block.lever.click", 2f, 1f);
                    }
                    bars();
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
                    if (current.seconds() > 0) timeLeft--;
                    bars();
                }
                if (current.over || current.seconds() > 0 && timeLeft <= 0) endRound();
            }
            case RESULTS -> {
                if (phaseTicks % 20 == 1) celebrate();
                if (phaseTicks >= RESULTS) nextRound();
            }
            case FINAL -> {
                if (finalSpot != null) {
                    for (Player p : online()) if (p.getLocation().getY() < finalSpot.getY() - 20) p.teleport(finalSpot);
                }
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
        String date = java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.ofPattern("MM/dd/yy"));
        boolean ended = phase == Phase.FINAL || current == null && round >= lineup.size();
        for (Player p : online()) {
            UUID me = p.getUniqueId();
            Scoreboard b = Bukkit.getScoreboardManager().getNewScoreboard();
            Team t = b.registerNewTeam("pg");
            t.setOption(Team.Option.COLLISION_RULE, Team.OptionStatus.NEVER);
            for (UUID uid : stars.keySet()) t.addEntry(names.get(uid));
            Objective o = b.registerNewObjective("pg", org.bukkit.scoreboard.Criteria.DUMMY, "§e§lPARTY GAMES");
            o.setDisplaySlot(DisplaySlot.SIDEBAR);
            try {
                o.numberFormat(io.papermc.paper.scoreboard.numbers.NumberFormat.blank());
            } catch (Throwable ignored) {
            }
            List<String> lines = new ArrayList<>();
            lines.add("§7" + date + "  §8" + id);
            lines.add("");
            String game = ended || round < 0 || round >= lineup.size() ? "§7None" : "§a" + lineup.get(round).display;
            lines.add("§fGame:");
            lines.add(game);
            lines.add("");
            List<String> own = current != null && phase == Phase.PLAY ? current.sidebarLines(me) : null;
            if (own != null) {
                lines.addAll(own);
            } else {
                boolean points = current != null && phase == Phase.PLAY && current.style() != MiniGame.Style.SURVIVE;
                List<UUID> order = new ArrayList<>(stars.keySet());
                java.util.function.ToDoubleFunction<UUID> value = uid -> points
                        ? current.score.getOrDefault(uid, 0.0) : stars.getOrDefault(uid, 0);
                order.sort((x, y) -> Double.compare(value.applyAsDouble(y), value.applyAsDouble(x)));
                for (int i = 0; i < order.size(); i++) {
                    UUID uid = order.get(i);
                    if (i >= 3 && !uid.equals(me)) continue;
                    if (i >= 3) lines.add("§f...");
                    lines.add(name(uid) + "§f: §a" + MiniGame.fmt(value.applyAsDouble(uid)) + (points ? "" : "§e✮"));
                }
            }
            lines.add("");
            lines.add("§fGames: §a" + Math.min(round + 1, lineup.size()) + "/" + lineup.size());
            lines.add("§fStars: §a" + stars.getOrDefault(me, 0) + "§e✮");
            lines.add("");
            lines.add("§eplay.foldedlettuce.xyz");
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
