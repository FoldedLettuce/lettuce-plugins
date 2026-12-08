package xyz.foldedlettuce.lettucecore;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import xyz.foldedlettuce.common.Versions;

/** Lettuce MC backend helper: /lobby + /hub + /l, and blocks chat from players muted network-wide. */
public final class LettuceCore extends JavaPlugin implements Listener {
    private static final String TARGET = "lobby";
    private static final String MUTE_KEY = "lettucechat-muted";
    private Versions versions;
    private TickWatchdog watchdog;
    private Sidebar sidebar;
    private Teleports teleports;
    private Social social;
    private Admin admin;
    private Money money;
    private Lecterns lecterns;
    private BuildGuide guide;

    @Override
    public void onDisable() {
        if (money != null) money.save();
        if (watchdog != null) watchdog.stop(); // a shutting down server isn't a frozen one
    }

    @Override
    public void onEnable() {
        getServer().getMessenger().registerOutgoingPluginChannel(this, "BungeeCord");
        getServer().getPluginManager().registerEvents(this, this);
        versions = new Versions(getDataFolder().getAbsoluteFile().getParentFile().toPath());
        ServersMenu servers = new ServersMenu(this);
        getCommand("servers").setExecutor(servers);
        getCommand("servers").setTabCompleter(servers);
        getServer().getPluginManager().registerEvents(servers, this);
        servers.start();
        watchdog = TickWatchdog.start(this);
        sidebar = new Sidebar(this);
        getCommand("sb").setExecutor(sidebar);
        getCommand("sb").setTabCompleter(sidebar);
        sidebar.start();
        Network network = new Network(this);
        network.start();
        teleports = new Teleports(this, network);
        teleports.start();
        social = new Social(this);
        social.start();
        admin = new Admin(this, network);
        network.teleports = teleports;
        network.admin = admin;
        admin.start();
        money = new Money(this);
        money.start();
        if (getServer().getPluginManager().getPlugin("EssentialsChat") == null) {
            getServer().getPluginManager().registerEvents(new ChatFormat(), this);
        }
        new FilterListener().start(this);
        getServer().getMessenger().registerOutgoingPluginChannel(this, "lettuce:event");
        Heads heads = new Heads(this, network);
        network.heads = heads;
        getCommand("heads").setExecutor(heads);
        getCommand("heads").setTabCompleter(heads);
        getServer().getPluginManager().registerEvents(heads, this);
        lecterns = new Lecterns(this);
        getCommand("lecterns").setExecutor(lecterns);
        getCommand("lecterns").setTabCompleter(lecterns);
        lecterns.start();
        guide = new BuildGuide(this);
        getCommand("guide").setExecutor(guide);
        getCommand("guide").setTabCompleter(guide);
        if (guide.available()) getServer().getPluginManager().registerEvents(guide, this);
        MapsMenu maps = new MapsMenu(this, guide);
        getCommand("maps").setExecutor(maps);
        getCommand("maps").setTabCompleter(maps);
        if (MapsMenu.available(this)) getServer().getPluginManager().registerEvents(maps, this);
    }

