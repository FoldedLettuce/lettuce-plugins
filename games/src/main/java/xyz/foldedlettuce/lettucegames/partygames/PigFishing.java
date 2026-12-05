package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.entity.Pig;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Hungry hippos with fishing rods. Everyone stands on a raised dock over one big pool with a goal in their color at
 * the foot of it. Reel a pig and it flies into your goal and is gone. Super Bacon puts pistons over everyone else's
 * goal for a few seconds. Ties go to pigs hooked.
 */
class PigFishing extends MiniGame {
    private static final int PISTONS = 100, FLIGHT = 18, DOCK = 5;

    private static final class Swimmer {
        final Pig pig;
        final boolean bacon;
        UUID puller;
        Location from;
        int t;

        Swimmer(Pig pig, boolean bacon) {
            this.pig = pig;
            this.bacon = bacon;
        }
    }

    private final Map<UUID, Swimmer> swimming = new HashMap<>();
    private final List<Swimmer> flying = new ArrayList<>();
    /** goal and dock centres (relative x, z) per player */
    private final Map<UUID, int[]> goals = new HashMap<>();
    private final Map<UUID, int[]> docks = new HashMap<>();
    private final Map<UUID, Integer> blockedUntil = new HashMap<>();
    private double pool;

    PigFishing(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.PIG_FISHING; }

    @Override
    protected void build() {
        int n = players.size();
        pool = Math.max(11, n * 1.3);
        double outer = pool + 14;
        disc(-4, outer, 0, Material.SPRUCE_PLANKS);
        disc(-3, pool, 0, Material.SAND);
        disc(-2, pool, 0, Material.WATER);
        disc(-1, pool, 0, Material.WATER);
        for (int y = -3; y <= -1; y++) disc(y, pool + 2, pool + 0.01, Material.OAK_PLANKS);
        circleWall(pool + 1, 0, 0, Material.STRIPPED_OAK_LOG);
        circleWall(outer, -3, 4, Material.OAK_PLANKS);
        circleWall(outer, 5, 5, Material.SPRUCE_FENCE);
        for (int i = 0; i < 16; i++) {
            double a = rnd.nextDouble() * Math.PI * 2, r = rnd.nextDouble() * (pool - 6);
            set((int) Math.round(Math.cos(a) * r), 0, (int) Math.round(Math.sin(a) * r), Material.LILY_PAD);
        }
        for (int i = 0; i < n; i++) {
            UUID id = players.get(i);
            double a = 2 * Math.PI * i / n, cos = Math.cos(a), sin = Math.sin(a);
            int gx = (int) Math.round(cos * (pool - 2)), gz = (int) Math.round(sin * (pool - 2));
            int dx = (int) Math.round(cos * (pool + 4)), dz = (int) Math.round(sin * (pool + 4));
            goals.put(id, new int[]{gx, gz});
            docks.put(id, new int[]{dx, dz});
            // the goal: a hole in the water walled in your color
            fill(gx - 2, -3, gz - 2, gx + 2, 0, gz + 2, wool(id));
            fill(gx - 1, -2, gz - 1, gx + 1, 0, gz + 1, Material.AIR);
            fill(gx - 1, -3, gz - 1, gx + 1, -3, gz + 1, Material.BLACK_CONCRETE);
            // the raised dock on log posts
            fill(dx - 2, DOCK - 1, dz - 2, dx + 2, DOCK - 1, dz + 2, Material.OAK_PLANKS);
            for (int px : new int[]{-2, 2}) for (int pz : new int[]{-2, 2}) fill(dx + px, -3, dz + pz, dx + px, DOCK - 2, dz + pz, Material.SPRUCE_LOG);
            statue((int) Math.round(cos * (pool + 10)), (int) Math.round(sin * (pool + 10)), id);
        }
    }

    /** A giant pig in your color watching from behind your dock. */
    private void statue(int x, int z, UUID id) {
        Material m = concrete(id);
        fill(x - 1, -3, z - 1, x + 1, 6, z + 1, Material.SPRUCE_LOG);
        fill(x - 2, 7, z - 2, x + 2, 11, z + 2, m);
        double len = Math.max(1, Math.hypot(x, z));
        int fx = (int) Math.round(-x / len), fz = (int) Math.round(-z / len);
        // two eyes and a snout on the side facing the pool
        int sx = fz != 0 ? 1 : 0, sz = fx != 0 ? 1 : 0;
        for (int s : new int[]{-1, 1}) set(x + fx * 2 + sx * s, 10, z + fz * 2 + sz * s, Material.BLACK_CONCRETE);
        fill(x + fx * 3 - sx, 8, z + fz * 3 - sz, x + fx * 3 + sx, 9, z + fz * 3 + sz, Material.PINK_CONCRETE);
    }

    @Override
    protected Location spawn(int i, int n) {
        int[] d = docks.get(players.get(i));
        Location l = at(d[0], DOCK, d[1]);
        face(l, ox + 0.5, oz + 0.5);
        l.setPitch(30f);
        return l;
    }

    @Override
    protected Location viewpoint() {
        return new Location(w, ox + 0.5, oy + 22, oz - pool - 6.5, 0f, 50f);
    }

    @Override
    protected void begin(Player p) {
        p.getInventory().setItem(0, item(Material.FISHING_ROD, "§fPig Rod", "§7Cast at a pig, right-click again to reel it in"));
    }

    @Override
    protected String yourLine(UUID id) {
        return "§fPigs: §a" + fmt(score.getOrDefault(id, 0.0));
    }

