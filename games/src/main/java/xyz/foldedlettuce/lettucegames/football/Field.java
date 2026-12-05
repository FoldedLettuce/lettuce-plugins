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

    Field(BoundingBox play, BoundingBox endzone1, BoundingBox endzone2, BoundingBox goal1, BoundingBox goal2,
          Vector ten1, Vector fifty, Vector ten2) {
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
