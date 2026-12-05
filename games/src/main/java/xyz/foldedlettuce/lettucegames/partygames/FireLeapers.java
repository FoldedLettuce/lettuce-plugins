package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;

/**
 * Everyone stands on a sandstone beam across a brick hall over lava. Lines of smoke race down the beam, faster every
 * wave. Jump them. Surviving wave 50 ties for first.
 */
class FireLeapers extends MiniGame {
    private static final int HALF = 17, END = 22, WIDE = 11, DEPTH = 8, WAVES = 50;
    private int wave;
    private int pause = 40;
    /** each line: direction along z, position */
    private final List<double[]> lines = new ArrayList<>();

    FireLeapers(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.FIRE_LEAPERS; }

    @Override
    protected void build() {
        fill(-WIDE, -DEPTH - 1, -END, WIDE, -DEPTH - 1, END, Material.LAVA);
        for (int i = 0; i < 70; i++) {
            int x = rnd.nextInt(2 * WIDE - 3) - WIDE + 1, z = rnd.nextInt(2 * END - 3) - END + 1;
            fill(x, -DEPTH - 1, z, x + 1 + rnd.nextInt(2), -DEPTH - 1, z + 1 + rnd.nextInt(2), Material.BLACK_CONCRETE);
        }
        walls(-WIDE - 1, -END - 1, WIDE + 1, END + 1, -DEPTH - 1, 8, Material.STONE_BRICKS);
        // buttresses and torch-lit alcoves along the long walls
        for (int z = -END + 3; z <= END - 3; z += 6) {
            for (int side : new int[]{-WIDE, WIDE}) {
                fill(side, -DEPTH, z, side, 8, z, Material.STONE_BRICK_WALL);
                set(side, 3, z + 1, Material.SHROOMLIGHT);
            }
        }
        fill(-1, -1, -END, 1, -1, END, Material.SMOOTH_SANDSTONE);
        // supports and the dark openings the smoke comes out of
        fill(-WIDE, -1, 0, -2, -1, 0, Material.RED_SANDSTONE);
        for (int end : new int[]{-END - 1, END + 1}) fill(-2, 0, end, 2, 2, end, Material.BLACK_CONCRETE);
    }

    @Override
    protected Location spawn(int i, int n) {
        Location l = at(0, 0, rowX(i, n, Math.min(3.0, 2.0 * HALF / Math.max(1, n))));
        l.setYaw(0f);
        return l;
    }

    @Override
    protected Location viewpoint() {
        return new Location(w, ox - WIDE + 3.5, oy + 6, oz + 0.5, -90f, 30f);
    }

    @Override
    protected String yourLine(UUID id) {
        return "§fWave: §6" + Math.max(1, wave) + "/" + WAVES;
    }

    private double speed() {
        return Math.min(0.8, 0.26 + wave * 0.012);
    }

    @Override
    protected void tick() {
        if (--pause <= 0 && wave < WAVES) {
            wave++;
            // mostly from the far end, later on from behind as well
            int dir = wave > 15 && rnd.nextInt(3) == 0 ? 1 : -1;
            lines.add(new double[]{dir, -dir * (END + 0.5)});
            pause = Math.max(16, 44 - wave / 2) + rnd.nextInt(10);
            for (Player p : all()) sound(p, "item.firecharge.use", 0.6f, 1.3f);
        }
        if (wave >= WAVES && lines.isEmpty()) {
            end();
            return;
        }
        double s = speed();
        Iterator<double[]> it = lines.iterator();
        while (it.hasNext()) {
            double[] ln = it.next();
            double before = ln[1];
            ln[1] += ln[0] * s;
            if (Math.abs(ln[1]) > END + 1) {
                it.remove();
                continue;
            }
            for (double x = -1.4; x <= 1.4; x += 0.35) {
                Location l = new Location(w, ox + 0.5 + x, oy + 0.25, oz + 0.5 + ln[1]);
                particle(Particle.CRIT, l, 2, 0.04);
                if (ticks % 3 == 0) particle(Particle.SMOKE, l, 1, 0.05);
            }
            double lo = Math.min(before, ln[1]) - 0.25, hi = Math.max(before, ln[1]) + 0.25;
            for (Player p : live()) {
                Location l = p.getLocation();
                double along = l.getZ() - oz - 0.5;
                if (along >= lo && along <= hi && l.getY() < oy + 0.5 && l.getY() > oy - 1) eliminate(p, "got scorched");
            }
        }
        for (Player p : live()) if (p.getLocation().getY() < oy - 3) eliminate(p, "fell in the lava");
    }
}
