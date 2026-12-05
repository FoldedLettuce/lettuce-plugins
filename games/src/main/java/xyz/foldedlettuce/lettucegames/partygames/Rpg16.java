package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.entity.Pig;
import org.bukkit.entity.Player;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Fire pig rockets that follow where you look. Three hits and you respawn. Most kills wins, fewer deaths breaks ties. */
class Rpg16 extends MiniGame {
    private static final int R = 26, LIVES = 3, FUSE = 140, JUMP_WAIT = 80;
    private static final double ROCKET_SPEED = 0.55, BLAST = 3.2;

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
    private final Map<UUID, Integer> hits = new HashMap<>();
    private final Map<UUID, Integer> safeUntil = new HashMap<>();
    private final Map<UUID, Integer> lastShot = new HashMap<>();
    private final Map<UUID, Integer> jumpAt = new HashMap<>();

    Rpg16(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.RPG_16; }

    @Override
    protected void build() {
        fill(-R, -1, -R, R, -1, R, Material.GRASS_BLOCK);
        walls(-R - 1, -R - 1, R + 1, R + 1, 0, 4, Material.STONE_BRICKS);
        walls(-R - 1, -R - 1, R + 1, R + 1, 5, 16, Material.BARRIER);
        // cover
        for (int i = 0; i < 28; i++) {
            int x = rnd.nextInt(2 * R - 6) - R + 3, z = rnd.nextInt(2 * R - 6) - R + 3;
            if (Math.abs(x) < 3 && Math.abs(z) < 3) continue;
            int h = 2 + rnd.nextInt(2);
            fill(x, 0, z, x + rnd.nextInt(2), h - 1, z + rnd.nextInt(2), rnd.nextBoolean() ? Material.MOSSY_STONE_BRICKS : Material.HAY_BLOCK);
        }
    }

    @Override
    protected Location spawn(int i, int n) {
        return ring(i, n, R - 3, 0);
    }

    @Override
    protected void begin(Player p) {
        p.getInventory().setItem(0, item(Material.CARROT_ON_A_STICK, "§c§lRPG-16", "§7Right-click to fire, look to steer"));
        hits.put(p.getUniqueId(), 0);
        p.setAllowFlight(true);
        health(p);
    }

    @Override
    protected String yourLine(UUID id) {
        return "§fKills: §a" + fmt(score.getOrDefault(id, 0.0)) + " §8• §fDeaths §c" + fmt(-tie.getOrDefault(id, 0.0));
    }

    @Override
    protected void onFlight(Player p) {
        p.setFlying(false);
        p.setAllowFlight(false);
        jumpAt.put(p.getUniqueId(), ticks + JUMP_WAIT);
        p.setVelocity(p.getLocation().getDirection().setY(0).multiply(0.7).setY(0.75));
        sound(p.getLocation(), "entity.bat.takeoff", 1f, 1.2f);
    }

    private void health(Player p) {
        int left = LIVES - hits.getOrDefault(p.getUniqueId(), 0);
        p.setHealth(Math.max(1.0, 20.0 * left / LIVES));
    }

    @Override
    protected void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Player p = e.getPlayer();
        if (p.getInventory().getItemInMainHand().getType() != Material.CARROT_ON_A_STICK) return;
        e.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
        if (ticks - lastShot.getOrDefault(p.getUniqueId(), -999) < 30) return;
        lastShot.put(p.getUniqueId(), ticks);
        Vector dir = p.getEyeLocation().getDirection();
        Location l = p.getEyeLocation().add(dir.clone().multiply(1.2));
        Pig pig = spawn(l, Pig.class, m -> {
            m.setAI(false);
            m.setGravity(false);
            m.setInvulnerable(true);
            m.setSilent(true);
            m.setBaby();
        });
        rockets.add(new Rocket(pig, p.getUniqueId(), dir));
        p.setCooldown(Material.CARROT_ON_A_STICK, 30);
        // firing gets your double jump back
        jumpAt.remove(p.getUniqueId());
        p.setAllowFlight(true);
        sound(p.getLocation(), "entity.firework_rocket.launch", 1f, 0.7f);
    }

    @Override
    protected void tick() {
        for (Player p : live()) {
            if (!p.getAllowFlight() && ticks >= jumpAt.getOrDefault(p.getUniqueId(), 0)) p.setAllowFlight(true);
        }
        Iterator<Rocket> it = rockets.iterator();
        while (it.hasNext()) {
            Rocket r = it.next();
            r.age++;
            Player owner = org.bukkit.Bukkit.getPlayer(r.shooter);
            if (owner != null && playing(owner)) {
                r.dir = r.dir.multiply(0.75).add(owner.getEyeLocation().getDirection().multiply(0.25)).normalize();
            }
            Location now = r.pig.getLocation();
            Location next = now.clone().add(r.dir.clone().multiply(ROCKET_SPEED));
            next.setDirection(r.dir);
            boolean boom = r.age > FUSE || next.getBlock().getType().isSolid() || next.getY() < oy - 2;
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
                continue;
            }
            r.pig.teleport(next);
            if (r.age % 2 == 0) particle(Particle.FLAME, now, 2, 0.1);
        }
    }

    private void explode(Location l, UUID shooter) {
        particle(Particle.EXPLOSION, l, 1, 0);
        sound(l, "entity.generic.explode", 1f, 1.2f);
        // cover gets chewed up, the floor and outer walls don't
        for (int x = -2; x <= 2; x++) {
            for (int y = -2; y <= 2; y++) {
                for (int z = -2; z <= 2; z++) {
                    org.bukkit.block.Block b = l.getBlock().getRelative(x, y, z);
                    if (x * x + y * y + z * z > 3 || b.getY() < oy || b.getY() > oy + 3
                            || Math.abs(b.getX() - ox) > R || Math.abs(b.getZ() - oz) > R) continue;
                    b.setType(Material.AIR, false);
                }
            }
        }
        for (Player p : live()) {
            if (p.getLocation().add(0, 1, 0).distance(l) > BLAST) continue;
            UUID id = p.getUniqueId();
            if (ticks < safeUntil.getOrDefault(id, 0)) continue;
            Vector push = p.getLocation().toVector().subtract(l.toVector()).setY(0);
            if (push.lengthSquared() > 1.0E-4) p.setVelocity(push.normalize().multiply(0.8).setY(0.5));
            if (id.equals(shooter)) continue;
            int h = hits.merge(id, 1, Integer::sum);
            sound(p, "entity.player.hurt", 1f, 1f);
            if (h < LIVES) {
                health(p);
                continue;
            }
            // knocked out: point for the shooter, respawn somewhere else
            hits.put(id, 0);
            addTie(id, -1);
            if (players.contains(shooter)) add(shooter, 1);
            game.broadcast(game.name(id) + " §7was blown up by " + game.name(shooter));
            Player killer = org.bukkit.Bukkit.getPlayer(shooter);
            if (killer != null) sound(killer, "entity.player.levelup", 0.8f, 1.5f);
            p.teleport(ring(rnd.nextInt(8), 8, R - 3, 0));
            p.sendTitle("§c§lBOOM", "§7Respawned", 0, 20, 5);
            safeUntil.put(id, ticks + 40);
            health(p);
        }
    }
}
