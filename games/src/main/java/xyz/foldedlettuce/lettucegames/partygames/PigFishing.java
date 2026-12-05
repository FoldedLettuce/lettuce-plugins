package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Pig;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Hook pigs and drag them onto your goal. Super Bacon pigs are worth 3. Ties go to pigs hooked. */
class PigFishing extends MiniGame {
    private static final double R = 13;
    private final Map<UUID, Integer> pigs = new HashMap<>();
    /** goal block (relative key) to its owner */
    private final Map<Long, UUID> goals = new HashMap<>();
    /** pig to the tick it was last reeled in: only pigs someone pulled count, strays go back to the middle */
    private final Map<UUID, Integer> reeled = new HashMap<>();

    PigFishing(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.PIG_FISHING; }

    @Override
    protected void build() {
        disc(-1, R + 2, 0, Material.SMOOTH_STONE);
        disc(-1, 3, 0, Material.MUD);
        circleWall(R + 2, 0, 0, Material.OAK_FENCE);
        circleWall(R + 2, 1, 3, Material.BARRIER);
        int n = players.size();
        for (int i = 0; i < n; i++) {
            double a = 2 * Math.PI * i / n;
            int gx = (int) Math.round(Math.cos(a) * (R - 3)), gz = (int) Math.round(Math.sin(a) * (R - 3));
            for (int x = gx - 1; x <= gx + 1; x++) {
                for (int z = gz - 1; z <= gz + 1; z++) {
                    set(x, -1, z, concrete(players.get(i)));
                    goals.put(key(x, 0, z), players.get(i));
                }
            }
        }
    }

    @Override
    protected Location spawn(int i, int n) {
        return ring(i, n, R, 0);
    }

    @Override
    protected void begin(Player p) {
        p.getInventory().setItem(0, item(Material.FISHING_ROD, "§fPig Rod", "§7Hook a pig, then reel it in"));
    }

    @Override
    protected void tick() {
        if (ticks % 20 == 0 && pigs.size() < players.size() + 4) {
            boolean bacon = rnd.nextInt(6) == 0;
            Pig pig = spawn(at(rnd.nextInt(5) - 2, 0, rnd.nextInt(5) - 2), Pig.class, m -> {
                m.setAdult();
                if (bacon) {
                    m.setCustomName("§d§lSuper Bacon");
                    m.setCustomNameVisible(true);
                    m.setGlowing(true);
                }
            });
            pigs.put(pig.getUniqueId(), bacon ? 3 : 1);
        }
        for (Entity e : w.getEntities()) {
            Integer pts = pigs.get(e.getUniqueId());
            if (pts == null) continue;
            Location l = e.getLocation();
            UUID goal = goals.get(key(l.getBlockX() - ox, 0, l.getBlockZ() - oz));
            if (goal == null || l.getY() > oy + 0.6) continue;
            if (ticks - reeled.getOrDefault(e.getUniqueId(), -9999) > 160) {
                e.teleport(at(rnd.nextInt(5) - 2, 0, rnd.nextInt(5) - 2));
                continue;
            }
            pigs.remove(e.getUniqueId());
            e.remove();
            particle(Particle.HEART, l.add(0, 0.8, 0), 6, 0.4);
            if (!players.contains(goal)) continue;
            add(goal, pts);
            Player owner = org.bukkit.Bukkit.getPlayer(goal);
            if (owner != null) {
                sound(owner, "entity.pig.ambient", 1f, pts > 1 ? 0.6f : 1.2f);
                owner.sendActionBar("§a+" + pts + " §7pig" + (pts > 1 ? " §d§lSUPER BACON!" : ""));
            }
        }
    }

    @Override
    protected void onFish(PlayerFishEvent e) {
        if (!(e.getCaught() instanceof Pig pig) || !pigs.containsKey(pig.getUniqueId())) return;
        if (e.getState() == PlayerFishEvent.State.CAUGHT_ENTITY) {
            Player p = e.getPlayer();
            addTie(p.getUniqueId(), 1);
            reeled.put(pig.getUniqueId(), ticks);
            Vector pull = p.getLocation().toVector().subtract(pig.getLocation().toVector());
            double dist = pull.length();
            pull.setY(0).normalize().multiply(Math.min(1.6, 0.25 + dist * 0.1)).setY(0.35);
            pig.setVelocity(pull);
            sound(p, "entity.fishing_bobber.retrieve", 1f, 1f);
        }
    }
}
