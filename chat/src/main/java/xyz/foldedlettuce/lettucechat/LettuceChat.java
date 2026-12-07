package xyz.foldedlettuce.lettucechat;

import com.google.inject.Inject;
import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.PostLoginEvent;
import com.velocitypowered.api.event.player.PlayerChatEvent;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import com.velocitypowered.api.event.player.ServerConnectedEvent;
import com.velocitypowered.api.event.player.KickedFromServerEvent;
import com.velocitypowered.api.event.proxy.ProxyShutdownEvent;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import java.io.IOException;
import java.lang.reflect.Method;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.logging.Logger;
import java.util.regex.Pattern;
import net.kyori.adventure.text.Component;
import xyz.foldedlettuce.common.Versions;

/**
 * Network chat for Lettuce MC. Copies each chat message to players on the other
 * servers (never cancels or edits chat), and adds network-wide /mute and /unmute
 * backed by a LuckPerms meta key so every server sees the same mute.
 */
public final class LettuceChat {
    static final String MUTE_KEY = "lettucechat-muted";
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_.]{1,32}");
    private static final Pattern DURATION = Pattern.compile("\\d+[smhdwy]");
    private static final Map<String, String> NAMES = Map.of(
            "lobby", "&aLobby",
            "survival1", "&2Survival 1",
            "survival2", "&6Survival 2",
            "skyblock", "&bSkyblock",
            "games", "&cGames",
            "creative", "&dCreative");

    private static final Set<String> PRIVATE = Set.of("survival1", "survival2");

    /** People who haven't been given any server access yet see everything, as before. */
    private static boolean sees(Player p, String server) {
        String s = server.toLowerCase();
        if (!PRIVATE.contains(s) || p.hasPermission("lettuce.server." + s)) return true;
        return java.util.stream.Stream.of("lobby", "games", "skyblock", "creative", "survival1", "survival2")
                .noneMatch(x -> p.hasPermission("lettuce.server." + x));
    }

    private static final Map<String, String> PLAIN = Map.of(
            "lobby", "the Lobby",
            "survival1", "Survival 1",
            "survival2", "Survival 2",
            "skyblock", "Skyblock",
            "games", "Games",
            "creative", "Creative");
    static final String VERSION = "1.22.1";
    private static final Pattern WEBHOOK_URL = Pattern.compile(
            "https://(?:(?:ptb|canary)\\.)?discord(?:app)?\\.com/api/(?:v\\d+/)?webhooks/\\d+/[A-Za-z0-9_-]+(?:\\?.*)?");
    private static final String USER_AGENT =
            "DiscordBot (https://github.com/FoldedLettuce/lettuce-plugins, " + VERSION + ") LettuceChat";

    /** the Games server reports here whether each player is inside a game */
    private static final MinecraftChannelIdentifier IN_GAME = MinecraftChannelIdentifier.create("lettuce", "ingame");
    private final Set<UUID> inGame = ConcurrentHashMap.newKeySet();

    /** players taken off duty by a game, who get it back afterwards. Saved so a proxy restart doesn't forget. */
    private final Map<UUID, String> dutyOwed = new ConcurrentHashMap<>();
    private final Path dutyFile;
    private final Versions versions;

    private final ProxyServer proxy;
    private volatile Filtering filtering;
    private final Set<UUID> online = ConcurrentHashMap.newKeySet();
    // HTTP/1.1 on purpose: a long-lived HTTP/2 connection to Discord/Cloudflare gets dropped while idle and
    // the client keeps trying to reuse it, so every webhook after that fails. 1.1 + retries doesn't have that problem.
    private final HttpClient http = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(10))
            .build();
    /** One Discord server's webhook. Each gets its own thread so a broken one can't hold up the other. */
    private static final class Hook {
        final String label;
        final Path file;
        volatile String url = "";
        volatile boolean failing = false;
        final ExecutorService queue;

        Hook(String label, Path file) {
            this.label = label;
            this.file = file;
            // one thread so messages go out in order (join before switch before leave) and never block the proxy
            this.queue = Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "LettuceChat-Discord-" + label);
                t.setDaemon(true);
                return t;
            });
        }
    }

    /** main = the friends Discord, public = the voice chat Discord. Only join/switch/leave goes to either. */
    private final java.util.List<Hook> hooks;
    private final Logger log = Logger.getLogger("LettuceChat");
    private Object legacy;
    private Method deserialize;
    private Object plainSerializer;
    private Method plainSerialize;

    @Inject
    public LettuceChat(ProxyServer proxy, @DataDirectory Path dataDir) {
        this.proxy = proxy;
        this.dutyFile = dataDir.resolve("duty-restore.txt");
        this.versions = new Versions(dataDir.toAbsolutePath().getParent());
        Path file = dataDir.resolve("discord-webhook.txt");
        Path legacyFile = Path.of("plugins", "lettucechat", "discord-webhook.txt"); // where 1.6.x looked
        this.hooks = java.util.List.of(
                new Hook("main", (!Files.exists(file) && Files.exists(legacyFile)) ? legacyFile : file),
                new Hook("public", dataDir.resolve("discord-webhook-public.txt")));
        try {
            Class<?> c = Class.forName("net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer");
            legacy = c.getMethod("legacyAmpersand").invoke(null);
            deserialize = c.getMethod("deserialize", String.class);
        } catch (Throwable t) {
            log.severe("LettuceChat could not load the text serializer: " + t);
        }
    }

    @Subscribe
    public void onInit(ProxyInitializeEvent event) {
        var cm = proxy.getCommandManager();
        cm.register(cm.metaBuilder("mute").plugin(this).build(), new MuteCommand(true));
        cm.register(cm.metaBuilder("unmute").plugin(this).build(), new MuteCommand(false));
        hooks.forEach(this::loadWebhook);
        loadDutyOwed();
        proxy.getChannelRegistrar().register(IN_GAME);
        cm.register(cm.metaBuilder("duty").plugin(this).build(), new DutyCommand());
        cm.register(cm.metaBuilder("lettucechat").plugin(this).build(), new AdminCommand());
        CommandSpy spy = new CommandSpy(proxy, dutyFile.resolveSibling("commandspy.txt"), log, this::text);
        proxy.getEventManager().register(this, spy);
        cm.register(cm.metaBuilder("cmdspy").plugin(this).build(), spy);
        cm.register(cm.metaBuilder("pversion").aliases("pver").plugin(this).build(), new VersionCommand());
        if (proxy.getPluginManager().getPlugin("tab").isEmpty()) {
            NetworkTab tab = new NetworkTab(proxy, log, s -> {
                try { return text(s); } catch (Exception e) { return Component.text(s); }
            }, this::prefix);
            proxy.getScheduler().buildTask(this, tab::refresh).repeat(400, TimeUnit.MILLISECONDS).schedule();
            log.info("LettuceChat tab list ON");
        } else {
            log.info("LettuceChat tab list off while TAB is installed");
        }
        filtering = new Filtering(proxy, dutyFile.resolveSibling("filter.txt"), log, this::tell);
        filtering.register(this);
        PrivateMessages messages = new PrivateMessages(proxy, dutyFile.getParent(), log, this::tell);
        messages.filter = filtering;
        messages.register(this);
        new Moderation(proxy, dutyFile.getParent(), log, this::tell, messages).register(this);
        new NetworkCommands(proxy, this::tell, messages).register(this);
        log.info("LettuceChat " + VERSION + " ready: network chat + /mute /unmute /duty /sudo /cmdspy /pversion /lettucechat + restart-to-lobby");
    }

    @Subscribe
    public void onShutdown(ProxyShutdownEvent event) {
        // let queued leave messages go out before the proxy exits
        hooks.forEach(h -> h.queue.shutdown());
        try {
            for (Hook h : hooks) h.queue.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException ignored) { }
    }

    @Subscribe
    public void onChat(PlayerChatEvent event) {
        try {
            if (event.getResult() != null && !event.getResult().isAllowed()) return;
            Player sender = event.getPlayer();
            if (isMuted(sender.getUniqueId())) return; // backend blocks it locally, we just don't relay
            Optional<ServerConnection> conn = sender.getCurrentServer();
            if (!conn.isPresent() || deserialize == null) return;
            String from = conn.get().getServerInfo().getName();

            String tag = NAMES.getOrDefault(from.toLowerCase(), "&7" + from);
            String said = filtering == null ? event.getMessage() : filtering.allow(sender, event.getMessage());
            if (said == null) return; // the backend tells them why
            String msg = said.replace("&", "&​"); // no player color codes
            String line = "&8[" + tag + "&8] " + prefix(sender) + shownName(sender) + "&7: &f" + msg;
            Component out = text(line);

            for (RegisteredServer server : proxy.getAllServers()) {
                if (server.getServerInfo().getName().equalsIgnoreCase(from)) continue;
                for (Player p : server.getPlayersConnected()) if (sees(p, from)) p.sendMessage(out);
            }
        } catch (Throwable t) {
            log.warning("LettuceChat failed to relay a message: " + t);
        }
    }

    // ---------- Discord join / switch / leave ----------

    /** Reads the webhook URL file. Returns a one-line status for the console / command. */
    private String loadWebhook(Hook hook) {
        try {
            if (!Files.exists(hook.file)) {
                Files.createDirectories(hook.file.getParent());
                Files.writeString(hook.file, "");
            }
            String found = "";
            for (String line : Files.readAllLines(hook.file, StandardCharsets.UTF_8)) {
                // tolerate a BOM, stray quotes/spaces and # comments from editing the file by hand
                String s = line.replace("﻿", "").replace("​", "").trim();
                if (s.length() >= 2 && (s.startsWith("\"") && s.endsWith("\"") || s.startsWith("'") && s.endsWith("'")))
                    s = s.substring(1, s.length() - 1).trim();
                if (s.isEmpty() || s.startsWith("#")) continue;
                found = s;
                break;
            }
            String status;
            if (found.isEmpty()) {
                hook.url = "";
                status = "no webhook set. Put a Discord webhook URL in " + hook.file.toAbsolutePath() + " then run /lettucechat reload";
            } else if (!WEBHOOK_URL.matcher(found).matches()) {
                hook.url = "";
                status = "the line in " + hook.file.toAbsolutePath() + " doesn't look like a Discord webhook URL, Discord messages to it are OFF";
                log.warning("LettuceChat (" + hook.label + "): " + status);
                return status;
            } else {
                hook.url = found;
                hook.failing = false;
                status = "Discord join/switch/leave messages ON";
            }
            log.info("LettuceChat (" + hook.label + "): " + status);
            return status;
        } catch (Exception e) {
            log.warning("LettuceChat could not read " + hook.file + ": " + e);
            return "could not read " + hook.file + ": " + e;
        }
    }

    private static String plain(String server) {
        return PLAIN.getOrDefault(server.toLowerCase(), server);
    }

    @Subscribe
    public void onConnected(ServerConnectedEvent event) {
        try {
            Player p = event.getPlayer();
            String to = event.getServer().getServerInfo().getName();
            // first server of the session = a join. Uses Velocity's own previous-server info so a stale entry
            // in our set can't turn a join into a "went to" (or the other way round).
            boolean first = event.getPreviousServer().isEmpty();
            online.add(p.getUniqueId());
            String tag = NAMES.getOrDefault(to.toLowerCase(), "&7" + to);
            if (vanished(p.getUniqueId())) return;
            if (first) {
                post(p, p.getUsername() + " joined the server", 0x57F287);
                broadcast("&8[&a+&8] &f" + p.getUsername() + " &7joined the server", "lobby");
            } else {
                boolean lobby = to.equalsIgnoreCase("lobby");
                String where = lobby ? "went back to the Lobby" : "went to " + plain(to);
                if (!PRIVATE.contains(to.toLowerCase())) post(p, p.getUsername() + " " + where, 0x5865F2);
                broadcast("&8[&b\u2192&8] &f" + p.getUsername() + " &7"
                        + (lobby ? "went back to the " : "went to ") + tag, to);
            }
        } catch (Throwable t) {
            log.warning("LettuceChat join message failed: " + t);
        }
    }

    @Subscribe
    public void onDisconnect(DisconnectEvent event) {
        try {
            Player p = event.getPlayer();
            if (online.remove(p.getUniqueId()) && !vanished(p.getUniqueId())) {
                post(p, p.getUsername() + " left the server", 0xED4245);
                broadcast("&8[&c-&8] &f" + p.getUsername() + " &7left the server", "lobby");
            }
        } catch (Throwable t) {
            log.warning("LettuceChat leave message failed: " + t);
        }
    }

    // ---------- restart redirect ----------

    /** Where players go when their server restarts, in order. First one that's up wins. */
    private static final java.util.List<String> FALLBACKS = java.util.List.of("lobby", "games");

    /** When a backend restarts, send its players to the Lobby (or Games if the Lobby is down) instead of kicking them off the network. */
    @Subscribe
    public void onKicked(KickedFromServerEvent event) {
        try {
            if (event.kickedDuringServerConnect()) return;
            String from = event.getServer().getServerInfo().getName();
            String reason = event.getServerKickReason().map(this::plainText).orElse("").toLowerCase();
            if (!reason.contains("lettuce-restart") && !reason.contains("server closed") && !reason.contains("restart")) return;
            RegisteredServer target = null;
            for (String name : FALLBACKS) {
                if (name.equalsIgnoreCase(from)) continue;
                Optional<RegisteredServer> s = proxy.getServer(name);
                if (s.isPresent() && isUp(s.get())) { target = s.get(); break; }
            }
            if (target == null) return;
            String to = target.getServerInfo().getName();
            String who = from.equalsIgnoreCase("lobby") ? "The Lobby" : plain(from);
            event.setResult(KickedFromServerEvent.RedirectPlayer.create(target,
                    text("&e" + who + " is restarting, sent you to " + plain(to) + ".")));
            log.info("Sent " + event.getPlayer().getUsername() + " to " + to + " (" + from + " restarting)");
        } catch (Throwable t) {
            log.warning("LettuceChat restart redirect failed: " + t);
        }
    }

    /** Quick ping so we don't redirect people into a server that's also down. */
    private static boolean isUp(RegisteredServer s) {
        try {
            s.ping().get(1500, java.util.concurrent.TimeUnit.MILLISECONDS);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private String plainText(Component c) {
        try {
            if (plainSerializer == null) {
                Class<?> k = Class.forName("net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer");
                plainSerializer = k.getMethod("plainText").invoke(null);
                plainSerialize = k.getMethod("serialize", Component.class);
            }
            return (String) plainSerialize.invoke(plainSerializer, c);
        } catch (Throwable t) {
            return String.valueOf(c);
        }
    }

    private void broadcast(String legacyText, String about) {
        try {
            Component c = text(legacyText);
            for (RegisteredServer server : proxy.getAllServers())
                for (Player pl : server.getPlayersConnected()) if (sees(pl, about)) pl.sendMessage(c);
        } catch (Throwable t) {
            log.warning("LettuceChat broadcast failed: " + t);
        }
    }

    private void post(Player p, String text, int color) {
        try {
            String json = embed(text, color, "https://mc-heads.net/avatar/" + p.getUniqueId() + "/64");
            for (Hook h : hooks) {
                if (!h.url.isEmpty()) h.queue.execute(() -> deliver(h, json));
            }
        } catch (Throwable t) {
            log.warning("LettuceChat could not queue a Discord message: " + t);
        }
    }

    private static String embed(String text, int color, String icon) {
        return "{\"username\":\"Lettuce MC\",\"allowed_mentions\":{\"parse\":[]},"
                + "\"embeds\":[{\"color\":" + color + ",\"author\":{\"name\":" + quote(text)
                + ",\"icon_url\":" + quote(icon) + "},\"timestamp\":" + quote(Instant.now().toString()) + "}]}";
    }

    /**
     * Sends one webhook message, retrying network errors, Discord 5xx and rate limits.
     * Runs on the Discord thread. Returns a short result for /lettucechat test.
     */
    private String deliver(Hook hook, String json) {
        String url = hook.url;
        if (url.isEmpty()) return "no webhook set";
        URI uri;
        try {
            uri = URI.create(url + (url.contains("?") ? "&" : "?") + "wait=true"); // makes Discord report real errors
        } catch (IllegalArgumentException e) {
            return fail(hook, "webhook URL is malformed: " + e.getMessage());
        }
        HttpRequest req = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(15))
                .header("Content-Type", "application/json")
                .header("User-Agent", USER_AGENT)
                .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                .build();
        String last = "";
        for (int attempt = 1; attempt <= 4; attempt++) {
            try {
                HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
                int code = res.statusCode();
                if (code >= 200 && code < 300) {
                    if (hook.failing) log.info("LettuceChat: " + hook.label + " Discord webhook is working again");
                    hook.failing = false;
                    return "OK (HTTP " + code + ")";
                }
                last = "HTTP " + code + " " + shorten(res.body());
                if (code == 429) { sleep(retryAfterMs(res)); continue; }
                if (code >= 500) { sleep(1000L * attempt); continue; }
                String hint = (code == 401 || code == 404)
                        ? " (that webhook was deleted or the URL is wrong. Make a new one in Discord, put it in "
                          + hook.file + ", then /lettucechat reload)"
                        : (code == 403 ? " (blocked by Discord/Cloudflare, check the proxy's outbound IP)" : "");
                return fail(hook, last + hint);
            } catch (IOException e) {
                last = e.getClass().getSimpleName() + ": " + e.getMessage();
                sleep(1000L * attempt);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return fail(hook, "interrupted");
            }
        }
        return fail(hook, "gave up after 4 tries, last error: " + last);
    }

    private String fail(Hook hook, String why) {
        hook.failing = true;
        log.warning("LettuceChat " + hook.label + " Discord webhook failed: " + why);
        return "FAILED: " + why;
    }

    private static long retryAfterMs(HttpResponse<?> res) {
        try {
            double s = Double.parseDouble(res.headers().firstValue("Retry-After").orElse("1"));
            return Math.min(10_000L, Math.max(250L, (long) (s * 1000)));
        } catch (NumberFormatException e) {
            return 1000L;
        }
    }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    private static String shorten(String body) {
        if (body == null) return "";
        body = body.replaceAll("\\s+", " ").trim();
        return body.length() > 200 ? body.substring(0, 200) + "..." : body;
    }

    static String quote(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                case '\r' -> b.append("\\r");
                case '\t' -> b.append("\\t");
                default -> {
                    if (c < 0x20) b.append(String.format("\\u%04x", (int) c));
                    else b.append(c);
                }
            }
        }
        return b.append('"').toString();
    }

    private Component text(String legacyText) throws Exception {
        return (Component) deserialize.invoke(legacy, legacyText);
    }

    private void tell(CommandSource to, String legacyText) {
        try { to.sendMessage(text(legacyText)); } catch (Throwable ignored) { }
    }

    private static Object meta(UUID id) {
        var user = net.luckperms.api.LuckPermsProvider.get().getUserManager().getUser(id);
        return user == null ? null : user.getCachedData().getMetaData();
    }

    private static String metaValue(UUID id, String key) {
        try {
            var user = net.luckperms.api.LuckPermsProvider.get().getUserManager().getUser(id);
            return user == null ? null : user.getCachedData().getMetaData().getMetaValue(key);
        } catch (Throwable t) {
            return null;
        }
    }

    static boolean vanished(UUID id) {
        return "true".equals(metaValue(id, "lettuce-vanished"));
    }

    /** Their nickname if they set one with /nick, otherwise their username. */
    static String shownName(Player p) {
        String nick = metaValue(p.getUniqueId(), "lettuce-nick");
        return nick == null ? p.getUsername() : nick;
    }

    static boolean isMuted(UUID id) {
        try {
            Object m = meta(id);
            if (m == null) return false;
            return "true".equalsIgnoreCase(((net.luckperms.api.cacheddata.CachedMetaData) m).getMetaValue(MUTE_KEY));
        } catch (Throwable t) {
            return false;
        }
    }

    private String prefix(Player p) {
        try {
            Object m = meta(p.getUniqueId());
            if (m == null) return "";
            String pre = ((net.luckperms.api.cacheddata.CachedMetaData) m).getPrefix();
            return pre == null ? "" : pre;
        } catch (Throwable t) {
            return "";
        }
    }

    private static java.util.List<String> matching(java.util.List<String> options, String[] args) {
        String typed = args.length == 0 ? "" : args[args.length - 1].toLowerCase();
        return options.stream().filter(o -> o.toLowerCase().startsWith(typed)).toList();
    }

    private final class MuteCommand implements SimpleCommand {
        private final boolean mute;
        MuteCommand(boolean mute) { this.mute = mute; }

        @Override
        public java.util.List<String> suggest(Invocation inv) {
            String[] args = inv.arguments();
            if (args.length <= 1) {
                return matching(proxy.getAllPlayers().stream().map(Player::getUsername).toList(), args);
            }
            return mute && args.length == 2 ? matching(java.util.List.of("30m", "2h", "1d", "1w"), args) : java.util.List.of();
        }

        @Override
        public boolean hasPermission(Invocation inv) {
            return inv.source().hasPermission("lettucechat.mute");
        }

        @Override
        public void execute(Invocation inv) {
            CommandSource src = inv.source();
            String[] args = inv.arguments();
            if (args.length < 1 || !NAME.matcher(args[0]).matches()) {
                tell(src, mute ? "&cUsage: /mute <player> [time like 30m, 2h, 1d]" : "&cUsage: /unmute <player>");
                return;
            }
            String target = args[0];
            var cm = proxy.getCommandManager();
            var console = proxy.getConsoleCommandSource();
            if (mute) {
                if (args.length >= 2 && !DURATION.matcher(args[1]).matches()) {
                    tell(src, "&cTime must look like 30m, 2h, 1d or 1w.");
                    return;
                }
                // clear any old mute first, then set the new one, in order
                String cmd = args.length >= 2
                        ? "lpv user " + target + " meta settemp " + MUTE_KEY + " true " + args[1]
                        : "lpv user " + target + " meta set " + MUTE_KEY + " true";
                cm.executeAsync(console, "lpv user " + target + " meta unset " + MUTE_KEY)
                        .thenCompose(x -> cm.executeAsync(console, "lpv user " + target + " meta unsettemp " + MUTE_KEY))
                        .thenCompose(x -> cm.executeAsync(console, cmd));
                tell(src, "&aMuted &f" + target + (args.length >= 2 ? " &afor &f" + args[1] : " &auntil unmuted") + "&a on every server.");
            } else {
                cm.executeAsync(console, "lpv user " + target + " meta unset " + MUTE_KEY)
                        .thenCompose(x -> cm.executeAsync(console, "lpv user " + target + " meta unsettemp " + MUTE_KEY));
                tell(src, "&aUnmuted &f" + target + "&a.");
            }
            log.info((src instanceof Player pl ? pl.getUsername() : "Console") + " ran " + (mute ? "mute " : "unmute ") + String.join(" ", args));
        }
    }

    /** Tells admins about newer proxy plugin releases a few seconds after they join the network. */
    @Subscribe
    public void onAdminLogin(PostLoginEvent event) {
        Player p = event.getPlayer();
        proxy.getScheduler().buildTask(this, () -> {
            if (p.isActive() && p.hasPermission(Versions.PERMISSION)) showVersions(p, false);
        }).delay(5, TimeUnit.SECONDS).schedule();
    }

    /** asked = /pversion, which lists everything. On join only outdated plugins are mentioned. */
    private void showVersions(CommandSource to, boolean asked) {
        var running = new TreeMap<String, String>();
        for (var plugin : proxy.getPluginManager().getPlugins()) {
            var about = plugin.getDescription();
            String name = about.getName().orElse("");
            if (name.startsWith("Lettuce")) running.put(name, about.getVersion().orElse("0"));
        }
        versions.check(running, asked).thenAccept(report -> {
            if (asked) {
                tell(to, "&a&lLettuce plugins on the proxy");
                report.all().forEach(line -> tell(to, line));
                if (!report.error().isEmpty()) tell(to, "&cUpdate check failed: " + report.error());
            } else if (!report.outdated().isEmpty()) {
                tell(to, "&e&lLettuce update needed on the proxy");
                report.outdated().forEach(line -> tell(to, line));
            } else if (!report.error().isEmpty()) {
                log.warning("Update check failed: " + report.error());
            }
            if (!report.outdated().isEmpty()) tell(to, "&7Run &faup update&7 in the proxy console, then restart it.");
        });
    }

    /** /pversion. Takes no arguments. */
    private final class VersionCommand implements SimpleCommand {
        @Override
        public boolean hasPermission(Invocation inv) {
            return inv.source().hasPermission(Versions.PERMISSION);
        }

        @Override
        public java.util.List<String> suggest(Invocation inv) {
            return java.util.List.of();
        }

        @Override
        public void execute(Invocation inv) {
            showVersions(inv.source(), true);
        }
    }

    /** /lettucechat reload | test | status. Console can always run it. */
    private final class AdminCommand implements SimpleCommand {
        @Override
        public boolean hasPermission(Invocation inv) {
            return inv.source().hasPermission("lettucechat.admin");
        }

        @Override
        public java.util.List<String> suggest(Invocation inv) {
            return inv.arguments().length <= 1
                    ? matching(java.util.List.of("reload", "test", "status"), inv.arguments())
                    : java.util.List.of();
        }

        @Override
        public void execute(Invocation inv) {
            CommandSource src = inv.source();
            String sub = inv.arguments().length > 0 ? inv.arguments()[0].toLowerCase() : "status";
            switch (sub) {
                case "reload" -> hooks.forEach(h -> tell(src, "&aLettuceChat " + h.label + ": &f" + loadWebhook(h)));
                case "test" -> {
                    String who = src instanceof Player pl ? pl.getUsername() : "Console";
                    String icon = src instanceof Player pl
                            ? "https://mc-heads.net/avatar/" + pl.getUniqueId() + "/64"
                            : "https://mc-heads.net/avatar/MHF_Question/64";
                    String json = embed("Test message from LettuceChat " + VERSION + " (sent by " + who + ")", 0xFEE75C, icon);
                    for (Hook h : hooks) {
                        if (h.url.isEmpty()) {
                            tell(src, "&e" + h.label + ": &7no working webhook loaded (" + h.file + ")");
                            continue;
                        }
                        CompletableFuture.supplyAsync(() -> deliver(h, json), h.queue).thenAccept(r ->
                                tell(src, (r.startsWith("OK") ? "&a" : "&c") + h.label + " Discord: &f" + r));
                    }
                }
                default -> {
                    for (Hook h : hooks) {
                        tell(src, "&aLettuceChat " + VERSION + "&7: " + h.label + " webhook "
                                + (h.url.isEmpty() ? "&cnot loaded" : h.failing ? "&eloaded, last send FAILED" : "&aloaded")
                                + "&7 (" + h.file + ")");
                    }
                    tell(src, "&f/lettucechat reload | test");
                }
            }
        }
    }

    @Subscribe
    public void onInGameReport(PluginMessageEvent event) {
        if (!event.getIdentifier().equals(IN_GAME)) return;
        event.setResult(PluginMessageEvent.ForwardResult.handled());
        // only trust the Games server, never a client
        if (!(event.getSource() instanceof ServerConnection conn)
                || !conn.getServerInfo().getName().equalsIgnoreCase("games")) return;
        Player p = conn.getPlayer();
        byte[] data = event.getData();
        if (data.length < 1 || data[0] == 0) {
            inGame.remove(p.getUniqueId());
            restoreDuty(p);
            return;
        }
        inGame.add(p.getUniqueId());
        // games don't take duty away anymore: anyone an older version took it from gets it straight back
        restoreDuty(p);
    }

    @Subscribe
    public void onLeftGameServer(ServerConnectedEvent event) {
        inGame.remove(event.getPlayer().getUniqueId());
        restoreDuty(event.getPlayer());
    }

    @Subscribe
    public void onLeftNetwork(DisconnectEvent event) {
        inGame.remove(event.getPlayer().getUniqueId());
        restoreDuty(event.getPlayer());
    }

    private void oweDuty(Player p) {
        if (dutyOwed.put(p.getUniqueId(), p.getUsername()) == null) saveDutyOwed();
    }

    private void restoreDuty(Player p) {
        if (dutyOwed.remove(p.getUniqueId()) == null) return;
        saveDutyOwed();
        setDuty(p, true);
        tell(p, "&7Duty is back &aON&7.");
    }

    private synchronized void loadDutyOwed() {
        try {
            if (!Files.exists(dutyFile)) return;
            for (String line : Files.readAllLines(dutyFile, StandardCharsets.UTF_8)) {
                String[] parts = line.trim().split(" ", 2);
                if (parts.length == 2) dutyOwed.put(UUID.fromString(parts[0]), parts[1]);
            }
        } catch (IOException | IllegalArgumentException e) {
            log.warning("LettuceChat couldn't read " + dutyFile + ": " + e);
        }
    }

    private synchronized void saveDutyOwed() {
        try {
            Files.createDirectories(dutyFile.getParent());
            Files.write(dutyFile, dutyOwed.entrySet().stream().map(e -> e.getKey() + " " + e.getValue()).toList(),
                    StandardCharsets.UTF_8);
        } catch (IOException e) {
            log.warning("LettuceChat couldn't save " + dutyFile + ": " + e);
        }
    }

    private void setDuty(Player p, boolean on) {
        setDuty(p, on, "admin");
    }

    private void setDuty(Player p, boolean on, String group) {
        String cmd = "lpv user " + p.getUsername() + " parent " + (on ? "add " : "remove ") + group;
        proxy.getCommandManager().executeAsync(proxy.getConsoleCommandSource(), cmd);
        log.info(p.getUsername() + " went " + (on ? "on" : "off") + " duty (" + group + ")");
    }

    /** Everyone on the same server (players and spectators) hears about a mid-game duty override. */
    private void announceOverride(Player p) {
        log.info(p.getUsername() + " used /duty override during a game");
        p.getCurrentServer().ifPresent(conn -> conn.getServer().getPlayersConnected().forEach(other ->
                tell(other, "&c&l[Duty] &f" + p.getUsername() + " &ewent on duty during a game (override).")));
    }

    /**
     * /duty toggles a LuckPerms group on yourself, network-wide: "admin" with lettucechat.duty,
     * otherwise "helper-duty" with lettucechat.duty.helper. Going on duty inside a game is refused, except with
     * /duty override (admins only), which tells everyone on that server.
     */
    private final class DutyCommand implements SimpleCommand {
        @Override
        public boolean hasPermission(Invocation inv) {
            return inv.source().hasPermission("lettucechat.duty")
                    || inv.source().hasPermission("lettucechat.duty.helper");
        }

        @Override
        public java.util.List<String> suggest(Invocation inv) {
            return inv.arguments().length <= 1 && inv.source().hasPermission("lettucechat.duty")
                    ? matching(java.util.List.of("override"), inv.arguments())
                    : java.util.List.of();
        }

        @Override
        public void execute(Invocation inv) {
            if (!(inv.source() instanceof Player p)) {
                tell(inv.source(), "&cOnly players can go on duty.");
                return;
            }
            boolean full = p.hasPermission("lettucechat.duty");
            String group = full ? "admin" : "helper-duty";
            boolean onDuty = p.hasPermission("group." + group);
            boolean playing = inGame.contains(p.getUniqueId());
            String[] args = inv.arguments();
            boolean override = args.length == 1 && args[0].equalsIgnoreCase("override");
            if (args.length > 0 && !(override && full)) {
                tell(p, full ? "&cUsage: /duty [override]" : "&cUsage: /duty");
                return;
            }
            if (override && onDuty) {
                tell(p, "&7You're already on duty. &f/duty &7turns it off.");
                return;
            }
            if (!override && !onDuty && playing) {
                tell(p, "&cYou can't go on duty during a game."
                        + (full ? " &7Use &f/duty override &7(everyone on the server gets told)." : ""));
                return;
            }
            setDuty(p, !onDuty, group);
            if (override && playing) announceOverride(p);
            tell(p, onDuty ? "&7Duty &cOFF&7. Back to regular perms."
                           : "&7Duty &aON&7. " + (full ? "Admin" : "Helper") + " perms active on every server.");
        }
    }
}
