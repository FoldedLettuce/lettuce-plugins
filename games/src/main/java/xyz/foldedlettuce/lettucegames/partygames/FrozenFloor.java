package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.entity.Snowball;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** A melting ice donut. Snowballs knock people off. Ties at the end go to kills, then snowballs thrown. */
class FrozenFloor extends MiniGame {
    private static final double OUTER = 12, INNER = 4;
    private final Map<UUID, UUID> lastHit = new HashMap<>();
    private final Map<UUID, Integer> lastHitAt = new HashMap<>();

    FrozenFloor(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.FROZEN_FLOOR; }

    @Override
    protected void build() {
        disc(-1, OUTER, INNER, Material.PACKED_ICE);
        disc(-1, OUTER, OUTER - 1.2, Material.BLUE_ICE);
    }

    @Override
    protected Location spawn(int i, int n) {
        return ring(i, n, 8, 0);
    }

    @Override
    protected void begin(Player p) {
        p.getInventory().setItem(0, new ItemStack(Material.SNOWBALL, 16));
    }

    @Override
    protected void tick() {
        // never runs out: topped back up after the throw has been taken off the stack
        for (Player p : live()) {
            ItemStack it = p.getInventory().getItem(0);
            if (it == null || it.getType() != Material.SNOWBALL || it.getAmount() < 16) p.getInventory().setItem(0, new ItemStack(Material.SNOWBALL, 16));
        }
        // melt: blue ice and packed ice soften to ice, ice disappears
        int melt = 1 + ticks / 300;
        if (ticks % 6 == 0) {
            for (int i = 0; i < melt; i++) {
                int x = rnd.nextInt(25) - 12, z = rnd.nextInt(25) - 12;
                Block b = block(x, -1, z);
                if (b.getType() == Material.ICE) {
                    b.setType(Material.AIR, false);
                    particle(Particle.SPLASH, b.getLocation().add(0.5, 1, 0.5), 6, 0.3);
                } else if (b.getType() == Material.PACKED_ICE || b.getType() == Material.BLUE_ICE) {
                    b.setType(Material.ICE, false);
                }
            }
        }
        for (Player p : live()) {
            if (p.getLocation().getY() >= oy - 4) continue;
            UUID by = lastHit.get(p.getUniqueId());
            if (by != null && ticks - lastHitAt.getOrDefault(p.getUniqueId(), -999) < 100 && players.contains(by)) {
                addTie(by, 1000);
                eliminate(p, "was knocked off by " + game.name(by));
            } else {
                eliminate(p, "slipped off the ice");
            }
        }
    }

    @Override
    protected void onLaunch(ProjectileLaunchEvent e, Player shooter) {
        if (shooter == null) return;
        addTie(shooter.getUniqueId(), 1);
        shooter.setCooldown(Material.SNOWBALL, 5);
    }

    @Override
    protected void onProjectileHit(ProjectileHitEvent e) {
        if (!(e.getEntity() instanceof Snowball s) || !(e.getHitEntity() instanceof Player victim) || !playing(victim)) return;
        Player from = owner(s.getShooter());
        if (from == null || from.equals(victim)) return;
        Vector d = s.getVelocity().setY(0);
        if (d.lengthSquared() < 1.0E-4) return;
        victim.setVelocity(d.normalize().multiply(0.95).setY(0.32));
        lastHit.put(victim.getUniqueId(), from.getUniqueId());
        lastHitAt.put(victim.getUniqueId(), ticks);
        sound(from, "entity.arrow.hit_player", 0.6f, 1.4f);
    }
}
