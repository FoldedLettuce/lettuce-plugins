package xyz.foldedlettuce.lettucechat;

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.player.TabList;
import com.velocitypowered.api.proxy.player.TabListEntry;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;

/**
 * The network player list with header and footer (replaces TAB). Runs only while TAB isn't installed.
 * Players on a private server are left out for anyone without access to it.
 */
final class NetworkTab {
    /** Highest rank first. Decides the order of the list. */
    private static final List<String> RANKS = List.of("owner", "admin", "helper-duty", "lettuce", "section-sup", "unit-sup",
            "team-member", "theatre-lead", "builder", "guest");
    private static final Set<String> PRIVATE = Set.of("survival1", "survival2");
    private static final Map<String, String> SUFFIX = Map.of(
            "lobby", "&aLobby", "games", "&cGames", "skyblock", "&bSkyblock", "creative", "&dCreative",
            "survival1", "&2Survival 1", "survival2", "&6Survival 2");
    private static final Map<String, String> TITLE = Map.of(
            "skyblock", " &8- &b&lSKYBLOCK", "games", " &8- &c&lGAMES");
    private static final List<String> WELCOME = List.of("&aW&2elcome", "&2W&ae&2lcome", "&2We&al&2come",
            "&2Wel&ac&2ome", "&2Welc&ao&2me", "&2Welco&am&2e", "&2Welcom&ae", "&2Welcome");
    private static final List<String> SERVER_TIPS = List.of(
            "Do &a/lobby &fto head back to the lobby", "Chat is shared across the whole network");
    private static final Map<String, List<String>> TIPS = Map.of(
            "lobby", List.of("Use the compass to pick a server", "Chat is shared across the whole network"),
            "skyblock", List.of("Do &a/is cp &ffor all island stuff", "Do &a/info &ffor a full list of commands",
                    "Do &a/is challenges &ffor rewards", "Do &a/sell hand &fto make money",
                    "Make a shop! &a/info shops &ffor how", "Do &a/is generator &fto upgrade your cobble gen",
                    "Put &a[WELCOME] &fon a sign to make a public warp", "Do &a/is team invite <name> &fto team up",
                    "Do &a/lobby &fto head back to the lobby"));
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("MM/dd/yyyy", Locale.US);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("h:mm a", Locale.US);

    private final ProxyServer proxy;
    private final Logger log;
    private final Function<String, Component> text;
    private final Function<Player, String> prefix;
    /** entries we put in each viewer's list for players on other servers, so we only ever remove our own */
    private final Map<UUID, Set<UUID>> added = new HashMap<>();
    private boolean warned;

    NetworkTab(ProxyServer proxy, Logger log, Function<String, Component> text, Function<Player, String> prefix) {
        this.proxy = proxy;
        this.log = log;
        this.text = text;
        this.prefix = prefix;
    }

    private static String server(Player p) {
        return p.getCurrentServer().map(c -> c.getServerInfo().getName().toLowerCase(Locale.ROOT)).orElse("");
    }

    static boolean sees(Player viewer, String server) {
        return !PRIVATE.contains(server) || server(viewer).equals(server)
                || viewer.hasPermission("lettuce.server." + server);
    }

    private static int order(Player p) {
        for (int i = 0; i < RANKS.size(); i++) if (p.hasPermission("group." + RANKS.get(i))) return RANKS.size() - i;
        return 0;
    }

    /** Green is good, yellow is so-so, red is bad. The proxy reports -1 until it has measured one. */
    private static String ping(long ms) {
        if (ms < 0) return "&7...";
        return (ms < 100 ? "&a" : ms < 200 ? "&e" : "&c") + ms + "ms";
    }

    /** One pass over everyone. Synchronized so two scheduler runs can't overlap. */
    synchronized void refresh() {
        var players = List.copyOf(proxy.getAllPlayers());
        long now = System.currentTimeMillis();
        Set<UUID> online = new HashSet<>();
        players.forEach(p -> online.add(p.getUniqueId()));
        added.keySet().retainAll(online);
        for (Player viewer : players) {
            try {
                if (!server(viewer).isEmpty()) update(viewer, players, now);
            } catch (Throwable t) {
                if (!warned) log.warning("LettuceChat tab list failed for " + viewer.getUsername() + ": " + t);
                warned = true;
            }
        }
    }

    private void update(Player viewer, List<Player> players, long now) {
        TabList list = viewer.getTabList();
        String here = server(viewer);
        Set<UUID> mine = added.computeIfAbsent(viewer.getUniqueId(), k -> new HashSet<>());
        Set<UUID> shown = new HashSet<>();
        int count = 0, staff = 0;
        for (Player p : players) {
            String on = server(p);
            if (on.isEmpty() || !sees(viewer, on)) continue;
            if (p != viewer && LettuceChat.vanished(p.getUniqueId()) && !viewer.hasPermission("essentials.vanish.see")) continue;
            count++;
            // admin's wildcard also matches group.helper-duty, so rule admins out
            boolean helping = p.hasPermission("group.helper-duty") && !p.hasPermission("group.admin");
            if (helping || p.hasPermission("tab.staff")) staff++;
            UUID id = p.getUniqueId();
            shown.add(id);
            Component name = text.apply((helping ? "&8[&3Helper&8] " : "") + prefix.apply(p) + LettuceChat.shownName(p) + " &8[" + SUFFIX.getOrDefault(on, "&7" + on) + "&8] " + ping(p.getPing()));
            TabListEntry entry = list.getEntry(id).orElse(null);
            boolean same = on.equals(here);
            if (same) mine.remove(id); // the server itself manages this entry now
            if (entry == null) {
                if (same) continue; // the server adds (or deliberately hides) its own players
                list.addEntry(TabListEntry.builder().tabList(list).profile(p.getGameProfile()).displayName(name)
                        .latency((int) p.getPing()).gameMode(0).listed(true).listOrder(order(p)).build());
                mine.add(id);
                continue;
            }
            if (!Objects.equals(entry.getDisplayNameComponent().orElse(null), name)) entry.setDisplayName(name);
            if (entry.getListOrder() != order(p)) entry.setListOrder(order(p));
            if (mine.contains(id) && now % 5000 < 400) entry.setLatency((int) p.getPing());
        }
        for (var it = mine.iterator(); it.hasNext(); ) {
            UUID id = it.next();
            if (!shown.contains(id)) {
                list.removeEntry(id);
                it.remove();
            }
        }
        header(viewer, here, count, staff, now);
    }

    private void header(Player p, String here, int count, int staff, long now) {
        String line = "&f&m                                                ";
        String head = line + "\n&a&lLETTUCE MC" + TITLE.getOrDefault(here, "")
                + "\n&7&l>> " + WELCOME.get((int) (now / 400 % WELCOME.size())) + "&3 &l" + p.getUsername() + "&7&l! <<"
                + "\n&7Online: &f" + count
                + "\n&6Online staff: &e" + staff + "\n ";
        List<String> tips = TIPS.getOrDefault(here, SERVER_TIPS);
        LocalDateTime time = LocalDateTime.now();
        String foot = "&7Date &b" + DATE.format(time) + " &8| &7Time &b" + TIME.format(time)
                + "\n&2Ping: " + p.getPing()
                + "\n \n&eTip: &f" + tips.get((int) (now / 6000 % tips.size()))
                + "\n" + line;
        p.sendPlayerListHeaderAndFooter(text.apply(head), text.apply(foot));
    }
}
