package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.entity.Entity;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Anvils fall and break the floor. Get hit or fall through and you're out. */
class AnvilSpleef extends MiniGame {
    private static final int R = 10;
    private final Set<UUID> anvils = new HashSet<>();

    AnvilSpleef(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.ANVIL_SPLEEF; }

    @Override
    protected void build() {
        fill(-R, -1, -R, R, -1, R, Material.SMOOTH_QUARTZ);
        walls(-R - 1, -R - 1, R + 1, R + 1, -1, 3, Material.BARRIER);
        walls(-R - 1, -R - 1, R + 1, R + 1, -2, -2, Material.CHISELED_QUARTZ_BLOCK);
    }

    @Override
    protected Location spawn(int i, int n) {
        return ring(i, n, 5, 0);
    }

    @Override
    protected void tick() {
        // starts gentle, ends as a downpour
        int every = Math.max(2, 14 - ticks / 120);
        if (ticks % every == 0) {
            int count = 1 + ticks / 500;
            for (int i = 0; i < count; i++) drop();
        }
        // anvils that went through a hole
        for (Entity e : new ArrayList<>(w.getEntities())) {
            if (e instanceof FallingBlock && e.getLocation().getY() < oy - 30) {
                anvils.remove(e.getUniqueId());
                e.remove();
            }
        }
        for (Player p : live()) if (p.getLocation().getY() < oy - 3) eliminate(p, "fell through the floor");
    }

    private void drop() {
        // sometimes aim right at someone so standing still isn't safe
        Location l;
        List<Player> live = live();
        if (!live.isEmpty() && rnd.nextInt(4) == 0) {
            Location t = live.get(rnd.nextInt(live.size())).getLocation();
            l = new Location(w, Math.floor(t.getX()) + 0.5, oy + 22, Math.floor(t.getZ()) + 0.5);
        } else {
            l = at(rnd.nextInt(2 * R + 1) - R, 22, rnd.nextInt(2 * R + 1) - R);
        }
        FallingBlock fb = w.spawnFallingBlock(l, Material.ANVIL.createBlockData());
        fb.setDropItem(false);
        fb.setHurtEntities(false);
        anvils.add(fb.getUniqueId());
        particle(Particle.SMOKE, new Location(w, l.getX(), oy + 0.2, l.getZ()), 4, 0.2);
    }

    @Override
    protected void onChangeBlock(EntityChangeBlockEvent e) {
        if (!anvils.remove(e.getEntity().getUniqueId())) return;
        e.getEntity().remove();
        int x = e.getBlock().getX(), z = e.getBlock().getZ();
        Location hit = e.getBlock().getLocation().add(0.5, 0, 0.5);
        // anything standing where it lands gets flattened
        for (Player p : live()) {
            Location pl = p.getLocation();
            if (pl.getBlockX() == x && pl.getBlockZ() == z && Math.abs(pl.getY() - hit.getY()) < 2) eliminate(p, "got crushed by an anvil");
        }
        w.getBlockAt(x, oy - 1, z).setType(Material.AIR, false);
        sound(hit, "block.anvil.land", 0.8f, 1f);
        particle(Particle.CRIT, hit, 10, 0.3);
    }

    @Override
    protected void onDamage(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player p && e instanceof EntityDamageByEntityEvent be && be.getDamager() instanceof FallingBlock) {
            eliminate(p, "got crushed by an anvil");
        }
    }
}
