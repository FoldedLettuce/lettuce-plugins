package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.Chicken;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Rabbit;
import org.bukkit.entity.Skeleton;
import org.bukkit.entity.Zombie;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Targets cross the gallery: zombies 1, skeletons 2, chickens 10, gold rabbits 20. TNT zombies give 5 seconds of
 * exploding arrows. First to 60, or most points when time runs out.
 */
class ShootingRange extends MiniGame {
    private static final int TARGET = 60, HALF = 22;

    private static final class Target {
        final LivingEntity mob;
        final int points;
        final boolean tnt;
        final double speed;

        Target(LivingEntity mob, int points, boolean tnt, double speed) {
            this.mob = mob;
            this.points = points;
            this.tnt = tnt;
            this.speed = speed;
        }
    }

    private final Map<UUID, Target> targets = new HashMap<>();
    private final Map<UUID, Integer> explosiveUntil = new HashMap<>();
    private final Set<UUID> explosiveArrows = new HashSet<>();

    ShootingRange(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.SHOOTING_RANGE; }

    @Override
    protected void build() {
        int half = Math.max(6, players.size() * 2);
        fill(-half, -1, -2, half, -1, 1, Material.SPRUCE_PLANKS);
        walls(-half - 1, -3, half + 1, 2, 0, 3, Material.BARRIER);
        fill(-half, 0, 2, half, 0, 2, Material.SPRUCE_FENCE);
        fill(-HALF - 3, -1, 3, HALF + 3, -1, 32, Material.GRASS_BLOCK);
        fill(-HALF - 3, 0, 33, HALF + 3, 9, 33, Material.STONE_BRICKS);
        walls(-HALF - 3, 3, HALF + 3, 33, 0, 3, Material.STONE_BRICKS);
        fill(-HALF - 2, 0, 3, HALF + 2, 3, 3, Material.AIR);
        for (int z = 8; z <= 28; z += 5) fill(-HALF - 2, -1, z, HALF + 2, -1, z, Material.COARSE_DIRT);
    }

    @Override
    protected Location spawn(int i, int n) {
        Location l = at(rowX(i, n, 2), 0, 0);
        l.setYaw(0f);
        return l;
    }

    @Override
    protected Location viewpoint() {
        return new Location(w, ox + 0.5, oy + 6, oz - 5.5, 0f, 15f);
    }

    @Override
    protected void begin(Player p) {
        ItemStack bow = item(Material.BOW, "§fRange Bow");
        bow.addUnsafeEnchantment(Enchantment.INFINITY, 1);
        p.getInventory().setItem(0, bow);
        p.getInventory().setItem(9, new ItemStack(Material.ARROW));
    }

    @Override
    protected String yourLine(UUID id) {
        return "§fPoints: §a" + fmt(score.getOrDefault(id, 0.0)) + "/" + TARGET
                + (ticks < explosiveUntil.getOrDefault(id, 0) ? " §c§lTNT" : "");
    }

    @Override
    protected void tick() {
        if (ticks % 12 == 0 && targets.size() < 14) spawnTarget();
        List<UUID> gone = new ArrayList<>();
        for (Map.Entry<UUID, Target> en : targets.entrySet()) {
            Target t = en.getValue();
            if (!t.mob.isValid()) {
                gone.add(en.getKey());
                continue;
            }
            Location l = t.mob.getLocation().add(t.speed, 0, 0);
            if (Math.abs(l.getX() - ox) > HALF + 1) {
                t.mob.remove();
                gone.add(en.getKey());
                continue;
            }
            t.mob.teleport(l);
        }
        gone.forEach(targets::remove);
        for (UUID id : players) if (score.getOrDefault(id, 0.0) >= TARGET) end();
    }

