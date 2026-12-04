package xyz.foldedlettuce.lettucegames;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Takes anyone in a game off /duty by running the LuckPerms command here (the database is shared, so it applies
 * network-wide), and tells LettuceChat on the proxy who's in a game so it can refuse /duty.
 */
public class DutyReport implements Listener {
    private static final String CHANNEL = "lettuce:ingame";
    private final LettuceGames plugin;

    public DutyReport(LettuceGames plugin) {
        this.plugin = plugin;
    }

    public void start() {
        Bukkit.getMessenger().registerOutgoingPluginChannel(plugin, CHANNEL);
        Bukkit.getPluginManager().registerEvents(this, plugin);
        // repeated so a proxy restart or a late channel registration can't leave it stale
        Bukkit.getScheduler().runTaskTimer(plugin, () -> Bukkit.getOnlinePlayers().forEach(this::report), 40L, 40L);
    }

    @EventHandler
    public void onWorld(PlayerChangedWorldEvent e) {
        report(e.getPlayer());
    }

    /** Anyone in a game world counts, spectators included. */
    private void report(Player p) {
        boolean in = plugin.matchFor(p.getWorld()) != null || plugin.zombies().isGameWorld(p.getWorld());
        p.sendPluginMessage(plugin, CHANNEL, new byte[]{(byte) (in ? 1 : 0)});
        if (in) offDuty(p);
    }

    private final Map<UUID, Long> removedAt = new HashMap<>();

    private void offDuty(Player p) {
        // isPermissionSet: ops answer true to any unknown permission, which isn't the same as being in the group
        if (!p.isPermissionSet("group.admin") || !p.hasPermission("group.admin")) return;
        long now = System.currentTimeMillis();
        // give LuckPerms a moment to apply the last one before trying again
        if (now - removedAt.getOrDefault(p.getUniqueId(), 0L) < 10_000L) return;
        removedAt.put(p.getUniqueId(), now);
        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "lp user " + p.getUniqueId() + " parent remove admin");
        plugin.getLogger().info(p.getName() + " is in a game, removed the admin group");
        Msg.send(p, Msg.GAME, "You're in a game, so duty is §cOFF§7.");
    }
}
