package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Cow;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Ride a cow round the field. It mows the tall grass it walks through, a point a plant. */
class LawnMoower extends MiniGame {
    private static final int FLOOR = 47;
    private static final double SPEED = 0.4;
    private static final double[][] SPOTS = {{-1085.5, 718.5}, {-1055.5, 712.5}, {-1067.5, 700.5}, {-1067.5, 730.5},
            {-1079.5, 702.5}, {-1055.5, 718.5}, {-1061.5, 728.5}, {-1083.5, 724.5}};
    private final Map<UUID, Cow> cows = new HashMap<>();

    LawnMoower(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.LAWN_MOOWER; }

    @Override protected boolean freezeIntro() { return false; }

    @Override
    protected void build() {}

    @Override
    protected Location spawn(int i, int n) {
        double[] s = SPOTS[i % SPOTS.length];
        Location l = spot(s[0], FLOOR, s[1], 0f, 0f);
        face(l, -1069.5, 715.5);
        return l;
    }

    @Override
    protected Location viewpoint() {
        return spot(-1069.5, 66, 715.5, 0f, 90f);
    }

    @Override
    protected void ready(Player p, int i) {
        cows.put(p.getUniqueId(), mount(p, Cow.class));
    }

    @Override
    protected String barLabel() {
        return "Mowing Time Left";
    }

    @Override
    protected void tick() {
        for (Player p : live()) {
            Cow c = cows.get(p.getUniqueId());
            if (c == null || !c.isValid()) continue;
            Location to = slide(c.getLocation(), steer(c, p, SPEED, true));
            drive(c, to);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    Block b = w.getBlockAt(to.getBlockX() + dx, FLOOR, to.getBlockZ() + dz);
                    if (b.getType() != Material.TALL_GRASS
                            || Math.hypot(b.getX() + 0.5 - to.getX(), b.getZ() + 0.5 - to.getZ()) > 1.3) continue;
                    b.setType(Material.AIR, false);
                    b.getRelative(0, 1, 0).setType(Material.AIR, false);
                    add(p.getUniqueId(), 1);
                }
            }
            if (rnd.nextInt(30) == 0) sound(c.getLocation(), "entity.cow.ambient", 1f, rnd.nextFloat());
        }
    }
}
