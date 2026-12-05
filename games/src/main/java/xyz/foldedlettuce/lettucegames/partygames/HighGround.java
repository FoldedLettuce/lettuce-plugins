package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** A point a second on the red. Knockback fish to clear it. Fall off and you're back at your spawn. */
class HighGround extends MiniGame {
    private static final double R = 22;
    private final Map<UUID, Integer> spawnOf = new HashMap<>();

    HighGround(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.HIGH_GROUND; }

    @Override
    protected void build() {
        disc(-1, R, 0, Material.GRASS_BLOCK);
        disc(-2, R, 0, Material.DIRT);
        disc(-3, R - 4, 0, Material.DIRT);
        disc(0, 14, 0, Material.GRASS_BLOCK);
        disc(1, 11, 0, Material.GRASS_BLOCK);
        disc(2, 8.5, 0, Material.GRASS_BLOCK);
        disc(3, 6, 0, Material.RED_WOOL);
        Material[] flowers = {Material.POPPY, Material.DANDELION, Material.OXEYE_DAISY, Material.SHORT_GRASS, Material.SHORT_GRASS};
        for (int i = 0; i < 90; i++) {
            int x = rnd.nextInt(43) - 21, z = rnd.nextInt(43) - 21;
            double d = Math.sqrt(x * x + z * z);
            if (d > 15 && d < R - 1) set(x, 0, z, flowers[rnd.nextInt(flowers.length)]);
        }
    }

    @Override
    protected Location spawn(int i, int n) {
        spawnOf.put(players.get(i), i);
        return ring(i, n, 18, 0);
    }

    @Override
    protected void begin(Player p) {
        ItemStack fish = item(Material.COD, "§bKnockback Fish");
        p.getInventory().setItem(0, fish);
    }

    @Override
    protected void tick() {
        for (Player p : live()) {
            if (p.getLocation().getY() < oy - 8) {
                p.setFallDistance(0f);
                p.setVelocity(new Vector());
                p.teleport(spawn(spawnOf.getOrDefault(p.getUniqueId(), 0), players.size()));
                continue;
            }
            Material under = p.getLocation().clone().subtract(0, 0.2, 0).getBlock().getType();
            if (under != Material.RED_WOOL) continue;
            if (ticks % 4 == 0) particle(Particle.HAPPY_VILLAGER, p.getLocation(), 1, 0.2);
            if (ticks % 20 == 0) {
                add(p.getUniqueId(), 1);
                sound(p, "entity.experience_orb.pickup", 0.5f, 1.5f);
            }
        }
    }

    @Override
    protected void onDamage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player victim) || !(e instanceof EntityDamageByEntityEvent be)
                || !(be.getDamager() instanceof Player from) || !playing(victim) || !playing(from)) return;
        Vector d = victim.getLocation().toVector().subtract(from.getLocation().toVector()).setY(0);
        if (d.lengthSquared() < 1.0E-4) d = from.getLocation().getDirection().setY(0);
        boolean fish = from.getInventory().getItemInMainHand().getType() == Material.COD;
        victim.setVelocity(d.normalize().multiply(fish ? 0.8 : 0.35).setY(0.32));
        addTie(from.getUniqueId(), 1);
        sound(victim, "entity.cod.flop", 1f, 1f);
    }
}
