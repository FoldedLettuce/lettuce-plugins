package xyz.foldedlettuce.lettucediscord;

import com.google.gson.JsonParser;
import com.velocitypowered.api.proxy.ProxyServer;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.node.Node;
import net.luckperms.api.node.NodeType;
import net.luckperms.api.node.types.InheritanceNode;
import net.luckperms.api.node.types.MetaNode;
import net.kyori.adventure.text.Component;

/**
 * Access is the LuckPerms permission lettuce.server.&lt;name&gt; on the player, so every plugin on every server
 * can check it. Links are saved as uuid=discordId,name.
 */
final class ProxyWhitelist implements Whitelist {
    static final String NODE = "lettuce.server.";
    private final ProxyServer proxy;
    private final Path links;
    /** also adds them to the Lobby's own whitelist, until that gets turned off */
    private final Consumer<String> added;
    /** staff notes for the alerts channel */
    Consumer<String> audit = line -> { };
    /** these are switched by /duty or aren't ranks, so Discord never hands them out */
    private static final Set<String> NOT_RANKS = Set.of("default", "admin", "helper-duty", "lettuce");

    ProxyWhitelist(ProxyServer proxy, Path links, Consumer<String> added) {
        this.proxy = proxy;
        this.links = links;
        this.added = added;
    }

    UUID id(String name) {
        var online = proxy.getPlayer(name);
        if (online.isPresent()) return online.get().getUniqueId();
        UUID known = LuckPermsProvider.get().getUserManager().lookupUniqueId(name).join();
        if (known != null) return known;
        try {
            if (!name.matches("[A-Za-z0-9_]{3,16}")) throw new IllegalStateException("no player called " + name);
            var res = HttpClient.newHttpClient().send(HttpRequest.newBuilder(
                    URI.create("https://api.mojang.com/users/profiles/minecraft/" + name))
                    .timeout(Duration.ofSeconds(10)).build(), HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() != 200) throw new IllegalStateException("no Java account called " + name);
            String hex = JsonParser.parseString(res.body()).getAsJsonObject().get("id").getAsString();
            return UUID.fromString(hex.replaceFirst("(.{8})(.{4})(.{4})(.{4})(.{12})", "$1-$2-$3-$4-$5"));
        } catch (IOException | InterruptedException e) {
            throw new IllegalStateException("couldn't look up " + name + ": " + e.getMessage());
        }
    }

    private Set<String> servers(UUID id) {
        var user = LuckPermsProvider.get().getUserManager().loadUser(id).join();
        Set<String> out = new LinkedHashSet<>();
        for (String server : SERVERS) {
            if (user.getNodes().stream().anyMatch(n -> n.getKey().equals(NODE + server) && n.getValue())) out.add(server);
        }
        return out;
    }

    @Override
    public Set<String> servers(String player) {
        return servers(id(player));
    }

    @Override
    public synchronized void set(String player, Set<String> servers, String discordId) {
        UUID id = id(player);
        var luckperms = LuckPermsProvider.get();
        luckperms.getUserManager().modifyUser(id, user -> {
            for (String server : SERVERS) {
                user.data().remove(Node.builder(NODE + server).build());
                if (servers.contains(server)) user.data().add(Node.builder(NODE + server).build());
            }
        }).join();
        luckperms.getMessagingService().ifPresent(m -> m.pushUpdate());
        if (!servers.isEmpty()) added.accept(player);
        if (discordId != null) link(player, discordId);
    }

    private static List<net.luckperms.api.model.group.Group> groupsByWeight() {
        return LuckPermsProvider.get().getGroupManager().getLoadedGroups().stream()
                .sorted(java.util.Comparator.<net.luckperms.api.model.group.Group>comparingInt(g -> g.getWeight().orElse(0))
                        .reversed().thenComparing(g -> g.getName())).toList();
    }

