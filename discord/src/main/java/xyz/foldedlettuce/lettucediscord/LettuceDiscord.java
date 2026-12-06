package xyz.foldedlettuce.lettucediscord;

import com.google.gson.JsonObject;
import com.google.inject.Inject;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.ResultedEvent;
import com.velocitypowered.api.event.connection.LoginEvent;
import com.velocitypowered.api.event.player.ServerPreConnectEvent;
import com.velocitypowered.api.event.player.PlayerChatEvent;
import com.velocitypowered.api.event.connection.PostLoginEvent;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.event.proxy.ProxyShutdownEvent;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.ProxyServer;
import java.io.Reader;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;

/** Discord ticket bot, run from the proxy because that's always up. */
public final class LettuceDiscord {
    private static final String DEFAULT_CONFIG = """
            # Lettuce MC Discord bot. After editing, run: lettucediscord reload
            # Developer Portal > your app > Bot > token. Keep it private.
            bot-token=
            # Turn on Developer Mode in Discord, then right click > Copy ID
            guild-id=
            owner-id=
            # ---- your private Discord (invite the same bot there) ----
            # channel that mirrors game chat both ways. Blank = off
            chat-channel-id=
            # channels whose description shows network status, comma separated, from either Discord
            status-channel-ids=
            # true = only whitelisted players can join. Whitelist everyone first (lwl)
            enforce-whitelist=false
            # run on the Lobby when you press "Approve & whitelist"
            whitelist-command=whitelist add %name%
            """;

    private final ProxyServer proxy;
    private final Path configFile, sleepConfig;
    private final Logger log = Logger.getLogger("LettuceDiscord");
    private Gateway gateway;
    private ExecutorService workers, bridgeQueue;
    private String problem = "";
    private volatile boolean enforce;
    private final ProxyWhitelist whitelist;
    private volatile Bridge bridge;
    private final Path playersFile;
    private final Set<UUID> everJoined = new HashSet<>();
    private final long started = System.currentTimeMillis();
    private static final java.util.Map<String, String> NAMES = java.util.Map.of(
            "lobby", "Lobby", "games", "Games", "survival1", "Survival 1", "survival2", "Survival 2",
            "skyblock", "Skyblock", "creative", "Creative");

    @Inject
    public LettuceDiscord(ProxyServer proxy, @DataDirectory Path dataDir) {
        this.proxy = proxy;
        this.configFile = dataDir.resolve("config.properties");
        this.playersFile = dataDir.resolve("players.txt");
        this.whitelist = new ProxyWhitelist(proxy, dataDir.resolve("links.properties"), this::lobbyWhitelist);
        this.sleepConfig = dataDir.toAbsolutePath().getParent().resolve("lettucesleep").resolve("config.properties");
    }

    @Subscribe
    public void onInit(ProxyInitializeEvent event) {
        var cm = proxy.getCommandManager();
        cm.register(cm.metaBuilder("lettucediscord").plugin(this).build(), new AdminCommand());
        cm.register(cm.metaBuilder("lwl").plugin(this).build(), new WhitelistCommand());
        load();
        loadPlayers();
        Bridge b = bridge;
        if (b != null) b.say("\u2705 **Lettuce MC** is online");
        proxy.getScheduler().buildTask(this, this::pingServers).delay(20, TimeUnit.SECONDS)
                .repeat(15, TimeUnit.SECONDS).schedule();
        // Discord only allows two description changes per ten minutes
        proxy.getScheduler().buildTask(this, this::describe).delay(1, TimeUnit.MINUTES)
                .repeat(10, TimeUnit.MINUTES).schedule();
    }

    private static String name(String server) {
        return NAMES.getOrDefault(server.toLowerCase(), server);
    }

    private void pingServers() {
        for (var s : proxy.getAllServers()) {
            if (Whitelist.PRIVATE.contains(s.getServerInfo().getName().toLowerCase())) continue;
            s.ping().orTimeout(5, TimeUnit.SECONDS).whenComplete((result, error) -> {
                Bridge b = bridge;
                if (b != null) b.ping(name(s.getServerInfo().getName()), error == null);
            });
        }
    }

