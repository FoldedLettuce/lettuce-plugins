package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.block.Block;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.Pig;
import org.bukkit.entity.Player;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Fire wire-guided pigs that follow where you look. Three hearts, a hit takes one. Most kills wins. */
class Rpg16 extends MiniGame {
    private static final int FUSE = 100, RELOAD = 40, JUMP_WAIT = 80;
    private static final double ROCKET_SPEED = 0.85, BLAST = 3.2;
    /** spread round the map, ordered so each one is far from the ones before it */
    private static final double[][] SPOTS = {{2487.5, 42, 728.5}, {2545.5, 43, 762.5}, {2537.5, 43, 720.5},
            {2486.6, 45, 774.5}, {2515.5, 42, 779.5}, {2522.5, 42, 715.5}, {2548.5, 42, 740.5},
            {2482.5, 45.5, 771.5}, {2482.6, 42, 735.5}};

    private static final class Rocket {
        final Pig pig;
        final UUID shooter;
        Vector dir;
        int age;

        Rocket(Pig pig, UUID shooter, Vector dir) {
            this.pig = pig;
            this.shooter = shooter;
            this.dir = dir;
        }
    }

    private final List<Rocket> rockets = new ArrayList<>();
    private final Map<UUID, Integer> safeUntil = new HashMap<>();
    private final Map<UUID, Integer> lastShot = new HashMap<>();
    private final Map<UUID, Integer> jumpAt = new HashMap<>();

    Rpg16(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.RPG_16; }

    @Override protected String barLabel() { return "RPG-16"; }

    @Override protected void build() {}

    private Location place(int i) {
        double[] s = SPOTS[i % SPOTS.length];
        Location l = spot(s[0], s[1], s[2], 0f, 0f);
        face(l, 2515, 746);
        return l;
    }

    @Override
    protected Location spawn(int i, int n) {
        return place(i);
    }

    @Override
    protected Location viewpoint() {
        return spot(2515.5, 60, 746.5, 0f, 60f);
    }

    private NamespacedKey hearts() {
        return new NamespacedKey(game.plugin, "pg_rpg_hearts");
    }