    @Override
    public List<String> ranksAvailable() {
        return groupsByWeight().stream().map(g -> g.getName()).filter(n -> !NOT_RANKS.contains(n)).toList();
    }

    /** The ranks to mirror as Discord roles, with the colour of each one's prefix. */
    List<Setup.Rank> discordRanks() {
        List<Setup.Rank> out = new ArrayList<>();
        for (var g : groupsByWeight()) {
            if (g.getName().equals("default") || g.getName().equals("helper-duty") || g.getName().equals("lettuce")) continue;
            String prefix = g.getCachedData().getMetaData().getPrefix();
            StringBuilder name = new StringBuilder();
            for (String word : g.getName().split("-")) {
                name.append(name.length() == 0 ? "" : " ").append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
            }
            out.add(new Setup.Rank(g.getName(), name.toString(), color(g.getName(), prefix)));
        }
        return out;
    }

    static int color(String group, String prefix) {
        int[] codes = {0x000000, 0x0000AA, 0x00AA00, 0x00AAAA, 0xAA0000, 0xAA00AA, 0xFFAA00, 0xAAAAAA,
                0x555555, 0x5555FF, 0x55FF55, 0x55FFFF, 0xFF5555, 0xFF55FF, 0xFFFF55, 0xFFFFFF};
        if (prefix != null) {
            var m = java.util.regex.Pattern.compile("[&§]([0-9a-fA-F])").matcher(prefix);
            if (m.find()) return codes[Integer.parseInt(m.group(1), 16)];
        }
        return group.equals("helper") ? 0x00AAAA : group.equals("builder") ? 0xFFAA00 : 0;
    }

    @Override
    public Set<String> ranks(String player) {
        var user = LuckPermsProvider.get().getUserManager().loadUser(id(player)).join();
        Set<String> have = new LinkedHashSet<>();
        user.getNodes(NodeType.INHERITANCE).forEach(n -> have.add(n.getGroupName()));
        Set<String> out = new LinkedHashSet<>(ranksAvailable());
        out.retainAll(have);
        return out;
    }

    @Override
    public synchronized void setRanks(String player, Set<String> ranks) {
        List<String> available = ranksAvailable();
        save(id(player), user -> {
            for (String group : available) {
                user.data().remove(InheritanceNode.builder(group).build());
                if (ranks.contains(group)) user.data().add(InheritanceNode.builder(group).build());
            }
        });
        audit.accept("Discord set " + player + "'s ranks to " + (ranks.isEmpty() ? "none" : String.join(", ", ranks)));
    }

    private void save(UUID id, Consumer<net.luckperms.api.model.user.User> change) {
        var luckperms = LuckPermsProvider.get();
        luckperms.getUserManager().modifyUser(id, change).join();
        luckperms.getMessagingService().ifPresent(m -> m.pushUpdate());
    }

    @Override
    public String moderate(String player, String action) {
        if (action.equals("kick")) {
            var online = proxy.getPlayer(player);
            if (online.isEmpty()) return player + " isn't online.";
            online.get().disconnect(Component.text("Kicked by an admin."));
        } else {
            boolean mute = action.contains("mute"), lift = action.startsWith("un");
            String key = mute ? Sync.MUTE : Sync.BAN;
            Duration length = action.endsWith("1h") ? Duration.ofHours(1) : action.endsWith("1d") ? Duration.ofDays(1)
                    : action.endsWith("7d") ? Duration.ofDays(7) : null;
            if (!List.of("mute1h", "mute1d", "unmute", "ban1d", "ban7d", "ban", "unban").contains(action)) {
                throw new IllegalStateException("unknown action " + action);
            }
            save(id(player), user -> {
                user.data().clear(NodeType.META.predicate(n -> n.getMetaKey().equals(key)));
                if (lift) return;
                var node = MetaNode.builder(key, "true");
                if (length != null) node.expiry(length);
                user.data().add(node.build());
            });
            if (action.startsWith("ban")) {
                proxy.getPlayer(player).ifPresent(p -> p.disconnect(Component.text("You've been banned.")));
            }
        }
        String done = "Done: " + action + " on " + player;
        audit.accept("Discord: " + action + " on " + player);
        return done;
    }

