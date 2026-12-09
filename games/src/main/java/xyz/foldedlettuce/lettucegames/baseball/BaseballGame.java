package xyz.foldedlettuce.lettucegames.baseball;

import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.entity.Snowball;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;
import xyz.foldedlettuce.lettucegames.LettuceGames;
import xyz.foldedlettuce.lettucegames.Mode;
import xyz.foldedlettuce.lettucegames.Stats.Stat;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * One running baseball game.
 *
 * These are the simple rules, the real ones come later. Every number is in config.yml under baseball:.
 * <ul>
 *   <li>Two teams, Red bats in the top of the inning and Blue in the bottom. Three outs end a half. The inning count is
 *       a party setting, tied games go to extra innings.</li>
 *   <li>The pitcher right-clicks to throw the ball at the batter. The batter left-clicks to swing as it crosses the
 *       plate, aiming with where they look.</li>
 *   <li>A pitch in the strike zone, or any swing and a miss, is a strike. Three strikes is out. Four balls is a walk.
 *       A foul ball is a strike unless there are already two.</li>
 *   <li>A hit ball is caught for an out if a fielder touches it in the air. Otherwise how far it lands decides if it's a
 *       single, double, triple or home run, and a fielder who gets to it quickly holds the runner back a base.</li>
 *   <li>Runners move up automatically, nobody has to run. With nobody to pitch, a machine does it.</li>
 * </ul>
 * Everything about a play lives in pitch(), swing(), landAt() and resolveHit(), so rules can be changed in one place.
 */
final class BaseballGame {
    static final String TAG = "§c§lBASEBALL §8» §7";

    enum Phase { LOADING, SETUP, READY, PITCH, BATTED, DEAD, OVER }

    /** One player's numbers for /stats. */
    private static final class Line {
        int hits, homeRuns, runs, strikeouts;
    }

    private final LettuceGames plugin;
    private final BaseballManager manager;
    final String map;
    final int innings;
    World world;
    private Diamond d;
    private ScoreBoard board;
    final Map<UUID, Team> players = new LinkedHashMap<>();
    private final Map<Team, List<UUID>> order = new EnumMap<>(Team.class);
    private final Map<Team, Integer> nextUp = new EnumMap<>(Team.class);
    private final Map<Team, Integer> started = new EnumMap<>(Team.class);
    private final Map<Team, Integer> score = new EnumMap<>(Team.class);
    private final Map<UUID, Line> lines = new HashMap<>();
    private final Map<UUID, Integer> pitched = new HashMap<>();
    private final Map<UUID, Integer> fieldPos = new HashMap<>();

    Phase phase = Phase.LOADING;
    private long tick;
    private long startedAt;
    private BukkitTask task;
    private Runnable next;
    private long nextAt;

    private int inning = 1;
    private boolean top = true;
    private int outs, balls, strikes;
    /** who's standing on first, second and third */
    private final UUID[] bases = new UUID[3];
    private UUID batter, pitcher;
    private Team forfeited;

    // the pitch
    private Snowball ball;
    private Vector last;
    private boolean crossed, swung, zoneStrike;
    private long resolveAt, pitchEnds, pitchDeadline, readyAt;
    // the hit
    private Location landed;
    private long landedAt, hitAt, flightEnds;
    private boolean fielded;
    private String fielderName = "";

    BaseballGame(LettuceGames plugin, BaseballManager manager, String map, int innings) {
        this.plugin = plugin;
        this.manager = manager;
        this.map = map;
        this.innings = innings;
        for (Team t : Team.values()) {
            score.put(t, 0);
            order.put(t, new ArrayList<>());
            nextUp.put(t, 0);
            started.put(t, 0);
        }
    }

