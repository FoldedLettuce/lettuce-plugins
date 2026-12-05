package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.entity.Player;

/** Lines of fire sweep across the floor, faster every wave. Jump them. Surviving wave 50 ties for first. */
class FireLeapers extends MiniGame {
    private static final int R = 10, WAVES = 50;
    private int wave;
    private int pause = 30;
    /** each line: axis (0 = moves along x, 1 = along z), direction, position */
    private final java.util.List<double[]> lines = new java.util.ArrayList<>();

    FireLeapers(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.FIRE_LEAPERS; }

    @Override
    protected void build() {
        fill(-R, -1, -R, R, -1, R, Material.POLISHED_BLACKSTONE);
        walls(-R - 1, -R - 1, R + 1, R + 1, -1, 3, Material.BARRIER);
        walls(-R - 1, -R - 1, R + 1, R + 1, -1, -1, Material.MAGMA_BLOCK);
    }

    @Override
    protected Location spawn(int i, int n) {
        return ring(i, n, 4, 0);
    }

    @Override
    protected String yourLine(java.util.UUID id) {
        return "§fWave: §6" + Math.max(1, wave) + "/" + WAVES;
    }

    private double speed() {
        return Math.min(0.62, 0.17 + wave * 0.011);
    }

    @Override
    protected void tick() {
        if (lines.isEmpty()) {
            if (--pause > 0) return;
            if (wave >= WAVES) {
                end();
                return;
            }
            wave++;
            int count = wave >= 25 ? 2 : wave >= 10 && rnd.nextBoolean() ? 2 : 1;
            for (int i = 0; i < count; i++) {
                int axis = rnd.nextInt(2);
                int dir = rnd.nextBoolean() ? 1 : -1;
                lines.add(new double[]{axis, dir, -dir * (R + 1.5)});
            }
            pause = Math.max(6, 24 - wave / 2);
            for (Player p : all()) sound(p, "item.firecharge.use", 0.8f, 1f);
        }
        double s = speed();
        java.util.Iterator<double[]> it = lines.iterator();
        while (it.hasNext()) {
            double[] ln = it.next();
            ln[2] += ln[1] * s;
            if (Math.abs(ln[2]) > R + 2) {
                it.remove();
                continue;
            }
            if (ticks % 2 == 0) {
                for (int i = -R; i <= R; i += 2) {
                    Location l = ln[0] == 0 ? new Location(w, ox + 0.5 + ln[2], oy + 0.15, oz + 0.5 + i)
                            : new Location(w, ox + 0.5 + i, oy + 0.15, oz + 0.5 + ln[2]);
                    particle(Particle.FLAME, l, 2, 0.15);
                    if (i % 4 == 0) particle(Particle.CAMPFIRE_COSY_SMOKE, l, 1, 0.05);
                }
            }
            for (Player p : live()) {
                Location l = p.getLocation();
                double along = ln[0] == 0 ? l.getX() - ox - 0.5 : l.getZ() - oz - 0.5;
                if (Math.abs(along - ln[2]) < 0.45 + s / 2 && l.getY() < oy + 0.75) {
                    p.setFireTicks(0);
                    eliminate(p, "got scorched");
                }
            }
        }
    }
}