    /** Everyone with access, a Discord link or a visit, for the player list. */
    List<PlayerBoard.Entry> board(PlayerStats stats) {
        var users = LuckPermsProvider.get().getUserManager();
        Set<UUID> ids = new LinkedHashSet<>(users.getUniqueUsers().join());
        Properties linked = load();
        linked.stringPropertyNames().forEach(k -> ids.add(UUID.fromString(k)));
        ids.addAll(stats.everyone());
        List<PlayerBoard.Entry> out = new ArrayList<>();
        for (UUID id : ids) {
            var user = users.loadUser(id).join();
            var online = proxy.getPlayer(id);
            var stat = stats.get(id);
            String[] link = linked.getProperty(id.toString(), ",").split(",", 2);
            List<String> ranks = new ArrayList<>();
            user.getNodes(NodeType.INHERITANCE).forEach(n -> {
                if (!n.getGroupName().equals("default")) ranks.add(n.getGroupName());
            });
            java.util.Collections.sort(ranks);
            Set<String> access = servers(id);
            if (ranks.isEmpty() && access.isEmpty() && link[0].isEmpty() && stat == null) continue;
            String name = online.map(p -> p.getUsername()).orElse(stat != null ? stat.name()
                    : link.length > 1 && !link[1].isEmpty() ? link[1] : user.getUsername());
            String flags = Sync.until(id, Sync.BAN) != null ? "BANNED" : Sync.until(id, Sync.MUTE) != null ? "MUTED" : "";
            out.add(new PlayerBoard.Entry(name == null ? "" : name, id.toString().substring(0, 8),
                    online.flatMap(p -> p.getCurrentServer()).map(c -> c.getServerInfo().getName()).orElse(""),
                    ranks, new ArrayList<>(access), link[0], stat == null ? 0 : stat.last(),
                    stat == null ? 0 : stat.first(), stat == null ? 0 : stat.seconds(), stat == null ? 0 : stat.joins(), flags));
        }
        return out;
    }

    @Override
    public synchronized void link(String player, String discordId) {
        link(id(player), player, discordId);
    }

    /** For someone who proved the account is theirs, so there's nothing to look up. */
    synchronized void link(UUID id, String player, String discordId) {
        Properties p = load();
        p.setProperty(id.toString(), discordId + "," + player);
        try (Writer out = Files.newBufferedWriter(links)) {
            p.store(out, "uuid=discordId,name");
        } catch (IOException e) {
            throw new IllegalStateException("couldn't save the Discord link: " + e.getMessage());
        }
    }

    synchronized java.util.Map<UUID, String> links() {
        java.util.Map<UUID, String> out = new java.util.HashMap<>();
        Properties p = load();
        for (String uuid : p.stringPropertyNames()) out.put(UUID.fromString(uuid), p.getProperty(uuid).split(",", 2)[0]);
        return out;
    }

    private Properties load() {
        Properties p = new Properties();
        if (Files.exists(links)) {
            try (Reader in = Files.newBufferedReader(links)) {
                p.load(in);
            } catch (IOException e) {
                throw new IllegalStateException("couldn't read " + links + ": " + e.getMessage());
            }
        }
        return p;
    }

    @Override
    public synchronized List<String> accounts(String discordId) {
        List<String> out = new ArrayList<>();
        Properties p = load();
        for (String uuid : p.stringPropertyNames()) {
            String[] v = p.getProperty(uuid).split(",", 2);
            if (v.length == 2 && v[0].equals(discordId)) {
                out.add(v[1] + ": " + String.join(", ", servers(UUID.fromString(uuid))));
            }
        }
        return out;
    }
}
