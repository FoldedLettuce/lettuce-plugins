package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.entity.Sheep;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Slither on sheep. Yours leaves a glass trail that fades. Touch any trail, a wall or the pillar and you're out. */
class SuperSheep extends MiniGame {
    private static final int R = 40, TRAIL = 100;
    private static final double DRAIN = 0.025, REFILL = 0.007;
    private final Map<UUID, Sheep> sheep = new HashMap<>();
    /** the block each sheep is in, so the trail is only laid once it moves on */
    private final Map<UUID, Long> cellOf = new HashMap<>();
    /** trail blocks oldest first, as {x, z, tick laid} */
    private final java.util.ArrayDeque<int[]> trail = new java.util.ArrayDeque<>();
    /** boost left, 0 to 1, shown on the XP bar */
    private final Map<UUID, Double> boost = new HashMap<>();

    SuperSheep(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.SUPER_SHEEP; }

    @Override protected boolean freezeIntro() { return false; }

    @Override
    protected void build() {
        fill(-R, -1, -R, R, -1, R, Material.LIGHT_GRAY_CONCRETE);
        for (int i = -R; i <= R; i += 8) {
            fill(i, -1, -R, i, -1, R, Material.PURPUR_BLOCK);
            fill(-R, -1, i, R, -1, i, Material.PURPUR_BLOCK);
        }
        walls(-R - 1, -R - 1, R + 1, R + 1, 0, 1, Material.PURPUR_BLOCK);
        walls(-R - 1, -R - 1, R + 1, R + 1, 2, 6, Material.PURPLE_STAINED_GLASS);
        fill(-2, 0, -2, 2, 8, 2, Material.PURPUR_PILLAR);
        fill(-2, 9, -2, 2, 9, 2, Material.SEA_LANTERN);
    }

    @Override
    protected Location spawn(int i, int n) {
        return ring(i, n, R - 4, 0);
    }

    @Override
    protected void ready(Player p, int i) {
        Sheep s = mount(p, Sheep.class);
        s.setColor(color(p.getUniqueId()));
        sheep.put(p.getUniqueId(), s);
    }

    @Override
    protected void begin(Player p) {
        boost.put(p.getUniqueId(), 1.0);
        p.setLevel(0);
        p.setExp(1f);
    }

    @Override
    protected String yourLine(UUID id) {
        int bars = (int) Math.round(boost.getOrDefault(id, 1.0) * 10);
        return "§fBoost §a" + "|".repeat(bars) + "§8" + "|".repeat(10 - bars);
    }

    private double speed() {
        return Math.min(0.5, 0.28 + ticks * 0.00012);
    }

    @Override
    protected void tick() {
        while (!trail.isEmpty() && ticks - trail.peekFirst()[2] >= TRAIL) {
            int[] t = trail.pollFirst();
            w.getBlockAt(t[0], oy, t[1]).setType(Material.AIR, false);
        }
        for (Player p : live()) {
            UUID id = p.getUniqueId();
            double meter = boost.getOrDefault(id, 1.0);
            boolean boosting = p.getCurrentInput().isForward() && meter > 0;
            meter = Math.max(0, Math.min(1, meter + (boosting ? -DRAIN : REFILL)));
            boost.put(id, meter);
            p.setExp((float) Math.min(0.999, meter));
            double sp = speed() * (boosting ? 1.7 : 1);
            Sheep s = sheep.get(id);
            if (s == null || !s.isValid()) continue;
            Location from = s.getLocation();
            Location to = steer(s, p, sp, true);
            to.setY(oy);
            Block now = from.getBlock();
            Block next = to.getBlock();
            long nowKey = key(now.getX(), 0, now.getZ());
            long nextKey = key(next.getX(), 0, next.getZ());
            if (nextKey != nowKey && next.getType() != Material.AIR) {
                crash(p, s, next.getType().name().endsWith("_STAINED_GLASS") ? "crashed into a trail" : "crashed");
                continue;
            }
            drive(s, to);
            if (boosting && ticks % 3 == 0) particle(Particle.CLOUD, from, 2, 0.2);
            Long was = cellOf.put(id, nextKey);
            if (was != null && was != nextKey) {
                now.setType(Material.valueOf(color(id).name() + "_STAINED_GLASS"), false);
                trail.add(new int[]{now.getX(), now.getZ(), ticks});
            }
        }
    }

    private void crash(Player p, Sheep s, String why) {
        particle(Particle.EXPLOSION, s.getLocation(), 1, 0);
        sound(s.getLocation(), "entity.sheep.hurt", 1f, 0.8f);
        s.remove();
        p.setExp(0f);
        eliminate(p, why);
    }

    @Override
    void cleanup() {
        for (Player p : all()) p.setExp(0f);
        super.cleanup();
    }
}
