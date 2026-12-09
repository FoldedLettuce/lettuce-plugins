package xyz.foldedlettuce.lettucegames.football;

import xyz.foldedlettuce.lettucegames.Mode;
import xyz.foldedlettuce.lettucegames.Stats.Stat;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.entity.Snowball;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.util.Vector;
import xyz.foldedlettuce.lettucegames.LettuceGames;
import xyz.foldedlettuce.lettucegames.Msg;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * One running football game. Spots are kept as "progress": yards from the offense's own goal line, so 100 is the
 * goal line they're attacking.
 */
class FootballGame {
    static final String TAG = "§a§lFOOTBALL §8» §7";
    private static final int STEP = 1;

    enum Phase { KICKOFF, SET, LIVE, DEAD, OVER }

    enum Call { PASS, PUNT, FIELD_GOAL }

    private final LettuceGames plugin;
    private final FootballManager manager;
    final String map;
    final int halfSeconds;
    private final boolean defenseBoost;
    /** with an odd number of players, this one is on whichever side has the ball */
    UUID allTime;
    /** seconds, 0 is no play clock */
    private final int playClockSeconds;
    /** turf under the painted lines, to put back */
    private final Map<Block, BlockData> painted = new LinkedHashMap<>();
    /** the kick for the extra point after a touchdown, no game clock */
    private boolean tryDown;
    private boolean kneeling;
    private final boolean passInterference;
    /** seconds after the snap the quarterback can't be hit behind the line */
    private final int sackSeconds;
    /** when each player last shoved someone, so spam clicking can't launch them */
    private final Map<UUID, Long> shovedAt = new java.util.HashMap<>();
    /** the quarterback gave the ball to a teammate this play */
    private boolean handedOff;
    /** where the thrown ball has just been, for punch catches */
    private final List<Vector> trail = new ArrayList<>();
    /** the quarterback has crossed the line of scrimmage with the ball: it's a run for the rest of the play */
    private boolean rushing;
    /** earliest tick the ball carrier can take a knee, so a stray sneak right after the snap doesn't end the play */
    private long kneeAllowedAt;
    private long lastTickSound = -1;
    World world;
    private Field field;
    final Map<UUID, Team> players = new LinkedHashMap<>();
    private final Map<Team, Integer> score = new EnumMap<>(Team.class);
    private final Map<Team, Integer> timeouts = new EnumMap<>(Team.class);
    private final Map<Team, Integer> returns = new EnumMap<>(Team.class);
    private BukkitTask task;
    private final FootballShow show;
    private final Map<UUID, Stats> stats = new java.util.HashMap<>();
    /** two players: both on offense, no opponents and no clocks */
    boolean practice;
    /** just watching this halftime show, then the game closes */
    String preview;
    int starters;
    private long startedAt;
    /** whose numbers are on screen: the last player to have the ball */
    private UUID featured;
    /** everyone here has the resource pack, so use its looks and sounds */
    private boolean dressed;

    Phase phase = Phase.DEAD;
    private long tick;
    /** half 3 is overtime */
    private int half = 1;
    private int clock;
    private boolean clockRunning, twoMinuteDone, twoMinuteStop, untimedDown;
    /** the two teams in this game, side A starts toward side 2 of the field */
    Team sideA = Team.WHIZZERS, sideB = Team.CLAUDES;
    private Team offense = sideA, openingReceiver;
    private int down = 1;
    private double los = 10, firstDown = 20;
    private int otPossessions;

    private long phaseEnds;
    private Runnable next;
    private long snapAllowedAt;

    private UUID quarterback, carrier;
    private Call call = Call.PASS;
    private boolean kickReturn, intercepted, caught, thrown;
    private long graceEnds;
    private double lastInBounds;
    private Snowball ball;
    /** setting: a defender's left click bats the ball down (incomplete) */
    boolean batDown;
    private HalftimeShow halftime;
    /** the big hologram scoreboard over midfield, null if it's turned off */
    private StadiumBoard board;
    /** tick until which the hud leaves a player's action bar alone, so short notices stay readable */
    private final Map<UUID, Long> quietUntil = new java.util.HashMap<>();
    private Vector ballWas;
    /** progress of the spot of a pass interference foul, or -1000 */
    private double interference = -1000;

    FootballGame(LettuceGames plugin, FootballManager manager, String map, int halfSeconds, boolean defenseBoost, int playClockSeconds,
                 boolean passInterference, int sackSeconds) {
        this.sackSeconds = sackSeconds;
        this.passInterference = passInterference;
        this.defenseBoost = defenseBoost;
        this.playClockSeconds = playClockSeconds;
        this.plugin = plugin;
        this.manager = manager;
        this.show = new FootballShow(plugin);
        this.map = map;
        this.halfSeconds = halfSeconds;
        for (Team t : sides()) score.put(t, 0);
    }

    private int num(String key, int def) {
        return plugin.getConfig().getInt("football." + key, def);
    }

    boolean ended() {
        return phase == Phase.OVER;
    }

    // ------------------------------------------------------------------ players