    private void describe() {
        Bridge b = bridge;
        if (b == null) return;
        int joined;
        synchronized (everJoined) { joined = everJoined.size(); }
        long minutes = (System.currentTimeMillis() - started) / 60000;
        String now = ZonedDateTime.now(ZoneId.of("America/Chicago"))
                .format(DateTimeFormatter.ofPattern("EEE, d MMM yyyy h:mm a z", java.util.Locale.US));
        b.describe(proxy.getPlayerCount() + "/" + proxy.getConfiguration().getShowMaxPlayers() + " players online | "
                + joined + " unique players ever joined | Network online for "
                + (minutes < 120 ? minutes + " minutes" : minutes / 60 + " hours") + " | Last update: " + now);
    }

    private void loadPlayers() {
        try {
            if (!Files.exists(playersFile)) return;
            synchronized (everJoined) {
                for (String line : Files.readAllLines(playersFile)) {
                    if (!line.isBlank()) everJoined.add(UUID.fromString(line.trim()));
                }
            }
        } catch (Exception e) {
            log.warning("LettuceDiscord: could not read " + playersFile + ": " + e.getMessage());
        }
    }

    @Subscribe
    public void onLogin(PostLoginEvent event) {
        synchronized (everJoined) {
            if (!everJoined.add(event.getPlayer().getUniqueId())) return;
            try {
                Files.write(playersFile, everJoined.stream().map(UUID::toString).toList());
            } catch (java.io.IOException e) {
                log.warning("LettuceDiscord: could not save " + playersFile + ": " + e.getMessage());
            }
        }
    }

    @Subscribe
    public void onChat(PlayerChatEvent event) {
        Bridge b = bridge;
        if (b == null || event.getResult() != null && !event.getResult().isAllowed()) return;
        var player = event.getPlayer();
        var server = player.getCurrentServer();
        if (server.isEmpty() || Whitelist.PRIVATE.contains(server.get().getServerInfo().getName().toLowerCase())) return;
        String prefix = "";
        try {
            var user = net.luckperms.api.LuckPermsProvider.get().getUserManager().getUser(player.getUniqueId());
            if (user != null) {
                var meta = user.getCachedData().getMetaData();
                if ("true".equalsIgnoreCase(meta.getMetaValue("lettucechat-muted"))) return;
                if (meta.getPrefix() != null) prefix = meta.getPrefix();
            }
        } catch (Throwable ignored) { } // no LuckPerms, no prefix
        b.chat(name(server.get().getServerInfo().getName()), prefix, player.getUsername(), event.getMessage());
    }

    private void toGame(Bridge.Incoming in) {
        Component line = Component.text("[", NamedTextColor.DARK_GRAY)
                .append(Component.text("Discord", TextColor.color(0x5865F2)));
        if (!in.role().isEmpty()) {
            line = line.append(Component.text(" | ", NamedTextColor.DARK_GRAY)).append(Component.text(in.role(),
                    in.color() == 0 ? NamedTextColor.GRAY : TextColor.color(in.color())));
        }
        line = line.append(Component.text("] ", NamedTextColor.DARK_GRAY))
                .append(Component.text(in.name() + " \u00bb " + in.text(), NamedTextColor.WHITE));
        for (var p : proxy.getAllPlayers()) p.sendMessage(line);
    }

    @Subscribe
    public void onShutdown(ProxyShutdownEvent event) {
        Bridge b = bridge;
        if (b != null) {
            try {
                b.send("\uD83D\uDED1 **Lettuce MC** is offline");
            } catch (RuntimeException e) {
                log.warning("LettuceDiscord: could not post the offline notice: " + e.getMessage());
            }
        }
        disconnect();
    }

    private synchronized void disconnect() {
        if (gateway != null) gateway.stop();
        if (workers != null) workers.shutdown();
        if (bridgeQueue != null) bridgeQueue.shutdown();
        gateway = null;
        workers = null;
        bridge = null;
    }

