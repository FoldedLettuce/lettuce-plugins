package xyz.foldedlettuce.lettucegames;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Takes anyone in a game off /duty by running the LuckPerms command here (the database is shared, so it applies
 * network-wide), and tells LettuceChat on the proxy who's in a game so it can refuse /duty and give duty back
 * once they're out.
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
        boolean in = plugin.matchFor(p.getWorld()) != null || plugin.zombies().isGameWorld(p.getWorld())
                || plugin.football().isGameWorld(p.getWorld())
                || plugin.partyGames().isGameWorld(p.getWorld());
        if (in) offDuty(p);
        else removed.remove(p.getUniqueId());
        p.sendPluginMessage(plugin, CHANNEL,
                new byte[]{(byte) (in ? 1 : 0), (byte) (removed.contains(p.getUniqueId()) ? 1 : 0)});
    }

    private final Map<UUID, Long> removedAt = new HashMap<>();
    /** who we took off duty during their current game */
    private final Set<UUID> removed = new HashSet<>();

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        // the proxy handles giving it back when someone leaves this server
        removed.remove(e.getPlayer().getUniqueId());
    }

    private void offDuty(Player p) {
        // isPermissionSet: ops answer true to any unknown permission, which isn't the same as being in the group
        if (!p.isPermissionSet("group.admin") || !p.hasPermission("group.admin")) return;
        long now = System.currentTimeMillis();
        // give LuckPerms a moment to apply the last one before trying again
        if (now - removedAt.getOrDefault(p.getUniqueId(), 0L) < 10_000L) return;
        removedAt.put(p.getUniqueId(), now);
        removed.add(p.getUniqueId());
        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "lp user " + p.getUniqueId() + " parent remove admin");
        plugin.getLogger().info(p.getName() + " is in a game, removed the admin group");
        Msg.send(p, plugin.tag(p), "You're in a game, so duty is §cOFF§7.");
    }
}
