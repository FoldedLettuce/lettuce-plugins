package xyz.foldedlettuce.lettucegames.baseball;

import org.bukkit.FluidCollisionMode;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * The baseball. A snowball drawn with an item display, moved by our own physics so it can curve, bounce, roll along the
 * ground and bounce off walls, none of which a real snowball does. Positions are in blocks, velocity in blocks per tick.
 */
final class Ball {
    /** The ball touched a block. {@code normal} points out of the block's face. */
    record Contact(Vector normal) {
        boolean floor() {
            return normal.getY() > 0.7;
        }
    }

    /** Rolling slows by this much a tick, and it's stopped below this speed. */
    private static final double ROLL_DRAG = 0.975, ROLL_STOP = 0.02;
    /** How far off a surface it comes to rest, so it doesn't sink into it. */
    private static final double SKIN = 0.12;

    final World world;
    final Vector pos;
    final Vector prev;
    final Vector vel = new Vector();
    boolean rolling, stopped;
    private final ItemDisplay display;

    Ball(World world, Vector at) {
        this.world = world;
        this.pos = at.clone();
        this.prev = at.clone();
        this.display = world.spawn(pos.toLocation(world), ItemDisplay.class, e -> {
            e.setItemStack(new ItemStack(Material.SNOWBALL));
            e.setBillboard(Display.Billboard.CENTER);
            e.setTeleportDuration(1);
            e.setPersistent(false);
            e.setViewRange(3f);
            e.setBrightness(new Display.Brightness(15, 15));
            e.setTransformation(new Transformation(new Vector3f(0f, 0f, 0f), new Quaternionf(), new Vector3f(0.55f, 0.55f, 0.55f),
                    new Quaternionf()));
        });
    }

    double speed() {
        return vel.length();
    }

    /**
     * One tick. Drag and the acceleration go in first, then it moves. A pitch passes a drag of 1 and its own pull, a hit
     * ball gets gravity and a little air drag. Returns what it bounced off, if anything.
     */
    Contact step(Vector accel, double drag) {
        prev.copy(pos);
        Contact c;
        if (rolling) {
            c = roll();
        } else {
            vel.multiply(drag).add(accel);
            c = move();
        }
        display.teleport(pos.toLocation(world));
        return c;
    }

    private Contact move() {
        double len = vel.length();
        if (len < 1e-9) return null;
        RayTraceResult r = world.rayTraceBlocks(pos.toLocation(world), vel.clone().normalize(), len + SKIN,
                FluidCollisionMode.NEVER, true);
        if (r == null || r.getHitBlockFace() == null) {
            pos.add(vel);
            return null;
        }
        Vector n = r.getHitBlockFace().getDirection();
        pos.copy(r.getHitPosition()).add(n.clone().multiply(SKIN));
        bounce(n);
        return new Contact(n);
    }

    /** Reflects off a surface, losing speed. A ball that barely bounces starts rolling. */
    private void bounce(Vector n) {
        double vn = vel.dot(n);
        if (vn >= 0) return;
        Vector normalPart = n.clone().multiply(vn);
        Vector along = vel.clone().subtract(normalPart);
        boolean floor = n.getY() > 0.7;
        along.multiply(floor ? 0.9 : 0.8);
        vel.copy(along).subtract(normalPart.multiply(floor ? 0.45 : 0.55));
        if (floor && Math.abs(vel.getY()) < 0.10) {
            vel.setY(0);
            rolling = true;
        }
    }

    private Contact roll() {
        vel.setY(0);
        vel.multiply(ROLL_DRAG);
        if (vel.lengthSquared() < ROLL_STOP * ROLL_STOP) {
            vel.setX(0);
            vel.setZ(0);
            stopped = true;
            return null;
        }
        Contact c = null;
        double len = vel.length();
        RayTraceResult r = world.rayTraceBlocks(pos.toLocation(world), vel.clone().normalize(), len + SKIN,
                FluidCollisionMode.NEVER, true);
        if (r != null && r.getHitBlockFace() != null) {
            Vector n = r.getHitBlockFace().getDirection();
            pos.copy(r.getHitPosition()).add(n.clone().multiply(SKIN));
            bounce(n);
            c = new Contact(n);
        } else {
            pos.add(vel);
        }
        // stay on the ground, or start falling if it runs out
        RayTraceResult g = world.rayTraceBlocks(pos.clone().add(new Vector(0, 0.6, 0)).toLocation(world), new Vector(0, -1, 0), 1.5,
                FluidCollisionMode.NEVER, true);
        if (g == null) rolling = false;
        else pos.setY(g.getHitPosition().getY() + SKIN);
        return c;
    }

    void remove() {
        display.remove();
    }
}