    @Override
    protected void begin(Player p) {
        p.getInventory().setItem(0, item(Material.IRON_HORSE_ARMOR, "§cPig Gun"));
        AttributeInstance max = p.getAttribute(Attribute.MAX_HEALTH);
        if (max != null) {
            max.removeModifier(hearts());
            max.addTransientModifier(new AttributeModifier(hearts(), -14, AttributeModifier.Operation.ADD_NUMBER));
        }
        p.setHealth(6);
        p.setExp(0.999f);
        p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, PotionEffect.INFINITE_DURATION, 2, false, false, true));
        p.setAllowFlight(true);
    }

    @Override
    protected void release(Player p) {
        AttributeInstance max = p.getAttribute(Attribute.MAX_HEALTH);
        if (max != null) max.removeModifier(hearts());
        p.removePotionEffect(PotionEffectType.SPEED);
        p.setExp(0f);
    }

    @Override
    protected void onFlight(Player p) {
        p.setFlying(false);
        p.setAllowFlight(false);
        jumpAt.put(p.getUniqueId(), ticks + JUMP_WAIT);
        p.setVelocity(p.getLocation().getDirection().setY(0).multiply(0.7).setY(0.75));
        sound(p.getLocation(), "entity.bat.takeoff", 1f, 1.2f);
    }

    @Override
    protected void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Player p = e.getPlayer();
        if (p.getInventory().getItemInMainHand().getType() != Material.IRON_HORSE_ARMOR) return;
        e.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
        if (ticks - lastShot.getOrDefault(p.getUniqueId(), -999) < RELOAD) return;
        lastShot.put(p.getUniqueId(), ticks);
        Vector dir = p.getEyeLocation().getDirection();
        Pig pig = spawn(p.getEyeLocation().add(dir.clone().multiply(1.2)), Pig.class, m -> {
            m.setAI(false);
            m.setGravity(false);
            m.setInvulnerable(true);
            m.setSilent(true);
        });
        rockets.add(new Rocket(pig, p.getUniqueId(), dir));
        // firing gets your double jump back
        jumpAt.remove(p.getUniqueId());
        p.setAllowFlight(true);
        sound(p.getLocation(), "entity.firework_rocket.launch", 1f, 2f);
        sound(p.getLocation(), "entity.pig.ambient", 1f, 0.79f);
    }

    @Override
    protected void tick() {
        for (Player p : live()) {
            if (!p.getAllowFlight() && ticks >= jumpAt.getOrDefault(p.getUniqueId(), 0)) p.setAllowFlight(true);
            p.setExp(Math.min(0.999f, (ticks - lastShot.getOrDefault(p.getUniqueId(), -999)) / (float) RELOAD));
            if (p.getLocation().getY() < 30) respawn(p);
        }
        Iterator<Rocket> it = rockets.iterator();
        while (it.hasNext()) {
            Rocket r = it.next();
            r.age++;
            Player owner = org.bukkit.Bukkit.getPlayer(r.shooter);
            if (owner != null && playing(owner)) {
                r.dir = r.dir.multiply(0.75).add(owner.getEyeLocation().getDirection().multiply(0.25)).normalize();
            }
            Location next = r.pig.getLocation().add(r.dir.clone().multiply(ROCKET_SPEED));
            next.setDirection(r.dir);
            boolean boom = r.age > FUSE || next.getBlock().getType().isSolid() || next.getY() < 30;
            if (!boom) {
                for (Player p : live()) {
                    if (p.getUniqueId().equals(r.shooter) && r.age < 15) continue;
                    if (p.getLocation().add(0, 1, 0).distanceSquared(next) < 1.6) boom = true;
                }
            }
            if (boom) {
                explode(next, r.shooter);
                r.pig.remove();
                it.remove();
            } else {
                r.pig.teleport(next);
            }
        }
    }

    private void respawn(Player p) {
        // whichever spot is furthest from everyone else
        Location best = place(0);
        double room = -1;
        for (int i = 0; i < SPOTS.length; i++) {
            Location l = place(i);
            double near = Double.MAX_VALUE;
            for (Player o : live()) if (o != p) near = Math.min(near, o.getLocation().distanceSquared(l));
            near += rnd.nextDouble();
            if (near > room) {
                room = near;
                best = l;
            }
        }
        p.teleport(best);
        p.setFallDistance(0f);
        p.setHealth(6);
        safeUntil.put(p.getUniqueId(), ticks + 40);
    }

    private void explode(Location l, UUID shooter) {
        particle(Particle.EXPLOSION, l, 3, 0.8);
        sound(l, "entity.generic.explode", 2f, 0.6f + rnd.nextFloat() * 0.2f);
        sound(l, "entity.pig.death", 1f, 0.49f);
        // bits fly off whatever got hit, the map itself stays whole
        int debris = 0;
        for (int x = -2; x <= 2 && debris < 5; x++) {
            for (int z = -2; z <= 2 && debris < 5; z++) {
                Block b = l.getBlock().getRelative(x, -1, z);
                if (!b.getType().isSolid() || !b.getRelative(0, 1, 0).getType().isAir() || rnd.nextInt(3) != 0) continue;
                debris++;
                FallingBlock f = w.spawn(b.getLocation().add(0.5, 1.1, 0.5), FallingBlock.class, e -> {
                    e.setBlockData(b.getBlockData());
                    e.setDropItem(false);
                });
                f.setVelocity(new Vector(rnd.nextDouble() - 0.5, 0.5 + rnd.nextDouble() * 0.3, rnd.nextDouble() - 0.5));
            }
        }
        for (Player p : live()) {
            if (p.getLocation().add(0, 1, 0).distance(l) > BLAST) continue;
            UUID id = p.getUniqueId();
            if (ticks < safeUntil.getOrDefault(id, 0)) continue;
            Vector push = p.getLocation().toVector().subtract(l.toVector()).setY(0);
            if (push.lengthSquared() > 1.0E-4) p.setVelocity(push.normalize().multiply(0.8).setY(0.5));
            if (id.equals(shooter)) continue;
            sound(p, "entity.player.hurt", 1f, 1f);
            if (p.getHealth() > 2) {
                p.setHealth(p.getHealth() - 2);
                continue;
            }
            if (players.contains(shooter)) add(shooter, 1);
            game.say(game.name(id) + "§e was blown up by " + game.name(shooter) + "§e's wire-guided pig!");
            respawn(p);
        }
    }
}
