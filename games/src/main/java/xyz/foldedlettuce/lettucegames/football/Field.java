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
        this.blocksPerYard = along.length() / 80.0;
        this.axis = along.normalize();
        this.side = new Vector(-axis.getZ(), 0, axis.getX());
        this.halfWidth = (Math.abs(side.getX()) * play.getWidthX() + Math.abs(side.getZ()) * play.getWidthZ()) / 2;
        this.ground = fifty.getY();
    }

    double yard(Location l) {
        return 50 + l.toVector().subtract(mid).setY(0).dot(axis) / blocksPerYard;
    }

    /** A spot on the field. across runs -1 (one sideline) to 1 (the other). dir is the way the player should face. */
    Location at(World w, double yard, double across, int dir) {
        Vector v = mid.clone().add(axis.clone().multiply((yard - 50) * blocksPerYard))
                .add(side.clone().multiply(across * halfWidth * 0.7));
        Location l = new Location(w, v.getX(), ground, v.getZ());
        l.setDirection(axis.clone().multiply(dir));
        return l;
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