    List<Player> online() {
        List<Player> out = new ArrayList<>();
        for (UUID id : players.keySet()) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) out.add(p);
        }
        return out;
    }

    private List<Player> team(Team t) {
        List<Player> out = online();
        out.removeIf(p -> players.get(p.getUniqueId()) != t);
        return out;
    }

    void broadcast(String text) {
        online().forEach(p -> p.sendMessage(TAG + text));
    }

    private void title(String big, String small) {
        online().forEach(p -> p.sendTitle(big, small, 3, 35, 8));
    }

    /** A short action bar notice. The clock line waits two seconds so it doesn't cover it. */
    private void note(Player p, String text) {
        p.sendActionBar(text);
        quietUntil.put(p.getUniqueId(), tick + 40);
    }

    private void sound(String key, float volume, float pitch) {
        online().forEach(p -> p.playSound(p.getLocation(), "minecraft:" + key, volume, pitch));
    }

    private void later(int ticks, String key, float volume, float pitch) {
        if (plugin.isEnabled()) Bukkit.getScheduler().runTaskLater(plugin, () -> sound(key, volume, pitch), ticks);
    }

    /** A sound coming from one spot on the field, so you can hear where it happened. */
    private void soundAt(Location l, String key, float volume, float pitch) {
        if (l.getWorld() != null) l.getWorld().playSound(l, "minecraft:" + key, volume, pitch);
    }

    private void packSound(String name) {
        online().forEach(p -> p.playSound(p.getLocation(), "lettuce:football." + name, 1f, 1f));
    }

    private void whistle() {
        if (dressed) {
            packSound("whistle");
            return;
        }
        sound("block.note_block.flute", 1f, 1.9f);
        later(4, "block.note_block.flute", 1f, 1.9f);
    }

    private void flagSound() {
        sound("block.note_block.bell", 1f, 0.7f);
        later(5, "block.note_block.bell", 1f, 0.6f);
    }

    private void cheer() {
        if (dressed) packSound("crowd");
        sound("entity.firework_rocket.large_blast", 1f, 1f);
        later(6, "entity.villager.celebrate", 1f, 1f);
        later(10, "entity.firework_rocket.twinkle", 1f, 1f);
        later(16, "entity.villager.celebrate", 1f, 1.2f);
    }

    private NamespacedKey boostKey() {
        return new NamespacedKey(plugin, "fb_defense");
    }

    /** Gives or takes the defense's speed boost. Not saved with the player, so it can't get stuck on them. */
    private void speed(Player p, boolean on) {
        AttributeInstance a = p.getAttribute(Attribute.MOVEMENT_SPEED);
        if (a == null) return;
        AttributeModifier boost = new AttributeModifier(boostKey(),
                plugin.getConfig().getDouble("football.defense-speed-boost", 0.1), AttributeModifier.Operation.ADD_SCALAR);
        a.removeModifier(boost);
        if (on) a.addTransientModifier(boost);
    }

    private static String name(UUID id) {
        Player p = id == null ? null : Bukkit.getPlayer(id);
        return p == null ? "?" : p.getName();
    }

    private ItemStack named(Material m, String title, String action) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.setDisplayName(title);
        if (action != null) meta.getPersistentDataContainer().set(manager.actionKey, PersistentDataType.STRING, action);
        it.setItemMeta(meta);
        String look = action == null || !dressed ? null : switch (action) {
            case "ball" -> "football";
            case "qb" -> "quarterback";
            case "pass" -> "play";
            case "fg" -> "fieldgoal";
            default -> action;
        };
        return look == null ? it : FootballPack.model(it, look);
    }

    private ItemStack armor(Material m, Team t) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.setUnbreakable(true);
        if (meta instanceof LeatherArmorMeta leather) {
            int rgb = t.dye;
            String set = plugin.getConfig().getString("football." + t.key + "-color", "");
            try {
                if (!set.isEmpty()) rgb = Integer.parseInt(set.replace("#", ""), 16) & 0xFFFFFF;
            } catch (NumberFormatException ignored) {
            }
            leather.setColor(Color.fromRGB(rgb));
        }
        it.setItemMeta(meta);
        return dressed ? FootballPack.uniform(it, t) : it;
    }


    private void suit(Player p) {
        Team t = players.get(p.getUniqueId());
        p.getInventory().setHelmet(armor(Material.IRON_HELMET, t));
        p.getInventory().setChestplate(armor(Material.LEATHER_CHESTPLATE, t));
        p.getInventory().setLeggings(armor(Material.LEATHER_LEGGINGS, t));
        p.getInventory().setBoots(armor(Material.IRON_BOOTS, t));
    }

    /** The hotbar follows what's going on: ball in slot 1, play calls in 2 to 5, timeout in 9. */
    private void items(Player p) {
        UUID id = p.getUniqueId();
        Team t = players.get(id);
        for (int i = 0; i < 9; i++) p.getInventory().setItem(i, null);
        if (id.equals(carrier) || phase == Phase.SET && id.equals(quarterback)) {
            p.getInventory().setItem(0, named(Material.SNOWBALL, "§f§lFootball", "ball"));
        }
        if (phase == Phase.SET && t == offense) {
            if (tryDown && id.equals(quarterback)) {
                p.getInventory().setItem(4, named(Material.END_ROD, pick(Call.FIELD_GOAL) + "Extra Point Kick", "fg"));
            } else if (!id.equals(quarterback)) {
                p.getInventory().setItem(1, named(Material.GOLDEN_HELMET, "§e§lBe Quarterback §7(Right-click)", "qb"));
            } else {
                p.getInventory().setItem(2, named(Material.BOW, pick(Call.PASS) + "Regular Play", "pass"));
                p.getInventory().setItem(3, named(Material.LEATHER_BOOTS, pick(Call.PUNT) + "Punt", "punt"));
                p.getInventory().setItem(4, named(Material.END_ROD, pick(Call.FIELD_GOAL) + "Field Goal", "fg"));
            }
        }
        int left = timeouts.getOrDefault(t, 0);
        if (left > 0) {
            ItemStack to = named(Material.CLOCK, "§c§lTimeout §7(" + left + " left)", "timeout");
            to.setAmount(left);
            p.getInventory().setItem(8, to);
        }
        p.setGlowing(id.equals(carrier));
        speed(p, defenseBoost && t != offense && phase != Phase.OVER);
    }

    private String pick(Call c) {
        return call == c ? "§a§l▶ " : "§f§l";
    }

    private void allItems() {
        online().forEach(this::items);
    }

    // ------------------------------------------------------------------ flow

    void begin(Field f, List<Player> joining) {
        field = f;
        if (plugin.getConfig().getBoolean("football.scoreboard.enabled", true)) {
            board = new StadiumBoard(f.overMidfield(world, plugin.getConfig().getDouble("football.scoreboard.height", 22)),
                    (float) plugin.getConfig().getDouble("football.scoreboard.scale", 6.0));
        }
        startedAt = System.currentTimeMillis();
        dressed = manager.pack.ready(joining);
        for (Player p : joining) {
            plugin.resetPlayer(p, GameMode.ADVENTURE);
            suit(p);
            String side = p.getUniqueId().equals(allTime) ? "§bAll-time offense§7, you attack for both teams"
                    : "You're on the " + players.get(p.getUniqueId()).tag();
            p.sendMessage(TAG + side + ". §e/football help §7for how to play.");
        }
        openingReceiver = Math.random() < 0.5 ? sideA : sideB;
        if (preview != null) {
            offense = openingReceiver = sideA;
            clock = halfSeconds;
            for (Team t : sides()) timeouts.put(t, 0);
            task = Bukkit.getScheduler().runTaskTimer(plugin, this::run, STEP, STEP);
            int ticks = Math.max(20, num("halftime-show-seconds", 60)) * 20;
            deadBall("§d§lHalftime show", "Sit back and enjoy", ticks, this::finish);
            startHalftime(preview, ticks);
            return;
        }
        if (practice) {
            offense = openingReceiver = sideA;
            clock = halfSeconds;
            for (Team t : sides()) timeouts.put(t, 0);
            broadcast("§eOffensive practice. §7Run plays from your own 20. §e/leave §7when you're done.");
            drill();
        } else {
            intro();
        }
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::run, STEP, STEP);
    }

    /** Teams face off at midfield while the coin is in the air. */
    private void intro() {
        offense = openingReceiver;
        clock = halfSeconds;
        for (Team t : sides()) timeouts.put(t, num("timeouts-per-half", 3));
        phase = Phase.DEAD;
        phaseEnds = tick + 140;
        next = () -> startHalf(1, openingReceiver);
        place(sideA, 50 - dir(offense) * dir(sideA) * 5, null);
        place(sideB, 50 - dir(offense) * dir(sideB) * 5, null);
        title(sideA.title() + " §f§lvs " + sideB.title(), "§7" + map.replace("fb_", ""));
        for (Team t : sides()) {
            broadcast(t.tag() + "§8: §f" + String.join(", ", team(t).stream().map(Player::getName).toList()));
        }
        sound("item.goat_horn.sound.2", 1f, 1f);
        // the coin flips, slowing down, then lands
        int[] flips = {50, 54, 58, 63, 69, 76, 85};
        for (int i = 0; i < flips.length; i++) {
            Team side = sides()[i % 2];
            soon(flips[i], () -> {
                title("§e§lCoin toss", side.color + "§l" + side.display);
                sound("block.note_block.hat", 1f, 1.5f);
            });
        }
        soon(96, () -> {
            title(openingReceiver.color + "§l" + openingReceiver.display, "§7win the toss and receive");
            broadcast("The " + openingReceiver.tag() + " win the coin toss and receive.");
            sound("entity.player.levelup", 1f, 1.2f);
        });
    }

    private void soon(int ticks, Runnable what) {
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (phase != Phase.OVER) what.run();
        }, ticks);
    }

    private void startHalf(int number, Team receiver) {
        stopHalftime();
        half = number;
        clock = halfSeconds;
        clockRunning = false;
        twoMinuteDone = halfSeconds <= 120;
        twoMinuteStop = false;
        untimedDown = false;
        for (Team t : sides()) timeouts.put(t, number == 3 ? 2 : num("timeouts-per-half", 3));
        kickoff(receiver);
    }

    private Team[] sides() {
        return new Team[]{sideA, sideB};
    }

    /** The team a team is playing against. */
    private Team other(Team t) {
        return t == sideA ? sideB : sideA;
    }

    /** +1 if the team is attacking toward side 2. Teams swap ends at half time. */
    private int dir(Team t) {
        return (t == sideA) == (half != 2) ? 1 : -1;
    }

    private double yardOf(double progress) {
        return dir(offense) > 0 ? progress : 100 - progress;
    }

    private double progress(Location l) {
        double y = field.yard(l);
        return dir(offense) > 0 ? y : 100 - y;
    }

    private void place(Team t, double progress, UUID front) {
        List<Player> list = team(t);
        int i = 0;
        for (Player p : list) {
            double across = list.size() == 1 ? 0 : -0.8 + 1.6 * i / (list.size() - 1);
            if (p.getUniqueId().equals(front)) across = 0;
            i++;
            p.setVelocity(new Vector());
            p.teleport(field.at(world, yardOf(progress), across, dir(t)));
        }
    }

    private void takePossession(Team t) {
        if (half == 3 && offense != null) otPossessions++;
        offense = t;
        moveAllTime();
    }

    private void moveAllTime() {
        if (allTime == null || players.get(allTime) == offense) return;
        players.put(allTime, offense);
        Player p = Bukkit.getPlayer(allTime);
        if (p != null) suit(p);
    }

    /** Players on a team not counting the all-time player. */
    private List<UUID> regulars(Team t) {
        List<UUID> out = new ArrayList<>();
        players.forEach((id, side) -> {
            if (side == t && !id.equals(allTime)) out.add(id);
        });
        return out;
    }

    /** Between plays: if someone leaving left the sides uneven, the extra player becomes all-time offense. */
    private void evenUp() {
        if (allTime != null || players.size() < 3 || players.size() % 2 == 0) return;
        Team big = regulars(sideA).size() > regulars(sideB).size() ? sideA : sideB;
        List<UUID> list = regulars(big);
        allTime = list.get(list.size() - 1);
        broadcast("§f" + name(allTime) + " §7is now §ball-time offense§7.");
        moveAllTime();
    }

    /** In overtime both teams get the ball once, after that any lead wins. */
    private boolean overtimeDecided() {
        return half == 3 && otPossessions >= 2 && !score.get(sideA).equals(score.get(sideB));
    }

    private void kickoff(Team receiver) {
        takePossession(receiver);
        if (overtimeDecided()) {
            finish();
            return;
        }
        clearPlay();
        unpaint();
        tryDown = false;
        evenUp();
        clockRunning = false;
        show.clearFlags();
        kickReturn = true;
        List<Player> list = team(receiver);
        if (list.isEmpty()) return;
        int turn = returns.merge(receiver, 1, Integer::sum);
        Player returner = list.get(turn % list.size());
        phase = Phase.KICKOFF;
        phaseEnds = tick + 100;
        place(receiver, 10, returner.getUniqueId());
        place(other(receiver), 50, null);
        allItems();
        sound("item.goat_horn.sound.0", 1f, 1f);
        title("§e§lKickoff", receiver.tag() + " receive. §f" + returner.getName() + " §7returns");
        carrier = returner.getUniqueId();
        next = () -> {
            phase = Phase.LIVE;
            clockRunning = true;
            lastInBounds = 10;
            kneeAllowedAt = tick + 20;
            allItems();
            whistle();
            sound("entity.generic.explode", 0.4f, 1.6f);
            title("§a§lGO!", "");
        };
    }

    private void clearPlay() {
        if (ball != null) ball.remove();
        ball = null;
        quarterback = null;
        carrier = null;
        call = Call.PASS;
        kickReturn = intercepted = caught = thrown = kneeling = rushing = handedOff = false;
        trail.clear();
        interference = -1000;
    }

    private void firstAndTen(double spot) {
        los = Math.max(1, Math.min(99, spot));
        down = 1;
        firstDown = Math.min(100, los + 10);
    }

    private Stats stat(UUID id) {
        return stats.computeIfAbsent(id, k -> new Stats());
    }

    /** The stat line for whoever has the ball, under the score. */
    private void statBar() {
        UUID has = carrier != null ? carrier : phase == Phase.SET ? quarterback : null;
        if (has != null) featured = has;
        else if (phase == Phase.SET || phase == Phase.KICKOFF) featured = null;
        Team t = featured == null ? null : players.get(featured);
        if (t == null || phase == Phase.OVER) {
            show.hideStats();
            return;
        }
        Stats s = stat(featured);
        String role, line;
        if (t != offense) {
            role = "DEF";
            line = s.defense();
        } else if (intercepted) {
            role = "DEF";
            line = s.defense();
        } else if (featured.equals(quarterback)) {
            role = "QB";
            line = s.passing();
        } else {
            role = "WR";
            line = s.receiving();
        }
        show.stats(online(), t.color + "§l" + name(featured) + " §8" + role + "  " + line);
    }

    /** A completed pass ended here. */
    private void receivingYards(double at) {
        if (!caught || intercepted || carrier == null || quarterback == null) return;
        int yards = (int) Math.round(at - los);
        stat(quarterback).passYards += yards;
        stat(carrier).recYards += yards;
    }

    /** Practice: back to your own 20 with a fresh set of downs. */
    private void drill() {
        tryDown = false;
        firstAndTen(20);
        set();
    }

    private String situation() {
        String[] n = {"1st", "2nd", "3rd", "4th"};
        String to = firstDown >= 100 ? "Goal" : String.valueOf(Math.max(1, Math.round(firstDown - los)));
        long l = Math.round(los);
        String where = l == 50 ? "the 50" : l < 50 ? "own " + Math.max(1, l) : "opp " + Math.max(1, 100 - l);
        return n[Math.min(down, 4) - 1] + " & " + to + " at " + where;
    }

    private void unpaint() {
        painted.forEach((block, was) -> block.setBlockData(was, false));
        painted.clear();
    }

    private void paint(double progress, Material color) {
        for (Location l : field.line(world, yardOf(progress))) {
            Block b = l.getBlock();
            if (!b.getType().isSolid()) continue;
            painted.putIfAbsent(b, b.getBlockData());
            b.setType(color, false);
        }
    }

    /** Blue line of scrimmage and yellow first down line. */
    private void paintLines() {
        unpaint();
        if (!tryDown && firstDown < 100) paint(firstDown, Material.YELLOW_CONCRETE);
        paint(los, Material.BLUE_CONCRETE);
    }

    /** Lines everyone up and starts the play clock. */
    private void set() {
        if (checkClockExpired()) return;
        clearPlay();
        evenUp();
        moveAllTime();
        if (tryDown) call = Call.FIELD_GOAL;
        show.clearFlags();
        phase = Phase.SET;
        phaseEnds = tick + playClockSeconds * 20L;
        paintLines();
        snapAllowedAt = tick + 20;
        place(offense, los - 3, null);
        place(other(offense), los + 3, null);
        allItems();
        sound("block.note_block.pling", 0.7f, 1f);
        if (tryDown) broadcast(offense.tag() + " §7kick for the extra point. Pick a kicker, §fleft-click the ball §7to snap.");
        else broadcast(offense.tag() + " ball, §f" + situation() + "§7. Pick a quarterback, §fleft-click the ball §7to snap.");
    }

    private void deadBall(String big, String small, int ticks, Runnable then) {
        phase = Phase.DEAD;
        if (twoMinuteStop) {
            twoMinuteStop = false;
            clockRunning = false;
        }
        if (ball != null) ball.remove();
        ball = null;
        carrier = null;
        allItems();
        title(big, small);
        broadcast(big + " §7" + small);
        whistle();
        phaseEnds = tick + ticks;
        next = then;
    }

    private boolean checkClockExpired() {
        if (clock > 0 || untimedDown || tryDown) return false;
        endHalf();
        return true;
    }

    private void endHalf() {
        if (half == 1) {
            Team second = other(openingReceiver);
            boolean showOn = plugin.getConfig().getBoolean("football.halftime-show", true);
            int ticks = (showOn ? Math.max(20, num("halftime-show-seconds", 60)) : num("halftime-seconds", 30)) * 20;
            deadBall("§e§lHalftime", scoreLine(), ticks, () -> startHalf(2, second));
            if (showOn) startHalftime(manager.nextHalftime(), ticks);
        } else if (half == 2 && score.get(sideA).equals(score.get(sideB))) {
            Team first = Math.random() < 0.5 ? sideA : sideB;
            deadBall("§6§lOvertime", "Both teams get the ball once", 100, () -> {
                offense = null;
                otPossessions = 0;
                half = 3;
                startHalf(3, first);
            });
        } else {
            finish();
        }
    }

    private void startHalftime(String key, int ticks) {
        stopHalftime();
        var ctx = new HalftimeAct.Ctx(world, field, show, dressed, this::armor, this::online, score,
                new java.util.LinkedHashMap<>(players), sideA, sideB, null);
        halftime = new HalftimeShow(key, ctx, ticks, plugin.getConfig().getDouble("football.halftime-view-height", 20),
                plugin.getConfig().getDouble("football.halftime-view-distance", 10), this::leaders);
        halftime.start();
    }

    /**
     * Admin testing: jumps straight to a halftime show. In a real game the first half ends now, in practice the drill
     * picks back up afterwards.
     *
     * @return why it couldn't, or null
     */
    String halftimeNow(String key) {
        if (world == null || field == null || phase == Phase.OVER) return "The game hasn't started yet.";
        if (!practice && half != 1) return "Halftime has already happened this game.";
        int ticks = Math.max(20, num("halftime-show-seconds", 60)) * 20;
        if (practice) {
            deadBall("§d§lHalftime show", "Back to practice after", ticks, this::drill);
            startHalftime(key, ticks);
            return null;
        }
        if (halftime != null) {
            phaseEnds = tick + ticks;
            startHalftime(key, ticks);
            return null;
        }
        clock = 0;
        clockRunning = false;
        deadBall("§e§lHalftime", scoreLine(), ticks, () -> startHalf(2, other(openingReceiver)));
        startHalftime(key, ticks);
        return null;
    }

    private void stopHalftime() {
        if (halftime != null) halftime.stop();
        halftime = null;
    }

    /** First-half leaders, posted during the halftime show. */
    private void leaders() {
        broadcast("§d§lFirst-half leaders");
        leader("Passing", s -> s.passYards, " yds");
        leader("Receiving", s -> s.recYards, " yds");
        leader("Tackles", s -> s.tackles, "");
        leader("Touchdowns", s -> s.touchdowns, "");
        String mvp = show.mvp();
        if (mvp != null) {
            broadcast("§6First-half MVP: " + mvp);
            title("§6§lFIRST-HALF MVP", mvp);
        } else {
            title("§d§lHALFTIME", scoreLine());
        }
    }

    private void leader(String what, java.util.function.ToIntFunction<Stats> value, String unit) {
        UUID best = null;
        int top = 0;
        for (UUID id : players.keySet()) {
            int v = value.applyAsInt(stat(id));
            if (v > top) {
                top = v;
                best = id;
            }
        }
        if (best == null) return;
        broadcast("§7" + what + ": " + players.get(best).color + name(best) + " §f" + top + unit);
    }

    private String scoreLine() {
        return sideA.tag() + " §f" + score.get(sideA) + " §8- §f" + score.get(sideB) + " " + sideB.tag();
    }

    /** Adds one player's finished game to /stats. */
    private void record(UUID id, String name, boolean won) {
        var all = plugin.stats();
        String key = Mode.FOOTBALL.key;
        Stats s = stat(id);
        all.add(id, name, key, Stat.GAMES, 1);
        all.finishGame(id, name, key, won, 0, 0, (int) ((System.currentTimeMillis() - startedAt) / 1000));
        all.add(id, name, key, Stat.TOUCHDOWNS, s.touchdowns);
        all.add(id, name, key, Stat.PASS_YARDS, s.passYards);
        all.add(id, name, key, Stat.REC_YARDS, s.recYards);
        all.add(id, name, key, Stat.TACKLES, s.tackles);
        all.add(id, name, key, Stat.INTERCEPTIONS, s.interceptions);
    }

    private void finish() {
        if (phase == Phase.OVER) return;
        phase = Phase.OVER;
        stopHalftime();
        scoreboard("", 0);
        if (task != null) task.cancel();
        if (ball != null) ball.remove();
        online().forEach(p -> speed(p, false));
        sound("ui.toast.challenge_complete", 1f, 1f);
        cheer();
        int w = score.get(sideA), c = score.get(sideB);
        String result = w == c ? "§e§lTie game" : (w > c ? sideA : sideB).color + "§l" + (w > c ? sideA : sideB).display + " win";
        if (practice) result = preview != null ? "§d§lThat's the show" : "§e§lPractice over";
        title(result, scoreLine());
        broadcast(result + " §7" + scoreLine());
        if (!practice) {
            players.forEach((id, team) -> record(id, name(id), team == sideA ? w > c : c > w));
            plugin.stats().gameDone();
        }
        String mvp = show.mvp();
        if (mvp != null) {
            broadcast("§6§lMVP: " + mvp);
            if (plugin.isEnabled()) Bukkit.getScheduler().runTaskLater(plugin, () -> title("§6§lMVP", mvp), 70L);
        }
        if (!practice && w != c && plugin.isEnabled()) {
            show.fireworks(field.at(world, 50, 0, 1), w > c ? sideA : sideB, 10);
        }
        if (plugin.isEnabled()) Bukkit.getScheduler().runTaskLater(plugin, () -> manager.close(this), 160L);
    }

    // ------------------------------------------------------------------ loop

    private void run() {
        if (phase == Phase.OVER) return;
        tick += STEP;
        if (tick % 20 == 0 && manager.pack.ready(online()) != dressed) {
            dressed = !dressed;
            online().forEach(this::suit);
            allItems();
        }
        if (!practice && clockRunning && tick % 20 == 0 && clock > 0) {
            clock--;
            if (!twoMinuteDone && clock <= 120) {
                twoMinuteDone = true;
                // during a play the clock stops once the play is over
                if (phase == Phase.LIVE) twoMinuteStop = true;
                else clockRunning = false;
                broadcast("§e§lTwo minute warning.");
                sound("block.bell.use", 1f, 1f);
                later(10, "block.bell.use", 1f, 1f);
            }
        }
        if (halftime != null) {
            halftime.tick();
            if (halftime.done()) halftime = null;
        }
        switch (phase) {
            case KICKOFF, DEAD -> {
                if (tick >= phaseEnds) next.run();
            }
            case SET -> {
                if (clock <= 0 && !untimedDown && !tryDown) endHalf();
                else setTick();
            }
            case LIVE -> liveTick();
            default -> {
            }
        }
        if (tick % 10 == 0 && phase != Phase.OVER) hud();
    }

    private void setTick() {
        if (playClockSeconds == 0 || practice) return;
        long left = (phaseEnds - tick + 19) / 20;
        if (left <= 3 && left > 0 && left != lastTickSound) sound("block.note_block.hat", 1f, 1.2f);
        lastTickSound = left;
        if (tick >= phaseEnds) penalty(offense, 5, "Delay of game", offense.display);
    }

    /** A foul before the play: walk off the yards (never more than half the distance) and replay the down. */
    private void penalty(Team guilty, int yards, String what, String who) {
        clockRunning = false;
        untimedDown = false;
        if (guilty == offense) {
            los -= Math.min(yards, los / 2);
        } else {
            los += Math.min(yards, (100 - los) / 2);
            if (los >= firstDown) firstAndTen(los);
            if (clock <= 0) untimedDown = true;
        }
        flagSound();
        show.flag(field.at(world, yardOf(los), 0, dir(offense)), field.ground(), dressed);
        deadBall("§e§l" + what, who + ", " + yards + " yards", 60, this::set);
    }

    void snap(Player p) {
        if (phase != Phase.SET || !p.getUniqueId().equals(quarterback) || tick < snapAllowedAt) return;
        if (!field.inHashes(p.getLocation())) {
            // knocked or teleported out: the ball only snaps from between the hash marks
            p.setVelocity(new Vector());
            p.teleport(field.intoHashes(p.getLocation()));
            note(p, "§cThe ball has to be snapped between the hash marks.");
            return;
        }
        untimedDown = false;
        if (call == Call.PUNT) {
            clockRunning = false;
            Team to = other(offense);
            sound("entity.generic.explode", 0.6f, 1.4f);
            if (practice) {
                deadBall("§e§lPunt", "Back to the 20", 60, this::drill);
                return;
            }
            deadBall("§e§lPunt", to.tag() + " take over at their 30", 60, () -> {
                takePossession(to);
                if (overtimeDecided()) {
                    finish();
                    return;
                }
                firstAndTen(30);
                set();
            });
            return;
        }
        phase = Phase.LIVE;
        clockRunning = !tryDown;
        kneeAllowedAt = tick + 20;
        carrier = quarterback;
        graceEnds = tick + sackSeconds * 20L;
        lastInBounds = progress(p.getLocation());
        allItems();
        p.getInventory().setHeldItemSlot(0);
        sound("block.note_block.snare", 1f, 0.8f);
        sound("entity.player.attack.sweep", 0.8f, 1.2f);
        if (call == Call.FIELD_GOAL) broadcast("§f" + p.getName() + " §7is kicking. Throw the ball through the posts!");
    }

    void sneak(Player p) {
        if (phase == Phase.LIVE) kneel(p);
    }

    /** A left click: snaps the ball before the play, or grabs at a ball in the air. */
    void swing(Player p) {
        if (phase == Phase.SET) {
            var held = p.getInventory().getItemInMainHand();
            if (held.hasItemMeta() && "ball".equals(held.getItemMeta().getPersistentDataContainer()
                    .get(manager.actionKey, PersistentDataType.STRING))) snap(p);
        } else if (phase == Phase.LIVE && ball != null) {
            punch(p);
        }
    }

    /** The client can't target a snowball, so work out whether the swing was aimed at it. */
    private void punch(Player p) {
        if (!players.containsKey(p.getUniqueId()) || p.getUniqueId().equals(quarterback)) return;
        double reach = plugin.getConfig().getDouble("football.punch-reach", 4.5);
        double radius = plugin.getConfig().getDouble("football.punch-radius", 1.0);
        Vector eye = p.getEyeLocation().toVector(), look = p.getEyeLocation().getDirection();
        List<Vector> path = new ArrayList<>(trail);
        path.add(ball.getLocation().toVector());
        path.add(ball.getLocation().toVector().add(ball.getVelocity()));
        for (int i = 1; i < path.size(); i++) {
            Vector from = path.get(i - 1), step = path.get(i).clone().subtract(from);
            for (int k = 0; k <= 4; k++) {
                Vector point = from.clone().add(step.clone().multiply(k / 4.0));
                double along = Math.max(0, Math.min(reach, point.clone().subtract(eye).dot(look)));
                if (point.distance(eye.clone().add(look.clone().multiply(along))) <= radius) {
                    click(p);
                    return;
                }
            }
        }
    }

    /**
     * A left click aimed at the ball. The offense still catches by clicking. The defense never intercepts by
     * clicking, only the ball hitting their body does that. With the bat down setting a click knocks the pass
     * down, but only while the ball is headed at them.
     */
    private void click(Player p) {
        if (players.get(p.getUniqueId()) == offense) {
            ballHit(ball, p, p.getLocation());
            return;
        }
        if (!batDown || !inLine(p)) return;
        soundAt(ball.getLocation(), "entity.player.attack.sweep", 1.2f, 1.2f);
        if (call != Call.FIELD_GOAL) broadcast("§7Batted down by §f" + p.getName() + "§7!");
        incomplete();
    }

    /** The ball is flying toward this player (not away from them) and would pass close to their body. */
    private boolean inLine(Player p) {
        Vector v = ball.getVelocity();
        if (v.lengthSquared() < 0.0001) return false;
        Vector dir = v.clone().normalize();
        Vector to = p.getLocation().toVector().add(new Vector(0, 1, 0)).subtract(ball.getLocation().toVector());
        double ahead = to.dot(dir);
        if (ahead <= 0) return false;
        double radius = plugin.getConfig().getDouble("football.line-radius", 1.5);
        return to.subtract(dir.multiply(ahead)).length() <= radius;
    }

    /** Before the snap nobody crosses the line of scrimmage. Returns where they should be instead, or null. */
    Location hold(Player p, Location from, Location to) {
        Team t = players.get(p.getUniqueId());
        if (phase == Phase.LIVE && passOnly() && ball == null && !thrown && !kickReturn && !intercepted
                && p.getUniqueId().equals(carrier) && p.getUniqueId().equals(quarterback)
                && progress(to) > los) {
            note(p, "§cThree players is passing only, the quarterback can't run.");
            return field.withYard(to, yardOf(los));
        }
        if (phase != Phase.SET || t == null) return null;
        Location fixed = null;
        double margin = field.yards(0.4);
        double at = progress(to);
        double limit = t == offense ? los - margin : los + margin;
        if (t == offense ? at > limit : at < limit) {
            // already on the wrong side (or walking along it): slide them to their edge of the line
            fixed = field.withYard(to, yardOf(limit));
            note(p, "§cYou can't cross the line of scrimmage before the snap.");
        }
        // the ball is snapped between the hash marks, so the quarterback can't wander past them before the snap.
        // Receivers and everyone else still move freely sideways.
        Location spot = fixed != null ? fixed : to;
        if (p.getUniqueId().equals(quarterback) && !field.inHashes(spot)) {
            fixed = field.intoHashes(spot);
            note(p, "§cThe quarterback has to stay between the hash marks until the snap.");
        }
        return fixed;
    }

    /** With three players the quarterback has to pass: no running past the line and no handoffs. */
    private boolean passOnly() {
        return !practice && players.size() == 3;
    }

    /** The quarterback punching a teammate behind the line hands the ball off for a run. */
    private void handoff(Player from, Player to) {
        if (passOnly() || handedOff || thrown || kickReturn || intercepted || rushing || call != Call.PASS || ball != null) return;
        if (!from.getUniqueId().equals(carrier) || !from.getUniqueId().equals(quarterback)) return;
        if (progress(from.getLocation()) > los + 0.5 || progress(to.getLocation()) > los + 0.5
                || !field.inBounds(to.getLocation())) return;
        handedOff = true;
        rushing = true;
        carrier = to.getUniqueId();
        lastInBounds = progress(to.getLocation());
        kneeAllowedAt = tick + 20;
        allItems();
        to.getInventory().setHeldItemSlot(0);
        soundAt(to.getLocation(), "item.armor.equip_leather", 2f, 0.8f);
        broadcast("§fHandoff §7from §f" + from.getName() + " §7to §f" + to.getName() + "§7.");
    }

    /** Crouching with the ball ends the play right there. */
    private void kneel(Player p) {
        if (ball != null || !p.getUniqueId().equals(carrier) || tick < kneeAllowedAt) return;
        broadcast("§f" + p.getName() + " §7takes a knee.");
        soundAt(p.getLocation(), "entity.armor_stand.fall", 1.5f, 0.8f);
        kneeling = true;
        endAt(field.inBounds(p.getLocation()) ? progress(p.getLocation()) : lastInBounds, false);
    }

    private void liveTick() {
        if (ball != null) {
            flightTick();
            return;
        }
        Player p = carrier == null ? null : Bukkit.getPlayer(carrier);
        if (p == null) {
            endAt(lastInBounds, false);
            return;
        }
        double at = progress(p.getLocation());
        if (!field.inBounds(p.getLocation())) {
            broadcast("§f" + p.getName() + " §7stepped out of bounds.");
            endAt(lastInBounds, true);
            return;
        }
        int target = dir(offense) > 0 ? 2 : 1;
        if (at >= 100 || field.inEndzone(target, p.getLocation())) {
            touchdown(p);
            return;
        }
        lastInBounds = at;
        if (!rushing && !kickReturn && !intercepted && carrier.equals(quarterback) && at > los + 0.5) {
            rushing = true;
            sound("block.note_block.didgeridoo", 1f, 1.4f);
            broadcast("§f" + p.getName() + " §7crossed the line, it's a run. No more sack protection.");
        }
    }

    // ------------------------------------------------------------------ throwing

    private boolean graceOn() {
        return !kickReturn && !intercepted && !rushing && quarterback != null && tick < graceEnds;
    }

    void throwBall(Player p) {
        if (phase != Phase.LIVE || ball != null || !p.getUniqueId().equals(carrier)) return;
        if (kickReturn || intercepted || caught || thrown || !p.getUniqueId().equals(quarterback)) {
            note(p, "§7Only the quarterback's one forward pass. Run it!");
            return;
        }
        if (handedOff) {
            note(p, "§7It was handed off, run it!");
            return;
        }
        if (rushing || progress(p.getLocation()) > los + 0.5) {
            note(p, "§cYou crossed the line of scrimmage, you can't throw.");
            return;
        }
        double power = plugin.getConfig().getDouble(call == Call.FIELD_GOAL ? "football.kick-power" : "football.pass-power",
                call == Call.FIELD_GOAL ? 2.0 : 1.6);
        thrown = true;
        carrier = null;
        ball = p.launchProjectile(Snowball.class, p.getEyeLocation().getDirection().multiply(power));
        if (dressed) ball.setItem(FootballPack.model(new ItemStack(Material.SNOWBALL), "football"));
        ballWas = ball.getLocation().toVector();
        trail.clear();
        trail.add(ballWas);
        if (call == Call.FIELD_GOAL) {
            soundAt(p.getLocation(), "entity.generic.explode", 0.8f, 1.8f);
        } else {
            soundAt(p.getLocation(), "item.trident.throw", 1.5f, 1.1f);
        }
        items(p);
    }

    private void flightTick() {
        if (call == Call.FIELD_GOAL && throughPosts(ball.getLocation().toVector())) {
            fieldGoalGood();
            return;
        }
        if (!ball.isValid()) {
            incomplete();
            return;
        }
        show.flight(ball.getLocation(), ball.getVelocity(), field.ground(),
                plugin.getConfig().getBoolean("football.landing-marker", true));
        ballWas = ball.getLocation().toVector();
        trail.add(ballWas);
        if (trail.size() > 3) trail.remove(0);
    }

    private boolean throughPosts(Vector now) {
        org.bukkit.util.BoundingBox goal = dir(offense) > 0 ? field.goal2 : field.goal1;
        if (goal.contains(now)) return true;
        Vector step = now.clone().subtract(ballWas);
        double length = step.length();
        return length > 0.001 && goal.rayTrace(ballWas, step.multiply(1 / length), length) != null;
    }

    /** The snowball hit or was punched by a player, or hit a block or something else. */
    void ballHit(Snowball s, Player hit, Location where) {
        if (ball == null || !ball.equals(s) || phase != Phase.LIVE) return;
        if (hit != null && hit.getUniqueId().equals(quarterback)) return;
        Team t = hit == null ? null : players.get(hit.getUniqueId());
        if (call == Call.FIELD_GOAL) {
            // your own line can't block your kick
            if (t == offense) return;
            if (t != null) {
                blocked(hit);
                return;
            }
            if (throughPosts(where.toVector())) fieldGoalGood();
            else fieldGoalMissed("No good");
            return;
        }
        if (t == null || !field.inBounds(hit.getLocation())) {
            incomplete();
            return;
        }
        ball.remove();
        ball = null;
        // a foul by the defense wipes out an interception
        if (t != offense && flagged(los, false)) return;
        carrier = hit.getUniqueId();
        kneeAllowedAt = tick + 20;
        if (t == offense) {
            sound("entity.experience_orb.pickup", 1f, 0.8f);
            soundAt(hit.getLocation(), "entity.item.pickup", 2f, 0.6f);
            caught = true;
            show.credit(hit.getUniqueId(), "reception", 2);
            if (quarterback != null) {
                stat(quarterback).attempts++;
                stat(quarterback).completions++;
                stat(hit.getUniqueId()).catches++;
            }
            lastInBounds = progress(hit.getLocation());
            allItems();
            title("§a§lCaught!", "§f" + hit.getName());
            liveTick();
        } else {
            if (quarterback != null) {
                stat(quarterback).attempts++;
                stat(quarterback).interceptionsThrown++;
            }
            stat(hit.getUniqueId()).interceptions++;
            turnover(hit, "Intercepted");
        }
    }

    /** A defender got the kick: it's theirs to run back. */
    private void blocked(Player by) {
        stat(by.getUniqueId()).blocks++;
        if (tryDown || !field.inBounds(by.getLocation())) {
            fieldGoalMissed("Blocked by " + by.getName());
            return;
        }
        ball.remove();
        ball = null;
        if (flagged(los, false)) return;
        carrier = by.getUniqueId();
        kneeAllowedAt = tick + 20;
        turnover(by, "Blocked");
    }

    /** The other team has the ball mid play and is now going the other way. */
    private void turnover(Player by, String what) {
        Team t = players.get(by.getUniqueId());
        intercepted = true;
        show.credit(by.getUniqueId(), what.equals("Blocked") ? "kick block" : "interception", 4);
        // the all-time player stays with the team that lost the ball for the return, so they can still make the
        // tackle. They switch over when the next play lines up.
        if (half == 3 && offense != null) otPossessions++;
        offense = t;
        lastInBounds = progress(by.getLocation());
        allItems();
        by.getInventory().setHeldItemSlot(0);
        sound("entity.lightning_bolt.thunder", 0.5f, 1.4f);
        later(6, "entity.villager.celebrate", 1f, 0.9f);
        title("§c§l" + what + "!", "§f" + by.getName() + " §7for the " + t.tag());
        broadcast("§c§l" + what + " §7by §f" + by.getName() + "§7!");
        clockRunning = true;
        liveTick();
    }

    private void incomplete() {
        if (call == Call.FIELD_GOAL) {
            fieldGoalMissed("No good");
            return;
        }
        ball.remove();
        ball = null;
        clockRunning = false;
        if (flagged(los, false)) return;
        if (quarterback != null) stat(quarterback).attempts++;
        sound("block.note_block.bass", 1f, 0.7f);
        loseDown(los, "§7§lIncomplete");
    }

    private void fieldGoalGood() {
        ball.remove();
        ball = null;
        clockRunning = false;
        Team scorer = offense;
        sound("block.bell.use", 1f, 1.4f);
        cheer();
        score.merge(scorer, tryDown ? 1 : 3, Integer::sum);
        show.credit(quarterback, tryDown ? "extra point" : "field goal", tryDown ? 1 : 3);
        show.fireworks(field.at(world, yardOf(100), 0, dir(scorer)), scorer, tryDown ? 2 : 4);
        deadBall(tryDown ? "§a§lExtra point is good!" : "§a§lField goal is good!", scoreLine(), 100, () -> afterScore(other(scorer)));
    }

    private void fieldGoalMissed(String why) {
        ball.remove();
        ball = null;
        clockRunning = false;
        sound("entity.villager.no", 1f, 0.8f);
        sound("block.anvil.land", 0.4f, 0.8f);
        if (tryDown) {
            tryFailed(why);
            return;
        }
        if (flagged(los, false)) return;
        if (practice) {
            deadBall("§c§l" + why, "Back to the 20", 60, this::drill);
            return;
        }
        Team to = other(offense);
        // the other team gets it where the kick was from, no closer to their goal line than their 20
        double spot = Math.max(20, 100 - los);
        deadBall("§c§l" + why, to.tag() + " ball", 60, () -> {
            takePossession(to);
            if (overtimeDecided()) {
                finish();
                return;
            }
            firstAndTen(spot);
            set();
        });
    }

    // ------------------------------------------------------------------ contact

    /** One player hitting another. The hit itself never does damage. */
    void contact(Player from, Player to) {
        if (phase != Phase.LIVE) return;
        Team a = players.get(from.getUniqueId()), b = players.get(to.getUniqueId());
        if (a == null || b == null) return;
        if (a == b) {
            handoff(from, to);
            return;
        }
        boolean ballCarrier = to.getUniqueId().equals(carrier);
        boolean onQuarterback = !intercepted && !kickReturn && to.getUniqueId().equals(quarterback);
        // sack protection: the hit just doesn't count
        if (onQuarterback && graceOn() && progress(to.getLocation()) <= los + 0.5) return;
        if (ballCarrier) {
            broadcast("§f" + to.getName() + " §7is down by contact (§f" + from.getName() + "§7).");
            show.credit(from.getUniqueId(), "tackle", 1);
            stat(from.getUniqueId()).tackles++;
            to.getWorld().spawnParticle(org.bukkit.Particle.CLOUD, to.getLocation().add(0, 0.8, 0), 20, 0.3, 0.4, 0.3, 0.05);
            soundAt(to.getLocation(), "entity.player.attack.crit", 2f, 0.7f);
            soundAt(to.getLocation(), "entity.zombie.attack_wooden_door", 0.7f, 1.3f);
            double at = field.inBounds(to.getLocation()) ? progress(to.getLocation()) : lastInBounds;
            endAt(at, false);
            return;
        }
        if (!from.getUniqueId().equals(carrier)) shove(from, to);
        // a receiver hit before the catch. once the quarterback runs past the line it's a running play
        boolean passing = !kickReturn && !intercepted && !caught && call == Call.PASS && b == offense && !onQuarterback;
        if (rushing || !passInterference) passing = false;
        if (passing && interference < -999) {
            interference = progress(to.getLocation());
            flagSound();
            show.flag(to.getLocation(), field.ground(), dressed);
            broadcast("§e§lFLAG: §7Pass interference, " + from.getName() + ".");
        }
    }

    /** A block: knocks an opponent without the ball back like a normal punch, with no damage. */
    private void shove(Player from, Player to) {
        Long last = shovedAt.get(from.getUniqueId());
        if (last != null && tick - last < 10) return;
        shovedAt.put(from.getUniqueId(), tick);
        Vector away = to.getLocation().toVector().subtract(from.getLocation().toVector()).setY(0);
        if (away.lengthSquared() < 0.0001) away = from.getLocation().getDirection().setY(0);
        if (away.lengthSquared() < 0.0001) return;
        // same math as a vanilla non-sprint punch: half the current speed kept, then pushed away at 0.4
        double strength = plugin.getConfig().getDouble("football.block-push", 0.4);
        Vector cur = to.getVelocity();
        away.normalize().multiply(strength);
        double y = to.isOnGround() ? Math.min(0.4, cur.getY() / 2 + 0.4) : cur.getY();
        to.setVelocity(new Vector(cur.getX() / 2 + away.getX(), y, cur.getZ() / 2 + away.getZ()));
        soundAt(to.getLocation(), "entity.player.attack.knockback", 0.7f, 1.2f);
    }

    // ------------------------------------------------------------------ results

    /**
     * Enforces any flag against the defense. The offense gets whichever is better, the penalty or the play.
     *
     * @param result where the play ended
     * @param gained whether the offense actually has the ball there
     * @return true if the penalty replaced the normal result
     */
    private boolean flagged(double result, boolean gained) {
        if (interference <= -999) return false;
        double spot = Math.max(los, Math.min(99, interference));
        if (gained && result >= spot && result >= firstDown) return false;
        spot = Math.max(spot, gained ? result : los);
        clockRunning = false;
        firstAndTen(spot);
        if (clock <= 0) untimedDown = true;
        deadBall("§e§lPass interference", "Automatic first down", 70, this::set);
        return true;
    }

    private void endAt(double at, boolean outOfBounds) {
        if (outOfBounds) clockRunning = false;
        if (tryDown) {
            tryFailed("No good");
            return;
        }
        if (kickReturn || intercepted) {
            if (intercepted && at > 0 && overtimeDecided()) {
                finish();
                return;
            }
            if (at <= 0) {
                if (intercepted) {
                    clockRunning = false;
                    firstAndTen(20);
                    deadBall("§7§lTouchback", offense.tag() + " ball at their 20", 60, this::set);
                } else {
                    safety();
                }
                return;
            }
            if (intercepted) clockRunning = false;
            firstAndTen(at);
            deadBall("§f§lDown", offense.tag() + " ball, " + situation(), 50, this::set);
            return;
        }
        if (flagged(at, true)) return;
        receivingYards(at);
        if (at <= 0) {
            safety();
            return;
        }
        if (at >= firstDown) {
            firstAndTen(at);
            sound("entity.player.levelup", 0.8f, 1.5f);
            deadBall("§a§lFirst down!", situation(), 50, this::set);
            return;
        }
        boolean sack = !caught && !handedOff && !kneeling && at < los;
        if (sack) sound("entity.iron_golem.damage", 1f, 0.7f);
        loseDown(at, sack ? "§c§lSack!" : "§f§lDown");
    }

    private void loseDown(double spot, String what) {
        if (down >= 4 && practice) {
            deadBall("§c§lOut of downs", "Back to the 20", 60, this::drill);
            return;
        }
        if (down >= 4) {
            clockRunning = false;
            Team to = other(offense);
            sound("block.beacon.deactivate", 1f, 1f);
            deadBall("§c§lTurnover on downs", to.tag() + " ball", 70, () -> {
                takePossession(to);
                if (overtimeDecided()) {
                    finish();
                    return;
                }
                firstAndTen(100 - spot);
                set();
            });
            return;
        }
        down++;
        los = Math.max(1, Math.min(99, spot));
        deadBall(what, situation(), 50, this::set);
    }

    private void touchdown(Player p) {
        clockRunning = false;
        Team scorer = offense;
        sound("item.goat_horn.sound.1", 1f, 1f);
        cheer();
        show.credit(p.getUniqueId(), tryDown ? "two point run" : "touchdown", tryDown ? 2 : 6);
        show.fireworks(p.getLocation(), scorer, tryDown ? 3 : 8);
        p.getWorld().spawnParticle(org.bukkit.Particle.TOTEM_OF_UNDYING, p.getLocation().add(0, 1, 0), 120, 0.6, 1, 0.6, 0.4);
        if (tryDown) {
            // running it in on the extra point is worth two
            score.merge(scorer, 2, Integer::sum);
            deadBall("§a§lTwo points!", "§f" + p.getName() + " §8• " + scoreLine(), 100, () -> afterScore(other(scorer)));
            return;
        }
        sound("ui.toast.challenge_complete", 1f, 1f);
        score.merge(scorer, 6, Integer::sum);
        stat(p.getUniqueId()).touchdowns++;
        receivingYards(100);
        if (caught && !intercepted && quarterback != null) {
            stat(quarterback).passTds++;
            stat(p.getUniqueId()).recTds++;
        }
        deadBall("§a§lTOUCHDOWN!", "§f" + p.getName() + " §8• " + scoreLine(), 100, practice ? this::drill : this::extraPoint);
    }

    /** Same team lines up at the 15 for a one point kick. */
    private void extraPoint() {
        tryDown = true;
        los = 85;
        firstDown = 100;
        down = 1;
        set();
    }

    private void tryFailed(String why) {
        Team kicking = offense;
        deadBall("§c§l" + why, "No extra point", 60, () -> afterScore(other(kicking)));
    }

    private void safety() {
        clockRunning = false;
        Team scorer = other(offense);
        sound("entity.wither.hurt", 0.7f, 0.8f);
        score.merge(scorer, 2, Integer::sum);
        deadBall("§c§lSafety!", scoreLine(), 100, () -> {
            // a safety in overtime always ends it
            if (half == 3) finish();
            else afterScore(scorer);
        });
    }

    private void afterScore(Team receiver) {
        tryDown = false;
        if (practice) {
            drill();
            return;
        }
        if (clock <= 0) {
            endHalf();
            return;
        }
        kickoff(receiver);
    }

    // ------------------------------------------------------------------ hotbar

    void use(Player p, String action) {
        UUID id = p.getUniqueId();
        Team t = players.get(id);
        if (t == null) return;
        if (action.equals("ball")) {
            throwBall(p);
            return;
        }
        if (action.equals("timeout")) {
            timeout(p, t);
            return;
        }
        if (phase != Phase.SET || t != offense) return;
        if (action.equals("qb")) {
            if (quarterback != null && !quarterback.equals(id)) {
                note(p, "§7" + name(quarterback) + " is already quarterback. They can step down with the drop key.");
                return;
            }
            quarterback = id;
            // the quarterback lines up in the middle of the field, between the hash marks
            p.setVelocity(new Vector());
            p.teleport(field.hashCenter(p.getLocation()));
            call = Call.PASS;
            if (tryDown) call = Call.FIELD_GOAL;
            sound("item.armor.equip_gold", 1f, 1f);
            broadcast("§f" + p.getName() + " §7is at quarterback.");
            allItems();
            p.getInventory().setHeldItemSlot(0);
            return;
        }
        if (!id.equals(quarterback) || tryDown) return;
        call = action.equals("punt") ? Call.PUNT : action.equals("fg") ? Call.FIELD_GOAL : Call.PASS;
        note(p, "§a" + (call == Call.PUNT ? "Punt" : call == Call.FIELD_GOAL ? "Field goal" : "Regular play")
                + " called. §7Left-click the ball to snap.");
        p.playSound(p.getLocation(), "minecraft:ui.button.click", 0.7f, 1.2f);
        items(p);
    }

    /** The drop key while quarterback hands the job back before the snap. */
    void stepDown(Player p) {
        if (phase != Phase.SET || !p.getUniqueId().equals(quarterback)) return;
        quarterback = null;
        call = tryDown ? Call.FIELD_GOAL : Call.PASS;
        broadcast("§f" + p.getName() + " §7is no longer quarterback.");
        allItems();
    }

    private void timeout(Player p, Team t) {
        boolean dead = phase == Phase.SET || phase == Phase.DEAD;
        if (!dead || !clockRunning) {
            note(p, phase == Phase.LIVE ? "§cYou can't call timeout during a play." : "§7The clock is already stopped.");
            return;
        }
        if (timeouts.get(t) <= 0) return;
        timeouts.merge(t, -1, Integer::sum);
        clockRunning = false;
        broadcast("§eTimeout, " + t.tag() + " §7(" + p.getName() + "). " + timeouts.get(t) + " left.");
        sound("block.note_block.chime", 1f, 1f);
        later(5, "block.note_block.chime", 1f, 1.5f);
        deadBall("§e§lTimeout", t.tag(), num("timeout-length", 10) * 20, this::set);
    }

    // ------------------------------------------------------------------ leaving

    boolean frozen() {
        return phase == Phase.KICKOFF;
    }

    String status() {
        return scoreLine() + " §8• §f" + (half == 3 ? "OT" : "Half " + half) + " " + Msg.time(clock) + " §8• §7" + offense.tag() + " " + situation();
    }

    /** Takes someone out of the game. Putting them back in the waiting area is up to the caller. */
    void remove(Player p) {
        UUID id = p.getUniqueId();
        Team t = players.remove(id);
        if (t == null) return;
        if (id.equals(allTime)) allTime = null;
        p.setGlowing(false);
        show.hide(p);
        speed(p, false);
        broadcast("§f" + p.getName() + " §7left the " + t.tag() + ".");
        // walking out of a real game counts as a loss
        if (phase != Phase.OVER && world != null && !practice) {
            record(id, p.getName(), false);
            plugin.stats().gameDone();
        }
        // not on the field yet: launching checks both teams still have someone
        if (phase == Phase.OVER || world == null) return;
        if (allTime != null) {
            // a side with nobody of its own gets the all-time player for good
            for (Team side : sides()) {
                if (allTime == null || !regulars(side).isEmpty()) continue;
                UUID joins = allTime;
                allTime = null;
                players.put(joins, side);
                Player j = Bukkit.getPlayer(joins);
                if (j != null) suit(j);
                broadcast("§f" + name(joins) + " §7now plays for the " + side.tag() + " only.");
                allItems();
            }
        }
        if (practice) {
            broadcast("§ePractice over.");
            finish();
            return;
        }
        if (team(t).isEmpty() && regulars(t).isEmpty()) {
            broadcast("§cThe " + t.display + " have nobody left.");
            score.put(other(t), Math.max(score.get(other(t)), score.get(t) + 1));
            finish();
            return;
        }
        if (phase == Phase.KICKOFF && id.equals(carrier)) {
            if (team(offense).isEmpty()) return;
            carrier = team(offense).get(0).getUniqueId();
            allItems();
        } else if (phase == Phase.LIVE && id.equals(carrier)) {
            carrier = null;
            endAt(lastInBounds, false);
        }
        if (id.equals(quarterback)) {
            quarterback = null;
            if (phase == Phase.SET) allItems();
        }
    }

    void release(Player p) {
        show.hide(p);
        players.remove(p.getUniqueId());
        p.setGlowing(false);
        speed(p, false);
    }

    void stop() {
        phase = Phase.OVER;
        stopHalftime();
        show.close();
        if (task != null) task.cancel();
        if (ball != null) ball.remove();
    }

    void end(String why) {
        if (phase == Phase.OVER) return;
        broadcast("§c" + why);
        if (world == null) {
            // still waiting to start, so there's nothing to wrap up
            phase = Phase.OVER;
            for (Player p : online()) {
                release(p);
                plugin.lobbyItems(p);
            }
            manager.close(this);
            return;
        }
        finish();
    }

    // ------------------------------------------------------------------ display

    /** The hologram over midfield: teams and score, clocks, down and distance, who has the ball and timeouts left. */
    private void scoreboard(String period, long playClock) {
        if (board == null) return;
        if (halftime != null) {
            board.hide();
            return;
        }
        if (practice) {
            board.update("§e§lOFFENSIVE PRACTICE\n§f" + situation());
            return;
        }
        String line1 = sideA.title() + "  §f§l" + score.get(sideA) + " §8§l- §f§l" + score.get(sideB) + "  " + sideB.title();
        String clockText = (half == 3 ? "OT" : "H" + half) + " " + (clockRunning ? "§e" : "§c") + Msg.time(clock);
        String line2 = "§e§l" + clockText + (phase == Phase.SET && playClockSeconds > 0 ? "  §8§l|  §7Play clock §f§l" + playClock : "");
        String down = phase == Phase.OVER ? "§a§lFINAL" : "§f§l" + (tryDown ? "Extra point" : situation());
        int max = num("timeouts-per-half", 3);
        String line3 = down + "  §8§l|  §7Ball: " + (offense == null ? "§f-" : offense.color + "§l" + offense.display);
        String line4 = timeoutDots(sideA, max) + "  §8TIMEOUTS  " + timeoutDots(sideB, max);
        board.update(line1 + "\n" + line2 + "\n" + line3 + "\n" + line4);
    }

    private String timeoutDots(Team t, int max) {
        int left = Math.max(0, Math.min(max, timeouts.getOrDefault(t, 0)));
        return t.color + "●".repeat(left) + "§8" + "●".repeat(Math.max(0, max - left));
    }

    private void hud() {
        long playClock = Math.max(0, (phaseEnds - tick + 19) / 20);
        String period = half == 3 ? "OT" : "H" + half;
        statBar();
        scoreboard(period, playClock);
        show.bar(online(), practice ? "§e§lPRACTICE  §8| §f" + situation() : sideA.title() + " §f§l" + score.get(sideA)
                        + "  §8| §e" + period + " " + Msg.time(clock) + " §8| §f" + (tryDown ? "Extra point" : situation())
                        + "  §8|  §f§l" + score.get(sideB) + " " + sideB.title(),
                practice || halfSeconds == 0 ? 1 : (double) clock / halfSeconds,
                offense == sideA ? org.bukkit.boss.BarColor.GREEN : org.bukkit.boss.BarColor.YELLOW);
        // the game clock, shown next to the play clock along the bottom
        String game = practice ? "" : "§f" + period + " " + (clockRunning ? "§e" : "§c") + Msg.time(clock) + " §8• ";
        for (Player p : online()) {
            Long quiet = quietUntil.get(p.getUniqueId());
            if (quiet != null && tick < quiet) {
                // a notice is still up
            } else if (phase == Phase.SET) {
                boolean qb = p.getUniqueId().equals(quarterback);
                String time = playClockSeconds == 0 || practice ? "§7No play clock" : "§ePlay clock §f" + playClock;
                p.sendActionBar(game + time + (qb ? " §8• §aLeft-click the ball to snap" : ""));
            } else if (phase == Phase.KICKOFF) {
                p.sendActionBar(game + "§eKickoff in §f" + playClock);
            } else if (phase == Phase.LIVE && p.getUniqueId().equals(carrier) && graceOn()) {
                p.sendActionBar(game + "§aSack protection §f" + (graceEnds - tick + 19) / 20 + "s");
            } else if (phase == Phase.LIVE && !practice) {
                p.sendActionBar(game.substring(0, game.length() - 5));
            } else if (halftime != null || phase == Phase.DEAD && half == 1 && clock <= 0 && !practice) {
                p.sendActionBar((halftime != null ? "§dHalftime show" : "§eHalftime") + " §8• §f"
                        + (preview != null ? "Ends in " : practice ? "Back to practice in " : "Second half in ") + playClock);
            }
            Scoreboard b = Bukkit.getScoreboardManager().getNewScoreboard();
            Objective o = b.registerNewObjective("fb", org.bukkit.scoreboard.Criteria.DUMMY, "§a§lFOOTBALL");
            o.setDisplaySlot(DisplaySlot.SIDEBAR);
            int line = 10;
            for (Team t : sides()) o.getScore(t.color + t.display + "§7: §f" + score.get(t) + " §8(TO " + timeouts.get(t) + ")").setScore(line--);
            o.getScore(" ").setScore(line--);
            o.getScore("§f" + (half == 3 ? "Overtime" : "Half " + half) + " §e" + Msg.time(clock) + (clockRunning ? "" : " §8(stopped)")).setScore(line--);
            o.getScore("§7Ball: " + offense.tag()).setScore(line--);
            o.getScore("§f" + (tryDown ? "Extra point" : situation())).setScore(line--);
            String you = p.getUniqueId().equals(allTime) ? "§bAll-time O" : players.get(p.getUniqueId()).tag();
            o.getScore("§7You: " + you).setScore(line--);
            p.setScoreboard(b);
        }
    }
}
