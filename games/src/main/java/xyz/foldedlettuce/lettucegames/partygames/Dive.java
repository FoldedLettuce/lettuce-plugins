package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Dive from the high platforms. Where you land turns your wool for a point, landing on wool is a miss. */
class Dive extends MiniGame {
    /** the eight colored platforms, ordered so a few players start far apart */
    private static final double[][] SPOTS = {{955.5, 77, -3620}, {938.9, 77, -3603.9}, {940.5, 77, -3619.2},
            {955.5, 78, -3604.5}, {948.6, 77, -3622.3}, {947.5, 77, -3601.9}, {935.7, 77, -3612.3},
            {958.5, 77, -3612.5}};
    private static final Material[] COLORS = {Material.RED_WOOL, Material.MAGENTA_WOOL, Material.WHITE_WOOL,
            Material.ORANGE_WOOL, Material.LIME_WOOL, Material.BLACK_WOOL, Material.BLUE_WOOL, Material.YELLOW_WOOL};
    private static final int SURFACE = 14;
    private final Map<UUID, Integer> spot = new HashMap<>();
    private int water;

    Dive(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.DIVE; }

    @Override
    protected void build() {
        water = 0;
        for (int x = 940; x <= 954; x++)
            for (int z = -3619; z <= -3605; z++)
                if (block(x, SURFACE, z).getType() == Material.WATER) water++;
    }

    @Override
    protected Location spawn(int i, int n) {
        spot.put(players.get(i), i);
        double[] s = SPOTS[i % SPOTS.length];
        Location l = spot(s[0], s[1], s[2], 0f, 0f);
        face(l, 947.5, -3611.5);
        l.setPitch(35f);
        return l;
    }

    @Override
    protected Location viewpoint() {
        return spot(947.5, 50, -3611.5, 0f, 80f);
    }

    private void back(Player p) {
        p.setFallDistance(0f);
        p.setVelocity(new org.bukkit.util.Vector());
        p.teleport(spawn(spot.getOrDefault(p.getUniqueId(), 0), players.size()));
    }

    private void miss(Player p) {
        p.sendActionBar("§c+0 - Miss!");
        sound(p, "entity.villager.hurt", 1f, 1.49f);
        back(p);
    }

    @Override
    protected void tick() {
        for (Player p : live()) {
            Location l = p.getLocation();
            if (l.getY() > 40) continue;
            if (l.getBlock().getType() == Material.WATER) {
                Block top = block(l.getBlockX(), SURFACE, l.getBlockZ());
                if (top.getType() != Material.WATER) {
                    miss(p);
                    continue;
                }
                top.setType(COLORS[spot.getOrDefault(p.getUniqueId(), 0) % COLORS.length], false);
                water--;
                add(p.getUniqueId(), 1);
                p.sendActionBar("§a+1 - Score!");
                sound(p, "entity.arrow.hit_player", 1f, 1f);
                back(p);
            } else if (p.isOnGround() || l.getY() < 2) {
                miss(p);
            }
        }
        if (water <= 0) end();
    }
}
