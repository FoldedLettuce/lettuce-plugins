package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.block.Block;
import org.bukkit.entity.Cow;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Ride a cow around the field, steering by looking. Every grass block it walks over is a point. */
class LawnMoower extends MiniGame {
    private static final int R = 15;
    private static final double SPEED = 0.3;
    private final Map<UUID, Cow> cows = new HashMap<>();
    private int grass;

    LawnMoower(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.LAWN_MOOWER; }

    @Override protected boolean freezeIntro() { return false; }

    @Override
    protected void build() {
        fill(-R, -1, -R, R, -1, R, Material.GRASS_BLOCK);
        walls(-R - 1, -R - 1, R + 1, R + 1, 0, 0, Material.OAK_FENCE);
        walls(-R - 1, -R - 1, R + 1, R + 1, 1, 2, Material.BARRIER);
        for (int x = -R; x <= R; x++) {
            for (int z = -R; z <= R; z++) {
                if (rnd.nextInt(100) < 80) {
                    set(x, 0, z, Material.SHORT_GRASS);
                    grass++;
                }
            }
        }
        for (int i = 0; i < players.size(); i++) {
            Location s = ring(i, players.size(), 10, 0);
            Block b = s.getBlock();
            if (b.getType() == Material.SHORT_GRASS) {
                b.setType(Material.AIR, false);
                grass--;
            }
        }
    }

    @Override
    protected Location spawn(int i, int n) {
        return ring(i, n, 10, 0);
    }

    @Override
    protected void ready(Player p, int i) {
        cows.put(p.getUniqueId(), mount(p, Cow.class));
    }

    @Override
    protected String yourLine(UUID id) {
        return "§fMowed: §a" + fmt(score.getOrDefault(id, 0.0)) + " §8• §7" + grass + " left";
    }

    @Override
    protected void tick() {
        for (Player p : live()) {
            Cow c = cows.get(p.getUniqueId());
            if (c == null || !c.isValid()) continue;
            Location to = steer(c, p, SPEED, true);
            to.setY(oy);
            double lim = R + 0.2;
            to.setX(Math.max(ox - lim + 0.5, Math.min(ox + lim + 0.5, to.getX())));
            to.setZ(Math.max(oz - lim + 0.5, Math.min(oz + lim + 0.5, to.getZ())));
            drive(c, to);
            // the cow's about a block wide: mow what's under each corner
            for (double dx = -0.4; dx <= 0.4; dx += 0.8) {
                for (double dz = -0.4; dz <= 0.4; dz += 0.8) {
                    Block b = w.getBlockAt((int) Math.floor(to.getX() + dx), oy, (int) Math.floor(to.getZ() + dz));
                    if (b.getType() != Material.SHORT_GRASS) continue;
                    b.setType(Material.AIR, false);
                    grass--;
                    add(p.getUniqueId(), 1);
                    if (rnd.nextInt(3) == 0) particle(Particle.HAPPY_VILLAGER, b.getLocation().add(0.5, 0.3, 0.5), 1, 0.2);
                }
            }
            if (ticks % 10 == 0) sound(p, "block.grass.break", 0.3f, 1f);
        }
        if (grass <= 0) end();
    }
}
