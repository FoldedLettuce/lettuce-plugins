package xyz.foldedlettuce.lettucegames.baseball;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.util.Vector;

import java.util.List;

/**
 * The shape of a field, worked out from its marked spots. Everything is measured from home plate along two axes:
 * depth (out toward the mound and center field) and lateral (to the right of someone looking at the mound).
 * The foul lines are the two 45 degree lines out from home plate, so a spot is fair when its lateral is no bigger
 * than its depth.
 */
final class Diamond {
    final Vector home, first, second, third, mound;
    /** unit vector from home plate toward the mound, flat */
    final Vector forward;
    /** unit vector to the right of someone at home plate looking at the mound */
    final Vector right;
    private final Vector bench;
    private final Vector center;

    /** Fielders in the order they're handed out, so a small game still covers the important spots. */
    static final List<String> POSITIONS = List.of("Pitcher", "Catcher", "Shortstop", "Center Field", "First Base",
            "Third Base", "Second Base", "Left Field", "Right Field");

    Diamond(Vector home, Vector first, Vector second, Vector third, Vector mound, Vector bench) {
        this.home = home;
        this.first = first;
        this.second = second;
        this.third = third;
        this.mound = mound;
        this.bench = bench;
        Vector f = new Vector(mound.getX() - home.getX(), 0, mound.getZ() - home.getZ());
        this.forward = f.lengthSquared() < 1e-6 ? new Vector(0, 0, -1) : f.normalize();
        // rotating clockwise seen from above: north (0,-1) becomes east (1,0)
        this.right = new Vector(-forward.getZ(), 0, forward.getX());
        this.center = home.clone().add(first).add(second).add(third).multiply(0.25);
    }

    double depth(Vector v) {
        return (v.getX() - home.getX()) * forward.getX() + (v.getZ() - home.getZ()) * forward.getZ();
    }

    double lateral(Vector v) {
        return (v.getX() - home.getX()) * right.getX() + (v.getZ() - home.getZ()) * right.getZ();
    }

    double depth(Location l) {
        return depth(l.toVector());
    }

    double lateral(Location l) {
        return lateral(l.toVector());
    }

    /** Straight line distance from home plate along the ground. */
    double distance(Location l) {
        return Math.hypot(l.getX() - home.getX(), l.getZ() - home.getZ());
    }

    boolean fair(Location l) {
        return depth(l) > 0 && Math.abs(lateral(l)) <= depth(l);
    }

    static float yawToward(double dx, double dz) {
        return (float) Math.toDegrees(Math.atan2(-dx, dz));
    }

    /** A spot measured from home plate, on the field's level. Faces the given way. */
    private Location spot(World w, double depth, double lateral, float yaw) {
        Vector v = home.clone().add(forward.clone().multiply(depth)).add(right.clone().multiply(lateral));
        return new Location(w, v.getX(), home.getY(), v.getZ(), yaw, 0f);
    }

    private Location at(World w, Vector v, float yaw) {
        return new Location(w, v.getX(), home.getY(), v.getZ(), yaw, 0f);
    }

    /** Looking at home plate from here. */
    private float towardHome(Vector v) {
        return yawToward(home.getX() - v.getX(), home.getZ() - v.getZ());
    }

    /** Where the batter stands: beside the plate, looking at the mound. */
    Location batter(World w) {
        return spot(w, -0.2, -1.4, yawToward(forward.getX(), forward.getZ()));
    }

    /** The middle of the strike zone at the plate, for aiming. */
    Location plate(World w, double height) {
        return new Location(w, home.getX(), home.getY() + height, home.getZ());
    }

    Location mound(World w) {
        return at(w, mound, towardHome(mound));
    }

    /** Where the batting team who aren't up wait. */
    Location bench(World w) {
        if (bench != null) return at(w, bench, towardHome(bench));
        return spot(w, -9, 7, yawToward(forward.getX(), forward.getZ()));
    }

    /** The spot for a fielding position by its index in POSITIONS. */
    Location fielder(World w, int position) {
        return switch (position) {
            case 0 -> mound(w);
            case 1 -> spot(w, -3.5, 0, yawToward(forward.getX(), forward.getZ()));
            case 2 -> at(w, second.clone().add(third.clone().subtract(second).multiply(0.3)), towardHome(second));
            case 3 -> spot(w, 105, 0, yawToward(-forward.getX(), -forward.getZ()));
            case 4 -> baseSpot(w, first);
            case 5 -> baseSpot(w, third);
            case 6 -> at(w, second.clone().add(first.clone().subtract(second).multiply(0.3)), towardHome(second));
            case 7 -> spot(w, 85, -50, yawToward(-forward.getX(), -forward.getZ()));
            default -> spot(w, 85, 50, yawToward(-forward.getX(), -forward.getZ()));
        };
    }

    /** Just outside the base, on the side away from the middle of the diamond. */
    private Location baseSpot(World w, Vector base) {
        Vector out = base.clone().subtract(center).setY(0);
        if (out.lengthSquared() > 1e-6) out.normalize();
        return at(w, base.clone().add(out.multiply(2.0)), towardHome(base));
    }

    /** Base 0 is first, 1 second, 2 third. */
    Vector base(int i) {
        return i == 0 ? first : i == 1 ? second : third;
    }
}
