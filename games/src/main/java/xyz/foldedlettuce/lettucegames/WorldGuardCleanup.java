package xyz.foldedlettuce.lettucegames;

import com.google.common.cache.Cache;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.world.WorldUnloadEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredListener;
import org.bukkit.event.HandlerList;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/**
 * WorldGuard's event debounce caches hold blocks and entities, and expired entries can sit there
 * while the server is quiet, which keeps unloaded match worlds in memory. This empties those caches
 * after a world unloads. It reaches into WorldGuard internals, so it warns if they've changed.
 */
public final class WorldGuardCleanup implements Listener {
    private static final String LISTENER = "com.sk89q.worldguard.bukkit.listener.EventAbstractionListener";

    private final LettuceGames plugin;
    private boolean warned = false;

    public WorldGuardCleanup(LettuceGames plugin) {
        this.plugin = plugin;
    }

    /**
     * A falling block saved in a map remembers the world it started in by id. In a game copy (or an old map that got a
     * new id) that world doesn't exist, so its origin has no world and WorldGuard throws on every block it changes.
     * Those are leftovers from whoever edited the map, so they just go.
     */
    private static boolean lostOrigin(org.bukkit.entity.Entity e) {
        if (!(e instanceof org.bukkit.entity.FallingBlock)) return false;
        org.bukkit.Location o = e.getOrigin();
        return o != null && o.getWorld() == null;
    }

    @EventHandler
    public void onEntitiesLoad(org.bukkit.event.world.EntitiesLoadEvent e) {
        for (org.bukkit.entity.Entity en : e.getEntities()) if (lostOrigin(en)) en.remove();
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onLostFall(org.bukkit.event.entity.EntityChangeBlockEvent e) {
        if (!lostOrigin(e.getEntity())) return;
        e.setCancelled(true);
        e.getEntity().remove();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onUnload(WorldUnloadEvent e) {
        // wait a tick so anything cached during the unload itself gets cleared too
        if (plugin.isEnabled()) Bukkit.getScheduler().runTask(plugin, this::clear);
    }

    private void clear() {
        Plugin wg = Bukkit.getPluginManager().getPlugin("WorldGuard");
        if (wg == null || !wg.isEnabled()) return;
        try {
            for (RegisteredListener r : HandlerList.getRegisteredListeners(wg)) {
                Listener l = r.getListener();
                if (!l.getClass().getName().equals(LISTENER)) continue;
                int cleared = 0;
                for (Field f : l.getClass().getDeclaredFields()) {
                    if (Modifier.isStatic(f.getModifiers()) || !f.getName().endsWith("Debounce")) continue;
                    f.setAccessible(true);
                    cleared += invalidate(f.get(l), 2, Collections.newSetFromMap(new IdentityHashMap<>()));
                }
                if (cleared == 0) warn("found no debounce caches");
                return;
            }
            warn("couldn't find its event listener");
        } catch (ReflectiveOperationException | RuntimeException ex) {
            warn(ex.toString());
        }
    }

    /** Empties any Guava cache on this object, looking through wrapper objects up to depth levels. */
    private int invalidate(Object o, int depth, Set<Object> seen) throws ReflectiveOperationException {
        if (o == null || !seen.add(o)) return 0;
        if (o instanceof Cache<?, ?> c) {
            c.invalidateAll();
            return 1;
        }
        if (depth == 0) return 0;
        int n = 0;
        for (Class<?> k = o.getClass(); k != null && k.getName().startsWith("com.sk89q."); k = k.getSuperclass()) {
            for (Field f : k.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive()) continue;
                f.setAccessible(true);
                n += invalidate(f.get(o), depth - 1, seen);
            }
        }
        return n;
    }

    private void warn(String why) {
        if (warned) return;
        warned = true;
        plugin.getLogger().warning("WorldGuard cache cleanup isn't working (" + why
                + "). Unloaded worlds may stay in memory.");
    }
}
