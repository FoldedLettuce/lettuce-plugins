package xyz.foldedlettuce.lettucegames.baseball;

import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Zombie;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import xyz.foldedlettuce.lettucegames.LettuceGames;
import xyz.foldedlettuce.lettucegames.Mode;
import xyz.foldedlettuce.lettucegames.Stats.Stat;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * One running baseball game, played by the usual rules.
 * <ul>
 *   <li>Red bats in the top of each inning, Blue in the bottom. Three outs end a half. Tied games go to extra innings.</li>
 *   <li>The pitcher picks a pitch with the hotbar and right-clicks to throw a snowball at the strike zone hologram over
 *       the plate. The batter has a bow: a drawn arrow that meets the ball hits it, and the arrow's angle and power, where
 *       it met the ball and the pitch itself decide where the ball goes. Letting an arrow go during a pitch is a swing.</li>
 *   <li>Strike zone pitches that aren't hit are strikes, anything else is a ball unless it was swung at. Three strikes is
 *       out, four balls is a walk, a foul ball is a strike unless there are already two.</li>
 *   <li>Fielders left-click the ball to catch it (a catch in the air is an out) or pick it up, and right-click to throw it
 *       to whoever they're looking at. Offense can't touch the ball once it's hit.</li>
 *   <li>Runners run for real. A runner is out if a fielder holding the ball punches them while they're off a base (a tag),
 *       or if a fielder holding the ball stands on the base they're forced to run to before they get there.</li>
 *   <li>When too many of a team are on base for anyone to bat, the runner closest to home turns into a zombie that runs
 *       the bases for them.</li>
 *   <li>With an odd number of players, one plays defense for both teams.</li>
 * </ul>
 * Every number is in config.yml under baseball:.
 */
final class BaseballGame {
    static final String TAG = "§c§lBASEBALL §8» §7";

    enum Phase { LOADING, SETUP, READY, PITCH, LIVE, DEAD, OVER }

    /** The party's game settings, already turned into numbers. */
    record Options(int innings, int infield, int outfield, double pitchSpeed, double zone, double power, int clock,
                   boolean force) { }

    /** One player's numbers for /stats. */
    private static final class Line {
        int hits, homeRuns, runs, strikeouts;
    }

    /** Someone running the bases: a player, or the zombie standing in for them. */
    private static final class Runner {
        final UUID owner;
        final Team team;
        /** bases touched in order: 0 is still at home plate, 3 is third base, 4 has scored */
        int progress;
        boolean out, batterRunner;
        /** the runner who's pushing this one along, so they're forced to go when it's forced to */
        Runner behind;
        Zombie zombie;

        Runner(UUID owner, Team team, int progress) {
            this.owner = owner;
            this.team = team;
            this.progress = progress;
        }
    }

    /** An arrow the batter let go of. */
    private static final class Tracked {
        final AbstractArrow arrow;
        Vector prev;
        final long born;
        boolean used;

        Tracked(AbstractArrow arrow, long born) {
            this.arrow = arrow;
            this.prev = arrow.getLocation().toVector();
            this.born = born;
        }
    }

    private final LettuceGames plugin;
    private final BaseballManager manager;
    final String map;
    final Options opt;
    World world;
    private Diamond d;
    private ScoreBoard board;
    private BlockDisplay zone;
    /** the strike zone, after the game setting has scaled it: width, then low and high above home plate */
    private double zoneW, zoneLo, zoneHi;
    final Map<UUID, Team> players = new LinkedHashMap<>();
    /** with an odd number of players, this one plays for both teams, see sharedBats() */
    UUID shared;
    private final Map<Team, List<UUID>> order = new EnumMap<>(Team.class);
    private final Map<Team, Integer> nextUp = new EnumMap<>(Team.class);
    private final Map<Team, Integer> started = new EnumMap<>(Team.class);
    private final Map<Team, Integer> score = new EnumMap<>(Team.class);
    private final Map<UUID, Line> lines = new HashMap<>();
    private final Map<UUID, Integer> pitched = new HashMap<>();
    private final Map<UUID, Diamond.Pos> fieldPos = new HashMap<>();
    private final Map<UUID, Vector> lastPos = new HashMap<>();
    private final Map<UUID, Vector> moving = new HashMap<>();

    Phase phase = Phase.LOADING;
    private long tick;
    private long startedAt;
    private BukkitTask task;
    private Runnable next;
    private long nextAt;
    private double gravity = 0.025, drag = 0.992;

    private int inning = 1;
    private boolean top = true;
    private int outs, balls, strikes;
    private final List<Runner> runners = new ArrayList<>();
    private final List<Runner> playRuns = new ArrayList<>();
    private Runner batterRun;
    private UUID batter, pitcher;
    private Team forfeited;

    // the pitch
    private Ball ball;
    private Pitch pitchType = Pitch.FOUR_SEAM;
    private double pitchD0, pitchScale = 1;
    private boolean crossed, swung, zoneStrike, bounced;
    private long resolveAt, pitchEnds, pitchDeadline, readyAt;
    private final List<Tracked> arrows = new ArrayList<>();
    // the ball in play
    private UUID holder, throwTarget;
    /** hit by the bat and nobody has held it since */
    private boolean ballBatted;
    /** it has touched a block since it was hit, so catching it isn't a fly out */
    private boolean touched;
    private long playStart;
    private int settledTicks;