    // deaths and advancements, passed to the proxy for Discord (the Games server's would be spam)
    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeathReport(org.bukkit.event.entity.PlayerDeathEvent event) {
        if (event.deathMessage() != null) report(event.getEntity(), event.deathMessage());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onAdvancement(org.bukkit.event.player.PlayerAdvancementDoneEvent event) {
        if (event.message() != null) report(event.getPlayer(), event.message());
    }

    private void report(Player p, net.kyori.adventure.text.Component message) {
        String text = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(message);
        p.sendPluginMessage(this, "lettuce:event", text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    /** Tells admins about newer releases a few seconds after they join, so it isn't buried by join messages. */
    @EventHandler
    public void onAdminJoin(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        getServer().getScheduler().runTaskLater(this, () -> {
            if (p.isOnline() && p.hasPermission(Versions.PERMISSION)) showVersions(p, false);
        }, 60L);
    }

    /** asked = /lversion, which lists everything. On join only outdated plugins are mentioned. */
    private void showVersions(CommandSender to, boolean asked) {
        Map<String, String> running = new TreeMap<>();
        for (Plugin plugin : getServer().getPluginManager().getPlugins()) {
            if (plugin.getName().startsWith("Lettuce")) running.put(plugin.getName(), ((JavaPlugin) plugin).getDescription().getVersion());
        }
        versions.check(running, asked).thenAccept(report -> getServer().getScheduler().runTask(this, () -> {
            if (asked) {
                say(to, "&a&lLettuce plugins on this server");
                report.all().forEach(line -> say(to, line));
                if (!report.error().isEmpty()) say(to, "&cUpdate check failed: " + report.error());
            } else if (!report.outdated().isEmpty()) {
                say(to, "&e&lLettuce update needed on this server");
                report.outdated().forEach(line -> say(to, line));
            } else if (!report.error().isEmpty()) {
                getLogger().warning("Update check failed: " + report.error());
            }
            if (!report.outdated().isEmpty()) say(to, "&7Run &faup update&7 in this server's console, then restart it.");
        }));
    }

    private static void say(CommandSender to, String text) {
        to.sendMessage(text.replace('&', '\u00a7'));
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(AsyncPlayerChatEvent event) {
        Player p = event.getPlayer();
        if (isMuted(p)) {
            event.setCancelled(true);
            p.sendMessage("§cYou're muted right now.");
        }
    }

    /** LettuceChat on the proxy already announces joins and leaves, so the vanilla yellow lines would double up. */
    @EventHandler(priority = org.bukkit.event.EventPriority.HIGHEST)
    public void hideJoinMessage(org.bukkit.event.player.PlayerJoinEvent event) {
        event.setJoinMessage(null);
    }

    @EventHandler(priority = org.bukkit.event.EventPriority.HIGHEST)
    public void hideQuitMessage(org.bukkit.event.player.PlayerQuitEvent event) {
        event.setQuitMessage(null);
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
                if (c.getKey().equals("guide") && !guide.available()) continue;
                if (c.getKey().equals("lecterns") && !lecterns.active()) continue;
                if (c.getKey().equals("sb") && !sidebar.hasSidebar()) continue;
                Object perm = c.getValue().get("permission");
                // "a;b" means either one, the same way the server reads it
                if (perm != null && java.util.Arrays.stream(perm.toString().split(";")).noneMatch(p::hasPermission)) continue;
                // archived modes don't get their commands listed
                if (c.getKey().equals("bingocard") && ((JavaPlugin) plugin).getConfig().getStringList("disabled-modes")
                        .stream().anyMatch("bingo"::equalsIgnoreCase)) continue;
                Object aliases = c.getValue().get("aliases");
                String shown = c.getKey();
                if (aliases instanceof List<?> list && !list.isEmpty() && shown.equals("lettucegames")) shown = "lg";
                if (aliases instanceof List<?> list && !list.isEmpty() && shown.equals("party")) shown = "p";
                p.sendMessage("§f/" + shown + " §7- " + c.getValue().getOrDefault("description", ""));
            }
        }
        teleports.help(p).forEach(p::sendMessage);
        social.help(p).forEach(p::sendMessage);
        admin.help(p).forEach(p::sendMessage);
        money.help(p).forEach(p::sendMessage);
        // these live on the proxy, so they aren't in any server's plugin list
        if (p.hasPermission("lettucechat.duty") || p.hasPermission("lettucechat.duty.helper"))
            p.sendMessage(p.hasPermission("lettucechat.duty")
                    ? "§f/duty [override] §7- toggle staff duty (override: go on during a game, announced)"
                    : "§f/duty §7- toggle staff duty");
        if (p.hasPermission("lettucechat.mute")) {
            p.sendMessage("§f/mute <player> [time] §7- mute on every server");
            p.sendMessage("§f/unmute <player> §7- remove a mute");
        }
        if (p.hasPermission("lettucechat.commandspy")) p.sendMessage("§f/cmdspy [on|off|status] §7- see commands players run");
        if (p.hasPermission(Versions.PERMISSION)) p.sendMessage("§f/pversion §7- Lettuce plugin versions on the proxy");
        if (p.hasPermission("lettucechat.admin")) p.sendMessage("§f/lettucechat reload|test|status §7- chat plugin admin");
        if (p.hasPermission("lettucechat.admin")) p.sendMessage("§f/chatfilter reload|list|add|remove|test §7- chat filter");
        if (p.hasPermission("lettucediscord.admin")) p.sendMessage("§f/lettucediscord status|reload §7- Discord bot admin");
        if (p.hasPermission("lettucediscord.admin")) p.sendMessage("§f/lwl <player> <servers> §7- whitelist per server");
        if (p.hasPermission("lettucediscord.ban")) p.sendMessage("§f/ban <player> [time] [reason]§7, §f/unban <player> §7- network ban");
        if (p.hasPermission("lettucesleep.admin")) p.sendMessage("§f/lsleep help §7- server sleep and wake admin");
        if (p.hasPermission("lettucesleep.admin")) p.sendMessage("§f/lupdate help §7- check and update plugins on any server");
        if (p.hasPermission("lettucesleep.restart")) p.sendMessage("§f/restart help §7- restart parts of the network");
        p.sendMessage("§7More: §f/p help§7, §f/lg help§7 on Games. Other plugins: §f/help 1");
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        return List.of(); // /lobby and /lversion take no arguments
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
        if (cmd.getName().equals("lversion")) {
            if (sender.hasPermission(Versions.PERMISSION)) showVersions(sender, true);
            else sender.sendMessage("§cNo permission.");
            return true;
        }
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