    private void spawnTarget() {
        int roll = rnd.nextInt(100);
        int dir = rnd.nextBoolean() ? 1 : -1;
        Class<? extends LivingEntity> cls;
        int pts, lane;
        double speed, height = 0;
        boolean tnt = false;
        if (roll < 40) {
            cls = Zombie.class;
            pts = 1;
            speed = 0.07;
            lane = 3;
        } else if (roll < 65) {
            cls = Skeleton.class;
            pts = 2;
            speed = 0.11;
            lane = 2;
        } else if (roll < 80) {
            cls = Zombie.class;
            pts = 0;
            tnt = true;
            speed = 0.09;
            lane = 4;
        } else if (roll < 94) {
            cls = Chicken.class;
            pts = 10;
            speed = 0.2;
            lane = 1;
            height = 4 + rnd.nextInt(3);
        } else {
            cls = Rabbit.class;
            pts = 20;
            speed = 0.3;
            lane = 0;
        }
        int z = 28 - lane * 5;
        Location l = at(-dir * HALF, height, z);
        l.setYaw(dir > 0 ? -90f : 90f);
        boolean isTnt = tnt;
        LivingEntity mob = spawn(l, cls, m -> {
            m.setAI(false);
            m.setSilent(true);
            m.setGravity(false);
            m.setRemoveWhenFarAway(false);
            if (m instanceof Zombie zb) zb.setAdult();
            if (m.getEquipment() != null) {
                if (isTnt) m.getEquipment().setHelmet(new ItemStack(Material.TNT));
                else if (m instanceof Rabbit) m.getEquipment().setHelmet(new ItemStack(Material.GOLDEN_HELMET));
            }
            m.setCustomName(isTnt ? "§c§lTNT" : "§e+" + pts);
            m.setCustomNameVisible(true);
            if (m instanceof Rabbit) m.setGlowing(true);
        });
        targets.put(mob.getUniqueId(), new Target(mob, pts, tnt, speed * dir));
    }

    @Override
    protected void onLaunch(ProjectileLaunchEvent e, Player shooter) {
        if (!(e.getEntity() instanceof AbstractArrow a) || shooter == null) return;
        a.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
        if (ticks < explosiveUntil.getOrDefault(shooter.getUniqueId(), 0)) {
            explosiveArrows.add(a.getUniqueId());
            a.setFireTicks(200);
        }
    }

    @Override
    protected void onProjectileHit(ProjectileHitEvent e) {
        if (!(e.getEntity() instanceof Arrow arrow)) return;
        Player shooter = owner(arrow.getShooter());
        boolean boom = explosiveArrows.remove(arrow.getUniqueId());
        Location at = arrow.getLocation();
        if (e.getHitEntity() == null || !targets.containsKey(e.getHitEntity().getUniqueId())) {
            arrow.remove();
            if (boom && shooter != null) blast(shooter, at);
            return;
        }
        e.setCancelled(true);
        arrow.remove();
        if (shooter == null || !playing(shooter)) return;
        hit(shooter, targets.remove(e.getHitEntity().getUniqueId()));
        if (boom) blast(shooter, at);
    }

    private void blast(Player shooter, Location at) {
        particle(Particle.EXPLOSION, at, 1, 0);
        sound(at, "entity.generic.explode", 0.8f, 1.3f);
        for (Entity e : at.getWorld().getNearbyEntities(at, 3, 3, 3)) {
            Target t = targets.remove(e.getUniqueId());
            if (t != null) hit(shooter, t);
        }
    }

    private void hit(Player shooter, Target t) {
        if (t == null) return;
        Location l = t.mob.getLocation();
        t.mob.remove();
        particle(Particle.CRIT, l.add(0, 0.5, 0), 10, 0.3);
        if (t.tnt) {
            explosiveUntil.put(shooter.getUniqueId(), ticks + 100);
            shooter.sendTitle("", "§c§lEXPLODING ARROWS §7for 5s", 0, 25, 5);
            sound(shooter, "entity.tnt.primed", 1f, 1f);
            return;
        }
        add(shooter.getUniqueId(), t.points);
        sound(shooter, "entity.arrow.hit_player", 1f, t.points >= 10 ? 1.8f : 1.2f);
        shooter.sendActionBar("§a+" + t.points + " §7(" + fmt(score.get(shooter.getUniqueId())) + "/" + TARGET + ")");
    }

    @Override
    protected void onDamage(EntityDamageEvent e) {
        // arrows are handled when they hit, this stops the knockback shuffle
        if (e instanceof EntityDamageByEntityEvent && targets.containsKey(e.getEntity().getUniqueId())) e.setCancelled(true);
    }

    @Override
    protected Location onMove(Player p, Location from, Location to) {
        // stay behind the counter
        if (to.getZ() > oz + 1.7) {
            Location back = to.clone();
            back.setZ(oz + 1.7);
            return back;
        }
        return null;
    }
}
