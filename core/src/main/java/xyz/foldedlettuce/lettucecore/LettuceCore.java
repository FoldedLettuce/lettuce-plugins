package xyz.foldedlettuce.lettucecore;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

/** Lettuce MC backend helper: /lobby + /hub + /l, and blocks chat from players muted network-wide. */
public final class LettuceCore extends JavaPlugin implements Listener {
    private static final String TARGET = "lobby";
    private static final String MUTE_KEY = "lettucechat-muted";

    @Override
    public void onEnable() {
        getServer().getMessenger().registerOutgoingPluginChannel(this, "BungeeCord");
        getServer().getPluginManager().registerEvents(this, this);
        ServersMenu servers = new ServersMenu(this);
        getCommand("servers").setExecutor(servers);
        getCommand("servers").setTabCompleter(servers);
        getServer().getPluginManager().registerEvents(servers, this);
        servers.start();
        MapsMenu maps = new MapsMenu(this);
        getCommand("maps").setExecutor(maps);
        getCommand("maps").setTabCompleter(maps);
        if (MapsMenu.available(this)) getServer().getPluginManager().registerEvents(maps, this);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(AsyncPlayerChatEvent event) {
        Player p = event.getPlayer();
        if (isMuted(p)) {
            event.setCancelled(true);
            p.sendMessage("§cYou're muted right now.");
        }
    }

    /** Plain /help lists the Lettuce commands. /help <page or topic> still goes to the normal help. */
    @EventHandler(ignoreCancelled = true)
    public void onHelp(PlayerCommandPreprocessEvent event) {
        if (!event.getMessage().trim().equalsIgnoreCase("/help")) return;
        event.setCancelled(true);
        Player p = event.getPlayer();
        p.sendMessage("§a§lLettuce MC commands §7(only the ones you can use)");
        for (String name : new String[]{"LettuceCore", "LettuceGames", "LettuceParkour", "LettuceRestart"}) {
            Plugin plugin = getServer().getPluginManager().getPlugin(name);
            if (plugin == null || !plugin.isEnabled()) continue;
            for (Map.Entry<String, Map<String, Object>> c : ((JavaPlugin) plugin).getDescription().getCommands().entrySet()) {
                if (c.getKey().equals("maps") && !MapsMenu.available(this)) continue;
                Object perm = c.getValue().get("permission");
                if (perm != null && !p.hasPermission(perm.toString())) continue;
                Object aliases = c.getValue().get("aliases");
                String shown = c.getKey();
                if (aliases instanceof List<?> list && !list.isEmpty() && shown.equals("lettucegames")) shown = "lg";
                if (aliases instanceof List<?> list && !list.isEmpty() && shown.equals("party")) shown = "p";
                p.sendMessage("§f/" + shown + " §7- " + c.getValue().getOrDefault("description", ""));
            }
        }
        // these live on the proxy, so they aren't in any server's plugin list
        if (p.hasPermission("lettucechat.duty")) p.sendMessage("§f/duty §7- toggle admin duty");
        if (p.hasPermission("lettucechat.mute")) {
            p.sendMessage("§f/mute <player> [time] §7- mute on every server");
            p.sendMessage("§f/unmute <player> §7- remove a mute");
        }
        if (p.hasPermission("lettucechat.commandspy")) p.sendMessage("§f/cmdspy [on|off|status] §7- see commands players run");
        if (p.hasPermission("lettucechat.admin")) p.sendMessage("§f/lettucechat reload|test|status §7- chat plugin admin");
        if (p.hasPermission("lettucesleep.admin")) p.sendMessage("§f/lsleep help §7- server sleep and wake admin");
        if (p.hasPermission("lettucesleep.restart")) p.sendMessage("§f/restart help §7- restart parts of the network");
        p.sendMessage("§7More: §f/p help§7, §f/lg help§7 on Games. Other plugins: §f/help 1");
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        return List.of(); // /lobby takes no arguments
    }

    private static boolean isMuted(Player p) {
        try {
            var user = net.luckperms.api.LuckPermsProvider.get().getUserManager().getUser(p.getUniqueId());
            if (user == null) return false;
            return "true".equalsIgnoreCase(user.getCachedData().getMetaData().getMetaValue(MUTE_KEY));
        } catch (Throwable t) {
            return false;
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage("Only players can use this.");
            return true;
        }
        Player p = (Player) sender;
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeUTF("Connect");
            out.writeUTF(TARGET);
            p.sendMessage("§aSending you to the lobby...");
            p.sendPluginMessage(this, "BungeeCord", bytes.toByteArray());
        } catch (IOException e) {
            p.sendMessage("§cCouldn't connect you to the lobby.");
        }
        return true;
    }
}
