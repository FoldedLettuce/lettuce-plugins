package xyz.foldedlettuce.lettucecore;

import io.papermc.paper.scoreboard.numbers.NumberFormat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scoreboard.Criteria;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Score;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

/**
 * Lobby and Skyblock sidebars plus rank prefixes over heads (replaces TAB). Runs only while TAB and TAB-Bridge
 * aren't installed. The server is told apart by its LuckPerms server name. Games manages its own scoreboards.
 */
final class Sidebar implements Listener, CommandExecutor, TabCompleter {
    private static final String TEAM = "lc_";
    private final LettuceCore plugin;
    private final NamespacedKey hidden;
    private final Map<UUID, Scoreboard> boards = new HashMap<>();
    private String server = "";
    private boolean active;

    Sidebar(LettuceCore plugin) {
        this.plugin = plugin;
        this.hidden = new NamespacedKey(plugin, "sidebar-hidden");
    }

    void start() {
        var plugins = plugin.getServer().getPluginManager();
        if (plugins.getPlugin("TAB") != null || plugins.getPlugin("TAB-Bridge") != null) return;
        try {
            server = net.luckperms.api.LuckPermsProvider.get().getServerName().toLowerCase();
        } catch (Throwable t) {
            plugin.getLogger().warning("Sidebar off, LuckPerms isn't available: " + t);
            return;
        }
        if (server.equals("games")) return;
        active = true;
        plugins.registerEvents(this, plugin);
        plugin.getServer().getScheduler().runTaskTimer(plugin, this::refresh, 20L, 20L);
    }

    boolean hasSidebar() {
        return active && (server.equals("lobby") || server.equals("skyblock"));
    }

    private void refresh() {
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            if (hasSidebar()) {
                Scoreboard board = boards.computeIfAbsent(p.getUniqueId(),
                        k -> plugin.getServer().getScoreboardManager().getNewScoreboard());
                if (p.getScoreboard() != board) p.setScoreboard(board);
                names(board);
                draw(p, board);
            }
        }
        if (!hasSidebar()) names(plugin.getServer().getScoreboardManager().getMainScoreboard());
    }

    /** One team per player carrying their rank prefix. Never takes anyone out of a team we didn't make. */
    private void names(Scoreboard board) {
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            Team current = board.getEntryTeam(p.getName());
            if (current != null && !current.getName().startsWith(TEAM)) continue;
            Team team = board.getTeam(TEAM + p.getName());
            if (team == null) team = board.registerNewTeam(TEAM + p.getName());
            Component prefix = text(prefix(p));
            if (!prefix.equals(team.prefix())) team.prefix(prefix);
            if (!team.hasEntry(p.getName())) team.addEntry(p.getName());
        }
    }

    private void draw(Player p, Scoreboard board) {
        Objective o = board.getObjective("lettuce");
        if (p.getPersistentDataContainer().has(hidden)) {
            if (o != null) o.unregister();
            return;
        }
        if (o == null) {
            o = board.registerNewObjective("lettuce", Criteria.DUMMY,
                    Component.text(server.equals("lobby") ? "LETTUCE MC" : "Lettuce MC", NamedTextColor.GREEN)
                            .decorate(net.kyori.adventure.text.format.TextDecoration.BOLD));
            o.numberFormat(NumberFormat.blank());
            o.setDisplaySlot(DisplaySlot.SIDEBAR);
        }
        List<String> lines = lines(p);
        for (int i = 0; i < lines.size(); i++) {
            Score score = o.getScore("line" + i);
            score.setScore(lines.size() - i);
            score.customName(text(lines.get(i)));
        }
    }

    private List<String> lines(Player p) {
        if (server.equals("lobby")) {
            // the proxy-wide count would give away who is on private servers, so this is the Lobby's own
            return List.of("&7&m                    ", "&fRank: " + prefix(p), "",
                    "&fIn the lobby: &a" + plugin.getServer().getOnlinePlayers().size(), "",
                    "&7Use the compass to", "&7pick a server!", "&7&m                    ");
        }
        List<String> out = new ArrayList<>();
        out.add("&eLevel: &f" + placeholder(p, "%Level_bskyblock_island_level%"));
        out.add("&eTier: &f" + placeholder(p, "%bskyblock_challenges_latest_level_name%"));
        out.add("&bMoney: &f$" + placeholder(p, "%vault_eco_balance_commas%"));
        out.add("");
        out.add("&a/info &7for help");
        return out;
    }

    /** PlaceholderAPI by reflection, so it isn't needed to build or on other servers. "-" if it can't answer. */
    private String placeholder(Player p, String key) {
        try {
            var api = plugin.getServer().getPluginManager().getPlugin("PlaceholderAPI");
            if (api == null) return "-";
            Class<?> c = Class.forName("me.clip.placeholderapi.PlaceholderAPI", true, api.getClass().getClassLoader());
            String value = (String) c.getMethod("setPlaceholders", OfflinePlayer.class, String.class).invoke(null, p, key);
            return value.isEmpty() || value.equals(key) ? "-" : value;
        } catch (Throwable t) {
            return "-";
        }
    }

    private static String prefix(Player p) {
        try {
            var user = net.luckperms.api.LuckPermsProvider.get().getUserManager().getUser(p.getUniqueId());
            String s = user == null ? null : user.getCachedData().getMetaData().getPrefix();
            return s == null ? "" : s;
        } catch (Throwable t) {
            return "";
        }
    }

    private static Component text(String s) {
        return LegacyComponentSerializer.legacyAmpersand().deserialize(s.replace('§', '&'));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        String name = event.getPlayer().getName();
        boards.remove(event.getPlayer().getUniqueId());
        List<Scoreboard> all = new ArrayList<>(boards.values());
        all.add(plugin.getServer().getScoreboardManager().getMainScoreboard());
        for (Scoreboard b : all) {
            Team team = b.getTeam(TEAM + name);
            if (team != null) team.unregister();
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof Player p) || !hasSidebar()) {
            sender.sendMessage("§cThere's no sidebar to toggle here.");
            return true;
        }
        var data = p.getPersistentDataContainer();
        boolean wasHidden = data.has(hidden);
        if (wasHidden) data.remove(hidden);
        else data.set(hidden, PersistentDataType.BYTE, (byte) 1);
        p.sendMessage(wasHidden ? "§aSidebar shown." : "§7Sidebar hidden. §f/sb §7brings it back.");
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        return List.of();
    }
}
