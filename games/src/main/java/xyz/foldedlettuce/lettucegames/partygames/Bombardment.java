package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Player;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;

/**
 * A ship fires on a platform out at sea. Everyone has half a heart: one blast or a swim and you're out. The firing
 * speeds up through difficulty 6, and sudden death starts at a minute.
 */
class Bombardment extends MiniGame {
    private static final double MID_X = -392.5, MID_Z = 726.5, GUN_X = -352.5, GUN_Y = 52.5;
    private static final double[] GUNS_Z = {717.5, 723.5, 729.5, 735.5};
    private static final int SEA = 13;
    /** blocks a tick, in a straight line from gun to deck */
    private static final double SPEED = 1.0;
    private static final double BLAST = 2.6;
    private static final int SUDDEN = 60;
    /** the second each difficulty from 1 starts at */
    private static final int[] LEVELS = {8, 14, 18, 30, 32, 42};

    /** A cannonball on its way: a block display flown along its line, so it's always where you see it. */
    private static final class Ball {
        final BlockDisplay shell;
        final Vector from, to;
        final int flight;
        int age;

        Ball(BlockDisplay shell, Vector from, Vector to) {
            this.shell = shell;
            this.from = from;
            this.to = to;
            this.flight = Math.max(1, (int) Math.round(from.distance(to) / SPEED));
        }
    }

    private final List<Ball> balls = new ArrayList<>();
    private int difficulty;

    Bombardment(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.BOMBARDMENT; }

    @Override protected boolean freezeIntro() { return false; }

    @Override
    protected void build() {}

    @Override
    protected Location spawn(int i, int n) {
        double a = 2 * Math.PI * i / Math.max(1, n);
        double x = MID_X + Math.cos(a) * 5, z = MID_Z + Math.sin(a) * 9;
        return spot(x, ground(x, 24, z), z, -90f, 0f);
    }

    @Override
    protected Location viewpoint() {
        return spot(-420, 40, MID_Z, -90f, 30f);
    }

    @Override
    protected void begin(Player p) {
        p.setHealth(1.0);
    }

    @Override
    protected void release(Player p) {
        p.setHealth(20.0);
    }

    @Override
    protected String barLabel() {
        return ticks < SUDDEN * 20 ? "Sudden Death In" : "Sudden Death";
    }

    @Override
    protected int barValue(int left) {
        return ticks < SUDDEN * 20 ? SUDDEN - ticks / 20 : -1;
    }

    @Override
    protected List<String> sidebarLines(UUID id) {
        int s = ticks / 20;
        return List.of("§fElapsed Time: §a" + (s / 600) + (s / 60 % 10) + ":" + (s % 60 / 10) + (s % 10),
                "§fPlayers Left: §a" + live().size(), "§fDifficulty: §a" + difficulty);
    }

    @Override
    protected void tick() {
        if (ticks % 20 == 0) second(ticks / 20);
        fly();
        for (Player p : live()) {
            if (p.getLocation().getY() < SEA) {
                out(p, "§e fell off the platform and drowned in the water!");
            }
        }
    }

    private void second(int s) {
        // hold everyone at half a heart, regeneration would undo it
        for (Player p : live()) p.setHealth(1.0);
        if (difficulty < LEVELS.length && s >= LEVELS[difficulty]) {
            difficulty++;
            game.say("§eThe ship fleet begins to fire faster...");
        }
        if (s == SUDDEN) {
            for (Player p : all()) {
                p.sendTitle("", "§c§lSUDDEN DEATH", 0, 30, 10);
                sound(p, "entity.wither.spawn", 0.6f, 1.2f);
            }
        }
        // single shots, then every other second, then three and four a second
        int shots;
        if (s >= SUDDEN) shots = 7;
        else if (s >= 43) shots = 4;
        else if (s >= 33) shots = 3;
        else if (s >= 20) shots = s % 2 == 0 ? 1 : 0;
        else shots = s == 0 || s == 8 || s == 14 ? 1 : 0;
        for (int i = 0; i < shots; i++) fire();
    }

    private void fire() {
        Vector from = new Vector(GUN_X, GUN_Y, GUNS_Z[rnd.nextInt(GUNS_Z.length)]);
        double x = MID_X - 8 + rnd.nextDouble() * 16, z = MID_Z - 14 + rnd.nextDouble() * 28;
        // some go straight for somebody
        List<Player> live = live();
        if (!live.isEmpty() && rnd.nextInt(4) == 0) {
            Location l = live.get(rnd.nextInt(live.size())).getLocation();
            x = l.getX();
            z = l.getZ();
        }
        Vector to = new Vector(x, ground(x, 24, z), z);
        Location start = from.toLocation(w);
        BlockDisplay shell = spawn(start, BlockDisplay.class, d -> {
            d.setBlock(Material.COAL_BLOCK.createBlockData());
            d.setTransformation(new Transformation(new Vector3f(-0.5f, -0.5f, -0.5f), new Quaternionf(),
                    new Vector3f(1f, 1f, 1f), new Quaternionf()));
            d.setTeleportDuration(2);
        });
        balls.add(new Ball(shell, from, to));
        sound(start, "entity.generic.explode", 2f, 0.3f + rnd.nextFloat() * 0.7f);
        particle(Particle.LARGE_SMOKE, start, 8, 0.4);
    }

    private void fly() {
        Iterator<Ball> it = balls.iterator();
        while (it.hasNext()) {
            Ball b = it.next();
            double s = Math.min(1, ++b.age / (double) b.flight);
            Location l = b.from.clone().add(b.to.clone().subtract(b.from).multiply(s)).toLocation(w);
            if (s < 1) {
                b.shell.teleport(l);
                particle(Particle.SMOKE, l, 3, 0.15);
                continue;
            }
            b.shell.remove();
            it.remove();
            blast(l);
        }
    }

    private void blast(Location l) {
        particle(Particle.EXPLOSION, l.clone().add(0, 0.5, 0), 2, 0.5);
        sound(l, "entity.generic.explode", 4f, 0.6f + rnd.nextFloat() * 0.2f);
        for (Player p : live()) {
            if (p.getLocation().distance(l) <= BLAST) {
                out(p, "§e died an honorable death! Haha, nah, they just blew up. BOOM!");
            }
        }
    }

    private void out(Player p, String how) {
        p.setHealth(20.0);
        eliminateWith(p, game.name(p.getUniqueId()) + how);
    }
}
