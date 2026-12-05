package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.entity.Entity;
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
 * Hungry hippos with fishing rods. Pigs drop into the middle pool, everyone has a pit between them and the water, and
 * pigs reeled into it stay there. Super Bacon raises pistons round everyone else's pit. Ties go to pigs hooked.
 */
class PigFishing extends MiniGame {
    private static final int PISTONS = 100;

    private static final class Swimmer {
        final Pig pig;
        final boolean bacon;
        UUID puller;
        int reeledAt = -999;

        Swimmer(Pig pig, boolean bacon) {
            this.pig = pig;
            this.bacon = bacon;
        }
    }

    private final Map<UUID, Swimmer> swimming = new HashMap<>();
    /** pit centre (relative x, z) per player */
    private final Map<UUID, int[]> pits = new HashMap<>();
    private final Map<UUID, Integer> raisedUntil = new HashMap<>();
    private double pitR, pool, stand;

    PigFishing(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.PIG_FISHING; }

    @Override
    protected void build() {
        int n = players.size();
        pitR = Math.max(11, n * 1.1);
        pool = pitR - 3.5;
        stand = pitR + 3.5;
        disc(-1, pitR + 6, 0, Material.SPRUCE_PLANKS);
        disc(-2, pitR + 6, 0, Material.SPRUCE_PLANKS);
        disc(-3, pool + 1, 0, Material.SAND);
        disc(-2, pool, 0, Material.WATER);
        disc(-1, pool, 0, Material.WATER);
        disc(-1, pool + 1, pool + 0.01, Material.STRIPPED_OAK_LOG);
        for (int i = 0; i < 14; i++) {
            double a = rnd.nextDouble() * Math.PI * 2, r = 2 + rnd.nextDouble() * (pool - 3);
            set((int) Math.round(Math.cos(a) * r), 0, (int) Math.round(Math.sin(a) * r), Material.LILY_PAD);
        }
        circleWall(pitR + 6, 0, 0, Material.OAK_FENCE);
        circleWall(pitR + 6, 1, 4, Material.BARRIER);
        for (int i = 0; i < n; i++) {
            UUID id = players.get(i);
            double a = 2 * Math.PI * i / n;
            int px = (int) Math.round(Math.cos(a) * pitR), pz = (int) Math.round(Math.sin(a) * pitR);
            pits.put(id, new int[]{px, pz});
            fill(px - 2, -4, pz - 2, px + 2, -1, pz + 2, concrete(id));
            fill(px - 1, -3, pz - 1, px + 1, -1, pz + 1, Material.AIR);
        }
    }

    @Override
    protected Location spawn(int i, int n) {
        return ring(i, n, stand, 0);
    }

    @Override
    protected Location viewpoint() {
        return new Location(w, ox + 0.5, oy + 18, oz - pitR - 8.5, 0f, 45f);
    }

    @Override
    protected void begin(Player p) {
        p.getInventory().setItem(0, item(Material.FISHING_ROD, "§fPig Rod", "§7Hook a pig, then reel it into your pit"));
    }

    @Override
    protected String yourLine(UUID id) {
        return "§fPigs: §a" + fmt(score.getOrDefault(id, 0.0));
    }

    /** Everyone fishes from behind their pit, nobody wades in. */
    @Override
    protected Location onMove(Player p, Location from, Location to) {
        double now = Math.hypot(to.getX() - ox - 0.5, to.getZ() - oz - 0.5);
        double before = Math.hypot(from.getX() - ox - 0.5, from.getZ() - oz - 0.5);
        if (now >= pitR + 2.2 || now >= before) return null;
        Location held = from.clone();
        held.setYaw(to.getYaw());
        held.setPitch(to.getPitch());
        return held;
    }

    private Location drop() {
        return at(rnd.nextInt(5) - 2, 5, rnd.nextInt(5) - 2);
    }

    private UUID pitAt(Location l) {
        for (Map.Entry<UUID, int[]> e : pits.entrySet()) {
            int[] c = e.getValue();
            if (Math.abs(l.getBlockX() - ox - c[0]) <= 1 && Math.abs(l.getBlockZ() - oz - c[1]) <= 1) return e.getKey();
        }
        return null;
    }

