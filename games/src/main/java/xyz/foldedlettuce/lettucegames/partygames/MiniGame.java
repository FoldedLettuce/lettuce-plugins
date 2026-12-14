package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Bukkit;
import org.bukkit.DyeColor;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * One minigame round. Builds its own arena around (ox, oy, oz) in the Party Games void world, so nothing needs a
 * saved map. Subclasses fill in build/spawn/tick and whichever event hooks they need, everything else is cancelled.
 */
public abstract class MiniGame {
    /** How the round is ranked. */
    public enum Style { SURVIVE, RACE, SCORE }

    protected final PartyGame game;
    protected final World w;
    protected final int ox, oy, oz;
    protected final Random rnd = new Random();
    /** players who started the round, in roster order */
    protected final List<UUID> players = new ArrayList<>();
    /** race finish order */
    protected final List<UUID> finished = new ArrayList<>();
    /** elimination order, first out first */
    protected final List<UUID> out = new ArrayList<>();
    /** points, or progress in a race (higher is better) */
    protected final Map<UUID, Double> score = new HashMap<>();
    /** tie breaker, higher is better */
    protected final Map<UUID, Double> tie = new HashMap<>();
    protected int ticks;
    protected boolean over;

    protected MiniGame(PartyGame game, int ox, int oy, int oz) {
        this.game = game;
        this.w = game.world;
        this.ox = ox;
        this.oy = oy;
        this.oz = oz;
    }

    public abstract Kind kind();

    public Style style() { return kind().style; }

    /** Place the arena. Called once, before anyone arrives. */
    protected abstract void build();

    /** Where the i-th of n players starts, relative to nothing (absolute). */
    protected abstract Location spawn(int i, int n);

    /** Gamemode during the round. Adventure unless blocks get placed or broken. */
    protected GameMode mode() { return GameMode.ADVENTURE; }

    /** Called a few ticks after everyone's at their spawn, before the countdown ends (mount them, etc). */
    protected void ready(Player p, int i) {}

    /** Once a second through the countdown, with the seconds left (9 down to 1). */
    protected void introTick(int left) {}

    /** The round's clock starts: hand out items. */
    protected void begin(Player p) {}

    /** Every tick while playing. */
    protected void tick() {}

    /** Blocks get placed or dug here, so clicks on blocks mustn't be denied (that cancels the place or dig). */
    protected boolean usesBlocks() { return false; }

    /** Double tapped jump (only fires if the round allowed flight). Already cancelled. */
    protected void onFlight(Player p) {}

    /** Hold players still during the intro. Off for games that put you on a mount. */
    protected boolean freezeIntro() { return true; }

    /** Players may move items around their inventory and craft. */
    protected boolean allowInventory() { return false; }

    /** Extra scoreboard line about you (score, lap). Null for none. */
    protected String yourLine(UUID id) {
        if (style() == Style.SCORE) return "§fPoints: §a" + fmt(score.getOrDefault(id, 0.0));
        return null;
    }

    /** Spot for knocked-out players to watch from. */
    protected Location viewpoint() { return new Location(w, ox + 0.5, oy + 14, oz - 18.5, 0f, 35f); }

    /** Seconds this round lasts at most, 0 for no limit. */
    protected int seconds() { return kind().seconds; }

    /** What the boss bar calls the clock. */
    protected String barLabel() { return "Time Left"; }

    /**
     * A boss bar title of the game's own for this player (its bar still drains with the round's clock), "" for no bar,
     * or null for the usual "Time Left".
     */
    protected String barTitle(UUID id, int left) { return null; }

    /** The number on the boss bar, given the seconds left in the round. */
    protected int barValue(int left) { return left; }

    /** Sidebar lines shown instead of the leaderboard, or null. */
    protected List<String> sidebarLines(UUID id) { return null; }

    /** Undo anything done to a player (attributes) before they leave the round. */
    protected void release(Player p) {}

    /** How many copies of the saved map this many players need. */
    int copies(int n) { return kind().copies(n); }

    /** A spot in a saved map, using the map's own coordinates. */
    protected Location spot(double x, double y, double z, float yaw, float pitch) {
        return new Location(w, x, y, z, yaw, pitch);
    }

    /** Floating text that faces the reader. */
    protected org.bukkit.entity.TextDisplay hologram(Location l, String text) {
        return w.spawn(l, org.bukkit.entity.TextDisplay.class, t -> {
            t.setBillboard(org.bukkit.entity.Display.Billboard.CENTER);
            t.setPersistent(false);
            t.setText(text);
        });
    }

    // ------------------------------------------------------------------ lifecycle (called by PartyGame)

