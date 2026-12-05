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

/** Light cycles on sheep. Your sheep leaves wool behind it. Touch any wool, a wall or the pillar and you're out. */
class SuperSheep extends MiniGame {
    private static final int R = 20;
    private final Map<UUID, Sheep> sheep = new HashMap<>();
    /** the block each sheep is in, so the trail is only laid once it moves on */
    private final Map<UUID, Long> cellOf = new HashMap<>();

    SuperSheep(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.SUPER_SHEEP; }

    @Override protected boolean freezeIntro() { return false; }

    @Override
    protected void build() {
        fill(-R, -1, -R, R, -1, R, Material.BLACK_CONCRETE);
        for (int i = -R; i <= R; i += 4) {
            fill(i, -1, -R, i, -1, R, Material.GRAY_CONCRETE);
            fill(-R, -1, i, R, -1, i, Material.GRAY_CONCRETE);
        }
        walls(-R - 1, -R - 1, R + 1, R + 1, 0, 1, Material.LIGHT_BLUE_STAINED_GLASS);
        walls(-R - 1, -R - 1, R + 1, R + 1, 2, 3, Material.BARRIER);
        fill(-1, 0, -1, 1, 3, 1, Material.OBSIDIAN);
    }

    @Override
    protected Location spawn(int i, int n) {
        return ring(i, n, R - 3, 0);
    }

    @Override
    protected void ready(Player p, int i) {
        Sheep s = mount(p, Sheep.class);
        s.setColor(color(p.getUniqueId()));
        sheep.put(p.getUniqueId(), s);
    }

    private double speed() {
        return Math.min(0.5, 0.28 + ticks * 0.00012);
    }

    @Override
    protected void tick() {
        double sp = speed();
        for (Player p : live()) {
            UUID id = p.getUniqueId();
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
                crash(p, s, next.getType().name().endsWith("_WOOL") ? "crashed into a trail" : "crashed");
                continue;
            }
            drive(s, to);
            Long was = cellOf.put(id, nextKey);
            if (was != null && was != nextKey) now.setType(wool(id), false);
        }
    }

    private void crash(Player p, Sheep s, String why) {
        particle(Particle.EXPLOSION, s.getLocation(), 1, 0);
        sound(s.getLocation(), "entity.sheep.hurt", 1f, 0.8f);
        s.remove();
        eliminate(p, why);
    }
}
