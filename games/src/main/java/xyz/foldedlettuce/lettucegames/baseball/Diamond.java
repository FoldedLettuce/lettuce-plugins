package xyz.foldedlettuce.lettucegames.baseball;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.util.Vector;

import java.util.List;
import java.util.Map;

/**
 * The shape of a field, worked out from its marked spots. Everything is measured from home plate along two axes:
 * depth (out toward the mound and center field) and lateral (to the right of someone looking at the mound).
 * The foul lines run from home plate through first and third base, the outfield wall is either an arc around home
 * plate or a line of points along the fence, and each fielding position can have its own spawn.
 */
final class Diamond {
    /** Where a fielder stands. The order of PRIORITY is who gets handed out first in a small game. */
    enum Pos {
        PITCHER("Pitcher", "pitcher", false),
        CATCHER("Catcher", "catcher", false),
        FIRST("First Base", "first-base", false),
        SECOND("Second Base", "second-base", false),
        SHORT("Shortstop", "shortstop", false),
        THIRD("Third Base", "third-base", false),
        LEFT("Left Field", "left-field", true),
        CENTER("Center Field", "center-field", true),
        RIGHT("Right Field", "right-field", true);

        final String display;
        final String key;
        final boolean outfield;

        Pos(String display, String key, boolean outfield) {
            this.display = display;
            this.key = key;
            this.outfield = outfield;
        }

        /** After the pitcher: with two on a team that's a pitcher and an outfielder, then the infield fills in. */
        static final List<Pos> PRIORITY = List.of(CENTER, SHORT, CATCHER, FIRST, THIRD, SECOND, LEFT, RIGHT);
    }

    final Vector home, first, second, third, mound;
    /** unit vector from home plate toward the mound, flat */
    final Vector forward;
    /** unit vector to the right of someone at home plate looking at the mound */
    final Vector right;
    /** strike zone: width, and low and high in blocks above home plate */
    final double zoneWidth, zoneLow, zoneHigh;
    /** how high a ball has to be to clear the outfield wall */
    final double wallHeight;
    /** home plate to first base, the size of the field */
    final double baseDist;

    private final Map<String, Vector> spawns;
    private final List<Vector> wall;
    private final double wallRadius;
    private final double slopeRight, slopeLeft;
    private final Vector center;

    Diamond(Vector home, Vector first, Vector second, Vector third, Vector mound, Map<String, Vector> spawns,
            List<Vector> wall, double wallRadius, double wallHeight, double zoneWidth, double zoneLow, double zoneHigh) {
        this.home = home;
        this.first = first;
        this.second = second;
        this.third = third;
        this.mound = mound;
        this.spawns = spawns;
        this.wall = wall;
        this.wallRadius = wallRadius;
        this.wallHeight = wallHeight;
        this.zoneWidth = zoneWidth;
        this.zoneLow = zoneLow;
        this.zoneHigh = zoneHigh;
        Vector f = new Vector(mound.getX() - home.getX(), 0, mound.getZ() - home.getZ());
        this.forward = f.lengthSquared() < 1e-6 ? new Vector(0, 0, -1) : f.normalize();
        // rotating clockwise seen from above: north (0,-1) becomes east (1,0)
        this.right = new Vector(-forward.getZ(), 0, forward.getX());
        this.center = home.clone().add(first).add(second).add(third).multiply(0.25);
        this.baseDist = Math.hypot(first.getX() - home.getX(), first.getZ() - home.getZ());
        double s1 = slope(first), s3 = slope(third);
        this.slopeRight = Math.max(s1, s3);
        this.slopeLeft = Math.min(s1, s3);
    }

    /** Lateral per depth of the line from home plate through a base. */
    private double slope(Vector base) {
        double dep = depth(base);
        return dep < 0.1 ? 1.0 : lateral(base) / dep;
    }

    // ------------------------------------------------------------------ measuring

    double depth(Vector v) {
        return (v.getX() - home.getX()) * forward.getX() + (v.getZ() - home.getZ()) * forward.getZ();
    }

    double lateral(Vector v) {
        return (v.getX() - home.getX()) * right.getX() + (v.getZ() - home.getZ()) * right.getZ();
    }

    /** Straight line distance from home plate along the ground. */
    double distance(Vector v) {
        return Math.hypot(v.getX() - home.getX(), v.getZ() - home.getZ());
    }

    /** Between the foul lines and in front of home plate. The lines go through first and third base. */
    boolean fair(Vector v) {
        double dep = depth(v);
        if (dep <= 0) return false;
        double lat = lateral(v);
        return lat <= slopeRight * dep && lat >= slopeLeft * dep;
    }

    static float yawToward(double dx, double dz) {
        return (float) Math.toDegrees(Math.atan2(-dx, dz));
    }

    /** Base 0 and 4 are home plate, 1 first, 2 second, 3 third: where a runner who has touched that many has to go. */
    Vector baseVec(int i) {
        return switch (i) {
            case 1 -> first;
            case 2 -> second;
            case 3 -> third;
            default -> home;
        };
    }

