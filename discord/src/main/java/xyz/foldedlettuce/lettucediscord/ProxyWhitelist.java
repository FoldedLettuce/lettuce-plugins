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

    @Override
    public synchronized void link(String player, String discordId) {
        Properties p = load();
        p.setProperty(id(player).toString(), discordId + "," + player);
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
