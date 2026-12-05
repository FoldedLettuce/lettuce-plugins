package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/** A wool platform over lava. Wool melts a moment after anyone steps on it. Last one up wins. */
class Volcano extends MiniGame {
    private static final double R = 11;
    private static final Material[] STAGES = {Material.WHITE_WOOL, Material.YELLOW_WOOL, Material.ORANGE_WOOL, Material.RED_WOOL};
    private static final int STAGE_TICKS = 6;
    /** block key to {x, z, tick it started melting} */
    private final Map<Long, int[]> melting = new HashMap<>();

    Volcano(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.VOLCANO; }

    @Override
    protected void build() {
        disc(-1, R, 0, Material.WHITE_WOOL);
        fill(-30, -9, -30, 30, -9, 30, Material.BASALT);
        fill(-30, -8, -30, 30, -8, 30, Material.LAVA);
        circleWall(R + 6, -7, 3, Material.BLACKSTONE);
    }

    @Override
    protected Location spawn(int i, int n) {
        return ring(i, n, 6, 0);
    }

    private void melt(Block b) {
        melting.putIfAbsent(key(b.getX(), 0, b.getZ()), new int[]{b.getX(), b.getZ(), ticks});
    }

    @Override
    protected void tick() {
        for (Player p : live()) {
            Location l = p.getLocation();
            if (l.getY() < oy - 5) {
                p.setFireTicks(0);
                eliminate(p, "fell into the volcano");
                continue;
            }
            // everything under the player's feet starts to go
            for (double dx = -0.3; dx <= 0.3; dx += 0.6) {
                for (double dz = -0.3; dz <= 0.3; dz += 0.6) {
                    Block b = w.getBlockAt((int) Math.floor(l.getX() + dx), oy - 1, (int) Math.floor(l.getZ() + dz));
                    if (b.getType().name().endsWith("_WOOL")) melt(b);
                }
            }
        }
        // the heat rises: random blocks start melting by themselves, more over time
        if (ticks % 10 == 0) {
            for (int i = 0; i < 1 + ticks / 300; i++) {
                int x = rnd.nextInt(23) - 11, z = rnd.nextInt(23) - 11;
                Block b = block(x, -1, z);
                if (b.getType() == Material.WHITE_WOOL) melt(b);
            }
        }
        Iterator<int[]> it = melting.values().iterator();
        while (it.hasNext()) {
            int[] m = it.next();
            int age = ticks - m[2];
            if (age % STAGE_TICKS != 0) continue;
            int stage = age / STAGE_TICKS;
            Block b = w.getBlockAt(m[0], oy - 1, m[1]);
            if (stage < STAGES.length) {
                b.setType(STAGES[stage], false);
            } else {
                b.setType(Material.AIR, false);
                particle(Particle.LAVA, b.getLocation().add(0.5, 0.5, 0.5), 2, 0.2);
                it.remove();
            }
        }
    }
}
