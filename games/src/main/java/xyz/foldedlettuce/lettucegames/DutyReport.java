package xyz.foldedlettuce.lettucegames;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;


/**
 * Tells LettuceChat on the proxy who's in a game. Games no longer touch /duty (admins keep it in games), but the proxy
 * still uses this to hand back duty to anyone an older version took it from.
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
                || plugin.football().isGameWorld(p.getWorld()) || plugin.baseball().isGameWorld(p.getWorld())
                || plugin.partyGames().isGameWorld(p.getWorld());
        p.sendPluginMessage(plugin, CHANNEL, new byte[]{(byte) (in ? 1 : 0), 0});
    }
}
