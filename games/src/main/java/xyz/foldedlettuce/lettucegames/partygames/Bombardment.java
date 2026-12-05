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

/** An airship lobs cannonballs at an oval grass island. Get knocked into the sea and you're out. */
class Bombardment extends MiniGame {
    private static final int RX = 12, RZ = 9;
    private static final int SHIP_Y = 18, SHIP_Z = -20;
    private static final int[] GUNS = {-8, -4, 0, 4, 8};
    private static final int SUDDEN = 60 * 20, WAVE = 10 * 20;

    /** A cannonball on its way: a block display flown along an arc, so it's always where you see it. */
    private static final class Ball {
        final BlockDisplay shell;
        final Vector from, to;
        final int flight;
        int age;

        Ball(BlockDisplay shell, Vector from, Vector to, int flight) {
            this.shell = shell;
            this.from = from;
            this.to = to;
            this.flight = flight;
        }
    }

    private final List<Ball> balls = new ArrayList<>();

    Bombardment(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.BOMBARDMENT; }

    @Override
    protected void build() {
        oval(-1, RX, RZ, Material.GRASS_BLOCK);
        oval(-2, RX - 1, RZ - 1, Material.DIRT);
        oval(-3, RX - 3, RZ - 3, Material.DIRT);
        oval(-4, RX - 6, RZ - 5, Material.STONE);
        oval(-5, 3, 2, Material.STONE);
        fill(-48, -15, -48, 48, -15, 48, Material.PRISMARINE);
        fill(-48, -14, -48, 48, -12, 48, Material.WATER);
        ship();
    }

    private void oval(int y, int rx, int rz, Material m) {
        for (int x = -rx; x <= rx; x++)
            for (int z = -rz; z <= rz; z++)
                if (x * x / (double) (rx * rx) + z * z / (double) (rz * rz) <= 1.02) set(x, y, z, m);
    }

    private void ship() {
        // hull: broadside on to the island, narrowing toward the keel and both ends
        for (int layer = 0; layer < 5; layer++) {
            int len = 13 - layer * 2;
            for (int x = -len; x <= len; x++) {
                int half = (int) Math.round((4.2 - layer * 0.8) * Math.sqrt(1 - x * x / (double) ((len + 1) * (len + 1))));
                for (int z = -half; z <= half; z++) {
                    Material m = layer == 0 ? Material.SPRUCE_PLANKS : Math.abs(z) == half && layer == 1 ? Material.STRIPPED_SPRUCE_LOG : Material.DARK_OAK_PLANKS;
                    set(x, SHIP_Y - layer, SHIP_Z + z, m);
                }
                if (half > 0) {
                    set(x, SHIP_Y + 1, SHIP_Z - half, Material.DARK_OAK_FENCE);
                    set(x, SHIP_Y + 1, SHIP_Z + half, Material.DARK_OAK_FENCE);
                }
            }
        }
        // balloon
        for (int x = -15; x <= 15; x++) {
            for (int y = -5; y <= 5; y++) {
                for (int z = -6; z <= 6; z++) {
                    double d = x * x / 225.0 + y * y / 25.0 + z * z / 36.0;
                    if (d > 1 || d < 0.55) continue;
                    set(x, SHIP_Y + 12 + y, SHIP_Z + z, Math.floorMod(x + 2, 8) < 4 ? Material.RED_WOOL : Material.WHITE_WOOL);
                }
            }
        }
        // ropes, tail fin and the guns
        for (int x : new int[]{-9, 9}) fill(x, SHIP_Y + 2, SHIP_Z, x, SHIP_Y + 8, SHIP_Z, Material.SPRUCE_FENCE);
        fill(-18, SHIP_Y + 10, SHIP_Z, -15, SHIP_Y + 16, SHIP_Z, Material.RED_WOOL);
        for (int x : GUNS) fill(x, SHIP_Y - 1, SHIP_Z + 3, x, SHIP_Y - 1, SHIP_Z + 5, Material.BLACK_CONCRETE);
    }

