package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.entity.Chicken;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Fly a chicken through the rings by looking. Each ring hit speeds you up, a miss resets your speed. */
class ChickenRings extends MiniGame {
    private static final int RINGS = 16, GAP = 22, START = 18;
    private static final double BASE = 0.45, BOOST = 0.07, MAX = 1.2, RADIUS = 3.5;
    private final int[][] rings = new int[RINGS][2];
    private final Map<UUID, Chicken> chickens = new HashMap<>();
    private final Map<UUID, Integer> next = new HashMap<>();
    private final Map<UUID, Double> speed = new HashMap<>();

    ChickenRings(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.CHICKEN_RINGS; }

    @Override protected boolean freezeIntro() { return false; }

    private int ringX(int i) { return START + i * GAP; }

    @Override
    protected void build() {
        int half = Math.max(4, players.size() * 2);
        fill(-3, 9, -half, 1, 9, half, Material.GLASS);
        int y = 10, z = 0;
        for (int i = 0; i < RINGS; i++) {
            y = Math.max(2, Math.min(24, y + rnd.nextInt(13) - 6));
            z = Math.max(-12, Math.min(12, z + rnd.nextInt(15) - 7));
            rings[i][0] = y;
            rings[i][1] = z;
            Material m = i == RINGS - 1 ? Material.EMERALD_BLOCK : Material.GOLD_BLOCK;
            for (int a = 0; a < 360; a += 6) {
                int dy = (int) Math.round(Math.sin(Math.toRadians(a)) * (RADIUS + 0.6));
                int dz = (int) Math.round(Math.cos(Math.toRadians(a)) * (RADIUS + 0.6));
                set(ringX(i), y + dy, z + dz, m);
            }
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

    @Override
    protected void tick() {
        for (Player p : live()) {
            Chicken c = chickens.get(p.getUniqueId());
            if (c == null || !c.isValid()) continue;
            double s = speed.getOrDefault(p.getUniqueId(), BASE);
            Location from = c.getLocation();
            Location to = steer(c, p, s, false);
            to.setY(Math.max(oy - 2, Math.min(oy + 34, to.getY())));
            to.setZ(Math.max(oz - 30, Math.min(oz + 30, to.getZ())));
            if (to.getX() < ox - 4) to.setX(ox - 4);
            drive(c, to);
            if (ticks % 3 == 0) particle(Particle.CLOUD, from, 1, 0.05);
            int i = next.get(p.getUniqueId());
            if (i >= RINGS) continue;
            double rx = ox + ringX(i) + 0.5;
            if (from.getX() < rx && to.getX() >= rx) {
                double frac = (rx - from.getX()) / Math.max(1.0E-4, to.getX() - from.getX());
                double y = from.getY() + (to.getY() - from.getY()) * frac + 0.4;
                double z = from.getZ() + (to.getZ() - from.getZ()) * frac;
                double dy = y - (oy + rings[i][0] + 0.5), dz = z - (oz + rings[i][1] + 0.5);
                boolean hit = Math.sqrt(dy * dy + dz * dz) <= RADIUS + 0.5;
                next.put(p.getUniqueId(), i + 1);
                score.put(p.getUniqueId(), (double) (i + 1));
                if (hit) {
                    speed.put(p.getUniqueId(), Math.min(MAX, s + BOOST));
                    sound(p, "entity.experience_orb.pickup", 1f, 1f + i * 0.04f);
                } else {
                    speed.put(p.getUniqueId(), BASE);
                    sound(p, "entity.chicken.hurt", 1f, 0.8f);
                    p.sendActionBar("§cMissed! §7Speed reset.");
                }
                if (i + 1 >= RINGS) finish(p);
            }
        }
    }
}
