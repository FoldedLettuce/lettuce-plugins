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
    private static final int R = 32, TRAIL = 160, BOOST = 20, RECHARGE = 160, TANK = 3;
    private final Map<UUID, Sheep> sheep = new HashMap<>();
    /** the block each sheep is in, so the trail is only laid once it moves on */
    private final Map<UUID, Long> cellOf = new HashMap<>();

    /** trail blocks oldest first, as {x, z, tick laid} */
    private final java.util.ArrayDeque<int[]> trail = new java.util.ArrayDeque<>();
    private final Map<UUID, Integer> gas = new HashMap<>();
    private final Map<UUID, Integer> boostUntil = new HashMap<>();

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
        fill(-3, -1, -3, 3, -1, 3, Material.GRAY_CONCRETE);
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

    @Override
    protected void begin(Player p) {
        gas.put(p.getUniqueId(), TANK);
        p.getInventory().setItem(0, item(Material.FEATHER, "§e§lGas", "§7Right-click to sprint"));
    }

    @Override
    protected String yourLine(UUID id) {
        return "§fGas: §a" + gas.getOrDefault(id, 0) + "/" + TANK;
    }

    @Override
    protected void onInteract(org.bukkit.event.player.PlayerInteractEvent e) {
        if (!e.getAction().isRightClick()) return;
        UUID id = e.getPlayer().getUniqueId();
        if (gas.getOrDefault(id, 0) <= 0 || ticks < boostUntil.getOrDefault(id, 0)) return;
        gas.merge(id, -1, Integer::sum);
        boostUntil.put(id, ticks + BOOST);
        sound(e.getPlayer(), "entity.firework_rocket.launch", 0.8f, 1.4f);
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
            if (ticks % RECHARGE == 0) gas.merge(id, 1, (a, b) -> Math.min(TANK, a + b));
            double sp = speed() * (ticks < boostUntil.getOrDefault(id, 0) ? 1.6 : 1);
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
                crash(p, s, next.getType().name().endsWith("_GLASS") ? "crashed into a trail" : "crashed");
                continue;
            }
            drive(s, to);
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
        eliminate(p, why);
    }
}