    private double cfg(String key, double def) {
        return plugin.getConfig().getDouble("baseball." + key, def);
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

    private String name(UUID id) {
        if (id == null) return "-";
        Player p = Bukkit.getPlayer(id);
        return p != null ? p.getName() : "?";
    }

    void broadcast(String text) {
        online().forEach(p -> p.sendMessage(TAG + text));
    }

    private void title(String big, String small) {
        online().forEach(p -> p.sendTitle(big, small, 3, 40, 8));
    }

    private void sound(String key, float volume, float pitch) {
        online().forEach(p -> p.playSound(p.getLocation(), "minecraft:" + key, volume, pitch));
    }

    private Team batting() {
        return top ? Team.RED : Team.BLUE;
    }

    private Team fielding() {
        return batting().other();
    }

    private Line line(UUID id) {
        return lines.computeIfAbsent(id, k -> new Line());
    }

    boolean isPitcher(Player p) {
        return p.getUniqueId().equals(pitcher);
    }

    boolean isBatter(Player p) {
        return p.getUniqueId().equals(batter);
    }

    // ------------------------------------------------------------------ starting

    void begin(Diamond diamond, BaseballMaps.BoardSpot spot, float[] scales, List<Player> joining) {
        d = diamond;
        startedAt = System.currentTimeMillis();
        try {
            board = new ScoreBoard(world, spot, scales[0], scales[1]);
        } catch (RuntimeException e) {
            plugin.getLogger().warning("Couldn't build the baseball scoreboard: " + e);
        }
        for (Map.Entry<UUID, Team> en : players.entrySet()) {
            order.get(en.getValue()).add(en.getKey());
            started.merge(en.getValue(), 1, Integer::sum);
        }
        for (Player p : joining) {
            Team t = players.get(p.getUniqueId());
            plugin.resetPlayer(p, GameMode.ADVENTURE);
            suit(p);
            p.teleport(d.bench(world));
            p.sendMessage(TAG + "You're on the " + t.tag() + ".");
        }
        title(Team.RED.color + "§lRED §f§lvs " + Team.BLUE.color + "§lBLUE", "§7" + innings + " innings on " + map.replace("bb_", ""));
        for (Team t : Team.values()) {
            broadcast(t.tag() + "§8: §f" + (team(t).isEmpty() ? "nobody (a machine pitches to them)"
                    : String.join(", ", team(t).stream().map(Player::getName).toList())));
        }
        broadcast("§7Pitcher: §fright-click §7to throw. Batter: §fleft-click §7to swing as the ball crosses the plate.");
        broadcast("§7Fielders: touch the ball in the air to catch it. §c/leave §7to quit.");
        sound("item.goat_horn.sound.2", 1f, 1f);
        phase = Phase.DEAD;
        after(80, this::startHalf);
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::run, 1L, 1L);
    }

    private void after(int ticks, Runnable r) {
        next = r;
        nextAt = tick + ticks;
    }

    private void suit(Player p) {
        Team t = players.get(p.getUniqueId());
        if (t == null) return;
        p.getInventory().setHelmet(dyed(Material.LEATHER_HELMET, t));
        p.getInventory().setChestplate(dyed(Material.LEATHER_CHESTPLATE, t));
    }

    private static ItemStack dyed(Material m, Team t) {
        ItemStack it = new ItemStack(m);
        LeatherArmorMeta meta = (LeatherArmorMeta) it.getItemMeta();
        meta.setColor(Color.fromRGB(t.dye));
        meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
        it.setItemMeta(meta);
        return it;
    }