    /** Everyone stays up on their own dock. */
    @Override
    protected Location onMove(Player p, Location from, Location to) {
        int[] d = docks.get(p.getUniqueId());
        if (d == null) return null;
        double x = Math.max(ox + d[0] - 1.7, Math.min(ox + d[0] + 2.7, to.getX()));
        double z = Math.max(oz + d[1] - 1.7, Math.min(oz + d[1] + 2.7, to.getZ()));
        if (x == to.getX() && z == to.getZ()) return null;
        Location held = to.clone();
        held.setX(x);
        held.setZ(z);
        return held;
    }

    private Location drop() {
        return at(rnd.nextInt(7) - 3, 4, rnd.nextInt(7) - 3);
    }

    @Override
    protected void tick() {
        if (ticks % 10 == 1 && swimming.size() < 8 + players.size() * 2) {
            boolean bacon = rnd.nextInt(10) == 0;
            Pig pig = spawn(drop(), Pig.class, m -> {
                m.setRemoveWhenFarAway(false);
                if (bacon || rnd.nextInt(3) == 0) m.setBaby();
                else m.setAdult();
                if (bacon) {
                    m.setCustomName("§a§lSuper Bacon");
                    m.setCustomNameVisible(true);
                }
            });
            swimming.put(pig.getUniqueId(), new Swimmer(pig, bacon));
        }
        swimming.values().removeIf(s -> !s.pig.isValid());
        for (Swimmer s : swimming.values()) {
            Location l = s.pig.getLocation();
            if (s.bacon && ticks % 4 == 0) particle(Particle.HAPPY_VILLAGER, l.clone().add(0, 0.6, 0), 4, 0.35);
            // strays out of the water or down a goal go back in the middle
            if (ticks % 20 == 0 && (Math.hypot(l.getX() - ox - 0.5, l.getZ() - oz - 0.5) > pool + 0.5 || inGoal(l))) s.pig.teleport(drop());
        }
        for (Swimmer s : new ArrayList<>(flying)) fly(s);
        for (Map.Entry<UUID, Integer> e : new ArrayList<>(blockedUntil.entrySet())) {
            if (ticks < e.getValue()) continue;
            lid(e.getKey(), Material.AIR);
            blockedUntil.remove(e.getKey());
        }
        for (Player p : live()) {
            if (p.getLocation().getY() < oy + DOCK - 2) p.teleport(spawn(players.indexOf(p.getUniqueId()), players.size()));
        }
    }

    private boolean inGoal(Location l) {
        for (int[] g : goals.values()) if (Math.abs(l.getBlockX() - ox - g[0]) <= 1 && Math.abs(l.getBlockZ() - oz - g[1]) <= 1) return true;
        return false;
    }

    /** One tick of a reeled pig arcing across to its catcher's goal. */
    private void fly(Swimmer s) {
        int[] g = goals.get(s.puller);
        if (g == null || !s.pig.isValid() || !players.contains(s.puller)) {
            flying.remove(s);
            s.pig.remove();
            return;
        }
        s.t++;
        double f = (double) s.t / FLIGHT;
        Location end = at(g[0], 0.5, g[1]);
        Location l = s.from.clone().add(end.toVector().subtract(s.from.toVector()).multiply(f));
        l.add(0, Math.sin(Math.PI * f) * 4, 0);
        s.pig.teleport(l);
        if (s.t < FLIGHT) return;
        flying.remove(s);
        Player p = Bukkit.getPlayer(s.puller);
        if (blockedUntil.containsKey(s.puller)) {
            // bounced off the pistons, back into the pool
            s.pig.teleport(drop());
            s.pig.setAI(true);
            s.pig.setGravity(true);
            swimming.put(s.pig.getUniqueId(), s);
            if (p != null) {
                p.sendActionBar("§cPistons! §7That pig bounced out.");
                sound(p, "block.piston.contract", 1f, 1f);
            }
            return;
        }
        s.pig.remove();
        add(s.puller, 1);
        particle(Particle.HEART, end.clone().add(0, 1, 0), 6, 0.4);
        if (p != null) {
            sound(p, "entity.pig.ambient", 1f, s.bacon ? 0.6f : 1.2f);
            p.sendActionBar("§a+1 §7pig");
        }
        if (!s.bacon) return;
        game.broadcast(game.name(s.puller) + " §6has captured a Super Bacon and activated piston blocks!");
        for (UUID other : players) {
            if (other.equals(s.puller)) continue;
            lid(other, Material.PISTON);
            blockedUntil.put(other, ticks + PISTONS);
        }
        for (Player all : all()) sound(all, "block.piston.extend", 0.8f, 1f);
    }

    private void lid(UUID id, Material m) {
        int[] g = goals.get(id);
        if (g != null) fill(g[0] - 1, 0, g[1] - 1, g[0] + 1, 0, g[1] + 1, m);
    }

    @Override
    protected void onFish(PlayerFishEvent e) {
        if (!(e.getCaught() instanceof Pig pig) || e.getState() != PlayerFishEvent.State.CAUGHT_ENTITY) return;
        e.setCancelled(true);
        e.getHook().remove();
        Swimmer s = swimming.remove(pig.getUniqueId());
        if (s == null) return;
        Player p = e.getPlayer();
        addTie(p.getUniqueId(), 1);
        s.puller = p.getUniqueId();
        s.from = pig.getLocation();
        s.t = 0;
        pig.setAI(false);
        pig.setGravity(false);
        pig.setVelocity(new Vector());
        flying.add(s);
        sound(p, "entity.fishing_bobber.retrieve", 1f, 1f);
    }
}