    BaseballGame(LettuceGames plugin, BaseballManager manager, String map, Options opt) {
        this.plugin = plugin;
        this.manager = manager;
        this.map = map;
        this.opt = opt;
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

    boolean has(UUID id) {
        return players.containsKey(id) || id.equals(shared);
    }

    /** Everyone playing who's online, the shared player too. */
    List<Player> online() {
        List<Player> out = new ArrayList<>();
        for (UUID id : players.keySet()) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) out.add(p);
        }
        if (shared != null) {
            Player p = Bukkit.getPlayer(shared);
            if (p != null) out.add(p);
        }
        return out;
    }

    /** The players on a side, not counting the shared one. */
    private List<Player> team(Team t) {
        List<Player> out = new ArrayList<>();
        for (Map.Entry<UUID, Team> en : players.entrySet()) {
            Player p = en.getValue() == t ? Bukkit.getPlayer(en.getKey()) : null;
            if (p != null) out.add(p);
        }
        return out;
    }

    /** Defense for both teams by default. Set baseball.shared-player to offense to have them bat for both instead. */
    private boolean sharedBats() {
        return "offense".equalsIgnoreCase(plugin.getConfig().getString("baseball.shared-player", "defense"));
    }

    private List<UUID> fielderIds(Team t) {
        List<UUID> out = new ArrayList<>();
        for (Player p : team(t)) out.add(p.getUniqueId());
        if (shared != null && !sharedBats() && Bukkit.getPlayer(shared) != null) out.add(shared);
        return out;
    }

    private boolean available(UUID id) {
        return has(id) && Bukkit.getPlayer(id) != null;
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

    /** Which side someone is playing for right now. */
    private Team sideNow(UUID id) {
        Team t = players.get(id);
        if (t != null) return t;
        return fieldPos.containsKey(id) ? fielding() : batting();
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

    boolean isFielder(Player p) {
        return fieldPos.containsKey(p.getUniqueId());
    }

    private static Vector vec(Location l) {
        return l.toVector();
    }

    private Location at(Vector v) {
        return new Location(world, v.getX(), v.getY(), v.getZ());
    }

    private static double flat(Vector a, Vector b) {
        return Math.hypot(a.getX() - b.getX(), a.getZ() - b.getZ());
    }

    /** Standing on a base (or close enough to touch it). */
    private boolean near(Location l, Vector base) {
        return Math.abs(l.getY() - base.getY()) <= 3.5 && flat(vec(l), base) <= cfg("base-radius", 1.8);
    }

    private Location faceHome(Vector v) {
        return new Location(world, v.getX(), v.getY(), v.getZ(), d.towardHome(v), 0f);
    }

    // ------------------------------------------------------------------ starting

    void begin(Diamond diamond, BaseballMaps.BoardSpot spot, float[] scales, List<Player> joining) {
        d = diamond;
        gravity = cfg("gravity", 0.025);
        drag = cfg("drag", 0.992);
        startedAt = System.currentTimeMillis();
        try {
            board = new ScoreBoard(world, spot, scales[0], scales[1]);
        } catch (RuntimeException e) {
            plugin.getLogger().warning("Couldn't build the baseball scoreboard: " + e);
        }
        try {
            buildZone();
        } catch (RuntimeException e) {
            plugin.getLogger().warning("Couldn't build the strike zone: " + e);
        }
        for (Map.Entry<UUID, Team> en : players.entrySet()) {
            order.get(en.getValue()).add(en.getKey());
            started.merge(en.getValue(), 1, Integer::sum);
        }
        if (shared != null && sharedBats()) for (Team t : Team.values()) order.get(t).add(shared);
        for (Player p : joining) {
            Team t = players.get(p.getUniqueId());
            plugin.resetPlayer(p, GameMode.ADVENTURE);
            p.teleport(d.bench(world));
            if (t != null) {
                suit(p, t);
                p.sendMessage(TAG + "You're on the " + t.tag() + ".");
            } else {
                p.sendMessage(TAG + "You play for §bboth teams§7, " + (sharedBats() ? "batting for whoever's up." : "fielding for whoever's in the field."));
            }
        }
        title(Team.RED.color + "§lRED §f§lvs " + Team.BLUE.color + "§lBLUE", "§7" + opt.innings + " innings on " + map.replace("bb_", ""));
        for (Team t : Team.values()) {
            broadcast(t.tag() + "§8: §f" + (team(t).isEmpty() ? "nobody (a machine pitches to them)"
                    : String.join(", ", team(t).stream().map(Player::getName).toList())));
        }
        if (shared != null) broadcast("§bBoth teams§8: §f" + name(shared));
        broadcast("§7Pitcher: §fhotbar 1-5 picks the pitch, right-click throws it. §7Batter: §fshoot your bow at the ball.");
        broadcast("§7Fielders: §fleft-click the ball to catch it, right-click to throw. §7Hold the ball and §fpunch a runner §7who's off a base to tag them.");
        sound("item.goat_horn.sound.2", 1f, 1f);
        phase = Phase.DEAD;
        after(80, this::startHalf);
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::run, 1L, 1L);
    }

    private void after(int ticks, Runnable r) {
        next = r;
        nextAt = tick + ticks;
    }

    /** The strike zone floating over home plate, a pane of glass facing the mound. */
    private void buildZone() {
        double mid = (d.zoneLow + d.zoneHigh) / 2, half = (d.zoneHigh - d.zoneLow) / 2 * opt.zone;
        zoneW = d.zoneWidth * opt.zone;
        zoneLo = mid - half;
        zoneHi = mid + half;
        Location at = new Location(world, d.home.getX(), d.home.getY() + zoneLo, d.home.getZ(),
                Diamond.yawToward(d.forward.getX(), d.forward.getZ()), 0f);
        final float w = (float) zoneW, h = (float) (zoneHi - zoneLo);
        zone = world.spawn(at, BlockDisplay.class, e -> {
            e.setBlock(Material.LIGHT_BLUE_STAINED_GLASS.createBlockData());
            e.setTransformation(new Transformation(new Vector3f(-w / 2f, 0f, -0.03f), new Quaternionf(), new Vector3f(w, h, 0.06f),
                    new Quaternionf()));
            e.setPersistent(false);
            e.setGlowing(true);
            e.setBrightness(new org.bukkit.entity.Display.Brightness(15, 15));
        });
    }

    private void suit(Player p, Team t) {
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

    private void swiftness(Player p, int level) {
        p.removePotionEffect(PotionEffectType.SPEED);
        p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, PotionEffect.INFINITE_DURATION, Math.max(0, level - 1), false, false, false));
    }

    // ------------------------------------------------------------------ innings

    private void startHalf() {
        outs = 0;
        balls = 0;
        strikes = 0;
        clearRunners();
        batter = null;
        discardBall();
        Team bat = batting();
        boolean anyone = false;
        for (UUID id : order.get(bat)) if (available(id)) anyone = true;
        if (!anyone) {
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

    /** Whoever has pitched least recently throws, everyone else takes a spot in the order of Pos.PRIORITY. */
    private void assignFielders() {
        fieldPos.clear();
        List<UUID> fld = fielderIds(fielding());
        pitcher = null;
        if (fld.isEmpty()) return;
        UUID best = fld.get(0);
        for (UUID id : fld) if (pitched.getOrDefault(id, 0) < pitched.getOrDefault(best, 0)) best = id;
        pitcher = best;
        pitched.merge(best, 1, Integer::sum);
        fieldPos.put(best, Diamond.Pos.PITCHER);
        int spot = 0;
        for (UUID id : fld) {
            if (id.equals(best)) continue;
            // more fielders than spots: the extras wait on the bench
            if (spot < Diamond.Pos.PRIORITY.size()) fieldPos.put(id, Diamond.Pos.PRIORITY.get(spot++));
        }
        for (UUID id : fld) {
            Player p = Bukkit.getPlayer(id);
            Diamond.Pos pos = fieldPos.get(id);
            if (p != null) p.sendMessage(TAG + (pos == null ? "You're on the bench this inning." : "You're the §f" + pos.display + "§7."));
        }
    }

    private void nextBatter() {
        Team bat = batting();
        List<UUID> lineup = order.get(bat);
        batter = null;
        batterRun = null;
        // the next one in the order who isn't standing on a base
        for (int i = 0; i < lineup.size(); i++) {
            int at = nextUp.get(bat) % lineup.size();
            nextUp.put(bat, at + 1);
            UUID id = lineup.get(at);
            if (available(id) && humanRunner(id) == null) {
                batter = id;
                break;
            }
        }
        if (batter == null) {
            // everyone who can bat is on a base: the runner closest to home hands over to a zombie
            Runner lead = null;
            for (Runner r : runners) {
                if (r.zombie == null && !r.out && r.progress < 4 && available(r.owner) && (lead == null || r.progress > lead.progress)) lead = r;
            }
            if (lead != null) {
                makeZombie(lead);
                batter = lead.owner;
                Player p = Bukkit.getPlayer(batter);
                if (p != null) p.sendMessage(TAG + "§eToo many of you are on base, a zombie takes your spot so you can bat.");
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

    /** Turns a runner into a zombie standing on their base. */
    private void makeZombie(Runner r) {
        final Team t = r.team;
        final String nm = name(r.owner);
        final int amp = Math.max(0, opt.infield - 1);
        Location where = faceHome(d.baseVec(r.progress));
        r.zombie = world.spawn(where, Zombie.class, z -> {
            z.setAdult();
            z.setShouldBurnInDay(false);
            z.setPersistent(false);
            z.setRemoveWhenFarAway(false);
            z.setCanPickupItems(false);
            z.setSilent(true);
            z.setCustomName(t.color + nm + " §7(zombie)");
            z.setCustomNameVisible(true);
            z.getEquipment().clear();
            z.getEquipment().setHelmet(dyed(Material.LEATHER_HELMET, t));
            z.getEquipment().setChestplate(dyed(Material.LEATHER_CHESTPLATE, t));
            // the speed of a sprinting player, then the same swiftness the infielders have
            AttributeInstance a = z.getAttribute(Attribute.MOVEMENT_SPEED);
            if (a != null) a.setBaseValue(0.13);
            z.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, PotionEffect.INFINITE_DURATION, amp, false, false, false));
        });
        try {
            // zombies attack whoever's near, these only run
            Bukkit.getMobGoals().removeAllGoals(r.zombie);
        } catch (RuntimeException e) {
            plugin.getLogger().warning("Couldn't clear a baseball zombie's goals: " + e);
        }
        r.zombie.setTarget(null);
    }

    /** Everyone back to their spot with the right gear. */
    private void place() {
        for (Player p : online()) {
            UUID id = p.getUniqueId();
            Runner run = humanRunner(id);
            Diamond.Pos pos = fieldPos.get(id);
            boolean bat = id.equals(batter);
            Location where;
            if (bat) where = d.batter(world);
            else if (run != null) where = faceHome(d.baseVec(run.progress));
            else if (pos != null) where = d.spawn(world, pos);
            else where = d.bench(world);
            p.teleport(where);
            p.setVelocity(new Vector(0, 0, 0));
            p.getInventory().clear();
            suit(p, sideNow(id));
            swiftness(p, pos != null && pos.outfield ? opt.outfield : opt.infield);
            if (bat) {
                ItemStack bow = tool(Material.BOW, "§e§lBat", "§7Pull back and let go as the ball", "§7comes in. Aim where you want it to go.");
                ItemMeta m = bow.getItemMeta();
                m.setUnbreakable(true);
                m.addEnchant(Enchantment.INFINITY, 1, true);
                bow.setItemMeta(m);
                p.getInventory().setItem(0, bow);
                p.getInventory().setItem(1, new ItemStack(Material.ARROW));
            } else if (id.equals(pitcher)) {
                Pitch[] all = Pitch.values();
                for (int i = 0; i < all.length; i++) p.getInventory().setItem(i, all[i].item((int) Math.round(opt.pitchSpeed * 100)));
            }
            p.getInventory().setHeldItemSlot(0);
        }
        for (Runner r : runners) {
            if (r.zombie != null && r.zombie.isValid() && !r.out) r.zombie.teleport(faceHome(d.baseVec(r.progress)));
        }
    }

    private void benchPlayer(Player p) {
        p.teleport(d.bench(world));
        p.getInventory().clear();
        suit(p, sideNow(p.getUniqueId()));
    }

    private void endHalf() {
        phase = Phase.DEAD;
        clearRunners();
        discardBall();
        int r = score.get(Team.RED), b = score.get(Team.BLUE);
        if (top) {
            // the home team doesn't bat in the last inning if it's already ahead
            if (inning >= opt.innings && b > r) {
                finish();
                return;
            }
            top = false;
        } else {
            if (inning >= opt.innings && r != b) {
                finish();
                return;
            }
            if (inning >= opt.innings + (int) cfg("extra-innings", 3)) {
                finish();
                return;
            }
            inning++;
            top = true;
            if (inning > opt.innings) broadcast("§e§lExtra innings!");
        }
        broadcast("§7" + scoreText());
        after(60, this::startHalf);
    }

    private void clearRunners() {
        for (Runner r : runners) if (r.zombie != null) r.zombie.remove();
        runners.clear();
        playRuns.clear();
        batterRun = null;
    }

    /** Takes out and scored runners off the field, everyone else just stays on their base. */
    private void purge() {
        for (Runner r : new ArrayList<>(runners)) {
            if (r.out || r.progress >= 4) {
                if (r.zombie != null) r.zombie.remove();
                r.zombie = null;
                runners.remove(r);
            } else {
                r.behind = null;
                r.batterRunner = false;
            }
        }
        batterRun = null;
        playRuns.clear();
    }

    private Runner runnerAt(int progress) {
        for (Runner r : runners) if (!r.out && r.progress == progress) return r;
        return null;
    }

    /** A player running the bases themselves, not one a zombie stands in for. */
    private Runner humanRunner(UUID id) {
        for (Runner r : runners) if (r.zombie == null && !r.out && r.progress < 4 && r.owner.equals(id)) return r;
        return null;
    }

    private Runner runnerOf(Entity e) {
        for (Runner r : runners) {
            if (r.out || r.progress >= 4) continue;
            if (r.zombie != null ? r.zombie.getUniqueId().equals(e.getUniqueId()) : r.owner.equals(e.getUniqueId())) return r;
        }
        return null;
    }

    private Location loc(Runner r) {
        if (r.zombie != null) return r.zombie.isValid() ? r.zombie.getLocation() : null;
        Player p = Bukkit.getPlayer(r.owner);
        return p == null ? null : p.getLocation();
    }

    // ------------------------------------------------------------------ the pitch

    private void readyPitch() {
        discardBall();
        phase = Phase.READY;
        readyAt = tick;
        pitchDeadline = opt.clock > 0 ? tick + opt.clock * 20L : Long.MAX_VALUE;
        Player p = pitcher == null ? null : Bukkit.getPlayer(pitcher);
        if (p != null) p.sendMessage(TAG + "§aYou're up. Pick a pitch with §f1-5§a, aim at the glass, §fright-click §ato throw.");
    }

    private void ready() {
        Player p = pitcher == null ? null : Bukkit.getPlayer(pitcher);
        if (pitcher != null && (p == null || !has(pitcher) || !fieldPos.containsKey(pitcher))) pitcher = null;
        if (pitcher == null) {
            if (tick - readyAt >= 60) pitch(null);
        } else if (tick >= pitchDeadline) {
            broadcast("§ePitch clock ran out, the machine throws it.");
            pitch(null);
        }
    }

    /** The pitcher right-clicking. Null throws one from the machine. */
    void pitch(Player p) {
        if (phase != Phase.READY || d == null) return;
        if (p != null && !isPitcher(p)) return;
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        Vector zoneMid = new Vector(d.home.getX(), d.home.getY() + (zoneLo + zoneHi) / 2, d.home.getZ());
        Pitch type;
        Vector start;
        Vector target = zoneMid.clone();
        if (p != null) {
            Pitch[] all = Pitch.values();
            int slot = p.getInventory().getHeldItemSlot();
            type = slot < all.length ? all[slot] : Pitch.FOUR_SEAM;
            Location eye = p.getEyeLocation();
            Vector dir = eye.getDirection();
            start = vec(eye).add(dir.clone().multiply(0.7)).add(new Vector(0, -0.25, 0));
            // wherever they're looking at the plate is where they're aiming
            double dn = dir.getX() * d.forward.getX() + dir.getZ() * d.forward.getZ();
            if (dn < -0.05) {
                double s = -d.depth(vec(eye)) / dn;
                if (s > 0 && s < 250) {
                    target = vec(eye).add(dir.clone().multiply(s));
                    target.setY(Math.max(d.home.getY() - 0.8, Math.min(d.home.getY() + 4.0, target.getY())));
                    double lat = d.lateral(target);
                    if (Math.abs(lat) > 6) target.add(d.right.clone().multiply(Math.signum(lat) * 6 - lat));
                }
            }
        } else {
            Pitch[] all = Pitch.values();
            type = all[rnd.nextInt(all.length)];
            start = vec(d.mound(world)).add(new Vector(0, 1.6, 0));
            if (rnd.nextDouble() < cfg("machine-strike-chance", 0.65)) {
                target.add(d.right.clone().multiply((rnd.nextDouble() - 0.5) * zoneW * 0.9));
                target.setY(d.home.getY() + zoneLo + rnd.nextDouble() * (zoneHi - zoneLo));
            } else {
                double side = rnd.nextBoolean() ? 1 : -1;
                target.add(d.right.clone().multiply(side * (zoneW / 2 + 0.25 + rnd.nextDouble() * 0.8)));
                target.setY(d.home.getY() + zoneLo + rnd.nextDouble() * (zoneHi - zoneLo));
            }
        }
        double speed = type.speed * opt.pitchSpeed * (1 + rnd.nextGaussian() * 0.02);
        Vector v = solve(type, start, target, speed);
        // no two pitches are the same: it strays a little from the aim, and the bend varies
        double sigma = type.spread * cfg("pitch-spread", 1.0) / Math.max(5.0, start.distance(target));
        v.add(new Vector(rnd.nextGaussian(), rnd.nextGaussian() * 0.7, rnd.nextGaussian()).multiply(sigma * speed));
        pitchScale = Math.max(0.4, 1 + rnd.nextGaussian() * cfg("break-variation", 0.12));
        pitchType = type;
        pitchD0 = d.depth(start);
        ball = new Ball(world, start);
        ball.vel.copy(v);
        crossed = false;
        swung = false;
        zoneStrike = false;
        bounced = false;
        pitchEnds = tick + 20 * 8;
        phase = Phase.PITCH;
        world.playSound(at(start), "minecraft:entity.snowball.throw", 1.2f, 0.8f);
        online().forEach(o -> o.sendActionBar("§7" + (pitcher == null ? "Machine" : name(pitcher)) + " throws a " + pitchType.tag()));
    }

    /** The pull on a pitch at this point of its flight, in blocks per tick squared. */
    private Vector accel(Pitch t, double frac, double scale) {
        double late = t.late ? 0.3 + 2.1 * frac * frac : 1.0;
        Vector a = d.pitchRight().multiply(t.lat * late * scale);
        a.setY(-cfg("pitch-gravity", 0.004) + t.up * late * scale);
        return a;
    }

    /** Where a pitch thrown like this crosses the plane of home plate, null if it never does. */
    private Vector crossing(Pitch t, Vector start, Vector v0, double scale) {
        double d0 = d.depth(start);
        if (d0 <= 0) return null;
        Vector p = start.clone(), v = v0.clone();
        for (int i = 0; i < 200; i++) {
            double frac = Math.max(0, Math.min(1, 1 - d.depth(p) / d0));
            v.add(accel(t, frac, scale));
            Vector n = p.clone().add(v);
            double u1 = d.depth(n);
            if (u1 <= 0) {
                double u0 = d.depth(p);
                return p.clone().add(n.clone().subtract(p).multiply(u0 / (u0 - u1)));
            }
            p = n;
        }
        return null;
    }

    /** The throw that makes this pitch, bend and all, land on the target. */
    private Vector solve(Pitch t, Vector start, Vector target, double speed) {
        Vector aim = target.clone();
        Vector v = aim.clone().subtract(start).normalize().multiply(speed);
        for (int i = 0; i < 5; i++) {
            Vector x = crossing(t, start, v, 1.0);
            if (x == null) break;
            aim.add(target.clone().subtract(x));
            v = aim.clone().subtract(start).normalize().multiply(speed);
        }
        return v;
    }

    private void pitching() {
        double frac = pitchD0 <= 0 ? 1 : Math.max(0, Math.min(1, 1 - d.depth(ball.pos) / pitchD0));
        Ball.Contact c = ball.step(accel(pitchType, frac, pitchScale), 1.0);
        if (c != null) bounced = true;
        updateArrows(true);
        if (phase != Phase.PITCH || ball == null) return;
        double u0 = d.depth(ball.prev), u1 = d.depth(ball.pos);
        if (!crossed && u0 > 0 && u1 <= 0) {
            crossed = true;
            Vector cross = ball.prev.clone().add(ball.pos.clone().subtract(ball.prev).multiply(u0 / (u0 - u1)));
            double h = cross.getY() - d.home.getY();
            zoneStrike = Math.abs(d.lateral(cross)) <= zoneW / 2 && h >= zoneLo && h <= zoneHi;
            // the batter can still get an arrow into it for a few ticks as it goes by
            resolveAt = tick + 5;
        }
        if (crossed && tick >= resolveAt || tick >= pitchEnds) callPitch();
    }

    /** The pitch wasn't hit: ball or strike. */
    private void callPitch() {
        boolean strike = swung || crossed && zoneStrike && !bounced;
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

    /** A walk only moves the runners it has to. */
    private void walk() {
        Runner r1 = runnerAt(1), r2 = runnerAt(2), r3 = runnerAt(3);
        if (r1 != null) {
            if (r2 != null) {
                if (r3 != null) {
                    r3.progress = 4;
                    scoreRun(r3);
                }
                r2.progress = 3;
            }
            r1.progress = 2;
        }
        runners.add(new Runner(batter, batting(), 1));
    }

    // ------------------------------------------------------------------ the swing

    /** The batter let go of an arrow. Doing it while a pitch is coming is a swing. */
    void arrowShot(Player p, AbstractArrow arrow) {
        arrow.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
        arrow.setDamage(0);
        if (!isBatter(p)) {
            arrow.remove();
            return;
        }
        arrows.add(new Tracked(arrow, tick));
        if (phase == Phase.PITCH && !swung) swung = true;
    }

    /** An arrow hit a block. */
    void arrowLanded(AbstractArrow arrow) {
        arrow.remove();
    }

    /** Where two things moving in straight lines this tick come closest: the time in 0..1 and the distance. */
    private static double[] closest(Vector a0, Vector a1, Vector b0, Vector b1) {
        Vector r0 = a0.clone().subtract(b0);
        Vector dv = a1.clone().subtract(a0).subtract(b1.clone().subtract(b0));
        double dd = dv.lengthSquared();
        double t = dd < 1e-9 ? 0 : -r0.dot(dv) / dd;
        t = Math.max(0, Math.min(1, t));
        return new double[]{t, r0.add(dv.multiply(t)).length()};
    }

    private static Vector lerp(Vector a, Vector b, double t) {
        return a.clone().add(b.clone().subtract(a).multiply(t));
    }

    /** Moves the arrows along, and looks for one meeting the ball. */
    private void updateArrows(boolean check) {
        Iterator<Tracked> it = arrows.iterator();
        while (it.hasNext()) {
            Tracked a = it.next();
            if (!a.arrow.isValid() || tick - a.born > 60) {
                a.arrow.remove();
                it.remove();
                continue;
            }
            Vector cur = a.arrow.getLocation().toVector();
            if (check && !a.used && phase == Phase.PITCH && ball != null) {
                double[] cl = closest(a.prev, cur, ball.prev, ball.pos);
                if (cl[1] <= cfg("bat-radius", 0.9)) {
                    double depth = d.depth(lerp(ball.prev, ball.pos, cl[0]));
                    if (depth >= -1.5 && depth <= cfg("max-hit-depth", 22)) {
                        a.used = true;
                        contact(a, cur, cl[0]);
                    }
                }
            }
            a.prev = cur;
        }
    }

    /**
     * The arrow met the ball. The ball goes the way the arrow was heading, bent by where on the ball it hit (under it
     * lifts it, over the top chops it into the ground, off to a side sprays it) and by the pitch's own path. A fully
     * drawn bow hits much harder than a weak one, a faster pitch comes off harder.
     */
    private void contact(Tracked a, Vector arrowNow, double t) {
        Vector arrowAt = lerp(a.prev, arrowNow, t), ballAt = lerp(ball.prev, ball.pos, t);
        Vector va = a.arrow.getVelocity();
        double aSpeed = va.length();
        double force = Math.min(1.0, aSpeed / 3.0);
        Vector aim = aSpeed < 1e-6 ? d.forward.clone() : va.clone().normalize();
        double radius = cfg("bat-radius", 0.9);
        Vector off = ballAt.clone().subtract(arrowAt);
        double sloppy = Math.min(1.0, off.length() / radius);
        Vector dir = aim.clone();
        if (off.length() > 0.05) dir.add(off.clone().normalize().multiply(sloppy * cfg("contact-spray", 0.9)));
        Vector in = ball.vel.clone();
        double inSpeed = in.length();
        if (inSpeed > 1e-6) dir.add(in.clone().normalize().multiply(-cfg("pitch-influence", 0.3)));
        if (dir.lengthSquared() < 1e-6) dir = aim.clone();
        dir.normalize();
        double power = (0.30 + 0.70 * force) * (1.0 - 0.35 * sloppy);
        double pitchBoost = 0.85 + 0.15 * Math.min(1.5, inSpeed / 1.5);
        double speed = Math.min(cfg("hit-speed", 3.0) * opt.power * power * pitchBoost, cfg("max-hit-speed", 3.4));
        a.arrow.remove();
        ball.pos.copy(ballAt);
        ball.prev.copy(ballAt);
        ball.vel.copy(dir.multiply(speed));
        ball.rolling = false;
        ball.stopped = false;
        world.playSound(at(ballAt), "minecraft:block.wood.break", 1.6f, 1.5f);
        world.spawnParticle(Particle.CRIT, at(ballAt), 12, 0.2, 0.2, 0.2, 0.3);
        putInPlay();
    }

    /** The ball's been hit: the batter becomes a runner and the fielders go after it. */
    private void putInPlay() {
        phase = Phase.LIVE;
        playStart = tick;
        settledTicks = 0;
        ballBatted = true;
        touched = false;
        holder = null;
        throwTarget = null;
        batterRun = new Runner(batter, batting(), 0);
        batterRun.batterRunner = true;
        // everyone the batter's pushing toward their base is forced
        Runner behind = batterRun;
        for (int p = 1; p <= 3 && behind != null; p++) {
            Runner r = runnerAt(p);
            if (r == null) break;
            r.behind = behind;
            behind = r;
        }
        runners.add(batterRun);
        Player b = Bukkit.getPlayer(batter);
        if (b != null) {
            b.getInventory().clear();
            suit(b, batting());
            b.sendMessage(TAG + "§aRun! §7Touch the bases in order.");
        }
    }

    // ------------------------------------------------------------------ the ball in play

    private void live() {
        trackMovement();
        if (ball != null) {
            Ball.Contact c = ball.step(new Vector(0, -gravity, 0), drag);
            if (c != null) onContact();
            if (phase != Phase.LIVE) return;
            if (ball != null) checkWall();
            if (phase != Phase.LIVE) return;
            if (ball != null) autoCatch();
            if (phase != Phase.LIVE) return;
            if (ball != null && tick % 3 == 0) marker();
        }
        runnerTick();
        if (phase != Phase.LIVE) return;
        endCheck();
    }

    /** How fast each player is moving, so a throw can lead them. */
    private void trackMovement() {
        for (Player p : online()) {
            Vector now = vec(p.getLocation());
            Vector was = lastPos.put(p.getUniqueId(), now);
            if (was != null) moving.put(p.getUniqueId(), now.clone().subtract(was));
        }
    }

    /** The first time the ball touches anything after being hit decides if it's fair or foul. */
    private void onContact() {
        if (touched) return;
        touched = true;
        if (ballBatted && !d.fair(ball.pos)) foulBall();
    }

    /** A foul ball is a strike, but never the third. */
    private void foulBall() {
        discardBall();
        if (strikes < 2) strikes++;
        broadcast("§eFoul ball.");
        runners.remove(batterRun);
        batterRun = null;
        endPlay(false, "§eFoul ball");
    }

    /** The outfield wall: over it is a home run, into it and the ball comes back in play. */
    private void checkWall() {
        Vector p = ball.pos;
        double dx = p.getX() - d.home.getX(), dz = p.getZ() - d.home.getZ();
        double dist = Math.hypot(dx, dz);
        if (dist < d.baseDist * 2 || d.depth(p) <= 0) return;
        double[] w = d.wallAt(dx, dz);
        if (dist < w[0]) return;
        boolean high = p.getY() - d.home.getY() >= d.wallHeight;
        if (high && ballBatted) {
            if (d.fair(p)) {
                homeRun((int) Math.round(dist));
                return;
            }
            if (!touched) {
                touched = true;
                foulBall();
                return;
            }
        }
        if (!touched) {
            touched = true;
            if (ballBatted && !d.fair(p)) {
                foulBall();
                return;
            }
        }
        // it hit the fence: back inside, losing speed
        double back = w[0] - 0.4;
        ball.pos.setX(d.home.getX() + dx / dist * back);
        ball.pos.setZ(d.home.getZ() + dz / dist * back);
        double vn = ball.vel.getX() * w[1] + ball.vel.getZ() * w[2];
        if (vn > 0) {
            ball.vel.setX(ball.vel.getX() - 1.5 * vn * w[1]);
            ball.vel.setZ(ball.vel.getZ() - 1.5 * vn * w[2]);
        }
    }

    /** Where a ball in the air will come down, null if it doesn't. */
    private Vector predictLanding() {
        Vector p = ball.pos.clone(), v = ball.vel.clone();
        double ground = d.home.getY() + 0.1;
        for (int i = 0; i < 300; i++) {
            v.multiply(drag);
            v.setY(v.getY() - gravity);
            p.add(v);
            if (p.getY() <= ground && v.getY() < 0) return p;
        }
        return null;
    }

    /** A yellow ring on the turf where a fly ball is going to land, for the fielders. */
    private void marker() {
        if (ball.rolling || ball.stopped || touched) return;
        Vector land = predictLanding();
        if (land == null) return;
        Particle.DustOptions dust = new Particle.DustOptions(Color.YELLOW, 1.4f);
        for (UUID id : fielderIds(fielding())) {
            Player p = Bukkit.getPlayer(id);
            if (p == null) continue;
            for (int i = 0; i < 10; i++) {
                double ang = i * Math.PI / 5;
                p.spawnParticle(Particle.DUST, new Location(world, land.getX() + Math.cos(ang) * 0.9, land.getY() + 0.1,
                        land.getZ() + Math.sin(ang) * 0.9), 1, 0, 0, 0, 0, dust);
            }
        }
    }

    /** A thrown ball that reaches who it was thrown to is theirs. */
    private void autoCatch() {
        if (throwTarget == null || ballBatted) return;
        Player t = Bukkit.getPlayer(throwTarget);
        if (t == null || !fieldPos.containsKey(t.getUniqueId())) {
            throwTarget = null;
            return;
        }
        if (vec(t.getLocation()).add(new Vector(0, 1, 0)).distance(ball.pos) <= cfg("auto-catch-radius", 1.7)) collect(t);
    }

    /** A fielder left-clicking: catch the ball if it's within reach, or pick it up. */
    void leftClick(Player p) {
        if (phase != Phase.LIVE || ball == null || holder != null || !isFielder(p)) return;
        Location eye = p.getEyeLocation();
        Vector to = ball.pos.clone().subtract(vec(eye));
        double dist = to.length();
        if (dist > cfg("catch-reach", 4.5)) return;
        Vector look = eye.getDirection();
        double along = to.dot(look);
        boolean aimed = along > 0 && to.clone().subtract(look.clone().multiply(along)).length() <= cfg("catch-radius", 1.3);
        if (dist <= cfg("grab-radius", 1.6) || aimed) collect(p);
    }

    private void collect(Player p) {
        boolean flyOut = ballBatted && !touched;
        discardBall();
        holder = p.getUniqueId();
        throwTarget = null;
        ballBatted = false;
        p.getInventory().setItem(0, tool(Material.SNOWBALL, "§f§lBaseball", "§7Right-click to throw it to who you're", "§7looking at. Punch a runner to tag them."));
        p.getInventory().setHeldItemSlot(0);
        p.playSound(p.getLocation(), "minecraft:entity.item.pickup", 1f, flyOut ? 1.3f : 1f);
        if (!flyOut) {
            p.sendActionBar("§aYou've got the ball");
            return;
        }
        // caught in the air: the batter's out and nobody's forced anymore
        for (Runner r : runners) r.behind = null;
        if (batterRun != null && !batterRun.out) out(batterRun, "caught by " + p.getName(), true);
    }

    /** Right-click: the pitcher throws, a fielder with the ball throws it on. */
    void rightClick(Player p) {
        if (phase == Phase.READY) pitch(p);
        else if (phase == Phase.LIVE) throwBall(p);
    }

    /** A fielder right-clicking with the ball. */
    void throwBall(Player p) {
        if (phase != Phase.LIVE || !p.getUniqueId().equals(holder)) return;
        Location eye = p.getEyeLocation();
        Vector look = eye.getDirection();
        Vector from = vec(eye).add(look.clone().multiply(0.6));
        double speed = cfg("throw-speed", 2.4);
        Player target = pickTarget(p, eye);
        Vector v;
        if (target != null) {
            Vector to = vec(target.getEyeLocation()).add(new Vector(0, -0.4, 0));
            double t = to.distance(from) / speed;
            Vector run = moving.get(target.getUniqueId());
            if (run != null) to.add(run.clone().multiply(t * 0.8));
            t = to.distance(from) / speed;
            double fly = speed / Math.max(0.5, 1 - 0.004 * Math.min(t, 50));
            v = to.subtract(from).normalize().multiply(fly);
            // aim over it so gravity brings it down on them
            v.setY(v.getY() + 0.5 * gravity * t);
            throwTarget = target.getUniqueId();
        } else {
            v = look.clone().multiply(speed);
            throwTarget = null;
        }
        holder = null;
        p.getInventory().setItem(0, null);
        ball = new Ball(world, from);
        ball.vel.copy(v);
        ballBatted = false;
        world.playSound(at(from), "minecraft:entity.snowball.throw", 1f, 1f);
    }

    /** Whoever on the fielding team is closest to where the thrower is looking. */
    private Player pickTarget(Player p, Location eye) {
        Vector look = eye.getDirection();
        double minCos = Math.cos(Math.toRadians(cfg("throw-angle", 18)));
        Player best = null;
        double bestCos = minCos;
        for (UUID id : fielderIds(fielding())) {
            if (id.equals(p.getUniqueId()) || !fieldPos.containsKey(id)) continue;
            Player o = Bukkit.getPlayer(id);
            if (o == null) continue;
            Vector to = vec(o.getEyeLocation()).subtract(vec(eye));
            double len = to.length();
            if (len < 1 || len > 160) continue;
            double cos = to.dot(look) / len;
            if (cos > bestCos) {
                bestCos = cos;
                best = o;
            }
        }
        return best;
    }

    private void discardBall() {
        if (ball != null) {
            ball.remove();
            ball = null;
        }
    }

    private void dropHolder() {
        if (holder == null) return;
        Player h = Bukkit.getPlayer(holder);
        if (h != null) h.getInventory().setItem(0, null);
        holder = null;
    }

    // ------------------------------------------------------------------ running, tags and outs

    /** Still on the hook to run: the batter before reaching first, or anyone forced to go. */
    private boolean mustRun(Runner r) {
        return forced(r) || r.batterRunner && r.progress == 0;
    }

    private boolean forced(Runner r) {
        Runner b = r.behind;
        if (b == null || b.out || b.progress + 1 != r.progress) return false;
        return b.batterRunner || forced(b);
    }

    private boolean isSafe(Runner r) {
        Location l = loc(r);
        return l != null && near(l, d.baseVec(r.progress));
    }

    private static String baseName(int i) {
        return switch (i) {
            case 1 -> "first";
            case 2 -> "second";
            case 3 -> "third";
            default -> "home";
        };
    }

    /** A fielder with the ball punched someone. True if it was a tag play, so the punch itself does nothing. */
    boolean tag(Player p, Entity victim) {
        if (phase != Phase.LIVE || !p.getUniqueId().equals(holder)) return false;
        Runner r = runnerOf(victim);
        if (r == null || r.out) return false;
        updateTouch(r);
        if (r.progress >= 4) return true;
        if (isSafe(r)) {
            p.sendActionBar("§7" + name(r.owner) + " is safe on base");
            return true;
        }
        out(r, "tagged out by " + p.getName(), false);
        return true;
    }

    /** A runner touches the next base once they get to it, and scores by touching home after third. */
    private void updateTouch(Runner r) {
        if (r.out || r.progress >= 4) return;
        Location l = loc(r);
        if (l == null) return;
        int nextBase = r.progress + 1;
        if (near(l, d.baseVec(nextBase))) {
            r.progress = nextBase;
            if (r.progress >= 4) scoreRun(r);
        }
    }

    private void runnerTick() {
        for (Runner r : new ArrayList<>(runners)) {
            if (r.out || r.progress >= 4) continue;
            if (r.zombie != null) zombieThink(r);
            updateTouch(r);
        }
        forceOuts();
    }

    /** A zombie runs to the next base while the ball is loose or it's forced, and holds once a fielder has the ball. */
    private void zombieThink(Runner r) {
        Zombie z = r.zombie;
        if (!z.isValid()) return;
        z.setTarget(null);
        if (tick % 4 != 0) return;
        Location zl = z.getLocation();
        int nextBase = r.progress + 1;
        boolean go;
        if (mustRun(r)) {
            go = true;
        } else if (ballBatted && !touched) {
            // the ball's in the air, so stay on the base until it's caught or drops
            go = false;
        } else if (holder == null) {
            go = true;
        } else {
            // a fielder has it: keep going only if already past halfway
            double toNext = flat(vec(zl), d.baseVec(nextBase)), toCur = flat(vec(zl), d.baseVec(r.progress));
            go = toNext < toCur && toNext < d.baseDist * 0.5;
        }
        Vector goal = go ? d.baseVec(nextBase) : d.baseVec(r.progress);
        Location goalLoc = new Location(world, goal.getX(), goal.getY(), goal.getZ());
        if (!z.getPathfinder().moveTo(goalLoc, 1.0)) {
            // no path found: just walk straight at it
            Vector dir = goal.clone().subtract(vec(zl));
            dir.setY(0);
            double len = dir.length();
            if (len > 0.05) {
                double step = Math.min(len, 4 * 0.28 * (1 + 0.2 * opt.infield));
                Location nl = zl.clone().add(dir.clone().normalize().multiply(step));
                nl.setYaw(Diamond.yawToward(dir.getX(), dir.getZ()));
                z.teleport(nl);
            }
        }
    }

    /** A fielder holding the ball on a base that a forced runner hasn't reached yet gets them out. */
    private void forceOuts() {
        if (holder == null || !opt.force) return;
        Player h = Bukkit.getPlayer(holder);
        if (h == null) return;
        Location hl = h.getLocation();
        for (int j = 1; j <= 4; j++) {
            if (!near(hl, d.baseVec(j))) continue;
            for (Runner r : new ArrayList<>(runners)) {
                if (r.out || r.progress >= 4 || r.progress + 1 != j || !forced(r)) continue;
                out(r, "forced out at " + baseName(j), true);
                if (phase != Phase.LIVE) return;
            }
        }
    }

    private void scoreRun(Runner r) {
        score.merge(r.team, 1, Integer::sum);
        line(r.owner).runs++;
        playRuns.add(r);
        broadcast(r.team.color + name(r.owner) + " §7scores! " + scoreText());
        sound("block.note_block.bell", 1f, 1.5f);
        sendOff(r);
    }

    /** A runner who's out or scored leaves the field. */
    private void sendOff(Runner r) {
        if (r.zombie != null) {
            r.zombie.remove();
            r.zombie = null;
        } else {
            Player p = Bukkit.getPlayer(r.owner);
            if (p != null) benchPlayer(p);
        }
    }

    /**
     * Puts a runner out. {@code force} is for outs where a run can't count if it was the third: a force out, the batter
     * out on their way to first, or a catch.
     */
    private void out(Runner r, String how, boolean force) {
        if (r.out) return;
        r.out = true;
        outs++;
        broadcast(r.team.color + name(r.owner) + " §7is out §8(" + how + ")§7.");
        sound("entity.item.pickup", 1f, 0.7f);
        sendOff(r);
        if (outs >= 3) threeOuts(force || r.batterRunner && r.progress == 0);
    }

    private void threeOuts(boolean noRuns) {
        if (noRuns && !playRuns.isEmpty()) {
            for (Runner s : playRuns) {
                score.merge(s.team, -1, Integer::sum);
                line(s.owner).runs--;
            }
            broadcast("§7The run" + (playRuns.size() > 1 ? "s don't" : " doesn't") + " count.");
        }
        playRuns.clear();
        endPlay(true, "§c§lThree outs");
    }

    private void homeRun(int dist) {
        discardBall();
        Line l = line(batter);
        l.hits++;
        l.homeRuns++;
        broadcast(batting().color + name(batter) + " §7hits a §6§lHOME RUN§7! §8(" + dist + " blocks)");
        sound("entity.player.levelup", 1f, 1f);
        // everyone on base scores along with the batter
        for (Runner r : new ArrayList<>(runners)) {
            if (r.out || r.progress >= 4) continue;
            r.progress = 4;
            scoreRun(r);
        }
        Player b = Bukkit.getPlayer(batter);
        if (b != null) world.spawnParticle(Particle.FIREWORK, b.getLocation().add(0, 2, 0), 40, 0.5, 0.5, 0.5, 0.1);
        endPlay(true, "§6§lHOME RUN");
    }

    /** Nobody's still got to run and the ball's dead (held, or stopped), or time ran out. */
    private void endCheck() {
        boolean settled = true;
        for (Runner r : runners) {
            if (r.out || r.progress >= 4) continue;
            if (mustRun(r) || !isSafe(r)) {
                settled = false;
                break;
            }
        }
        boolean dead = holder != null || ball != null && ball.stopped;
        settledTicks = settled && dead ? settledTicks + 1 : 0;
        if (settledTicks >= (int) cfg("settle-ticks", 30) || tick - playStart >= (long) (cfg("play-timeout-seconds", 40) * 20)) finishPlay();
    }

    /** The play is over. Anyone who still had to run and didn't make it is out, then the hit is scored. */
    private void finishPlay() {
        for (Runner r : new ArrayList<>(runners)) {
            if (r.out || r.progress >= 4 || !mustRun(r)) continue;
            out(r, r.batterRunner ? "never made it to first" : "forced out", true);
            if (phase != Phase.LIVE) return;
        }
        Runner br = batterRun;
        String call = "§7Ball in play";
        if (br != null && !br.out && br.progress >= 1) {
            Line l = line(br.owner);
            l.hits++;
            if (br.progress >= 4) l.homeRuns++;
            String what = br.progress == 1 ? "single" : br.progress == 2 ? "double" : br.progress == 3 ? "triple" : "inside-the-park home run";
            broadcast(br.team.color + name(br.owner) + " §7hits a §f" + what + "§7.");
            sound("entity.experience_orb.pickup", 1f, 1.4f);
            call = "§a§l" + what.toUpperCase();
        }
        endPlay(true, call);
    }

    /** The play is over. atBatOver sends the next batter up, otherwise it's the same batter's next pitch. */
    private void endPlay(boolean atBatOver, String call) {
        phase = Phase.DEAD;
        discardBall();
        dropHolder();
        purge();
        online().forEach(p -> p.sendActionBar(call + " §8• §7" + count()));
        refresh();
        if (!top && inning >= opt.innings && score.get(Team.BLUE) > score.get(Team.RED)) {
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
            after(35, this::repitch);
        }
    }

    /** Same batter, next pitch: everyone goes back to their spot first. */
    private void repitch() {
        phase = Phase.SETUP;
        place();
        after(40, this::readyPitch);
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
                case LIVE -> live();
                default -> {
                }
            }
            if (phase != Phase.PITCH) updateArrows(false);
            if (tick % 4 == 0) hud();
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
        for (int i = 0; i < 3; i++) sb.append(runnerAt(i + 1) != null ? "§e" : "§8").append(names[i]).append(" ");
        return sb.toString().trim();
    }

    private String inningText() {
        return (top ? "Top " : "Bot ") + inning;
    }

    private String scoreText() {
        return Team.RED.tag() + " §f" + score.get(Team.RED) + " §8- §f" + score.get(Team.BLUE) + " " + Team.BLUE.tag();
    }

    String status() {
        return scoreText() + " §8• §f" + inningText() + " §8• §7" + count();
    }

    private void refresh() {
        if (board == null) return;
        board.update(
                Team.RED.color + "§lRED §f§l" + score.get(Team.RED) + " §8§l- §f§l" + score.get(Team.BLUE) + " " + Team.BLUE.color + "§lBLUE\n"
                        + "§e§l" + inningText().toUpperCase() + " §8§l| §c§lOUTS §f§l" + outs + "\n"
                        + "§a§lBALLS §f§l" + balls + " §8§l| §e§lSTRIKES §f§l" + strikes,
                "§7At bat §f" + name(batter) + "   §7Pitching §f" + (pitcher == null ? "Machine" : name(pitcher)) + "\n§7On base " + basesText());
    }

    private String actionText(UUID id) {
        if (phase == Phase.READY || phase == Phase.PITCH) {
            if (id.equals(pitcher) && phase == Phase.READY) {
                Player p = Bukkit.getPlayer(id);
                Pitch[] all = Pitch.values();
                int slot = p == null ? 0 : p.getInventory().getHeldItemSlot();
                Pitch t = slot < all.length ? all[slot] : Pitch.FOUR_SEAM;
                String clock = pitchDeadline == Long.MAX_VALUE ? "" : " §8• §e" + Math.max(0, (pitchDeadline - tick + 19) / 20) + "s";
                return "§b§lPITCHING §8• " + t.tag() + " §8• §fRight-click to throw §8• §7" + count() + clock;
            }
            if (id.equals(batter)) return "§e§lAT BAT §8• §fDraw your bow, let go to swing §8• §7" + count();
            return "§7" + count();
        }
        if (phase == Phase.LIVE) {
            if (id.equals(holder)) return "§a§lYOU HAVE THE BALL §8• §fRight-click to throw §8• §fPunch a runner to tag";
            if (fieldPos.containsKey(id)) return "§b§lFIELD §8• §fLeft-click the ball to catch it";
            Runner r = humanRunner(id);
            if (r != null) return "§e§lRUN §8• §7Next: " + baseName(r.progress + 1) + " base §8• §7stay on a base to be safe";
        }
        return "§7" + count();
    }

    private void hud() {
        boolean side = tick % 20 == 0;
        if (side) refresh();
        for (Player p : online()) {
            UUID id = p.getUniqueId();
            if (phase != Phase.DEAD && phase != Phase.SETUP) p.sendActionBar(actionText(id));
            if (!side) continue;
            Scoreboard b = Bukkit.getScoreboardManager().getNewScoreboard();
            Objective o = b.registerNewObjective("bb", org.bukkit.scoreboard.Criteria.DUMMY, "§c§lBASEBALL");
            o.setDisplaySlot(DisplaySlot.SIDEBAR);
            int line = 12;
            for (Team t : Team.values()) o.getScore(t.color + t.display + "§7: §f" + score.get(t)).setScore(line--);
            o.getScore(" ").setScore(line--);
            o.getScore("§f" + inningText() + " §7of " + opt.innings).setScore(line--);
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
        boolean wasShared = id.equals(shared);
        if (t == null && !wasShared) return;
        if (wasShared) shared = null;
        broadcast("§f" + p.getName() + " §7left" + (t == null ? "." : " the " + t.tag() + "."));
        // walking out of a real game counts as a loss
        if (phase != Phase.OVER && world != null) {
            record(id, p.getName(), false);
            plugin.stats().gameDone();
        }
        if (phase == Phase.OVER || world == null) return;
        p.getInventory().setItem(0, null);
        if (id.equals(holder)) {
            // they were holding the ball: it drops where they stood
            holder = null;
            ball = new Ball(world, vec(p.getLocation()).add(new Vector(0, 1, 0)));
            ballBatted = false;
        }
        Runner run = humanRunner(id);
        if (run != null) makeZombie(run);
        fieldPos.remove(id);
        if (t != null && started.get(t) > 0 && team(t).isEmpty()) {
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
    }

    void release(Player p) {
        players.remove(p.getUniqueId());
        if (p.getUniqueId().equals(shared)) shared = null;
    }

    private void finish() {
        if (phase == Phase.OVER) return;
        phase = Phase.OVER;
        if (task != null) task.cancel();
        discardBall();
        dropHolder();
        clearRunners();
        refresh();
        int r = score.get(Team.RED), b = score.get(Team.BLUE);
        Team winner = forfeited != null ? forfeited.other() : r == b ? null : r > b ? Team.RED : Team.BLUE;
        String result = winner == null ? "§e§lTie game" : winner.color + "§l" + winner.display + " win";
        sound("ui.toast.challenge_complete", 1f, 1f);
        title(result, "§f" + r + " §8- §f" + b);
        broadcast(result + " §7" + scoreText().replace(Team.RED.tag() + " §f" + r, Team.RED.tag() + " §f" + r));
        players.forEach((id, t) -> record(id, name(id), t == winner));
        if (shared != null) record(shared, name(shared), false);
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
        clearRunners();
        for (Tracked a : arrows) a.arrow.remove();
        arrows.clear();
        if (board != null) board.remove();
        if (zone != null) zone.remove();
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
