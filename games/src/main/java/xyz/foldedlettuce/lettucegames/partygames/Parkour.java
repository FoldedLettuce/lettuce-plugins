package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Jungle Jump (over water) and The Floor Is Lava (over lava). Everyone gets their own lane of the same course.
 * Falling sends you back to your last checkpoint.
 */
class Parkour extends MiniGame {
    private static final int JUMPS = 32, CHECK_EVERY = 8, LANE = 8;
    private final boolean lava;
    /** course block offsets from the lane's start: x, y, z */
    private final List<int[]> course = new ArrayList<>();
    private final Map<UUID, Integer> lane = new HashMap<>();
    private final Map<UUID, Integer> reached = new HashMap<>();

    Parkour(PartyGame g, int x, int y, int z, boolean lava) {
        super(g, x, y, z);
        this.lava = lava;
    }

    @Override public Kind kind() { return lava ? Kind.THE_FLOOR_IS_LAVA : Kind.JUNGLE_JUMP; }

    private int laneZ(int i) {
        return (int) Math.round(rowX(i, players.size(), LANE));
    }

    @Override
    protected void build() {
        int x = 0, y = 0, z = 0;
        course.add(new int[]{0, 0, 0});
        for (int i = 1; i <= JUMPS; i++) {
            int dy = rnd.nextInt(3) - 1;
            // a jump up can only be so far
            int dx = dy > 0 ? 2 + rnd.nextInt(2) : 2 + rnd.nextInt(3);
            int dz = rnd.nextInt(3) - 1;
            if (Math.abs(z + dz) > 2) dz = -dz;
            if (y + dy < 0 || y + dy > 6) dy = 0;
            x += dx;
            y += dy;
            z += dz;
            course.add(new int[]{x, y, z});
        }
        int n = players.size();
        int minZ = laneZ(0) - 4, maxZ = laneZ(n - 1) + 4;
        int end = x + 6;
        Material sea = lava ? Material.LAVA : Material.WATER;
        fill(-4, -6, minZ, end, -6, maxZ, lava ? Material.BASALT : Material.SAND);
        fill(-4, -5, minZ, end, -5, maxZ, sea);
        for (int i = 0; i < n; i++) {
            int lz = laneZ(i);
            fill(-3, -1, lz - 1, 0, -1, lz + 1, lava ? Material.POLISHED_BASALT : Material.MOSSY_COBBLESTONE);
            for (int j = 1; j < course.size(); j++) {
                int[] c = course.get(j);
                Material m;
                if (j == course.size() - 1) m = Material.DIAMOND_BLOCK;
                else if (j % CHECK_EVERY == 0) m = Material.GOLD_BLOCK;
                else if (lava) m = rnd.nextInt(4) == 0 ? Material.COBBLESTONE : Material.STONE;
                else m = rnd.nextInt(3) == 0 ? Material.JUNGLE_LEAVES : Material.JUNGLE_LOG;
                if (m == Material.JUNGLE_LEAVES) {
                    org.bukkit.block.data.type.Leaves leaves = (org.bukkit.block.data.type.Leaves) m.createBlockData();
                    leaves.setPersistent(true);
                    set(c[0], c[1] - 1, lz + c[2], leaves);
                } else {
                    set(c[0], c[1] - 1, lz + c[2], m);
                }
                if (!lava && m == Material.JUNGLE_LOG && rnd.nextInt(3) == 0) {
                    for (int d = 2; d < 4; d++) set(c[0], c[1] - d, lz + c[2], Material.JUNGLE_LOG);
                }
            }
            if (i < n - 1) {
                // a line of decoration between lanes so it's clear whose lane is whose
                for (int xx = 0; xx < end; xx += 3) set(xx, -4, lz + LANE / 2, lava ? Material.MAGMA_BLOCK : Material.LILY_PAD);
            }
        }
    }

    @Override
    protected Location spawn(int i, int n) {
        lane.put(players.get(i), i);
        Location l = at(-1, 0, rowX(i, n, LANE));
        l.setYaw(-90f);
        return l;
    }

    @Override
    protected Location viewpoint() {
        return new Location(w, ox - 6.5, oy + 12, oz + 0.5, -90f, 25f);
    }

    @Override
    protected String yourLine(UUID id) {
        return "§fProgress: §a" + (int) Math.round(100.0 * reached.getOrDefault(id, 0) / JUMPS) + "%";
    }

    private Location checkpoint(UUID id) {
        int idx = reached.getOrDefault(id, 0) / CHECK_EVERY * CHECK_EVERY;
        int[] c = course.get(idx);
        Location l = at(idx == 0 ? -1 : c[0], c[1], laneZ(lane.getOrDefault(id, 0)) + c[2]);
        l.setYaw(-90f);
        return l;
    }

    @Override
    protected void tick() {
        for (Player p : live()) {
            UUID id = p.getUniqueId();
            Location l = p.getLocation();
            if (l.getY() < oy - 2.5) {
                p.setFireTicks(0);
                p.setFallDistance(0f);
                p.setVelocity(new Vector());
                p.teleport(checkpoint(id));
                sound(p, lava ? "block.lava.extinguish" : "entity.player.splash", 0.8f, 1f);
                continue;
            }
            if (!p.isOnGround()) continue;
            int lz = laneZ(lane.getOrDefault(id, 0));
            int bx = l.getBlockX() - ox, by = (int) Math.floor(l.getY() - 0.01) - oy, bz = l.getBlockZ() - oz - lz;
            int at = reached.getOrDefault(id, 0);
            for (int j = at + 1; j < course.size() && j <= at + 4; j++) {
                int[] c = course.get(j);
                if (c[0] != bx || c[1] - 1 != by || c[2] != bz) continue;
                reached.put(id, j);
                score.put(id, (double) j);
                if (j == course.size() - 1) {
                    finish(p);
                } else if (j % CHECK_EVERY == 0) {
                    sound(p, "entity.experience_orb.pickup", 1f, 1.4f);
                    p.sendActionBar("§6Checkpoint!");
                    particle(Particle.HAPPY_VILLAGER, l, 10, 0.4);
                }
                break;
            }
        }
    }
}
