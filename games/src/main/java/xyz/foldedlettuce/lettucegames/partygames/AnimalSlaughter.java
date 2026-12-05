package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.entity.Animals;
import org.bukkit.entity.Chicken;
import org.bukkit.entity.Cow;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Pig;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Kill animals for points. -50% animals halve your score. Ties go to whoever killed fewer. */
class AnimalSlaughter extends MiniGame {
    private static final int R = 15;
    /** points per mob, 0 means it halves you */
    private final Map<UUID, Integer> value = new HashMap<>();

    private final Map<UUID, Integer> hits = new HashMap<>();
    private final Map<UUID, Integer> hitAt = new HashMap<>();

    AnimalSlaughter(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.ANIMAL_SLAUGHTER; }

    @Override
    protected void build() {
        disc(-1, R + 1.5, 0, Material.GRASS_BLOCK);
        circleWall(R + 1, 0, 1, Material.STONE_BRICKS);
        circleWall(R + 1, 2, 4, Material.BARRIER);
        for (int a = 0; a < 360; a += 30) {
            int x = (int) Math.round(Math.cos(Math.toRadians(a)) * (R + 1)), z = (int) Math.round(Math.sin(Math.toRadians(a)) * (R + 1));
            fill(x, 0, z, x, 3, z, Material.OAK_LOG);
        }
        for (int i = 0; i < 8; i++) set(rnd.nextInt(18) - 9, 0, rnd.nextInt(18) - 9, Material.HAY_BLOCK);
    }

    @Override
    protected Location spawn(int i, int n) {
        return ring(i, n, 4, 0);
    }

    @Override
    protected void begin(Player p) {
        p.getInventory().setItem(0, item(Material.IRON_SWORD, "§fButcher's Sword"));
    }

    @Override
    protected void tick() {
        if (ticks % 8 != 0 || value.size() >= 22 + players.size() * 2) return;
        Location l = at(rnd.nextInt(19) - 9, 0, rnd.nextInt(19) - 9);
        int roll = rnd.nextInt(10);
        Class<? extends Animals> cls = roll < 5 ? Chicken.class : roll < 8 ? Pig.class : Cow.class;
        int pts = cls == Chicken.class ? 1 : cls == Pig.class ? 3 : 5;
        boolean half = rnd.nextInt(100) < 15;
        Animals a = spawn(l, cls, m -> {
            m.setAdult();
            if (half) {
                m.setCustomName("§c§l-50%");
                m.setCustomNameVisible(true);
                m.setGlowing(true);
            } else {
                m.setCustomName("§a+" + pts);
                m.setCustomNameVisible(true);
            }
        });
        value.put(a.getUniqueId(), half ? 0 : pts);
    }

    @Override
    protected void onDamage(EntityDamageEvent e) {
        Entity victim = e.getEntity();
        Integer pts = value.get(victim.getUniqueId());
        if (pts == null || !(e instanceof EntityDamageByEntityEvent be) || !(be.getDamager() instanceof Player p) || !playing(p)) return;
        UUID vid = victim.getUniqueId();
        if (ticks - hitAt.getOrDefault(vid, -99) < 7) return;
        hitAt.put(vid, ticks);
        // chickens go down in one hit, pigs two, cows three, -50% animals always one
        int need = pts == 0 ? 1 : pts == 1 ? 1 : pts == 3 ? 2 : 3;
        int taken = hits.merge(vid, 1, Integer::sum);
        if (taken < need) {
            ((Animals) victim).playHurtAnimation(0f);
            org.bukkit.util.Vector push = victim.getLocation().toVector().subtract(p.getLocation().toVector()).setY(0);
            if (push.lengthSquared() > 1.0E-4) victim.setVelocity(push.normalize().multiply(0.35).setY(0.25));
            sound(victim.getLocation(), "entity.player.attack.strong", 1f, 1f);
            victim.setCustomName("§a+" + pts + " §c" + "❤".repeat(need - taken));
            return;
        }
        value.remove(vid);
        Location l = victim.getLocation();
        victim.remove();
        particle(Particle.CLOUD, l.add(0, 0.5, 0), 8, 0.3);
        addTie(p.getUniqueId(), -1);
        if (pts == 0) {
            double now = score.getOrDefault(p.getUniqueId(), 0.0);
            score.put(p.getUniqueId(), Math.floor(now / 2));
            p.sendActionBar("§c§l-50%! §7Down to §f" + fmt(Math.floor(now / 2)));
            sound(p, "entity.villager.no", 1f, 1f);
        } else {
            add(p.getUniqueId(), pts);
            p.sendActionBar("§a+" + pts + " §7(" + fmt(score.get(p.getUniqueId())) + ")");
            sound(p, "entity.experience_orb.pickup", 1f, 1f);
        }
    }
}
