package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.block.data.type.Slab;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;

/** Snow falls in waves. Be under a slab when it does. One fewer slab than players each wave. */
class Avalanche extends MiniGame {
    private static final int R = 9, WAVES = 14;
    private final List<int[]> roofs = new ArrayList<>();
    private int wave;
    /** ticks until the snow comes down, or until the next wave starts when negative */
    private int countdown = -40;

    Avalanche(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.AVALANCHE; }

    @Override
    protected void build() {
        fill(-R, -1, -R, R, -1, R, Material.SNOW_BLOCK);
        walls(-R - 1, -R - 1, R + 1, R + 1, -1, 4, Material.BARRIER);
        walls(-R - 1, -R - 1, R + 1, R + 1, -2, -2, Material.PACKED_ICE);
    }

    @Override
    protected Location spawn(int i, int n) {
        return ring(i, n, 5, 0);
    }

    @Override
    protected String yourLine(java.util.UUID id) {
        return "§fWave: §b" + Math.max(1, wave) + "/" + WAVES;
    }

    @Override
    protected void tick() {
        if (countdown < 0) {
            if (++countdown == 0) startWave();
            return;
        }
        countdown--;
        if (countdown % 20 == 0 && countdown > 0) {
            for (Player p : all()) p.sendActionBar("§bSnow in §f" + (countdown / 20) + "s §7- get under a slab!");
        }
        if (countdown <= 30 && countdown % 2 == 0) {
            for (int i = 0; i < 6; i++) {
                particle(Particle.SNOWFLAKE, at(rnd.nextInt(2 * R + 1) - R, 8, rnd.nextInt(2 * R + 1) - R), 3, 0.5);
            }
        }
        if (countdown == 0) fall();
    }

    private void startWave() {
        wave++;
        int spots = Math.max(1, live().size() - 1);
        clearRoofs();
        Slab slab = (Slab) Material.SPRUCE_SLAB.createBlockData();
        slab.setType(Slab.Type.TOP);
        for (int tries = 0; roofs.size() < spots && tries < 200; tries++) {
            int x = rnd.nextInt(2 * R - 1) - R + 1, z = rnd.nextInt(2 * R - 1) - R + 1;
            if (roofs.stream().anyMatch(r -> Math.abs(r[0] - x) < 2 && Math.abs(r[1] - z) < 2)) continue;
            roofs.add(new int[]{x, z});
            set(x, 2, z, slab);
            particle(Particle.HAPPY_VILLAGER, at(x, 2.5, z), 5, 0.3);
        }
        countdown = 20 * Math.max(3, 9 - wave / 2);
        for (Player p : all()) {
            p.sendTitle("", "§bWave " + wave + " §8• §f" + roofs.size() + " safe spot" + (roofs.size() == 1 ? "" : "s"), 0, 30, 5);
            sound(p, "block.note_block.bell", 1f, 1.4f);
        }
    }

    private void fall() {
        for (Player p : all()) sound(p, "block.snow.break", 1f, 0.5f);
        for (int i = 0; i < 80; i++) particle(Particle.SNOWFLAKE, at(rnd.nextInt(2 * R + 1) - R, 1 + rnd.nextInt(4), rnd.nextInt(2 * R + 1) - R), 4, 0.6);
        for (Player p : live()) {
            Location l = p.getLocation();
            boolean safe = false;
            for (int[] r : roofs) {
                if (l.getBlockX() == ox + r[0] && l.getBlockZ() == oz + r[1] && l.getY() < oy + 1.2) safe = true;
            }
            if (!safe) eliminate(p, "got buried in snow");
        }
        if (wave >= WAVES) {
            end();
            return;
        }
        countdown = -40;
        clearRoofs();
    }

    private void clearRoofs() {
        for (int[] r : roofs) set(r[0], 2, r[1], Material.AIR);
        roofs.clear();
    }
}
