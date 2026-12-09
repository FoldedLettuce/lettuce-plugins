package xyz.foldedlettuce.lettucegames.football;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

/**
 * The field's geometry. "Yard" runs 0 (goal line on side 1) to 100 (goal line on side 2), measured along the line
 * from the side 1 ten, through the 50, to the side 2 ten.
 */
class Field {
    /** about 10 degrees off the grid */
    private static final double SQUARE_SLOPE = 0.18;

    final BoundingBox play, endzone1, endzone2, goal1, goal2;
    private final Vector mid, axis, side;
    private final double blocksPerYard, halfWidth;
    private final double ground;
    /** the hash marks as distances across the field from the 50's line, and whether the map marked them */
    private final double hashLow, hashHigh;
    private final boolean hashesMarked;

    /** Without a marked hash area the ball is spotted in the middle of this much of the field's width. */
    static final double DEFAULT_HASH_WIDTH = 0.25;

    Field(BoundingBox play, BoundingBox endzone1, BoundingBox endzone2, BoundingBox goal1, BoundingBox goal2,
          Vector ten1, Vector fifty, Vector ten2, BoundingBox hashes) {
        this.play = play;
        this.endzone1 = endzone1;
        this.endzone2 = endzone2;
        this.goal1 = goal1;
        this.goal2 = goal2;
        this.mid = fifty.clone();
        Vector along = ten2.clone().subtract(ten1).setY(0);
        // The yard marks are set by standing on them, so they're rarely perfectly in line. A slight angle makes the
        // painted lines jump a block partway across, so square it to the grid unless the field really is diagonal.
        double x = Math.abs(along.getX()), z = Math.abs(along.getZ());
        if (Math.min(x, z) < Math.max(x, z) * SQUARE_SLOPE) {
            if (x > z) along.setZ(0);
            else along.setX(0);
        }
        this.blocksPerYard = along.length() / 80.0;
        this.axis = along.normalize();
        this.side = new Vector(-axis.getZ(), 0, axis.getX());
        this.halfWidth = (Math.abs(side.getX()) * play.getWidthX() + Math.abs(side.getZ()) * play.getWidthZ()) / 2;
        this.ground = fifty.getY();
        if (hashes != null) {
            double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE;
            for (double cornerX : new double[]{hashes.getMinX(), hashes.getMaxX()}) {
                for (double cornerZ : new double[]{hashes.getMinZ(), hashes.getMaxZ()}) {
                    double across = (cornerX - mid.getX()) * this.side.getX() + (cornerZ - mid.getZ()) * this.side.getZ();
                    lo = Math.min(lo, across);
                    hi = Math.max(hi, across);
                }
            }
            hashLow = lo;
            hashHigh = hi;
            hashesMarked = true;
        } else {
            double center = (play.getCenterX() - mid.getX()) * side.getX() + (play.getCenterZ() - mid.getZ()) * side.getZ();
            hashLow = center - halfWidth * DEFAULT_HASH_WIDTH;
            hashHigh = center + halfWidth * DEFAULT_HASH_WIDTH;
            hashesMarked = false;
        }
    }

    /** A point over the middle of the field (the 50, halfway across) this many blocks above the turf. */
    Location overMidfield(World w, double height) {
        double across = (play.getCenterX() - mid.getX()) * side.getX() + (play.getCenterZ() - mid.getZ()) * side.getZ();
        Vector v = mid.clone().add(side.clone().multiply(across));
        return new Location(w, v.getX(), ground + height, v.getZ());
    }

    // ------------------------------------------------------------------ hash marks

    /** Whether the map has its hash marks set, otherwise the middle of the field stands in for them. */
    boolean hashesMarked() {
        return hashesMarked;
    }

    private double across(Location l) {
        return (l.getX() - mid.getX()) * side.getX() + (l.getZ() - mid.getZ()) * side.getZ();
    }

    /** Standing between the hash marks, side to side. Depth along the field doesn't matter. */
    boolean inHashes(Location l) {
        return across(l) >= hashLow && across(l) <= hashHigh;
    }

    /** The nearest spot between the hash marks, a little inside so they aren't pushed against the edge. */
    Location intoHashes(Location l) {
        double margin = Math.min(0.3, (hashHigh - hashLow) / 4);
        double want = Math.max(hashLow + margin, Math.min(hashHigh - margin, across(l)));
        return shifted(l, want);
    }

    /** The same spot on the field moved sideways to the middle of the hash marks. */
    Location hashCenter(Location l) {
        return shifted(l, (hashLow + hashHigh) / 2);
    }

    private Location shifted(Location l, double toAcross) {
        Vector v = l.toVector().add(side.clone().multiply(toAcross - across(l)));
        return new Location(l.getWorld(), v.getX(), l.getY(), v.getZ(), l.getYaw(), l.getPitch());
    }

    /** Unit vector from side 1 toward side 2. */
    Vector axis() {
        return axis.clone();
    }

    /** Unit vector across the field, toward across = +1. */
    Vector side() {
        return side.clone();
    }

    /** Half the field's width in blocks. */
    double halfWidth() {
        return halfWidth;
    }

    /** The middle of the 50 on the turf. */
    Location mid(World w) {
        return new Location(w, mid.getX(), ground, mid.getZ());
    }

    double blocksPerYard() {
        return blocksPerYard;
    }

    /** Height of the turf. */
    double ground() {
        return ground;
    }

    double yard(Location l) {
        return 50 + l.toVector().subtract(mid).setY(0).dot(axis) / blocksPerYard;
    }

    /** How many yards a distance in blocks is. */
    double yards(double blocks) {
        return blocks / blocksPerYard;
    }

    /** The same spot moved along the field to another yard. */
    Location withYard(Location l, double yard) {
        Vector v = l.toVector().add(axis.clone().multiply((yard - yard(l)) * blocksPerYard));
        return new Location(l.getWorld(), v.getX(), v.getY(), v.getZ(), l.getYaw(), l.getPitch());
    }

    /** A spot on the field. across runs -1 (one sideline) to 1 (the other). dir is the way the player should face. */
    Location at(World w, double yard, double across, int dir) {
        Vector v = mid.clone().add(axis.clone().multiply((yard - 50) * blocksPerYard))
                .add(side.clone().multiply(across * halfWidth * 0.7));
        Location l = new Location(w, v.getX(), ground, v.getZ());
        l.setDirection(axis.clone().multiply(dir));
        return l;
    }

    /** Spots one block wide from sideline to sideline at this yard, on the turf. */
    java.util.List<Location> line(World w, double yard) {
        Vector at = mid.clone().add(axis.clone().multiply((yard - 50) * blocksPerYard));
        // centered on the selected field, wherever across it the 50 was marked from
        at.add(side.clone().multiply(play.getCenter().subtract(at).dot(side)));
        java.util.List<Location> out = new java.util.ArrayList<>();
        for (double t = -halfWidth + 0.25; t < halfWidth; t += 0.5) {
            Vector v = at.clone().add(side.clone().multiply(t));
            Location l = new Location(w, v.getX(), ground - 0.05, v.getZ());
            if (flat(play, l)) out.add(l);
        }
        return out;
    }

    private static boolean flat(BoundingBox b, Location l) {
        return l.getX() >= b.getMinX() && l.getX() <= b.getMaxX() && l.getZ() >= b.getMinZ() && l.getZ() <= b.getMaxZ();
    }

    boolean inBounds(Location l) {
        return flat(play, l) || flat(endzone1, l) || flat(endzone2, l);
    }

    boolean inEndzone(int number, Location l) {
        return flat(number == 1 ? endzone1 : endzone2, l);
    }
}
