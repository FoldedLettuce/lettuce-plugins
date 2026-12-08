package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Animals;
import org.bukkit.entity.Chicken;
import org.bukkit.entity.Cow;
import org.bukkit.entity.Pig;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;

/**
 * A wooden sword and a minute of animals: chickens 1 point, pigs 3, cows 5. A -50% animal halves your score. Ties go to
 * whoever killed fewer.
 */
class AnimalSlaughter extends MiniGame {
    private static final double MID_X = -1027.5, MID_Z = -1879.5, R = 17;
    private static final int FLOOR = 26, MOST = 45;
    /** points per animal, 0 means it halves you */
    private final Map<UUID, Integer> value = new HashMap<>();
    private final Map<UUID, Animals> animals = new HashMap<>();

    AnimalSlaughter(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.ANIMAL_SLAUGHTER; }

    @Override
    protected void build() {}

    @Override
    protected Location spawn(int i, int n) {
        double a = 2 * Math.PI * i / Math.max(1, n);
        double x = MID_X + Math.cos(a) * 8, z = MID_Z + Math.sin(a) * 8;
        Location l = spot(x, ground(x, FLOOR + 2, z), z, 0f, 0f);
        face(l, MID_X, MID_Z);
        return l;
    }

    @Override
    protected Location viewpoint() {
        return spot(MID_X, 42, MID_Z, 0f, 90f);
    }

    @Override
    protected String barLabel() {
        return "Slay them all";
    }

    @Override
    protected void ready(Player p, int i) {
        p.getInventory().setItem(0, item(Material.WOODEN_SWORD, "§fWooden Sword"));
    }

    @Override
    protected void tick() {
        animals.values().removeIf(a -> !a.isValid() || a.isDead());
        // about three a second, cows from four seconds in
        if (ticks % 7 != 0 || animals.size() >= MOST) return;
        int roll = rnd.nextInt(ticks < 80 ? 150 : 174);
        Class<? extends Animals> cls = roll < 94 ? Chicken.class : roll < 150 ? Pig.class : Cow.class;
        int points = cls == Chicken.class ? 1 : cls == Pig.class ? 3 : 5;
        double a = rnd.nextDouble() * 2 * Math.PI, d = Math.sqrt(rnd.nextDouble()) * R;
        double x = MID_X + Math.cos(a) * d, z = MID_Z + Math.sin(a) * d;
        boolean half = rnd.nextInt(100) < 15;
        Animals animal = spawn(spot(x, ground(x, FLOOR + 2, z), z, rnd.nextFloat() * 360, 0f), cls, m -> {
            m.setAdult();
            m.setRemoveWhenFarAway(false);
            if (half) {
                m.setCustomName("§c§l-50%");
                m.setCustomNameVisible(true);
                m.setGlowing(true);
                m.setHealth(1.0);
            }
        });
        animals.put(animal.getUniqueId(), animal);
        value.put(animal.getUniqueId(), half ? 0 : points);
    }

    @Override
    protected void onDamage(EntityDamageEvent e) {
        Integer points = value.get(e.getEntity().getUniqueId());
        if (points == null || !(e.getEntity() instanceof Animals a) || !(e instanceof EntityDamageByEntityEvent be)
                || !(be.getDamager() instanceof Player p) || !playing(p)) return;
        e.setCancelled(false);
        if (e.getFinalDamage() < a.getHealth()) return;
        value.remove(a.getUniqueId());
        addTie(p.getUniqueId(), -1);
        if (points > 0) {
            add(p.getUniqueId(), points);
            return;
        }
        double left = Math.floor(score.getOrDefault(p.getUniqueId(), 0.0) / 2);
        score.put(p.getUniqueId(), left);
        p.sendActionBar("§c§l-50%! §7Down to §f" + fmt(left));
        sound(p, "entity.villager.no", 1f, 1f);
    }
}