    private synchronized void load() {
        disconnect();
        problem = "";
        try {
            if (!Files.exists(configFile)) {
                Files.createDirectories(configFile.getParent());
                Files.writeString(configFile, DEFAULT_CONFIG);
            }
            Properties p = read(configFile);
            String token = p.getProperty("bot-token", "").trim();
            String guild = p.getProperty("guild-id", "").trim();
            String owner = p.getProperty("owner-id", "").trim();
            enforce = Boolean.parseBoolean(p.getProperty("enforce-whitelist", "false").trim());
            if (token.isEmpty() || !guild.matches("\\d{15,22}") || !owner.matches("\\d{15,22}")) {
                problem = "set bot-token, guild-id and owner-id in " + configFile + ", then /lettucediscord reload";
                log.warning("LettuceDiscord: " + problem);
                return;
            }
            workers = Executors.newFixedThreadPool(2, r -> {
                Thread t = new Thread(r, "LettuceDiscord-Worker");
                t.setDaemon(true);
                return t;
            });
            DiscordApi api = new DiscordApi("https://discord.com/api/v10", token);
            Tickets tickets = new Tickets(api, guild, owner, workers, whitelist, log);
            String chat = p.getProperty("chat-channel-id", "").trim();
            List<String> status = new ArrayList<>();
            for (String id : p.getProperty("status-channel-ids", "").split(",")) {
                if (id.trim().matches("\\d{15,22}")) status.add(id.trim());
            }
            bridgeQueue = Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "LettuceDiscord-Bridge");
                t.setDaemon(true);
                return t;
            });
            Bridge b = new Bridge(api, chat.matches("\\d{15,22}") ? chat : "", status, this::toGame, bridgeQueue, log);
            bridge = b;
            // server messages (512) and their text (32768), only if chat is on
            int intents = chat.isEmpty() ? 0 : 512 | 32768;
            gateway = new Gateway("wss://gateway.discord.gg/?v=10&encoding=json", token, intents, (type, d) -> {
                if (type.equals("MESSAGE_CREATE")) b.onMessage(d);
                else tickets.onEvent(type, d);
            }, log);
            gateway.start();
        } catch (Exception e) {
            problem = "could not start: " + e.getMessage();
            log.warning("LettuceDiscord: " + problem);
        }
    }

    private static Properties read(Path file) throws java.io.IOException {
        Properties p = new Properties();
        try (Reader in = Files.newBufferedReader(file)) { p.load(in); }
        return p;
    }

    private void lobbyWhitelist(String name) {
        if (!name.matches("[A-Za-z0-9_]{3,16}")) return; // it goes into a server console
        try {
            String command = read(configFile).getProperty("whitelist-command", "whitelist add %name%").trim();
            if (command.isEmpty()) return;
            whitelist(command.replace("%name%", name)).join();
        } catch (Exception e) {
            log.warning("LettuceDiscord: Lobby whitelist for " + name + " failed: " + e.getMessage());
        }
    }

    private static boolean hasAny(com.velocitypowered.api.proxy.Player p) {
        return Whitelist.SERVERS.stream().anyMatch(s -> p.hasPermission(ProxyWhitelist.NODE + s));
    }

    @Subscribe
    public void onWhitelistLogin(LoginEvent event) {
        if (enforce && !hasAny(event.getPlayer())) {
            event.setResult(ResultedEvent.ComponentResult.denied(
                    Component.text("You're not whitelisted. Open a ticket in the Discord.")));
        }
    }

    @Subscribe
    public void onWhitelistConnect(ServerPreConnectEvent event) {
        var target = event.getResult().getServer();
        if (!enforce || target.isEmpty()) return;
        var p = event.getPlayer();
        if (p.hasPermission(ProxyWhitelist.NODE + target.get().getServerInfo().getName().toLowerCase())) return;
        if (event.getPreviousServer() == null) { // joining the network: put them somewhere they can be
            for (String s : Whitelist.SERVERS) {
                var other = proxy.getServer(s);
                if (other.isPresent() && p.hasPermission(ProxyWhitelist.NODE + s)) {
                    event.setResult(ServerPreConnectEvent.ServerResult.allowed(other.get()));
                    return;
                }
            }
        }
        event.setResult(ServerPreConnectEvent.ServerResult.denied());
        p.sendMessage(Component.text("You can't join that server."));
    }

    /** /lwl <player[,player]> <server[,server]|public|all|none> */
    private final class WhitelistCommand implements SimpleCommand {
        @Override
        public boolean hasPermission(Invocation inv) {
            return inv.source().hasPermission("lettucediscord.admin");
        }

        @Override
        public List<String> suggest(Invocation inv) {
            String[] args = inv.arguments();
            if (args.length > 2) return List.of();
            String typed = args.length == 0 ? "" : args[args.length - 1];
            String done = typed.substring(0, typed.lastIndexOf(',') + 1);
            List<String> options = new ArrayList<>();
            if (args.length <= 1) proxy.getAllPlayers().forEach(p -> options.add(p.getUsername()));
            else {
                options.addAll(Whitelist.SERVERS);
                if (done.isEmpty()) options.addAll(List.of("public", "all", "none"));
            }
            return options.stream().map(o -> done + o).filter(o -> o.toLowerCase().startsWith(typed.toLowerCase())).toList();
        }

        @Override
        public void execute(Invocation inv) {
            String[] args = inv.arguments();
            var src = inv.source();
            Set<String> servers = new java.util.LinkedHashSet<>();
            for (String s : args.length == 2 ? args[1].toLowerCase().split(",") : new String[0]) {
                if (s.equals("all")) servers.addAll(Whitelist.SERVERS);
                else if (s.equals("public")) Whitelist.SERVERS.stream()
                        .filter(x -> !Whitelist.PRIVATE.contains(x)).forEach(servers::add);
                else if (Whitelist.SERVERS.contains(s)) servers.add(s);
                else if (!s.equals("none")) {
                    src.sendMessage(Component.text("Unknown server: " + s));
                    return;
                }
            }
            if (args.length != 2) {
                src.sendMessage(Component.text("/lwl <player[,player]> <server[,server]|public|all|none>"));
                return;
            }
            proxy.getScheduler().buildTask(LettuceDiscord.this, () -> {
                for (String name : args[0].split(",")) {
                    try {
                        whitelist.set(name, servers, null);
                        src.sendMessage(Component.text(name + ": " + (servers.isEmpty() ? "removed" : String.join(", ", servers))));
                    } catch (RuntimeException e) {
                        src.sendMessage(Component.text(name + " failed: " + e.getMessage()));
                    }
                }
            }).schedule();
        }
    }

    /** Types a command into the Lobby console, using the panel login LettuceSleep already has. */
    private CompletableFuture<Void> whitelist(String command) {
        try {
            Properties p = read(sleepConfig);
            String url = p.getProperty("panel-url", "").trim().replaceAll("/+$", "");
            String key = p.getProperty("api-key", "").trim();
            String lobby = p.getProperty("server.lobby", "").trim();
            if (url.isEmpty() || key.isEmpty() || lobby.isEmpty()) {
                throw new IllegalStateException("panel-url, api-key or server.lobby is missing in " + sleepConfig);
            }
            JsonObject body = new JsonObject();
            body.addProperty("command", command);
            HttpRequest req = HttpRequest.newBuilder(URI.create(url + "/api/client/servers/"
                            + URLEncoder.encode(lobby, StandardCharsets.UTF_8) + "/command"))
                    .timeout(Duration.ofSeconds(10))
                    .header("Authorization", "Bearer " + key)
                    .header("Accept", "application/json")
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
                    .build();
            return HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(10)).build()
                    .sendAsync(req, HttpResponse.BodyHandlers.discarding()).thenAccept(res -> {
                        if (res.statusCode() / 100 != 2) {
                            throw new IllegalStateException("panel returned HTTP " + res.statusCode());
                        }
                    });
        } catch (Exception e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    /** /lettucediscord status | reload */
    private final class AdminCommand implements SimpleCommand {
        @Override
        public boolean hasPermission(Invocation inv) {
            return inv.source().hasPermission("lettucediscord.admin");
        }

        @Override
        public List<String> suggest(Invocation inv) {
            String[] args = inv.arguments();
            if (args.length > 1) return List.of();
            String typed = args.length == 0 ? "" : args[0].toLowerCase();
            return List.of("status", "reload").stream().filter(o -> o.startsWith(typed)).toList();
        }

        @Override
        public void execute(Invocation inv) {
            if (inv.arguments().length > 0 && inv.arguments()[0].equalsIgnoreCase("reload")) {
                load();
            }
            String state = gateway == null ? problem : gateway.status;
            inv.source().sendMessage(Component.text("LettuceDiscord: " + state + "  (/lettucediscord status | reload)"));
        }
    }
}