    /** Flat unit vector to the pitcher's right when they look at the plate. */
    Vector pitchRight() {
        return new Vector(forward.getZ(), 0, -forward.getX());
    }

    // ------------------------------------------------------------------ the wall

    /**
     * Where the outfield wall is along the line from home plate toward (dx, dz): the distance and the outward flat
     * normal. A fence made of points wins when it covers that direction, otherwise it's an arc.
     */
    double[] wallAt(double dx, double dz) {
        double len = Math.hypot(dx, dz);
        if (len < 1e-6) return new double[]{wallRadius, forward.getX(), forward.getZ()};
        double ux = dx / len, uz = dz / len;
        double best = Double.MAX_VALUE, nx = ux, nz = uz;
        for (int i = 0; i + 1 < wall.size(); i++) {
            Vector a = wall.get(i), b = wall.get(i + 1);
            double ex = b.getX() - a.getX(), ez = b.getZ() - a.getZ();
            double det = ux * ez - uz * ex;
            if (Math.abs(det) < 1e-9) continue;
            double wx = a.getX() - home.getX(), wz = a.getZ() - home.getZ();
            double t = (wx * ez - wz * ex) / det;
            double s = (wx * uz - wz * ux) / det;
            if (t < 0 || s < 0 || s > 1 || t >= best) continue;
            best = t;
            double el = Math.hypot(ex, ez);
            nx = -ez / el;
            nz = ex / el;
            // point it away from home plate
            if (nx * ux + nz * uz < 0) {
                nx = -nx;
                nz = -nz;
            }
        }
        if (best == Double.MAX_VALUE) return new double[]{wallRadius, ux, uz};
        return new double[]{best, nx, nz};
    }

    // ------------------------------------------------------------------ places to stand

    private Location at(World w, Vector v, float yaw) {
        return new Location(w, v.getX(), v.getY(), v.getZ(), yaw, 0f);
    }

    /** A spot measured from home plate, on the field's level. Faces the given way. */
    private Location spot(World w, double depth, double lateral, float yaw) {
        Vector v = home.clone().add(forward.clone().multiply(depth)).add(right.clone().multiply(lateral));
        return new Location(w, v.getX(), home.getY(), v.getZ(), yaw, 0f);
    }

    /** Looking at home plate from here. */
    float towardHome(Vector v) {
        return yawToward(home.getX() - v.getX(), home.getZ() - v.getZ());
    }

    private float facing() {
        return yawToward(forward.getX(), forward.getZ());
    }

    /** Where the batter stands: beside the plate, looking at the mound. */
    Location batter(World w) {
        Vector o = spawns.get("batter");
        if (o != null) return at(w, o, facing());
        return spot(w, -0.2, -1.4, facing());
    }

    /** The middle of the strike zone at the plate, for aiming. */
    Location plate(World w, double height) {
        return new Location(w, home.getX(), home.getY() + height, home.getZ());
    }

    Location mound(World w) {
        return at(w, mound, towardHome(mound));
    }

    /** Where everyone who isn't batting, running or fielding waits. */
    Location bench(World w) {
        Vector o = spawns.get("bench");
        if (o != null) return at(w, o, towardHome(o));
        return spot(w, -9, 7, facing());
    }

    /** The spot for a fielding position: its own spawn if the field has one, otherwise a sensible place. */
    Location spawn(World w, Pos p) {
        Vector o = spawns.get(p.key);
        if (o != null) return at(w, o, towardHome(o));
        float outYaw = yawToward(-forward.getX(), -forward.getZ());
        return switch (p) {
            case PITCHER -> mound(w);
            case CATCHER -> spot(w, -3.5, 0, facing());
            case SHORT -> at2(w, second, third, 0.3);
            case SECOND -> at2(w, second, first, 0.3);
            case FIRST -> baseSpot(w, first);
            case THIRD -> baseSpot(w, third);
            case CENTER -> spot(w, wallRadius * 0.6, 0, outYaw);
            case LEFT -> spot(w, wallRadius * 0.52, -wallRadius * 0.32, outYaw);
            case RIGHT -> spot(w, wallRadius * 0.52, wallRadius * 0.32, outYaw);
        };
    }

    /** A point part of the way from one base to the next, looking at home plate. */
    private Location at2(World w, Vector from, Vector to, double part) {
        Vector v = from.clone().add(to.clone().subtract(from).multiply(part));
        return new Location(w, v.getX(), home.getY(), v.getZ(), towardHome(from), 0f);
    }

    /** Just outside the base, on the side away from the middle of the diamond. */
    private Location baseSpot(World w, Vector base) {
        Vector out = base.clone().subtract(center).setY(0);
        if (out.lengthSquared() > 1e-6) out.normalize();
        Vector v = base.clone().add(out.multiply(2.0));
        return new Location(w, v.getX(), home.getY(), v.getZ(), towardHome(base), 0f);
    }
}
