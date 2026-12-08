package xyz.foldedlettuce.lettucediscord;

import com.google.gson.JsonObject;
import com.google.inject.Inject;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.command.CommandExecuteEvent;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.event.player.ServerConnectedEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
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
import xyz.foldedlettuce.common.ChatFilter;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.node.NodeType;
import net.luckperms.api.node.types.MetaNode;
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
            # true = players must link a Discord account (they get a code when they try to join)
            require-link=true
            discord-invite=https://discord.gg/d64rvFjv9b
            # private staff channels: everything (chat, commands, joins), and just moderation and abusable commands
            log-channel-id=
            staff-channel-id=
            # LuckPerms group to private Discord role ID, like unit-sup:123,section-sup:456
            rank-roles=
            # shown at the top of the welcome message
            client-versions=Java 1.9 to the newest release, and current Bedrock
            # run on the Lobby when you press "Approve & whitelist"
            whitelist-command=whitelist add %name%
            """;

    private final ProxyServer proxy;
    private final Path configFile, sleepConfig;
    private final Logger log = Logger.getLogger("LettuceDiscord");
    private volatile Gateway gateway;
    private ExecutorService workers, bridgeQueue;
    private String problem = "";
    private volatile boolean enforce, requireLink;
    private volatile String invite = INVITE;
    private static final String INVITE = "https://discord.gg/d64rvFjv9b";
    private final LinkCodes codes = new LinkCodes();
    private final ProxyWhitelist whitelist;
    private volatile Bridge bridge;
    private volatile LogChannel everything, important;
    private volatile Sync sync;
    private volatile AuditLog auditLog;
    private volatile Welcome welcome;
    private volatile PlayerBoard board;
    private final PlayerStats stats;
    private final ChatFilter filter = new ChatFilter();
    private final Path filterFile;
    private final Path dataDir;
    private final java.util.Map<String, Integer> counts = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Map<String, Boolean> online = new java.util.concurrent.ConcurrentHashMap<>();
    private static final MinecraftChannelIdentifier EVENTS = MinecraftChannelIdentifier.create("lettuce", "event");
    private final Path playersFile;
    private final Set<UUID> everJoined = new HashSet<>();
    private final long started = System.currentTimeMillis();
    private static final java.util.Map<String, String> NAMES = java.util.Map.of(
            "lobby", "Lobby", "games", "Games", "survival1", "Survival 1", "survival2", "Survival 2",
            "skyblock", "Skyblock", "creative", "Creative");

    @Inject
    public LettuceDiscord(ProxyServer proxy, @DataDirectory Path dataDir) {
        this.proxy = proxy;
        this.dataDir = dataDir;
        this.configFile = dataDir.resolve("config.properties");
        this.playersFile = dataDir.resolve("players.txt");
        this.whitelist = new ProxyWhitelist(proxy, dataDir.resolve("links.properties"), this::lobbyWhitelist);
        this.stats = new PlayerStats(dataDir.resolve("stats.properties"), log);
        this.filterFile = dataDir.toAbsolutePath().getParent().resolve("lettucechat").resolve("filter.txt");
        this.whitelist.audit = line -> {
            LogChannel to = important;
            if (to != null) to.add(line);
        };
        this.sleepConfig = dataDir.toAbsolutePath().getParent().resolve("lettucesleep").resolve("config.properties");
    }

    @Subscribe
    public void onInit(ProxyInitializeEvent event) {
        var cm = proxy.getCommandManager();
        cm.register(cm.metaBuilder("lettucediscord").plugin(this).build(), new AdminCommand());
        cm.register(cm.metaBuilder("lwl").plugin(this).build(), new WhitelistCommand());
        cm.register(cm.metaBuilder("ban").plugin(this).build(), new BanCommand(true));
        cm.register(cm.metaBuilder("unban").plugin(this).build(), new BanCommand(false));
        proxy.getChannelRegistrar().register(EVENTS);
        load();
        loadPlayers();
        proxy.getScheduler().buildTask(this, () -> {
            if (everything == null) return;
            StringBuilder list = new StringBuilder();
            proxy.getPluginManager().getPlugins().forEach(pl -> pl.getDescription().getName()
                    .filter(n -> n.startsWith("Lettuce"))
                    .ifPresent(n -> list.append(' ').append(n).append(' ').append(pl.getDescription().getVersion().orElse("?"))));
            everything.add("Proxy started with" + list);
        }).delay(3, TimeUnit.SECONDS).schedule();
        proxy.getScheduler().buildTask(this, () -> {
            if (everything != null) everything.flush();
            if (important != null) important.flush();
            if (auditLog != null) auditLog.flush();
        }).delay(5, TimeUnit.SECONDS).repeat(3, TimeUnit.SECONDS).schedule();
        proxy.getScheduler().buildTask(this, () -> {
            if (sync != null) sync.run(whitelist.links());
        }).delay(30, TimeUnit.SECONDS).repeat(30, TimeUnit.SECONDS).schedule();
        proxy.getScheduler().buildTask(this, () -> {
            if (welcome != null) welcome.refresh();
            if (board != null) board.refresh();
        }).delay(25, TimeUnit.SECONDS).repeat(1, TimeUnit.MINUTES).schedule();
        proxy.getAllPlayers().forEach(p -> stats.join(p.getUniqueId(), p.getUsername(), System.currentTimeMillis() / 1000));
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
            s.ping().orTimeout(5, TimeUnit.SECONDS).whenComplete((result, error) -> {
                String id = s.getServerInfo().getName().toLowerCase();
                Boolean was = online.put(id, error == null);
                if (was != null && was != (error == null) && everything != null) {
                    everything.add(name(id) + (error == null ? " is online" : " is offline"));
                }
                if (error == null) {
                    counts.put(id, s.getPlayersConnected().size());
                }
                Bridge b = bridge;
                if (b != null && !Whitelist.PRIVATE.contains(id)) b.ping(name(id), error == null);
            });
        }
    }

    private int publicPlayers() {
        return (int) proxy.getAllPlayers().stream().filter(p -> p.getCurrentServer()
                .map(c -> !Whitelist.PRIVATE.contains(c.getServerInfo().getName().toLowerCase())).orElse(false)).count();
    }

    private String liveStats() {
        StringBuilder out = new StringBuilder("\uD83D\uDFE2 Network online \u00b7 " + publicPlayers() + " playing");
        for (String id : Whitelist.SERVERS) {
            if (Whitelist.PRIVATE.contains(id) || proxy.getServer(id).isEmpty()) continue;
            boolean up = online.getOrDefault(id, false);
            int here = proxy.getServer(id).get().getPlayersConnected().size();
            out.append('\n').append(up ? "\uD83D\uDFE2 " : "\uD83D\uDCA4 ").append("**").append(name(id)).append("** ")
                    .append(up ? here + " playing" : "asleep");
        }
        return out.toString();
    }

    private void describe() {
        Bridge b = bridge;
        if (b == null) return;
        int joined;
        synchronized (everJoined) { joined = everJoined.size(); }
        String since = java.time.Instant.ofEpochMilli(started).atZone(ZoneId.of("America/Chicago"))
                .format(DateTimeFormatter.ofPattern("EEE, d MMM h:mm a z", java.util.Locale.US));
        b.describe(publicPlayers() + "/" + proxy.getConfiguration().getShowMaxPlayers() + " players online | "
                + joined + " unique players ever joined | Network online since " + since);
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
        stats.join(event.getPlayer().getUniqueId(), event.getPlayer().getUsername(), System.currentTimeMillis() / 1000);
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
        if (event.getResult() != null && !event.getResult().isAllowed()) return;
        var player = event.getPlayer();
        var server = player.getCurrentServer();
        if (server.isEmpty()) return;
        if (everything != null) {
            everything.add("[" + name(server.get().getServerInfo().getName()) + "] " + player.getUsername() + ": " + event.getMessage());
        }
        String said = event.getMessage();
        if (!player.hasPermission(ChatFilter.BYPASS)) {
            loadFilter();
            var v = filter.chat(player.getUniqueId(), said, System.currentTimeMillis());
            if (v.blocked()) {
                if (v.badWord() && important != null) {
                    important.add("Filter blocked " + player.getUsername() + " on "
                            + name(server.get().getServerInfo().getName()) + ": " + said);
                }
                return;
            }
            said = v.text();
        }
        if (Whitelist.PRIVATE.contains(server.get().getServerInfo().getName().toLowerCase())) return;
        String prefix = "", shown = player.getUsername();
        try {
            var user = net.luckperms.api.LuckPermsProvider.get().getUserManager().getUser(player.getUniqueId());
            if (user != null) {
                var meta = user.getCachedData().getMetaData();
                if ("true".equalsIgnoreCase(meta.getMetaValue("lettucechat-muted"))) return;
                if (meta.getPrefix() != null) prefix = meta.getPrefix();
                String nick = meta.getMetaValue("lettuce-nick");
                if (nick != null) shown = nick;
            }
        } catch (Throwable ignored) { } // no LuckPerms, no prefix
        if (b != null) b.chat(name(server.get().getServerInfo().getName()), prefix, shown, said);
    }

    /** LettuceChat owns the filter file, we just follow it. */
    private void loadFilter() {
        try {
            if (!Files.exists(filterFile)) return;
            String text = Files.readString(filterFile);
            if (!text.equals(filter.source())) filter.load(text);
        } catch (java.io.IOException e) {
            log.warning("LettuceDiscord: could not read " + filterFile + ": " + e.getMessage());
        }
    }

    /** Moderation, plus commands that can be abused. Everything else is only in the full log. */
    private static final Set<String> WATCHED = Set.of("mute", "unmute", "ban", "unban", "banip", "tempbanip", "unbanip",
            "kick", "kickall", "lwl", "op", "deop", "lp", "lpv", "sudo", "give", "item", "i", "gamemode", "gm", "gms",
            "gmc", "gma", "gmsp", "invsee", "eco", "clearinventory", "ci", "kill", "tphere", "tpall");

    @Subscribe
    public void onCommandRun(CommandExecuteEvent event) {
        String command = event.getCommand();
        String who = event.getCommandSource() instanceof Player p ? p.getUsername() : "Console";
        String first = command.split(" ", 2)[0].toLowerCase();
        if (everything != null) everything.add(who + " ran /" + command);
        // "essentials:give" is still /give
        String base = first.substring(first.indexOf(':') + 1);
        if (important != null && (WATCHED.contains(base) || command.toLowerCase().startsWith("duty override"))) {
            important.add(who + " ran /" + command);
        }
    }

    @Subscribe
    public void onSwitch(ServerConnectedEvent event) {
        if (everything != null) {
            everything.add(event.getPlayer().getUsername() + " joined " + name(event.getServer().getServerInfo().getName()));
        }
    }

    @Subscribe
    public void onLeave(DisconnectEvent event) {
        stats.leave(event.getPlayer().getUniqueId(), System.currentTimeMillis() / 1000);
        if (everything != null) everything.add(event.getPlayer().getUsername() + " left");
    }

    /** Deaths and advancements reported by LettuceCore on the backends. */
    @Subscribe
    public void onBackendEvent(PluginMessageEvent event) {
        if (!event.getIdentifier().equals(EVENTS)) return;
        event.setResult(PluginMessageEvent.ForwardResult.handled());
        if (!(event.getSource() instanceof ServerConnection conn)) return; // never trust a client
        String id = conn.getServerInfo().getName().toLowerCase();
        String text = Bridge.plain(new String(event.getData(), StandardCharsets.UTF_8));
        if (everything != null) everything.add("[" + name(id) + "] " + text);
        Bridge b = bridge;
        if (b != null && id.equals("skyblock")) b.say("**[" + name(id) + "]** " + Bridge.escape(text));
    }

    @Subscribe
    public void onBannedLogin(LoginEvent event) {
        Instant end = Sync.until(event.getPlayer().getUniqueId(), Sync.BAN);
        if (end == null) return;
        event.setResult(ResultedEvent.ComponentResult.denied(Component.text("You're banned"
                + (end.equals(Instant.MAX) ? "." : " until " + DateTimeFormatter.ofPattern("MMM d, h:mm a z", java.util.Locale.US)
                .format(end.atZone(ZoneId.of("America/Chicago")))) + " Open a ticket in the Discord to appeal.")));
    }

    /** /ban <player> [time] [reason] and /unban <player>, network wide. */
    private final class BanCommand implements SimpleCommand {
        private final boolean ban;

        BanCommand(boolean ban) { this.ban = ban; }

        @Override
        public boolean hasPermission(Invocation inv) {
            return inv.source().hasPermission("lettucediscord.ban");
        }

        @Override
        public List<String> suggest(Invocation inv) {
            String[] args = inv.arguments();
            String typed = args.length == 0 ? "" : args[args.length - 1].toLowerCase();
            List<String> options = args.length <= 1 ? proxy.getAllPlayers().stream().map(Player::getUsername).toList()
                    : ban && args.length == 2 ? List.of("1h", "1d", "7d", "30d") : List.of();
            return options.stream().filter(o -> o.toLowerCase().startsWith(typed)).toList();
        }

        @Override
        public void execute(Invocation inv) {
            String[] args = inv.arguments();
            var src = inv.source();
            if (args.length == 0) {
                src.sendMessage(Component.text(ban ? "/ban <player> [time like 1h, 7d] [reason]" : "/unban <player>"));
                return;
            }
            boolean timed = args.length > 1 && args[1].matches("\\d{1,4}[mhd]");
            Duration length = null;
            if (timed) {
                long n = Long.parseLong(args[1].substring(0, args[1].length() - 1));
                length = args[1].endsWith("m") ? Duration.ofMinutes(n) : args[1].endsWith("h") ? Duration.ofHours(n) : Duration.ofDays(n);
            }
            Duration lasts = length;
            String reason = String.join(" ", java.util.Arrays.copyOfRange(args, Math.min(args.length, timed ? 2 : 1), args.length));
            proxy.getScheduler().buildTask(LettuceDiscord.this, () -> {
                try {
                    var luckperms = LuckPermsProvider.get();
                    luckperms.getUserManager().modifyUser(whitelist.id(args[0]), user -> {
                        user.data().clear(NodeType.META.predicate(n -> n.getMetaKey().equals(Sync.BAN)));
                        if (!ban) return;
                        var node = MetaNode.builder(Sync.BAN, "true");
                        if (lasts != null) node.expiry(lasts);
                        user.data().add(node.build());
                    }).join();
                    luckperms.getMessagingService().ifPresent(x -> x.pushUpdate());
                    if (ban) proxy.getPlayer(args[0]).ifPresent(p -> p.disconnect(Component.text(
                            "You've been banned." + (reason.isEmpty() ? "" : " Reason: " + reason))));
                    src.sendMessage(Component.text((ban ? "Banned " : "Unbanned ") + args[0]));
                } catch (RuntimeException e) {
                    src.sendMessage(Component.text("Failed: " + e.getMessage()));
                }
            }).schedule();
        }
    }

    private void toGame(Bridge.Incoming in) {
        if (everything != null) everything.add("[Discord] " + in.name() + ": " + in.text());
        loadFilter();
        if (filter.check(in.text()).blocked()) return;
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
        if (important != null) important.flush();
        if (everything != null) {
            everything.add("Proxy shutting down");
            everything.flush();
        }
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
        sync = null;
        auditLog = null;
        welcome = null;
        board = null;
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
            requireLink = Boolean.parseBoolean(p.getProperty("require-link", "true").trim());
            invite = p.getProperty("discord-invite", INVITE).trim();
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
            everything = new LogChannel(api, channelId(p, "log-channel-id"), log);
            important = new LogChannel(api, channelId(p, "staff-channel-id"), log);
            Welcome w = new Welcome(api, dataDir, this::liveStats, log);
            w.clients = p.getProperty("client-versions", Welcome.DEFAULT_CLIENTS).trim();
            welcome = w;
            tickets.welcome = w::post;
            tickets.verify = (code, discordId) -> {
                var pending = codes.redeem(code, System.currentTimeMillis());
                if (pending == null) return "That code is wrong or has run out. Try joining again for a new one.";
                whitelist.link(pending.id(), pending.name(), discordId);
                LogChannel to = everything;
                if (to != null) to.add(pending.name() + " linked their Discord account (id " + discordId + ")");
                return "\u2705 Linked **" + pending.name().replace("_", "\\_") + "**. Join again. "
                        + "If it says you're not whitelisted, open a **Get Whitelisted** ticket.";
            };
            PlayerBoard players = new PlayerBoard(api, dataDir.resolve("player-board.txt"), () -> whitelist.board(stats), log);
            board = players;
            tickets.board = players;
            Path rolesFile = dataDir.resolve("roles.properties");
            tickets.setup = new Setup(api, guild, whitelist::discordRanks, rolesFile);
            java.util.Map<String, String> ranks = new java.util.HashMap<>();
            for (String pair : p.getProperty("rank-roles", "").split(",")) {
                String[] kv = pair.trim().split(":");
                if (kv.length == 2 && kv[1].trim().matches("\\d{15,22}")) ranks.put(kv[0].trim(), kv[1].trim());
            }
            workers.execute(() -> {
                String other = "";
                try {
                    if (!chat.isEmpty()) other = api.get("/channels/" + chat).getAsJsonObject().get("guild_id").getAsString();
                } catch (RuntimeException e) {
                    log.warning("LettuceDiscord: couldn't find your private server: " + e.getMessage());
                }
                String privateGuild = other;
                sync = new Sync(api, guild, other.equals(guild) ? "" : other, () -> {
                    java.util.Map<String, java.util.Map<String, String>> all = new java.util.HashMap<>();
                    all.put(guild, Setup.saved(rolesFile));
                    // rank-roles in the config is for the private server (or this one if there's only one)
                    all.computeIfAbsent(privateGuild.isEmpty() ? guild : privateGuild, x -> new java.util.HashMap<>()).putAll(ranks);
                    return all;
                }, dataDir.resolve("sync.properties"), log);
            });
            Bridge b = new Bridge(api, chat.matches("\\d{15,22}") ? chat : "", status, this::toGame, bridgeQueue, log);
            b.linked = n -> proxy.getPlayer(n).map(x -> whitelist.links().get(x.getUniqueId()))
                    .filter(id -> id.matches("\\d{15,22}")).orElse(null);
            bridge = b;
            AuditLog audit = new AuditLog(api, guild, () -> Setup.saved(rolesFile).get("admin"), log);
            auditLog = audit;
            gateway = new Gateway("wss://gateway.discord.gg/?v=10&encoding=json", token, AuditLog.INTENTS, (type, d) -> {
                audit.onEvent(type, d);
                if (type.equals("MESSAGE_CREATE")) b.onMessage(d);
                else tickets.onEvent(type, d);
            }, log);
            gateway.start();
        } catch (Exception e) {
            problem = "could not start: " + e.getMessage();
            log.warning("LettuceDiscord: " + problem);
        }
    }

    private static String channelId(Properties p, String key) {
        String id = p.getProperty(key, "").trim();
        return id.matches("\\d{15,22}") ? id : "";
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

    private static boolean hasAny(Player p) {
        return Whitelist.SERVERS.stream().anyMatch(s -> p.hasPermission(ProxyWhitelist.NODE + s));
    }

    @Subscribe
    public void onWhitelistLogin(LoginEvent event) {
        if (!event.getResult().isAllowed()) return; // banned, keep that message
        Player p = event.getPlayer();
        // only while the bot is online, or nobody could use their code
        Gateway bot = gateway;
        if (requireLink && bot != null && bot.status.equals("online") && !p.hasPermission("lettucediscord.link.bypass")
                && !whitelist.links().containsKey(p.getUniqueId())) {
            String code = codes.issue(p.getUniqueId(), p.getUsername(), System.currentTimeMillis());
            event.setResult(ResultedEvent.ComponentResult.denied(Component.text(
                    "Please join the Discord and link your account\n" + invite
                            + "\n\nPress \"Link account\" in #welcome and enter: " + code
                            + "\n(good for 10 minutes)")));
        } else if (enforce && !hasAny(p)) {
            event.setResult(ResultedEvent.ComponentResult.denied(
                    Component.text("You're not whitelisted. Open a ticket in the Discord.\n" + invite)));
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
