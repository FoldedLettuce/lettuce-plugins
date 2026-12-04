package xyz.foldedlettuce.lettucegames;

import io.papermc.paper.entity.TeleportFlag;
import io.papermc.paper.event.entity.EntityPushedByEntityAttackEvent;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.ComplexEntityPart;
import org.bukkit.entity.EnderDragon;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDismountEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * BedWars style victory dance: each winner rides their own ender dragon, steers it by looking,
 * and it chews through the map. Game worlds are thrown away afterwards, so the damage doesn't matter.
 */
public class VictoryDragon implements Listener {

    private static final class Ride {
        EnderDragon dragon;
        Location pos;
        BukkitTask task;
    }

    private final LettuceGames plugin;
    private final Map<UUID, Ride> rides = new HashMap<>();

    public VictoryDragon(LettuceGames plugin) {
        this.plugin = plugin;
    }

    public boolean enabled() {
        return plugin.getConfig().getBoolean("victory-dragon.enabled", true);
    }

    public int seconds() {
        return Math.max(5, plugin.getConfig().getInt("victory-dragon.seconds", 15));
    }

    /** Puts the player on a dragon. False if the server wouldn't allow it. */
    public boolean start(Player p) {
        if (!enabled() || p.isDead()) return false;
        stop(p);
        if (p.isInsideVehicle()) p.leaveVehicle();
        p.setGameMode(GameMode.ADVENTURE);
        p.setAllowFlight(true);
        Location at = p.getLocation().add(0, 3, 0);
        at.setYaw(at.getYaw() + 180f); // the dragon model faces backwards
        at.setPitch(0);
        EnderDragon dragon = p.getWorld().spawn(at, EnderDragon.class, d -> {
            // AI has to stay on: without it the client never updates the dragon model's heading.
            // fly() overrides wherever the AI tries to take it.
            d.setAI(true);
            d.setInvulnerable(true);
            d.setPersistent(false);
            d.setPhase(EnderDragon.Phase.HOVER);
        });
        if (!dragon.isValid() || !dragon.addPassenger(p)) {
            dragon.remove();
            return false;
        }
        if (dragon.getBossBar() != null) dragon.getBossBar().setVisible(false);
        p.setInvulnerable(true);
        Ride r = new Ride();
        r.dragon = dragon;
        r.pos = at.clone();
        rides.put(p.getUniqueId(), r);
        r.task = Bukkit.getScheduler().runTaskTimer(plugin, () -> fly(p, r), 1L, 1L);
        return true;
    }

    private void fly(Player p, Ride r) {
        if (!p.isOnline() || !r.dragon.isValid() || !r.dragon.getPassengers().contains(p)) {
            stop(p);
            return;
        }
        double speed = Math.max(0.1, Math.min(2.0, plugin.getConfig().getDouble("victory-dragon.speed", 0.7)));
        Vector dir = p.getLocation().getDirection();
        Location next = r.pos.clone().add(dir.multiply(speed));
        World w = next.getWorld();
        next.setY(Math.max(w.getMinHeight() + 5, Math.min(w.getMaxHeight() + 40, next.getY())));
        next.setYaw(p.getLocation().getYaw() + 180f);
        next.setPitch(0);
        r.pos = next;
        r.dragon.setVelocity(new Vector());
        r.dragon.teleport(next, TeleportFlag.EntityState.RETAIN_PASSENGERS);
        if (plugin.getConfig().getBoolean("victory-dragon.break-blocks", true)) smash(next);
    }

    private void smash(Location c) {
        World w = c.getWorld();
        int cx = c.getBlockX(), cy = c.getBlockY(), cz = c.getBlockZ();
        for (int x = -3; x <= 3; x++) {
            for (int z = -3; z <= 3; z++) {
                if (x * x + z * z > 10 || !w.isChunkLoaded((cx + x) >> 4, (cz + z) >> 4)) continue;
                for (int y = -1; y <= 3; y++) {
                    int by = cy + y;
                    if (by < w.getMinHeight() || by >= w.getMaxHeight()) continue;
                    Block b = w.getBlockAt(cx + x, by, cz + z);
                    Material m = b.getType();
                    // hardness below 0 = bedrock, barriers, portals
                    if (!m.isAir() && m.getHardness() >= 0) b.setType(Material.AIR, false);
                }
            }
        }
    }

    public void stop(Player p) {
        Ride r = rides.remove(p.getUniqueId());
        if (r == null) return;
        r.task.cancel();
        r.dragon.eject();
        r.dragon.remove();
        p.setInvulnerable(false);
        p.setFallDistance(0);
        if (p.getGameMode() != GameMode.SPECTATOR) p.setAllowFlight(true);
    }

    public void stopAll() {
        for (UUID id : new ArrayList<>(rides.keySet())) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) stop(p);
        }
    }

    private boolean isRideDragon(Entity e) {
        if (e instanceof ComplexEntityPart part) e = part.getParent();
        for (Ride r : rides.values()) {
            if (r.dragon.equals(e)) return true;
        }
        return false;
    }

    /** The dragon's own AI would hurt, shove and grief. smash() is the only block breaking we want. */
    @EventHandler
    public void onDragonDamage(EntityDamageByEntityEvent e) {
        if (isRideDragon(e.getDamager())) e.setCancelled(true);
    }

    @EventHandler
    public void onDragonPush(EntityPushedByEntityAttackEvent e) {
        if (isRideDragon(e.getPushedBy())) e.setCancelled(true);
    }

    @EventHandler
    public void onDragonGrief(EntityExplodeEvent e) {
        if (isRideDragon(e.getEntity())) e.setCancelled(true);
    }

    /** Sneaking doesn't get you off. Anything else (being moved by a command) still can. */
    @EventHandler
    public void onDismount(EntityDismountEvent e) {
        if (!(e.getEntity() instanceof Player p) || !e.isCancellable()) return;
        Ride r = rides.get(p.getUniqueId());
        Entity from = e.getDismounted();
        if (r != null && from.equals(r.dragon) && (p.isSneaking() || p.getCurrentInput().isSneak())) e.setCancelled(true);
    }

    @EventHandler
    public void onTeleport(PlayerTeleportEvent e) {
        Ride r = rides.get(e.getPlayer().getUniqueId());
        if (r != null && e.getTo() != null && !e.getTo().getWorld().equals(r.dragon.getWorld())) stop(e.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        stop(e.getPlayer());
    }
}
