package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/** A big round wool floor over lava. Stepped-on wool turns yellow, orange, red, then it's gone. Last one up wins. */
class Volcano extends MiniGame {
    private static final double R = 20.4;
    private static final Material[] STAGES = {Material.YELLOW_WOOL, Material.ORANGE_WOOL, Material.RED_WOOL};
    private static final int STAGE_TICKS = 20;
    /** block key to {x, z, tick it started melting} */
    private final Map<Long, int[]> melting = new HashMap<>();

    Volcano(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.VOLCANO; }

    @Override
    protected void build() {
        disc(-1, R, 0, Material.LIGHT_GRAY_WOOL);
        fill(-36, -9, -36, 36, -9, 36, Material.BASALT);
        fill(-36, -8, -36, 36, -8, 36, Material.LAVA);
        circleWall(R + 8, -7, 5, Material.BLACKSTONE);
        circleWall(R + 9, -7, 9, Material.BASALT);
    }

    @Override
    protected Location spawn(int i, int n) {
        return ring(i, n, 13, 0);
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
                    if (b.getType() == Material.LIGHT_GRAY_WOOL) melt(b);
                }
            }
        }
        // the heat rises: random blocks start melting by themselves, more over time
        if (ticks % 10 == 0) {
            for (int i = 0; i < 2 + ticks / 200; i++) {
                int x = rnd.nextInt(41) - 20, z = rnd.nextInt(41) - 20;
                Block b = block(x, -1, z);
                if (b.getType() == Material.LIGHT_GRAY_WOOL) melt(b);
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