    final void start(List<UUID> roster) {
        players.addAll(roster);
        for (UUID id : roster) score.put(id, 0.0);
        build();
    }

    final void doTick() {
        if (over) return;
        ticks++;
        tick();
        checkEnd();
    }

    /** Removes mounts, mobs and leftovers. */
    void cleanup() {
        for (Entity e : new ArrayList<>(w.getEntities())) if (!(e instanceof Player)) e.remove();
    }

    /** A player left the game mid-round. */
    void drop(UUID id) {
        Player p = Bukkit.getPlayer(id);
        if (p != null) release(p);
        players.remove(id);
        finished.remove(id);
        out.remove(id);
        score.remove(id);
        tie.remove(id);
    }

    // ------------------------------------------------------------------ state helpers

    protected boolean playing(UUID id) {
        return !over && players.contains(id) && !out.contains(id) && !finished.contains(id);
    }

    protected boolean playing(Player p) {
        return playing(p.getUniqueId());
    }

    /** Online players still in the round. */
    protected List<Player> live() {
        List<Player> l = new ArrayList<>();
        for (UUID id : players) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && playing(id)) l.add(p);
        }
        return l;
    }

    protected List<Player> all() {
        List<Player> l = new ArrayList<>();
        for (UUID id : players) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) l.add(p);
        }
        return l;
    }

    protected void add(UUID id, double amt) {
        score.merge(id, amt, Double::sum);
    }

    protected void addTie(UUID id, double amt) {
        tie.merge(id, amt, Double::sum);
    }

    /** Out of the round but still watching: invisible and flying. */
    private void watch(Player p) {
        p.leaveVehicle();
        release(p);
        p.getInventory().clear();
        p.setFireTicks(0);
        p.setGameMode(GameMode.ADVENTURE);
        p.setInvisible(true);
        p.addPotionEffect(new org.bukkit.potion.PotionEffect(org.bukkit.potion.PotionEffectType.NIGHT_VISION,
                org.bukkit.potion.PotionEffect.INFINITE_DURATION, 0, false, false, false));
        p.setAllowFlight(true);
        p.setFlying(true);
        p.setFallDistance(0f);
    }

    /** Knocked out: watch from above. */
    protected void eliminate(Player p, String why) {
        eliminateWith(p, game.name(p.getUniqueId()) + " §e" + why + "§e.");
    }

    protected void eliminateWith(Player p, String message) {
        if (!playing(p)) return;
        out.add(p.getUniqueId());
        watch(p);
        p.teleport(viewpoint());
        sound(p, "entity.player.hurt", 1f, 0.8f);
        game.say(message);
    }

    /** Made it to the end of a race. */
    protected void finish(Player p) {
        finishWith(p, game.name(p.getUniqueId()) + " §ehas finished!");
    }

    protected void finishWith(Player p, String message) {
        if (!playing(p)) return;
        finished.add(p.getUniqueId());
        watch(p);
        sound(p, "ui.toast.challenge_complete", 1f, 1.2f);
        game.say(message);
    }

    /** Ends the round now. */
    protected void end() {
        over = true;
    }

    /** Default end rules: one left standing, enough racers in, or nobody left. */
    protected void checkEnd() {
        if (over) return;
        int n = players.size();
        int live = live().size();
        switch (style()) {
            case SURVIVE -> {
                if (live == 0 || n > 1 && live <= 1) end();
            }
            case RACE -> {
                // nobody past 3rd gets stars, no reason to wait on them
                if (live == 0 || finished.size() >= Math.min(3, n)) end();
            }
            case SCORE -> {
                if (live == 0) end();
            }
        }
    }

    /** Groups from first to last, ties share a group. */
    List<List<UUID>> ranking() {
        List<List<UUID>> out2 = new ArrayList<>();
        Comparator<UUID> best = Comparator.<UUID>comparingDouble(id -> -score.getOrDefault(id, 0.0))
                .thenComparingDouble(id -> -tie.getOrDefault(id, 0.0));
        switch (style()) {
            case RACE -> {
                for (UUID id : finished) out2.add(new ArrayList<>(List.of(id)));
                List<UUID> rest = new ArrayList<>(players);
                rest.removeAll(finished);
                rest.removeAll(out);
                group(rest, best, out2);
                List<UUID> o = new ArrayList<>(out);
                java.util.Collections.reverse(o);
                for (UUID id : o) out2.add(new ArrayList<>(List.of(id)));
            }
            case SURVIVE -> {
                List<UUID> rest = new ArrayList<>(players);
                rest.removeAll(out);
                Comparator<UUID> byTie = Comparator.comparingDouble(id -> -tie.getOrDefault(id, 0.0));
                group(rest, byTie, out2);
                List<UUID> o = new ArrayList<>(out);
                java.util.Collections.reverse(o);
                for (UUID id : o) out2.add(new ArrayList<>(List.of(id)));
            }
            case SCORE -> group(new ArrayList<>(players), best, out2);
        }
        return out2;
    }

    private static void group(List<UUID> ids, Comparator<UUID> cmp, List<List<UUID>> into) {
        ids.sort(cmp);
        List<UUID> cur = null;
        UUID prev = null;
        for (UUID id : ids) {
            if (cur == null || cmp.compare(prev, id) != 0) {
                cur = new ArrayList<>();
                into.add(cur);
            }
            cur.add(id);
            prev = id;
        }
    }

    // ------------------------------------------------------------------ building

    protected Block block(int x, int y, int z) {
        return w.getBlockAt(ox + x, oy + y, oz + z);
    }

    protected void set(int x, int y, int z, Material m) {
        block(x, y, z).setType(m, false);
    }

    protected void set(int x, int y, int z, BlockData d) {
        block(x, y, z).setBlockData(d, false);
    }

    protected void fill(int x1, int y1, int z1, int x2, int y2, int z2, Material m) {
        for (int x = Math.min(x1, x2); x <= Math.max(x1, x2); x++)
            for (int y = Math.min(y1, y2); y <= Math.max(y1, y2); y++)
                for (int z = Math.min(z1, z2); z <= Math.max(z1, z2); z++) set(x, y, z, m);
    }

    /** Hollow box sides only (no floor or roof). */
    protected void walls(int x1, int z1, int x2, int z2, int y1, int y2, Material m) {
        for (int y = y1; y <= y2; y++) {
            for (int x = x1; x <= x2; x++) {
                set(x, y, z1, m);
                set(x, y, z2, m);
            }
            for (int z = z1; z <= z2; z++) {
                set(x1, y, z, m);
                set(x2, y, z, m);
            }
        }
    }

    /** Filled circle (or ring if inner > 0) on one layer. */
    protected void disc(int y, double outer, double inner, Material m) {
        int r = (int) Math.ceil(outer);
        for (int x = -r; x <= r; x++)
            for (int z = -r; z <= r; z++) {
                double d = Math.sqrt(x * x + z * z);
                if (d <= outer && d >= inner) set(x, y, z, m);
            }
    }

    /** Wall around a circle. */
    protected void circleWall(double radius, int y1, int y2, Material m) {
        for (int a = 0; a < 360; a += 2) {
            int x = (int) Math.round(Math.cos(Math.toRadians(a)) * radius);
            int z = (int) Math.round(Math.sin(Math.toRadians(a)) * radius);
            for (int y = y1; y <= y2; y++) set(x, y, z, m);
        }
    }

    /** Absolute location of a block's center top, relative to the origin. */
    protected Location at(double x, double y, double z) {
        return new Location(w, ox + x + 0.5, oy + y, oz + z + 0.5);
    }

    /** i-th of n spots around a circle, facing the middle. */
    protected Location ring(int i, int n, double radius, double y) {
        double a = 2 * Math.PI * i / Math.max(1, n);
        Location l = new Location(w, ox + 0.5 + Math.cos(a) * radius, oy + y, oz + 0.5 + Math.sin(a) * radius);
        face(l, ox + 0.5, oz + 0.5);
        return l;
    }

    /** i-th of n spots in a row along x, centered. */
    protected double rowX(int i, int n, double spacing) {
        return (i - (n - 1) / 2.0) * spacing;
    }

    protected static void face(Location l, double x, double z) {
        l.setDirection(new Vector(x - l.getX(), 0, z - l.getZ()));
        l.setPitch(0f);
    }

    protected Location rel(Location abs) {
        return abs.clone().subtract(ox, oy, oz);
    }

    // ------------------------------------------------------------------ mounts

    /** A still, unhurtable mob carrying the player. Moved by {@link #drive}. */
    protected <T extends org.bukkit.entity.LivingEntity> T mount(Player p, Class<T> cls) {
        T e = w.spawn(p.getLocation(), cls, m -> {
            m.setAI(false);
            m.setInvulnerable(true);
            m.setSilent(true);
            m.setRemoveWhenFarAway(false);
        });
        e.addPassenger(p);
        return e;
    }

    /** Where a mount ends up moving speed blocks the way its rider looks. Flat keeps it level. */
    protected Location steer(Entity mount, Player rider, double speed, boolean flat) {
        Vector d = rider.getLocation().getDirection();
        if (flat) {
            d.setY(0);
            if (d.lengthSquared() < 1.0E-4) return mount.getLocation();
            d.normalize();
        }
        Location next = mount.getLocation().add(d.multiply(speed));
        next.setYaw(rider.getLocation().getYaw());
        next.setPitch(0f);
        return next;
    }

    protected void drive(Entity mount, Location to) {
        mount.teleport(to, io.papermc.paper.entity.TeleportFlag.EntityState.RETAIN_PASSENGERS);
    }

    protected <T extends Entity> T spawn(Location l, Class<T> cls, java.util.function.Consumer<T> setup) {
        return w.spawn(l, cls, setup::accept);
    }

    /** Feet height of the first solid block found going down from y, for spawns in a saved map. */
    protected double ground(double x, int y, double z) {
        int bx = (int) Math.floor(x), bz = (int) Math.floor(z);
        for (int h = y; h > y - 16; h--) if (!w.getBlockAt(bx, h, bz).isPassable()) return h + 1;
        return y;
    }

    /** Keeps a flat riding mount out of solid blocks: slides along a wall instead of going into it. */
    protected Location slide(Location from, Location to) {
        if (open(to)) return to;
        Location x = to.clone();
        x.setZ(from.getZ());
        if (open(x)) return x;
        Location z = to.clone();
        z.setX(from.getX());
        if (open(z)) return z;
        Location stay = from.clone();
        stay.setYaw(to.getYaw());
        return stay;
    }

    private boolean open(Location l) {
        for (int dx = -1; dx <= 1; dx += 2)
            for (int dz = -1; dz <= 1; dz += 2)
                if (!l.clone().add(dx * 0.45, 0.1, dz * 0.45).getBlock().isPassable()) return false;
        return true;
    }

    // ------------------------------------------------------------------ effects and items

    protected void sound(Player p, String key, float vol, float pitch) {
        p.playSound(p.getLocation(), "minecraft:" + key, vol, pitch);
    }

    protected void sound(Location l, String key, float vol, float pitch) {
        l.getWorld().playSound(l, "minecraft:" + key, vol, pitch);
    }

    protected void particle(Particle p, Location l, int count, double spread) {
        try {
            w.spawnParticle(p, l, count, spread, spread, spread, 0);
        } catch (RuntimeException ignored) {
            // a particle needing extra data shouldn't take a round down
        }
    }

    protected static ItemStack item(Material m, String name, String... lore) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            if (lore.length > 0) meta.setLore(List.of(lore));
            meta.setUnbreakable(true);
            it.setItemMeta(meta);
        }
        return it;
    }

    protected DyeColor color(UUID id) {
        return game.color(id);
    }

    protected Material wool(UUID id) {
        return Material.valueOf(color(id).name() + "_WOOL");
    }

    protected Material concrete(UUID id) {
        return Material.valueOf(color(id).name() + "_CONCRETE");
    }

    protected Player owner(Object shooter) {
        return shooter instanceof Player p && players.contains(p.getUniqueId()) ? p : null;
    }

    protected static String fmt(double v) {
        return v == Math.floor(v) ? String.valueOf((long) v) : String.format(java.util.Locale.ROOT, "%.1f", v);
    }

    static String ordinal(int n) {
        int m = n % 100;
        String s = m >= 11 && m <= 13 ? "th" : switch (n % 10) {
            case 1 -> "st";
            case 2 -> "nd";
            case 3 -> "rd";
            default -> "th";
        };
        return n + s;
    }

    protected static long key(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFF);
    }

    // ------------------------------------------------------------------ event hooks (all cancelled by default)

    /** Return a location to replace the move target, or null to allow it. */
    protected Location onMove(Player p, Location from, Location to) { return null; }

    /** Any damage to anything in the arena. Already cancelled; un-cancel to let it through. */
    protected void onDamage(EntityDamageEvent e) {}

    protected void onInteract(PlayerInteractEvent e) {}

    protected void onInteractEntity(PlayerInteractEntityEvent e) {}

    protected void onLaunch(ProjectileLaunchEvent e, Player shooter) {}

    protected void onProjectileHit(ProjectileHitEvent e) {}

    /** Already cancelled; un-cancel to allow. */
    protected void onBreak(BlockBreakEvent e) {}

    /** Already cancelled; un-cancel to allow. */
    protected void onPlace(BlockPlaceEvent e) {}

    /** Falling blocks landing and the like. Already cancelled. */
    protected void onChangeBlock(EntityChangeBlockEvent e) {}

    protected void onFish(PlayerFishEvent e) {}

    protected void onCraft(CraftItemEvent e, Player p) {}
}