    private static ItemStack tool(Material m, String name, String... lore) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.setDisplayName(name);
        meta.setLore(Arrays.asList(lore));
        it.setItemMeta(meta);
        return it;
    }

    // ------------------------------------------------------------------ innings

    private void startHalf() {
        outs = 0;
        balls = 0;
        strikes = 0;
        Arrays.fill(bases, null);
        batter = null;
        discardBall();
        Team bat = batting();
        if (team(bat).isEmpty()) {
            broadcast("§7Nobody's up for the " + bat.tag() + ", skipping their turn.");
            endHalf();
            return;
        }
        String ord = (top ? "Top" : "Bottom") + " of inning " + inning;
        title(bat.color + "§l" + ord, bat.tag() + " §7bat");
        broadcast("§f" + ord + "§7, " + bat.tag() + " bat.");
        assignFielders();
        nextBatter();
    }

    /** Whoever has pitched least recently throws, everyone else takes a spot, in the order of Diamond.POSITIONS. */
    private void assignFielders() {
        fieldPos.clear();
        List<UUID> fld = new ArrayList<>();
        for (Player p : team(fielding())) fld.add(p.getUniqueId());
        pitcher = null;
        if (fld.isEmpty()) return;
        UUID best = fld.get(0);
        for (UUID id : fld) if (pitched.getOrDefault(id, 0) < pitched.getOrDefault(best, 0)) best = id;
        pitcher = best;
        pitched.merge(best, 1, Integer::sum);
        fieldPos.put(best, 0);
        int spot = 1;
        for (UUID id : fld) {
            if (id.equals(best)) continue;
            fieldPos.put(id, Math.min(spot++, Diamond.POSITIONS.size() - 1));
        }
        for (UUID id : fld) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) p.sendMessage(TAG + "You're the §f" + Diamond.POSITIONS.get(fieldPos.get(id)) + "§7.");
        }
    }

    private void nextBatter() {
        Team bat = batting();
        List<UUID> lineup = order.get(bat);
        batter = null;
        for (int i = 0; i < lineup.size(); i++) {
            int at = nextUp.get(bat) % lineup.size();
            nextUp.put(bat, at + 1);
            UUID id = lineup.get(at);
            if (players.containsKey(id) && Bukkit.getPlayer(id) != null) {
                batter = id;
                break;
            }
        }
        if (batter == null) {
            endHalf();
            return;
        }
        balls = 0;
        strikes = 0;
        phase = Phase.SETUP;
        place();
        broadcast("§7Now batting: " + bat.color + name(batter) + "§7, pitching: §f" + (pitcher == null ? "the machine" : name(pitcher)) + "§7.");
        after(50, this::readyPitch);
    }

    /** Everyone back to their spot with the right gear. */
    private void place() {
        for (Player p : online()) {
            UUID id = p.getUniqueId();
            Location at;
            if (id.equals(batter)) at = d.batter(world);
            else if (fieldPos.containsKey(id)) at = d.fielder(world, fieldPos.get(id));
            else at = d.bench(world);
            p.teleport(at);
            p.setVelocity(new Vector(0, 0, 0));
            p.getInventory().clear();
            suit(p);
            if (id.equals(batter)) p.getInventory().setItem(0, tool(Material.STICK, "§e§lBat", "§7Left-click to swing at the pitch."));
            else if (id.equals(pitcher)) p.getInventory().setItem(0, tool(Material.SNOWBALL, "§f§lBaseball", "§7Right-click to pitch."));
            p.getInventory().setHeldItemSlot(0);
        }
    }

    private void endHalf() {
        phase = Phase.DEAD;
        discardBall();
        int r = score.get(Team.RED), b = score.get(Team.BLUE);
        if (top) {
            // the home team doesn't bat in the last inning if it's already ahead
            if (inning >= innings && b > r) {
                finish();
                return;
            }
            top = false;
        } else {
            if (inning >= innings && r != b) {
                finish();
                return;
            }
            if (inning >= innings + (int) cfg("extra-innings", 3)) {
                finish();
                return;
            }
            inning++;
            top = true;
            if (inning > innings) broadcast("§e§lExtra innings!");
        }
        broadcast("§7" + Team.RED.tag() + " §f" + r + " §8- §f" + b + " " + Team.BLUE.tag());
        after(60, this::startHalf);
    }

    // ------------------------------------------------------------------ the pitch

    private void readyPitch() {
        discardBall();
        phase = Phase.READY;
        readyAt = tick;
        pitchDeadline = tick + (long) (cfg("pitch-clock-seconds", 20) * 20);
        Player p = pitcher == null ? null : Bukkit.getPlayer(pitcher);
        if (p != null) p.sendMessage(TAG + "§aYou're up, §fright-click §ato pitch.");
    }

    private void ready() {
        Player p = pitcher == null ? null : Bukkit.getPlayer(pitcher);
        if (pitcher != null && (p == null || !players.containsKey(pitcher))) pitcher = null;
        if (pitcher == null) {
            if (tick - readyAt >= 40) pitch(null);
        } else if (tick >= pitchDeadline) {
            broadcast("§ePitch clock ran out, the machine throws it.");
            pitch(null);
        }
    }

    /** The pitcher right-clicking. Null throws it from the mound with a bit of randomness. */
    void pitch(Player p) {
        if (phase != Phase.READY || d == null) return;
        if (p != null && !isPitcher(p)) return;
        Location from;
        Vector aim;
        double mid = (cfg("zone-low", 0.3) + cfg("zone-high", 1.9)) / 2;
        Location target = d.plate(world, mid);
        if (p != null) {
            from = p.getEyeLocation().add(p.getEyeLocation().getDirection().multiply(0.8));
            Vector toZone = target.toVector().subtract(from.toVector()).normalize();
            double assist = Math.max(0, Math.min(1, cfg("aim-assist", 0.85)));
            aim = p.getEyeLocation().getDirection().multiply(1 - assist).add(toZone.multiply(assist));
        } else {
            from = d.mound(world).add(0, 1.6, 0);
            double lat = (Math.random() * 2 - 1) * cfg("machine-spread-x", 1.5);
            double up = (Math.random() * 2 - 1) * cfg("machine-spread-y", 1.0);
            Vector t = target.toVector().add(d.right.clone().multiply(lat)).add(new Vector(0, up, 0));
            aim = t.subtract(from.toVector());
        }
        if (aim.lengthSquared() < 1e-6) return;
        final Vector vel = aim.normalize().multiply(cfg("pitch-speed", 1.2));
        final Player thrower = p;
        ball = world.spawn(from, Snowball.class, s -> {
            s.setGravity(false);
            s.setShooter(thrower);
            s.setVelocity(vel);
        });
        last = from.toVector();
        crossed = false;
        swung = false;
        zoneStrike = false;
        pitchEnds = tick + 20 * 8;
        phase = Phase.PITCH;
        world.playSound(from, "minecraft:entity.snowball.throw", 1.2f, 0.8f);
    }

    private void pitching() {
        if (ball == null || !ball.isValid()) {
            // it hit the ground or a wall before the plate
            callPitch();
            return;
        }
        Vector cur = ball.getLocation().toVector();
        double u0 = d.depth(last), u1 = d.depth(cur);
        if (!crossed && u0 > 0 && u1 <= 0) {
            crossed = true;
            double t = u0 / (u0 - u1);
            Vector at = last.clone().add(cur.clone().subtract(last).multiply(t));
            double lat = d.lateral(at), h = at.getY() - d.home.getY();
            zoneStrike = Math.abs(lat) <= cfg("zone-width", 1.8) / 2 && h >= cfg("zone-low", 0.3) && h <= cfg("zone-high", 1.9);
            // the batter can still swing at it for a few ticks as it goes by
            resolveAt = tick + 4;
        }
        last = cur;
        if (crossed && tick >= resolveAt || tick >= pitchEnds) callPitch();
    }

    /** The pitch wasn't hit: ball or strike. */
    private void callPitch() {
        boolean strike = swung || crossed && zoneStrike;
        discardBall();
        if (strike) strike(swung);
        else ball();
    }

    private void ball() {
        balls++;
        if (balls >= 4) {
            broadcast(batting().color + name(batter) + " §7walks.");
            walk();
            endPlay(true, "§aBall four, take your base");
            return;
        }
        endPlay(false, "§aBall " + balls);
    }

    private void strike(boolean swinging) {
        strikes++;
        if (strikes >= 3) {
            outs++;
            if (pitcher != null) line(pitcher).strikeouts++;
            broadcast("§c" + name(batter) + " §7strikes out" + (swinging ? " swinging" : " looking") + ".");
            endPlay(true, "§c§lStrike three");
            return;
        }
        endPlay(false, "§e" + (swinging ? "Swing and a miss" : "Strike") + " " + strikes);
    }

    // ------------------------------------------------------------------ the swing

    /** The batter left-clicking. One swing a pitch: too early or late is a strike. */
    void swing(Player p) {
        if (phase != Phase.PITCH || !isBatter(p) || swung || d == null) return;
        swung = true;
        world.playSound(p.getLocation(), "minecraft:entity.player.attack.sweep", 1f, 1f);
        if (ball == null || !ball.isValid()) return;
        Location bl = ball.getLocation();
        double u = d.depth(bl);
        double front = cfg("reach-front", 6), back = cfg("reach-back", 2.5), radius = cfg("contact-radius", 2.4);
        double off = Math.hypot(d.lateral(bl), bl.getY() - d.home.getY() - 1.0);
        if (u > front || u < -back || off > radius) return;
        // 1 is dead center and right on time
        double quality = 1 - 0.5 * (off / radius) - 0.5 * (Math.abs(u - 1.0) / ((front + back) / 2));
        hit(p, Math.max(0, Math.min(1, quality)));
    }

    private void hit(Player p, double quality) {
        double min = cfg("min-launch-angle", 6), max = cfg("max-launch-angle", 55);
        double angle = Math.toRadians(Math.max(min, Math.min(max, -p.getLocation().getPitch())));
        double yaw = Math.toRadians(p.getLocation().getYaw());
        Vector v = new Vector(-Math.sin(yaw) * Math.cos(angle), Math.sin(angle), Math.cos(yaw) * Math.cos(angle));
        v.multiply(cfg("hit-speed", 3.0) * (0.6 + 0.4 * quality));
        ball.setGravity(true);
        ball.setShooter(p);
        ball.setVelocity(v);
        last = ball.getLocation().toVector();
        landed = null;
        fielded = false;
        hitAt = tick;
        flightEnds = tick + 20 * 15;
        phase = Phase.BATTED;
        world.playSound(ball.getLocation(), "minecraft:block.wood.break", 1.5f, 1.6f);
    }

    // ------------------------------------------------------------------ the ball in play

    private void batted() {
        if (landed == null) {
            if (ball == null || !ball.isValid()) {
                // it ran into something, so that's where it came down
                landAt(last);
                return;
            }
            Vector cur = ball.getLocation().toVector();
            if (tick - hitAt > 6) {
                Player c = catcher(last, cur);
                if (c != null) {
                    caught(c);
                    return;
                }
            }
            last = cur;
            if (tick >= flightEnds) landAt(cur);
        } else {
            checkField();
        }
    }

    /** A fielder whose body (plus a little reach) the ball passed through this tick. */
    private Player catcher(Vector from, Vector to) {
        double reach = cfg("catch-radius", 1.2);
        Vector dir = to.clone().subtract(from);
        double len = dir.length();
        for (Player f : team(fielding())) {
            BoundingBox box = f.getBoundingBox().clone().expand(reach);
            if (box.contains(to)) return f;
            if (len > 1e-6 && box.rayTrace(from, dir.clone().normalize(), len) != null) return f;
        }
        return null;
    }

    /** The manager saw the ball hit a block. */
    void ballHit(Snowball s, Location at) {
        if (s != ball) return;
        if (phase == Phase.BATTED && landed == null) landAt(at.toVector());
    }

    private void caught(Player f) {
        discardBall();
        landed = f.getLocation();
        outs++;
        broadcast("§c" + f.getName() + " §7catches it. §fOut§7.");
        sound("entity.item.pickup", 1f, 1.2f);
        endPlay(true, "§c§lCaught");
    }

    private void landAt(Vector at) {
        if (landed != null) return;
        landed = new Location(world, at.getX(), at.getY(), at.getZ());
        landedAt = tick;
        discardBall();
        if (!d.fair(landed)) {
            // a foul ball is a strike, but never the third
            if (strikes < 2) strikes++;
            broadcast("§eFoul ball.");
            endPlay(false, "§eFoul ball");
            return;
        }
        // home runs don't wait to see if anyone gets there
        if (d.distance(landed) >= cfg("homerun-distance", 150)) resolveHit();
    }

    /** After a fair ball lands, a fielder who gets to the spot can hold the hit down. */
    private void checkField() {
        if (!fielded) {
            double radius = cfg("field-radius", 6);
            for (Player f : team(fielding())) {
                if (Math.hypot(f.getLocation().getX() - landed.getX(), f.getLocation().getZ() - landed.getZ()) <= radius) {
                    fielded = true;
                    fielderName = f.getName();
                    break;
                }
            }
        }
        if (fielded || tick >= landedAt + (long) (cfg("field-seconds", 4) * 20)) resolveHit();
    }

    /** Works out a fair ball that came down: how far it went, and whether anyone got to it. */
    private void resolveHit() {
        double dist = d.distance(landed);
        int bases;
        if (dist >= cfg("homerun-distance", 150)) bases = 4;
        else if (dist >= cfg("triple-distance", 110)) bases = 3;
        else if (dist >= cfg("double-distance", 70)) bases = 2;
        else if (dist >= cfg("ground-distance", 20)) bases = 1;
        else bases = 0;
        if (bases == 0) {
            if (fielded) {
                outs++;
                broadcast("§c" + batterName() + " §7grounds out to " + fielderName + ".");
                endPlay(true, "§c§lGrounded out");
                return;
            }
            bases = 1;
        } else if (fielded && bases < 4 && bases > 1) {
            bases--;
        }
        UUID b = batter;
        Line l = line(b);
        l.hits++;
        if (bases == 4) l.homeRuns++;
        String what = bases == 1 ? "single" : bases == 2 ? "double" : bases == 3 ? "triple" : "home run";
        broadcast(batting().color + name(b) + " §7hits a §f" + what + "§7. §8(" + Math.round(dist) + " blocks)");
        sound(bases == 4 ? "entity.player.levelup" : "entity.experience_orb.pickup", 1f, bases == 4 ? 1f : 1.4f);
        advance(bases, b);
        endPlay(true, "§a§l" + what.toUpperCase());
    }

    private String batterName() {
        return name(batter);
    }

    // ------------------------------------------------------------------ bases and runs

    /** Everyone on base moves up the same number of bases as the batter takes. */
    private void advance(int n, UUID b) {
        for (int i = 2; i >= 0; i--) {
            UUID r = bases[i];
            if (r == null) continue;
            bases[i] = null;
            if (i + n >= 3) scoreRun(r);
            else bases[i + n] = r;
        }
        if (n - 1 >= 3) scoreRun(b);
        else bases[n - 1] = b;
    }

    /** A walk only moves the runners it has to. */
    private void walk() {
        UUID b = batter;
        if (bases[0] != null) {
            if (bases[1] != null) {
                if (bases[2] != null) scoreRun(bases[2]);
                bases[2] = bases[1];
            }
            bases[1] = bases[0];
        }
        bases[0] = b;
    }

    private void scoreRun(UUID runner) {
        score.merge(batting(), 1, Integer::sum);
        line(runner).runs++;
        broadcast(batting().color + name(runner) + " §7scores! " + Team.RED.tag() + " §f" + score.get(Team.RED) + " §8- §f"
                + score.get(Team.BLUE) + " " + Team.BLUE.tag());
        sound("block.note_block.bell", 1f, 1.5f);
    }

    /** The play is over. atBatOver sends the next batter up, otherwise it's the same batter's next pitch. */
    private void endPlay(boolean atBatOver, String call) {
        phase = Phase.DEAD;
        discardBall();
        online().forEach(p -> p.sendActionBar(call + " §8• §7" + count()));
        refresh();
        if (!top && inning >= innings && score.get(Team.BLUE) > score.get(Team.RED)) {
            broadcast("§6§lWalk-off!");
            finish();
            return;
        }
        if (outs >= 3) {
            broadcast("§7Three outs.");
            after(60, this::endHalf);
        } else if (atBatOver) {
            after(50, this::nextBatter);
        } else {
            after(35, this::readyPitch);
        }
    }

    private void discardBall() {
        if (ball != null) {
            ball.remove();
            ball = null;
        }
    }

    // ------------------------------------------------------------------ loop

    private void run() {
        tick++;
        if (phase == Phase.OVER || world == null) return;
        try {
            switch (phase) {
                case DEAD, SETUP -> {
                    if (next != null && tick >= nextAt) {
                        Runnable r = next;
                        next = null;
                        r.run();
                    }
                }
                case READY -> ready();
                case PITCH -> pitching();
                case BATTED -> batted();
                default -> {
                }
            }
            if (tick % 10 == 0) hud();
        } catch (RuntimeException e) {
            plugin.getLogger().severe("Baseball broke mid game: " + e);
            e.printStackTrace();
            end("Something went wrong, the game was ended.");
        }
    }

    // ------------------------------------------------------------------ display

    private String count() {
        return "B " + balls + "  S " + strikes + "  " + outs + (outs == 1 ? " out" : " outs");
    }

    private String basesText() {
        StringBuilder sb = new StringBuilder();
        String[] names = {"1B", "2B", "3B"};
        for (int i = 0; i < 3; i++) sb.append(bases[i] != null ? "§e" : "§8").append(names[i]).append(" ");
        return sb.toString().trim();
    }

    private String inningText() {
        return (top ? "Top " : "Bot ") + inning;
    }

    String status() {
        return Team.RED.tag() + " §f" + score.get(Team.RED) + " §8- §f" + score.get(Team.BLUE) + " " + Team.BLUE.tag()
                + " §8• §f" + inningText() + " §8• §7" + count();
    }

    private void refresh() {
        if (board == null) return;
        board.update(
                Team.RED.color + "§lRED §f§l" + score.get(Team.RED) + " §8§l- §f§l" + score.get(Team.BLUE) + " " + Team.BLUE.color + "§lBLUE\n"
                        + "§e§l" + inningText().toUpperCase() + " §8§l| §c§lOUTS §f§l" + outs + "\n"
                        + "§a§lBALLS §f§l" + balls + " §8§l| §e§lSTRIKES §f§l" + strikes,
                "§7At bat §f" + name(batter) + "   §7Pitching §f" + (pitcher == null ? "Machine" : name(pitcher)) + "\n§7On base " + basesText());
    }

    private void hud() {
        refresh();
        for (Player p : online()) {
            UUID id = p.getUniqueId();
            if (phase == Phase.READY && id.equals(pitcher)) {
                long left = Math.max(0, (pitchDeadline - tick + 19) / 20);
                p.sendActionBar("§b§lPITCHING §8• §fRight-click to throw §8• §7" + count() + " §8• §e" + left + "s");
            } else if ((phase == Phase.READY || phase == Phase.PITCH) && id.equals(batter)) {
                p.sendActionBar("§e§lAT BAT §8• §fLeft-click to swing §8• §7" + count());
            } else if (phase == Phase.READY || phase == Phase.PITCH) {
                p.sendActionBar("§7" + count());
            }
            Scoreboard b = Bukkit.getScoreboardManager().getNewScoreboard();
            Objective o = b.registerNewObjective("bb", org.bukkit.scoreboard.Criteria.DUMMY, "§c§lBASEBALL");
            o.setDisplaySlot(DisplaySlot.SIDEBAR);
            int line = 12;
            for (Team t : Team.values()) o.getScore(t.color + t.display + "§7: §f" + score.get(t)).setScore(line--);
            o.getScore(" ").setScore(line--);
            o.getScore("§f" + inningText() + " §7of " + innings).setScore(line--);
            o.getScore("§7" + count()).setScore(line--);
            o.getScore("§7On base: " + basesText()).setScore(line--);
            o.getScore("  ").setScore(line--);
            o.getScore("§7Batting: §f" + name(batter)).setScore(line--);
            o.getScore("§7Pitching: §f" + (pitcher == null ? "Machine" : name(pitcher))).setScore(line--);
            p.setScoreboard(b);
        }
    }

    // ------------------------------------------------------------------ leaving and ending

    /** Adds one player's finished game to /stats. */
    private void record(UUID id, String name, boolean won) {
        var all = plugin.stats();
        String key = Mode.BASEBALL.key;
        Line l = line(id);
        all.add(id, name, key, Stat.GAMES, 1);
        all.finishGame(id, name, key, won, 0, 0, (int) ((System.currentTimeMillis() - startedAt) / 1000));
        all.add(id, name, key, Stat.RUNS, l.runs);
        all.add(id, name, key, Stat.HITS, l.hits);
        all.add(id, name, key, Stat.HOME_RUNS, l.homeRuns);
        all.add(id, name, key, Stat.STRIKEOUTS, l.strikeouts);
    }

    /** Takes someone out of the game. Putting them back in the waiting area is up to the caller. */
    void remove(Player p) {
        UUID id = p.getUniqueId();
        Team t = players.remove(id);
        if (t == null) return;
        broadcast("§f" + p.getName() + " §7left the " + t.tag() + ".");
        // walking out of a real game counts as a loss
        if (phase != Phase.OVER && world != null) {
            record(id, p.getName(), false);
            plugin.stats().gameDone();
        }
        if (phase == Phase.OVER || world == null) return;
        if (started.get(t) > 0 && team(t).isEmpty()) {
            broadcast("§cThe " + t.display + " have nobody left.");
            forfeited = t;
            finish();
            return;
        }
        if (id.equals(batter) && (phase == Phase.READY || phase == Phase.PITCH || phase == Phase.SETUP)) {
            // the batter's gone: the next one steps in
            discardBall();
            batter = null;
            phase = Phase.DEAD;
            after(20, this::nextBatter);
        } else if (id.equals(pitcher)) {
            pitcher = null;
        }
        fieldPos.remove(id);
    }

    void release(Player p) {
        players.remove(p.getUniqueId());
    }

    private void finish() {
        if (phase == Phase.OVER) return;
        phase = Phase.OVER;
        if (task != null) task.cancel();
        discardBall();
        refresh();
        int r = score.get(Team.RED), b = score.get(Team.BLUE);
        Team winner = forfeited != null ? forfeited.other() : r == b ? null : r > b ? Team.RED : Team.BLUE;
        String result = winner == null ? "§e§lTie game" : winner.color + "§l" + winner.display + " win";
        sound("ui.toast.challenge_complete", 1f, 1f);
        title(result, "§f" + r + " §8- §f" + b);
        broadcast(result + " §7" + Team.RED.tag() + " §f" + r + " §8- §f" + b + " " + Team.BLUE.tag());
        players.forEach((id, t) -> record(id, name(id), t == winner));
        plugin.stats().gameDone();
        for (Team t : Team.values()) {
            UUID star = null;
            int best = 0;
            for (UUID id : order.get(t)) {
                int v = line(id).runs * 2 + line(id).hits + line(id).homeRuns * 2 + line(id).strikeouts;
                if (v > best) {
                    best = v;
                    star = id;
                }
            }
            if (star != null) broadcast(t.tag() + " §7best: §f" + name(star) + " §8(" + line(star).hits + " hits, " + line(star).runs
                    + " runs, " + line(star).strikeouts + " strikeouts)");
        }
        if (plugin.isEnabled()) Bukkit.getScheduler().runTaskLater(plugin, () -> manager.close(this), 200L);
    }

    void stop() {
        phase = Phase.OVER;
        if (task != null) task.cancel();
        discardBall();
        if (board != null) board.remove();
    }

    void end(String why) {
        if (phase == Phase.OVER) return;
        broadcast("§c" + why);
        if (world == null) {
            // still loading, so there's nothing to wrap up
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
}
