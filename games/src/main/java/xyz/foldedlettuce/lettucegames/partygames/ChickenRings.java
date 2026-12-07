package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Input;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.entity.Chicken;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.HashSet;

/**
 * Fly a chicken through the rings with the movement keys. Each ring hit speeds you up, a miss resets your speed.
 * Your next ring shows lime, ones you made turn green and ones you missed red.
 */
class ChickenRings extends MiniGame {
    private static final int RINGS = 18, GAP = 22, START = 18;
    private static final double BASE = 0.6, BOOST = 0.1, MAX = 1.6, RADIUS = 3.0;
    private final int[][] rings = new int[RINGS][2];
    private final List<List<int[]>> blocks = new ArrayList<>();
    private final Map<UUID, Chicken> chickens = new HashMap<>();
    private final Map<UUID, Integer> next = new HashMap<>();
    private final Map<UUID, Double> speed = new HashMap<>();
    private final Map<UUID, Set<Integer>> missed = new HashMap<>();

    ChickenRings(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.CHICKEN_RINGS; }

    @Override protected boolean freezeIntro() { return false; }

    private int ringX(int i) { return START + i * GAP; }

    private int finishX() { return ringX(RINGS - 1) + 16; }

    @Override
    protected void build() {
        int half = Math.max(4, players.size() * 2);
        fill(-3, 9, -half, 1, 9, half, Material.GLASS);
        int y = 10, z = 0;
        for (int i = 0; i < RINGS; i++) {
            y = Math.max(2, Math.min(26, y + rnd.nextInt(13) - 6));
            z = Math.max(-14, Math.min(14, z + rnd.nextInt(13) - 6));
            rings[i][0] = y;
            rings[i][1] = z;
            List<int[]> ring = new ArrayList<>();
            for (int a = 0; a < 360; a += 6) {
                int dy = (int) Math.round(Math.sin(Math.toRadians(a)) * (RADIUS + 0.6));
                int dz = (int) Math.round(Math.cos(Math.toRadians(a)) * (RADIUS + 0.6));
                set(ringX(i), y + dy, z + dz, Material.MOSS_BLOCK);
                ring.add(new int[]{ringX(i), y + dy, z + dz});
            }
            blocks.add(ring);
        }
        // finish line
        for (int fz = -18; fz <= 18; fz++) {
            for (int fy : new int[]{0, 30}) set(finishX(), fy, fz, (fz & 1) == 0 ? Material.BLACK_WOOL : Material.WHITE_WOOL);
        }
        for (int fy = 1; fy < 30; fy++) {
            set(finishX(), fy, -18, (fy & 1) == 0 ? Material.BLACK_WOOL : Material.WHITE_WOOL);
            set(finishX(), fy, 18, (fy & 1) == 0 ? Material.BLACK_WOOL : Material.WHITE_WOOL);
        }
    }

    @Override
    protected Location spawn(int i, int n) {
        Location l = at(-1, 10, rowX(i, n, 2));
        l.setYaw(-90f);
        return l;
    }

    @Override
    protected Location viewpoint() {
        return new Location(w, ox - 6.5, oy + 16, oz + 0.5, -90f, 10f);
    }

    @Override
    protected void ready(Player p, int i) {
        chickens.put(p.getUniqueId(), mount(p, Chicken.class));
        next.put(p.getUniqueId(), 0);
        speed.put(p.getUniqueId(), BASE);
    }

    @Override
    protected String yourLine(UUID id) {
        return "§fRing: §e" + Math.min(RINGS, next.getOrDefault(id, 0) + 1) + "/" + RINGS + " §8• §fSpeed §a" + fmt(Math.round(speed.getOrDefault(id, BASE) * 20));
    }

    /** Recolors one ring for one player only. */
    private void paint(Player p, int i, Material m) {
        if (i < 0 || i >= RINGS) return;
        for (int[] b : blocks.get(i)) p.sendBlockChange(new Location(w, ox + b[0], oy + b[1], oz + b[2]), m.createBlockData());
    }

    @Override
    protected void tick() {
        for (Player p : live()) {
            UUID id = p.getUniqueId();
            Chicken c = chickens.get(id);
            if (c == null || !c.isValid()) continue;
            double s = speed.getOrDefault(id, BASE);
            Input in = p.getCurrentInput();
            // forward is automatic, the keys move you across and up or down
            double side = 0.3 + s * 0.2, climb = 0.28 + s * 0.18;
            Location from = c.getLocation();
            Location to = from.clone().add(s, 0, 0);
            if (in.isLeft()) to.add(0, 0, -side);
            if (in.isRight()) to.add(0, 0, side);
            if (in.isForward() || in.isJump()) to.add(0, climb, 0);
            if (in.isBackward()) to.add(0, -climb, 0);
            to.setY(Math.max(oy - 2, Math.min(oy + 34, to.getY())));
            to.setZ(Math.max(oz - 17, Math.min(oz + 17, to.getZ())));
            to.setYaw(-90f);
            to.setPitch(0f);
            drive(c, to);
            if (ticks % 3 == 0) particle(Particle.CLOUD, from, 1, 0.05);
            int i = next.getOrDefault(id, 0);
            score.put(id, i + Math.min(0.99, to.getX() - ox <= 0 ? 0 : (to.getX() - ox) / (finishX() * 100.0)));
            if (ticks % 10 == 0 && i < RINGS) {
                // chunks further along load as you fly, so keep sending the colors
                paint(p, i, Material.LIME_WOOL);
                for (int k = Math.max(0, i - 3); k < i; k++) paint(p, k, missed.getOrDefault(id, Set.of()).contains(k) ? Material.RED_WOOL : Material.GREEN_WOOL);
            }
            if (i >= RINGS) {
                if (to.getX() >= ox + finishX()) finish(p);
                continue;
            }
            double rx = ox + ringX(i) + 0.5;
            if (from.getX() < rx && to.getX() >= rx) {
                double frac = (rx - from.getX()) / Math.max(1.0E-4, to.getX() - from.getX());
                double y = from.getY() + (to.getY() - from.getY()) * frac + 0.4;
                double z = from.getZ() + (to.getZ() - from.getZ()) * frac;
                double dy = y - (oy + rings[i][0] + 0.5), dz = z - (oz + rings[i][1] + 0.5);
                boolean hit = Math.sqrt(dy * dy + dz * dz) <= RADIUS + 0.3;
                next.put(id, i + 1);
                if (hit) {
                    speed.put(id, Math.min(MAX, s + BOOST));
                    sound(p, "entity.experience_orb.pickup", 1f, 1f + i * 0.03f);
                } else {
                    missed.computeIfAbsent(id, k -> new HashSet<>()).add(i);
                    speed.put(id, BASE);
                    sound(p, "entity.chicken.hurt", 1f, 0.8f);
                    p.sendActionBar("§cMissed! §7Speed reset.");
                }
                paint(p, i, hit ? Material.GREEN_WOOL : Material.RED_WOOL);
                paint(p, i + 1, Material.LIME_WOOL);
            }
        }
    }
}