    @Override
    protected void tick() {
        if (ticks % 15 == 1 && swimming.size() < players.size() + 5) {
            boolean bacon = rnd.nextInt(8) == 0;
            Pig pig = spawn(drop(), Pig.class, m -> {
                m.setRemoveWhenFarAway(false);
                if (bacon) {
                    m.setBaby();
                    m.setCustomName("§d§lSuper Bacon");
                    m.setCustomNameVisible(true);
                } else {
                    m.setAdult();
                }
            });
            swimming.put(pig.getUniqueId(), new Swimmer(pig, bacon));
        }
        List<Swimmer> caught = new ArrayList<>();
        List<UUID> gone = new ArrayList<>();
        for (Swimmer s : swimming.values()) {
            if (!s.pig.isValid()) {
                gone.add(s.pig.getUniqueId());
                continue;
            }
            Location l = s.pig.getLocation();
            if (s.bacon && ticks % 4 == 0) particle(Particle.HAPPY_VILLAGER, l.clone().add(0, 0.6, 0), 3, 0.3);
            UUID over = pitAt(l);
            if (over != null && l.getY() < oy - 1.2) {
                caught.add(s);
                continue;
            }
            boolean flying = ticks - s.reeledAt < 40;
            // a pig flying over the puller's own pit drops straight in
            if (flying && ticks - s.reeledAt > 3 && over != null && over.equals(s.puller) && l.getY() < oy + 2) {
                s.pig.setVelocity(new Vector(0, -0.4, 0));
            }
            // strays that wandered up onto the deck go back in the middle
            if (!flying && Math.hypot(l.getX() - ox - 0.5, l.getZ() - oz - 0.5) > pool + 1) s.pig.teleport(drop());
        }
        gone.forEach(swimming::remove);
        caught.forEach(this::score);
        for (Map.Entry<UUID, Integer> e : new ArrayList<>(raisedUntil.entrySet())) {
            if (ticks < e.getValue()) continue;
            rim(e.getKey(), Material.AIR);
            raisedUntil.remove(e.getKey());
        }
        // anyone who ends up down a pit climbs back out
        for (Player p : live()) {
            if (p.getLocation().getY() < oy - 1.2) p.teleport(spawn(players.indexOf(p.getUniqueId()), players.size()));
        }
    }

    /** The pig stays in the pit for everyone to see, it just can't be caught again. */
    private void score(Swimmer s) {
        swimming.remove(s.pig.getUniqueId());
        Location l = s.pig.getLocation();
        UUID id = pitAt(l);
        if (id == null || !players.contains(id)) return;
        s.pig.setInvulnerable(true);
        add(id, 1);
        particle(Particle.HEART, l.clone().add(0, 1, 0), 6, 0.4);
        Player p = Bukkit.getPlayer(id);
        if (p != null) {
            sound(p, "entity.pig.ambient", 1f, s.bacon ? 0.6f : 1.2f);
            p.sendActionBar("§a+1 §7pig");
        }
        if (!s.bacon) return;
        game.broadcast("§dSuper Bacon: " + game.name(id) + " §7raised everyone else's pistons!");
        for (UUID other : players) {
            if (other.equals(id)) continue;
            rim(other, Material.PISTON);
            raisedUntil.put(other, ticks + PISTONS);
        }
    }

    private void rim(UUID id, Material m) {
        int[] c = pits.get(id);
        if (c == null) return;
        for (int x = -2; x <= 2; x++)
            for (int z = -2; z <= 2; z++)
                if (Math.max(Math.abs(x), Math.abs(z)) == 2) set(c[0] + x, 0, c[1] + z, m);
        for (Entity e : w.getEntities()) {
            if (e instanceof Player p) sound(p, "block.piston.extend", 0.3f, 1f);
        }
    }

    @Override
    protected void onFish(PlayerFishEvent e) {
        if (e.getState() != PlayerFishEvent.State.CAUGHT_ENTITY || !(e.getCaught() instanceof Pig pig)) return;
        // caught pigs are out of play
        e.setCancelled(true);
        e.getHook().remove();
        Swimmer s = swimming.get(pig.getUniqueId());
        if (s == null) return;
        Player p = e.getPlayer();
        addTie(p.getUniqueId(), 1);
        s.puller = p.getUniqueId();
        s.reeledAt = ticks;
        Vector pull = p.getLocation().toVector().subtract(pig.getLocation().toVector()).setY(0);
        double want = Math.max(2, pull.length() - 3);
        if (pull.lengthSquared() < 0.01) return;
        pig.setVelocity(pull.normalize().multiply(Math.min(1.7, want / 6.5)).setY(0.65));
        sound(p, "entity.fishing_bobber.retrieve", 1f, 1f);
    }
}
