package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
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
 * Targets run back and forth along four lanes: zombies 1, skeletons 2, armored zombies 10, armored skeletons 20. A TNT
 * zombie gives two exploding arrows. First to 60 wins.
 */
class ShootingRange extends MiniGame {
    private static final int GOAL = 60, MOST = 40;
    private static final double[] LANE_X = {1102.5, 1108.5, 1114.5, 1120.5};
    private static final int[] LANE_Y = {31, 29, 27, 25};
    private static final double MIN_Z = 716, MAX_Z = 750;

    private static final class Target {
        final LivingEntity mob;
        final String name;
        final int points;
        final boolean tnt;
        /** blocks a tick along z, flipped at the ends */
        double speed;

        Target(LivingEntity mob, String name, int points, boolean tnt, double speed) {
            this.mob = mob;
            this.name = name;
            this.points = points;
            this.tnt = tnt;
            this.speed = speed;
        }
    }

    private final Map<UUID, Target> targets = new HashMap<>();
    private final Map<UUID, Integer> explosive = new HashMap<>();
    private final Set<UUID> explosiveArrows = new HashSet<>();

    ShootingRange(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.SHOOTING_RANGE; }

    @Override
    protected void build() {}

    @Override
    protected Location spawn(int i, int n) {
        // fifteen places along the firing line, spread out when there are few players
        int step = Math.max(1, 15 / Math.max(1, n));
        int slot = n <= 15 ? (14 - (n - 1) * step) / 2 + i * step : i % 15;
        return spot(1141.5, 30, 720.5 + slot * 2, 90f, 0f);
    }

    @Override
    protected Location viewpoint() {
        return spot(1141.5, 38, 733.5, 90f, 20f);
    }

    @Override
    protected void ready(Player p, int i) {
        ItemStack bow = item(Material.BOW, "§fBow");
        bow.addUnsafeEnchantment(Enchantment.INFINITY, 1);
        p.getInventory().setItem(0, bow);
    }

    @Override
    protected void introTick(int left) {
        if (left <= 6) spawnTarget();
    }

    @Override
    protected void begin(Player p) {
        p.getInventory().setItem(1, new ItemStack(Material.ARROW));
    }

    @Override
    protected void tick() {
        if (ticks % 14 == 0 && targets.size() < MOST) spawnTarget();
        List<UUID> gone = new ArrayList<>();
        for (Map.Entry<UUID, Target> en : targets.entrySet()) {
            Target t = en.getValue();
            if (!t.mob.isValid()) {
                gone.add(en.getKey());
                continue;
            }
            Location l = t.mob.getLocation();
            double z = l.getZ() + t.speed;
            if (z < MIN_Z || z > MAX_Z) {
                t.speed = -t.speed;
                z = Math.max(MIN_Z, Math.min(MAX_Z, z));
            }
            l.setZ(z);
            l.setYaw(t.speed > 0 ? 0f : 180f);
            t.mob.teleport(l);
        }
        gone.forEach(targets::remove);
    }

    private void spawnTarget() {
        int roll = rnd.nextInt(100);
        boolean skeleton = roll >= 57 && roll < 79 || roll >= 97;
        boolean armored = roll >= 79 && roll < 93 || roll >= 97;
        boolean tnt = roll >= 93 && roll < 97;
        String name = (armored ? "Armored " : "") + (skeleton ? "Skeleton" : "Zombie");
        int points = armored ? (skeleton ? 20 : 10) : skeleton ? 2 : 1;
        // blocks a second
        double speed = (tnt ? 9 : armored ? (skeleton ? 8 : 7) : skeleton ? 4 : 2) / 20.0;
        int lane = rnd.nextInt(4);
        boolean forward = rnd.nextBoolean();
        Location l = spot(LANE_X[lane], LANE_Y[lane], forward ? MIN_Z : MAX_Z, forward ? 0f : 180f, 0f);
        Class<? extends LivingEntity> cls = skeleton ? Skeleton.class : Zombie.class;
        LivingEntity mob = spawn(l, cls, m -> {
            m.setAI(false);
            m.setSilent(true);
            m.setGravity(false);
            m.setRemoveWhenFarAway(false);
            if (m instanceof Zombie zb) zb.setAdult();
            if (m.getEquipment() == null) return;
            m.getEquipment().clear();
            if (tnt) m.getEquipment().setHelmet(new ItemStack(Material.TNT));
            if (armored) {
                m.getEquipment().setHelmet(new ItemStack(Material.GOLDEN_HELMET));
                m.getEquipment().setChestplate(new ItemStack(Material.GOLDEN_CHESTPLATE));
                m.getEquipment().setLeggings(new ItemStack(Material.GOLDEN_LEGGINGS));
                m.getEquipment().setBoots(new ItemStack(Material.GOLDEN_BOOTS));
            }
        });
        targets.put(mob.getUniqueId(), new Target(mob, name, points, tnt, forward ? speed : -speed));
    }

    @Override
    protected void onLaunch(ProjectileLaunchEvent e, Player shooter) {
        if (!(e.getEntity() instanceof AbstractArrow a) || shooter == null) return;
        a.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
        if (explosive.getOrDefault(shooter.getUniqueId(), 0) > 0) {
            explosive.merge(shooter.getUniqueId(), -1, Integer::sum);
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
        Entity struck = e.getHitEntity();
        if (struck != null) e.setCancelled(true);
        arrow.remove();
        if (shooter == null || !playing(shooter)) return;
        if (struck != null) hit(shooter, targets.remove(struck.getUniqueId()));
        if (boom) blast(shooter, at);
    }

    private void blast(Player shooter, Location at) {
        particle(Particle.EXPLOSION, at, 1, 0);
        for (Entity e : at.getWorld().getNearbyEntities(at, 3, 3, 3)) hit(shooter, targets.remove(e.getUniqueId()));
    }

    private void hit(Player shooter, Target t) {
        if (t == null || !playing(shooter)) return;
        Location l = t.mob.getLocation();
        t.mob.remove();
        particle(Particle.CRIT, l.add(0, 0.8, 0), 10, 0.3);
        sound(shooter, "entity.arrow.hit_player", 1f, 1f);
        if (t.tnt) {
            explosive.merge(shooter.getUniqueId(), 2, Integer::sum);
            return;
        }
        add(shooter.getUniqueId(), t.points);
        shooter.sendMessage("§eYou hit a §c" + t.name + " §eand earned §a" + t.points + " §epoint" + (t.points == 1 ? "!" : "s!"));
        if (score.get(shooter.getUniqueId()) >= GOAL) end();
    }

    @Override
    protected void onDamage(EntityDamageEvent e) {
        // arrows are handled when they hit, this stops the knockback shuffle
        if (e instanceof EntityDamageByEntityEvent && targets.containsKey(e.getEntity().getUniqueId())) e.setCancelled(true);
    }

    /** Players are held on the firing line. */
    @Override
    protected Location onMove(Player p, Location from, Location to) {
        double x = Math.max(1140.3, Math.min(1143.7, to.getX()));
        double z = Math.max(719.3, Math.min(749.7, to.getZ()));
        if (x == to.getX() && z == to.getZ()) return null;
        Location held = to.clone();
        held.setX(x);
        held.setZ(z);
        return held;
    }
}
