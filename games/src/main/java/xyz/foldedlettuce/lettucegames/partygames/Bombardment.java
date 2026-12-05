package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.entity.Player;
import org.bukkit.entity.Snowball;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** An airship lobs cannonballs at the deck. Get knocked into the sea and you're out. */
class Bombardment extends MiniGame {
    private static final int R = 8;
    private final Set<UUID> balls = new HashSet<>();

    Bombardment(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.BOMBARDMENT; }

    @Override
    protected void build() {
        fill(-R, -1, -R, R, -1, R, Material.SPRUCE_PLANKS);
        walls(-R, -R, R, R, 0, 0, Material.SPRUCE_FENCE);
        // gaps in the railing so getting knocked off is possible
        for (int i = -R + 2; i <= R - 2; i += 4) {
            set(i, 0, -R, Material.AIR);
            set(i, 0, R, Material.AIR);
            set(-R, 0, i, Material.AIR);
            set(R, 0, i, Material.AIR);
        }
        fill(-40, -13, -40, 40, -13, 40, Material.PRISMARINE);
        fill(-40, -12, -40, 40, -11, 40, Material.WATER);
        // the airship
        fill(-6, 13, -32, 6, 13, -26, Material.DARK_OAK_PLANKS);
        walls(-6, -32, 6, -26, 14, 14, Material.DARK_OAK_FENCE);
        fill(-4, 18, -31, 4, 22, -27, Material.WHITE_WOOL);
        for (int x = -4; x <= 4; x += 4) set(x, 14, -26, Material.BLACK_CONCRETE);
    }

    @Override
    protected Location spawn(int i, int n) {
        return ring(i, n, 4, 0);
    }

    @Override
    protected void tick() {
        boolean sudden = ticks >= 60 * 20;
        if (ticks == 60 * 20) {
            for (Player p : all()) {
                p.sendTitle("", "§c§lSUDDEN DEATH", 0, 30, 10);
                sound(p, "entity.wither.spawn", 0.6f, 1.2f);
            }
        }
        int every = sudden ? 6 : Math.max(10, 24 - ticks / 100);
        if (ticks % every == 0) fire(sudden);
        for (Player p : live()) if (p.getLocation().getY() < oy - 4) eliminate(p, "fell into the sea");
    }

    private void fire(boolean sudden) {
        Location from = at(rnd.nextInt(9) - 4, 13.5, -26);
        Location target = at(rnd.nextInt(2 * R + 1) - R, 0, rnd.nextInt(2 * R + 1) - R);
        if (rnd.nextInt(3) == 0 && !live().isEmpty()) target = live().get(rnd.nextInt(live().size())).getLocation();
        // ballistic arc for a snowball: gravity 0.03 per tick, about 1% drag
        double t = 30;
        Vector v = target.toVector().subtract(from.toVector());
        Vector vel = new Vector(v.getX() / t, v.getY() / t + 0.5 * 0.03 * t, v.getZ() / t).multiply(1.15);
        Snowball s = spawn(from, Snowball.class, b -> {
            b.setItem(new ItemStack(Material.FIRE_CHARGE));
        });
        s.setVelocity(vel);
        balls.add(s.getUniqueId());
        sound(from, "entity.generic.explode", 0.5f, 1.6f);
        particle(Particle.LARGE_SMOKE, from, 4, 0.3);
        if (sudden) particle(Particle.FLAME, from, 4, 0.3);
    }

    @Override
    protected void onProjectileHit(ProjectileHitEvent e) {
        if (!balls.remove(e.getEntity().getUniqueId())) return;
        e.setCancelled(true);
        Location l = e.getEntity().getLocation();
        e.getEntity().remove();
        boolean sudden = ticks >= 60 * 20;
        particle(Particle.EXPLOSION, l, 1, 0);
        sound(l, "entity.generic.explode", 1f, 1f);
        double radius = sudden ? 3.5 : 3;
        for (Player p : live()) {
            Vector d = p.getLocation().toVector().subtract(l.toVector());
            double dist = d.length();
            if (dist > radius) continue;
            d.setY(0);
            if (d.lengthSquared() < 0.01) d = new Vector(rnd.nextDouble() - 0.5, 0, rnd.nextDouble() - 0.5);
            double power = (sudden ? 1.9 : 1.4) * (1.2 - dist / radius * 0.6);
            p.setVelocity(d.normalize().multiply(power).setY(0.55));
        }
        // sometimes the deck takes damage too
        if (rnd.nextInt(3) == 0) {
            int bx = l.getBlockX(), bz = l.getBlockZ();
            w.getBlockAt(bx, oy - 1, bz).setType(Material.AIR, false);
        }
    }
}
