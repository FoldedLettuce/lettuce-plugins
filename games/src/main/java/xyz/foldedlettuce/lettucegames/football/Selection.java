package xyz.foldedlettuce.lettucegames.football;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.BoundingBox;

/** Reads a player's WorldEdit selection by reflection, so the build doesn't depend on WorldEdit. */
final class Selection {
    private Selection() {}

    /** The selected blocks as a box, or null if there's no complete selection in the player's world. */
    static BoundingBox of(Player p) {
        Plugin we = Bukkit.getPluginManager().getPlugin("WorldEdit");
        if (we == null) we = Bukkit.getPluginManager().getPlugin("FastAsyncWorldEdit");
        if (we == null) return null;
        try {
            Object session = we.getClass().getMethod("getSession", Player.class).invoke(we, p);
            Object world = session.getClass().getMethod("getSelectionWorld").invoke(session);
            if (world == null || !p.getWorld().getName().equals(call(world, "getName"))) return null;
            Class<?> worldType = Class.forName("com.sk89q.worldedit.world.World", true, we.getClass().getClassLoader());
            Object region = session.getClass().getMethod("getSelection", worldType).invoke(session, world);
            Object lo = call(region, "getMinimumPoint");
            Object hi = call(region, "getMaximumPoint");
            return new BoundingBox(num(lo, "X"), num(lo, "Y"), num(lo, "Z"),
                    num(hi, "X") + 1, num(hi, "Y") + 1, num(hi, "Z") + 1);
        } catch (ReflectiveOperationException | RuntimeException e) {
            // an incomplete selection throws too
            return null;
        }
    }

    private static Object call(Object o, String method) throws ReflectiveOperationException {
        return o.getClass().getMethod(method).invoke(o);
    }

    private static int num(Object vector, String axis) throws ReflectiveOperationException {
        try {
            return (Integer) call(vector, axis.toLowerCase(java.util.Locale.ROOT));
        } catch (NoSuchMethodException older) {
            return (Integer) call(vector, "getBlock" + axis);
        }
    }
}