    @Override
    protected Location spawn(int i, int n) {
        return ring(i, n, 5, 0);
    }

    @Override
    protected Location viewpoint() {
        return new Location(w, ox + 0.5, oy + 14, oz + 22.5, 180f, 25f);
    }

    @Override
    protected void tick() {
        boolean sudden = ticks >= SUDDEN;
        if (ticks == SUDDEN) {
            for (Player p : all()) {
                p.sendTitle("", "§c§lSUDDEN DEATH", 0, 30, 10);
                sound(p, "entity.wither.spawn", 0.6f, 1.2f);
            }
        }
        if (sudden && (ticks - SUDDEN) % WAVE == WAVE / 2) {
            for (int i = 0; i < 12; i++) fire(false);
        }
        int every = sudden ? 6 : Math.max(10, 24 - ticks / 100);
        if (ticks % every == 0) fire(rnd.nextInt(3) == 0);
        fly();
        for (Player p : live()) if (p.getLocation().getY() < oy - 6) eliminate(p, "fell into the sea");
    }

    private void fire(boolean aimed) {
        Location from = at(GUNS[rnd.nextInt(GUNS.length)], SHIP_Y - 1, SHIP_Z + 6);
        double a = rnd.nextDouble() * Math.PI * 2, r = Math.sqrt(rnd.nextDouble());
        Vector target = new Vector(ox + 0.5 + Math.cos(a) * r * RX, oy, oz + 0.5 + Math.sin(a) * r * RZ);
        List<Player> live = live();
        if (aimed && !live.isEmpty()) {
            Location l = live.get(rnd.nextInt(live.size())).getLocation();
            target = new Vector(l.getX(), oy, l.getZ());
        }
        BlockDisplay shell = spawn(from, BlockDisplay.class, d -> {
            d.setBlock(Material.COAL_BLOCK.createBlockData());
            d.setTransformation(new Transformation(new Vector3f(-0.7f, -0.7f, -0.7f), new Quaternionf(),
                    new Vector3f(1.4f, 1.4f, 1.4f), new Quaternionf()));
            d.setTeleportDuration(2);
        });
        balls.add(new Ball(shell, from.toVector(), target, ticks >= SUDDEN ? 26 : 34));
        sound(from, "entity.generic.explode", 0.7f, 1.6f);
        particle(Particle.LARGE_SMOKE, from, 8, 0.4);
    }

    private void fly() {
        Iterator<Ball> it = balls.iterator();
        while (it.hasNext()) {
            Ball b = it.next();
            double s = Math.min(1, ++b.age / (double) b.flight);
            Vector at = b.from.clone().add(b.to.clone().subtract(b.from).multiply(s));
            at.setY(at.getY() + 16 * s * (1 - s));
            Location l = at.toLocation(w);
            if (s < 1) {
                b.shell.teleport(l);
                particle(Particle.SMOKE, l, 3, 0.15);
                if (b.age % 3 == 0) particle(Particle.FLAME, l, 1, 0.05);
                continue;
            }
            b.shell.remove();
            it.remove();
            blast(l);
        }
    }

    private void blast(Location l) {
        boolean sudden = ticks >= SUDDEN;
        particle(Particle.EXPLOSION, l.clone().add(0, 0.5, 0), 2, 0.5);
        sound(l, "entity.generic.explode", 1f, 1f);
        double radius = sudden ? 3.5 : 3;
        for (Player p : live()) {
            Vector d = p.getLocation().toVector().subtract(l.toVector());
            double dist = d.length();
            if (dist > radius) continue;
            d.setY(0);
            if (d.lengthSquared() < 0.01) d = new Vector(rnd.nextDouble() - 0.5, 0, rnd.nextDouble() - 0.5);
            double power = (sudden ? 1.9 : 1.4) * (1.2 - dist / radius * 0.6);
            p.setVelocity(d.normalize().multiply(power).setY(0.55));
        }
    }
}
