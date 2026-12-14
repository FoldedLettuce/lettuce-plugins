package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;

/**
 * Everyone stands on a two wide sandstone beam over lava, jump boost IV from the start. Walls of smoke (a row of
 * crit particles at knee height) sweep across the beam from the east, a new one every 2.5 seconds. Be in the air
 * when one reaches you or your legs melt. Last one standing wins. Uses the saved map fire_leapers.lgmap, cut from
 * the replay at its own coordinates.
 */
class FireLeapers extends MiniGame {
    /** the beam: two blocks wide (x -387 and -386), z 2144 to 2168, players stand at y 89 */
    private static final double BEAM_X = -386.0, BEAM_Y = 89.0, Z_MIN = 2146.5, Z_MAX = 2166.5;
    /** the smoke is a row along z, from 2144 to 2169 */
    private static final double SMOKE_Z1 = 2144.0, SMOKE_Z2 = 2169.0;
    /** a wall starts at x -372.15, moves 0.15 a tick (3 blocks a second) and a new one starts every 50 ticks */
    private static final double START_X = -372.15, STEP = 0.15, END_X = -401.0;
    private static final int GAP = 50;
    /** feet below this are in the smoke */
    private static final double SMOKE_TOP = BEAM_Y + 0.5;
    private static final PotionEffect JUMP = new PotionEffect(PotionEffectType.JUMP_BOOST,
            PotionEffect.INFINITE_DURATION, 3, true, true, true);
    /** x of every wall still on its way */
    private final List<double[]> walls = new ArrayList<>();

    FireLeapers(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.FIRE_LEAPERS; }

    /** the arena is the saved map */
    @Override protected void build() {}

    @Override
    protected Location spawn(int i, int n) {
        // spread along the beam, 3 apart when there's room
        double step = n <= 1 ? 0 : Math.min(3.0, (Z_MAX - Z_MIN) / (n - 1));
        double z = (Z_MIN + Z_MAX) / 2 + (i - (n - 1) / 2.0) * step;
        return spot(BEAM_X, BEAM_Y, z, -90f, 0f);
    }

    @Override
    protected Location viewpoint() {
        return spot(-368.5, 96, 2156.5, 90f, 30f);
    }

    /** the round has no clock on screen, only a hidden limit */
    @Override
    protected String barTitle(UUID id, int left) {
        return "";
    }

    @Override
    protected void begin(Player p) {
        p.addPotionEffect(JUMP);
    }

    @Override
    protected void release(Player p) {
        p.removePotionEffect(PotionEffectType.JUMP_BOOST);
    }

    @Override
    protected void tick() {
        // the first wall comes out as the round starts
        if ((ticks - 1) % GAP == 0) walls.add(new double[]{START_X});
        Iterator<double[]> it = walls.iterator();
        while (it.hasNext()) {
            double[] wall = it.next();
            double before = wall[0];
            wall[0] -= STEP;
            if (wall[0] < END_X) {
                it.remove();
                continue;
            }
            if (ticks % 2 == 0) {
                for (double z = SMOKE_Z1; z <= SMOKE_Z2; z += 0.4)
                    w.spawnParticle(Particle.CRIT, wall[0], BEAM_Y, z, 4, 0.15, 0, 0.1, 0);
            }
            // anyone on the ground inside the span the wall just covered
            double hi = before + 0.3, lo = wall[0] - 0.3;
            for (Player p : live()) {
                Location l = p.getLocation();
                if (l.getX() >= lo && l.getX() <= hi && l.getZ() >= SMOKE_Z1 && l.getZ() <= SMOKE_Z2 && l.getY() < SMOKE_TOP)
                    eliminateWith(p, "§c" + p.getName() + "'s legs melted");
            }
        }
        for (Player p : live()) if (p.getLocation().getY() < BEAM_Y - 4) eliminateWith(p, "§c" + p.getName() + " fell in the lava");
    }
}
