package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Jump off the board into the pool. The water you land in turns your color. Landing on color doesn't count. */
class Dive extends MiniGame {
    private static final int POOL = 4, DROP = 24;
    private final Map<UUID, Integer> spot = new HashMap<>();
    private int water;

    Dive(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.DIVE; }

    @Override
    protected void build() {
        int floor = -DROP - 2;
        fill(-POOL - 1, floor, -POOL - 1, POOL + 1, floor, POOL + 1, Material.SMOOTH_QUARTZ);
        walls(-POOL - 1, -POOL - 1, POOL + 1, POOL + 1, floor + 1, -DROP + 1, Material.QUARTZ_BRICKS);
        fill(-POOL, floor + 1, -POOL, POOL, -DROP, POOL, Material.WATER);
        water = (2 * POOL + 1) * (2 * POOL + 1);
        // the tower and board
        int half = Math.min(POOL, Math.max(3, players.size()));
        // the deck hangs over the pool's back edge, step off the front and you're in
        fill(-half, -1, -POOL - 4, half, -1, -POOL - 1, Material.SPRUCE_PLANKS);
        walls(-half - 1, -POOL - 5, half + 1, -POOL, 0, 2, Material.BARRIER);
        fill(-half, 0, -POOL, half, 2, -POOL, Material.AIR);
        for (int z = -POOL; z <= -POOL + 2; z++) set(0, -1, z, Material.SPRUCE_SLAB);
        fill(-half, -2, -POOL - 5, half, -DROP + 1, -POOL - 5, Material.STRIPPED_SPRUCE_LOG);
    }

    @Override
    protected Location spawn(int i, int n) {
        int half = Math.min(POOL, Math.max(3, n));
        Location l = at(Math.max(-half, Math.min(half, rowX(i, n, 1.5))), 0, -POOL - 3);
        l.setYaw(0f);
        l.setPitch(40f);
        spot.put(players.get(i), i);
        return l;
    }

    @Override
    protected Location viewpoint() {
        return new Location(w, ox + 0.5, oy + 4, oz - POOL - 10.5, 0f, 40f);
    }

    @Override
    protected String yourLine(UUID id) {
        return "§fDives: §a" + fmt(score.getOrDefault(id, 0.0)) + " §8• §7" + water + " left";
    }

    private void back(Player p) {
        p.setFallDistance(0f);
        p.setVelocity(new org.bukkit.util.Vector());
        p.teleport(spawn(spot.getOrDefault(p.getUniqueId(), 0), players.size()));
    }

    @Override
    protected void tick() {
        for (Player p : live()) {
            Location l = p.getLocation();
            if (l.getY() > oy - DROP + 2) continue;
            Block feet = l.getBlock();
            if (feet.getType() == Material.WATER) {
                Block top = w.getBlockAt(feet.getX(), oy - DROP, feet.getZ());
                if (top.getType() == Material.WATER) {
                    top.setType(concrete(p.getUniqueId()), false);
                    water--;
                    add(p.getUniqueId(), 1);
                    sound(p, "entity.player.splash", 1f, 1.2f);
                    particle(Particle.SPLASH, top.getLocation().add(0.5, 1, 0.5), 20, 0.4);
                    p.sendActionBar("§a§lSplash! §7+1");
                }
                back(p);
            } else if (p.isOnGround()) {
                sound(p, "entity.player.big_fall", 1f, 1f);
                p.sendActionBar("§cOuch! §7That spot's taken.");
                back(p);
            }
        }
        if (water <= 0) end();
    }
}
