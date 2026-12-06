package xyz.foldedlettuce.lettucediscord;

import com.google.gson.JsonObject;
import com.google.inject.Inject;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.event.Subscribe;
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
            # run on the Lobby when you press "Approve & whitelist"
            whitelist-command=whitelist add %name%
            """;

    private final ProxyServer proxy;
    private final Path configFile, sleepConfig;
    private final Logger log = Logger.getLogger("LettuceDiscord");
    private Gateway gateway;
    private ExecutorService workers;
    private String problem = "";

    @Inject
    public LettuceDiscord(ProxyServer proxy, @DataDirectory Path dataDir) {
        this.proxy = proxy;
        this.configFile = dataDir.resolve("config.properties");
        this.sleepConfig = dataDir.toAbsolutePath().getParent().resolve("lettucesleep").resolve("config.properties");
    }

    @Subscribe
    public void onInit(ProxyInitializeEvent event) {
        var cm = proxy.getCommandManager();
        cm.register(cm.metaBuilder("lettucediscord").plugin(this).build(), new AdminCommand());
        load();
    }

    @Subscribe
    public void onShutdown(ProxyShutdownEvent event) {
        disconnect();
    }

    private synchronized void disconnect() {
        if (gateway != null) gateway.stop();
        if (workers != null) workers.shutdown();
        gateway = null;
        workers = null;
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
            String command = p.getProperty("whitelist-command", "whitelist add %name%").trim();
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
            Tickets tickets = new Tickets(new DiscordApi("https://discord.com/api/v10", token), guild, owner, workers,
                    name -> whitelist(command.replace("%name%", name)), log);
            gateway = new Gateway("wss://gateway.discord.gg/?v=10&encoding=json", token, tickets::onEvent, log);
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
