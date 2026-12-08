package xyz.foldedlettuce.lettucesleep;

import com.google.gson.JsonObject;
import com.google.inject.Inject;
import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.event.EventTask;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.PostLoginEvent;
import com.velocitypowered.api.event.player.ServerPreConnectEvent;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import java.io.IOException;
import java.io.Reader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

/** Stops empty backends through the Pterodactyl panel and starts them again when someone wants in. */
public final class LettuceSleep implements NetworkRestart.Platform, AutoUpdater.Platform {
    private static final List<String> SUBS = List.of("status", "wake", "now", "keepawake", "updates", "reload");
    private static final List<String> FALLBACKS = List.of("lobby", "games");
    private static final String DEFAULT_CONFIG = """
            # LettuceSleep. Edit, then run /lsleep reload
            panel-url=
            # client API key (starts with ptlc_) of a panel user with console and power access to the servers below
            api-key=

            idle-minutes=20
            wake-timeout-seconds=180

            # daily window where every server is woken so updates and weekly restarts happen. Blank time = off
            maintenance-time=05:15
            maintenance-minutes=75
            timezone=America/Chicago

            # run on a server's console before it's stopped or restarted. Blank command = off
            update-command=aup update
            update-wait-seconds=60

            # watch GitHub releases and update every server on its own. Only empty servers are restarted
            auto-update=true
            update-check-minutes=10
            github-repo=FoldedLettuce/lettuce-plugins
            # only needed if the repo is private (read-only token)
            github-token=

            # how long players are warned before /restart goes through
            restart-warning-seconds=15

            # optional Discord webhook, pinged when a server fails to wake
            discord-webhook=

            # velocity server name = Pterodactyl server ID (first 8 characters). Blank = never sleeps, no /restart
            # lobby, games and proxy are only used by /restart and never sleep
            server.proxy=
            server.lobby=
            server.games=
            server.survival1=
            server.survival2=
            server.skyblock=
            server.creative=
            """;

    private final ProxyServer proxy;
    private final Path configFile;
    private final Logger log = Logger.getLogger("LettuceSleep");
    private volatile SleepManager manager;
    private volatile NetworkRestart restarter;
    private volatile String problem = "not loaded";
    private volatile String webhook = "";
    private volatile AutoUpdater updater;
    private Thread updateThread;
    private final Path stateFile;

    @Inject
    public LettuceSleep(ProxyServer proxy, @DataDirectory Path dataDir) {
        this.proxy = proxy;
        this.configFile = dataDir.resolve("config.properties");
        this.stateFile = dataDir.resolve("updates.properties");
    }

    @Subscribe
    public void onInit(ProxyInitializeEvent event) {
        var commands = proxy.getCommandManager();
        commands.register(commands.metaBuilder("lsleep").plugin(this).build(), new SleepCommand());
        commands.register(commands.metaBuilder("lupdate").plugin(this).build(), new UpdateCommand());
        commands.register(commands.metaBuilder("restart").plugin(this).build(), new RestartCommand());
        load();
        proxy.getScheduler().buildTask(this, () -> {
            SleepManager m = manager;
            if (m != null) m.tick();
            NetworkRestart r = restarter;
            if (r != null) r.tick();
        }).repeat(5, TimeUnit.SECONDS).schedule();
    }

    /** Reading the config again resets idle timers, keep-awake holds and wake queues. */
    private synchronized void load() {
        if (restarter != null) restarter.cancel();
        restarter = null;
        manager = null;
        if (updateThread != null) updateThread.interrupt();
        updateThread = null;
        updater = null;
        try {
            if (!Files.exists(configFile)) {
                Files.createDirectories(configFile.getParent());
                Files.writeString(configFile, DEFAULT_CONFIG);
            }
            Properties p = new Properties();
            try (Reader in = Files.newBufferedReader(configFile)) { p.load(in); }
            String url = get(p, "panel-url", ""), key = get(p, "api-key", "");
            webhook = get(p, "discord-webhook", "");
            if (url.isEmpty() || key.isEmpty()) {
                problem = "set panel-url and api-key in " + configFile + ", then /lsleep reload";
                log.warning("LettuceSleep is idle: " + problem);
                return;
            }
            Map<String, String> ids = new LinkedHashMap<>();
            for (String k : new TreeSet<>(p.stringPropertyNames())) {
                if (k.startsWith("server.")) ids.put(k.substring(7).toLowerCase(), get(p, k, ""));
            }
            String time = get(p, "maintenance-time", "05:15");
            var settings = new SleepManager.Settings(
                    Duration.ofMinutes(Math.max(1, Long.parseLong(get(p, "idle-minutes", "20")))),
                    Duration.ofSeconds(Math.max(30, Long.parseLong(get(p, "wake-timeout-seconds", "180")))),
                    time.isEmpty() ? null : LocalTime.parse(time),
                    Duration.ofMinutes(Long.parseLong(get(p, "maintenance-minutes", "75"))));
            Clock clock = Clock.system(ZoneId.of(get(p, "timezone", "America/Chicago")));
            PteroPanel panel = new PteroPanel(url, key);
            SleepManager built = new SleepManager(panel, this, clock, settings, ids);
            restarter = new NetworkRestart(panel, this, built, clock, settings.wakeTimeout(),
                    Duration.ofSeconds(Math.max(0, Long.parseLong(get(p, "restart-warning-seconds", "15")))), ids);
            String update = get(p, "update-command", "aup update");
            Duration updateWait = Duration.ofSeconds(Math.max(0, Long.parseLong(get(p, "update-wait-seconds", "60"))));
            built.updateBeforeStop(update, updateWait);
            restarter.updateBeforeRestart(update, updateWait);
            manager = built;
            problem = "";
            if (Boolean.parseBoolean(get(p, "auto-update", "true")) && !update.isEmpty()) {
                startUpdater(p, panel, built, clock, ids, update, settings.wakeTimeout());
            }
            log.info("LettuceSleep managing: " + manager.names());
        } catch (Exception e) {
            problem = "bad config: " + e.getMessage();
            log.severe("LettuceSleep " + problem);
        }
    }

    private void startUpdater(Properties p, PteroPanel panel, SleepManager sleep, Clock clock,
                              Map<String, String> ids, String command, Duration bootTimeout) throws IOException {
        Properties state = new Properties();
        if (Files.exists(stateFile)) {
            try (Reader in = Files.newBufferedReader(stateFile)) { state.load(in); }
        }
        NetworkRestart restarts = restarter;
        var built = new AutoUpdater(panel, this, sleep, restarts::active,
                new GitHubReleases(get(p, "github-repo", "FoldedLettuce/lettuce-plugins"), get(p, "github-token", "")), clock,
                new AutoUpdater.Settings(command, Duration.ofMinutes(2), bootTimeout,
                        Duration.ofMinutes(Math.max(2, Long.parseLong(get(p, "update-check-minutes", "10")))), Duration.ofHours(6)),
                ids, state);
        Thread thread = new Thread(() -> {
            try {
                Thread.sleep(60_000); // give the network a minute after a proxy start
                while (!Thread.currentThread().isInterrupted()) {
                    try {
                        built.run();
                    } catch (RuntimeException e) {
                        log.warning("Auto update: " + e);
                    }
                    for (int i = 0; i < 12; i++) {
                        Thread.sleep(5_000);
                        if (built.takeCheckRequest()) break;
                    }
                }
            } catch (InterruptedException ignored) {
                // reload
            }
        }, "LettuceSleep-updates");
        thread.setDaemon(true);
        thread.start();
        updater = built;
        updateThread = thread;
    }

    @Subscribe
    public void onAdminLogin(PostLoginEvent event) {
        Player p = event.getPlayer();
        proxy.getScheduler().buildTask(this, () -> {
            AutoUpdater u = updater;
            if (u == null || !p.isActive() || !p.hasPermission("lettucesleep.admin") || u.pending().isEmpty()) return;
            say(p, "&e&lPlugin updates");
            u.pending().forEach(line -> say(p, line));
        }).delay(5, TimeUnit.SECONDS).schedule();
    }

    @Override
    public int networkPlayers() {
        return proxy.getPlayerCount();
    }

    @Override
    public void tellAdmins(String legacyText) {
        proxy.getAllPlayers().stream().filter(p -> p.hasPermission("lettucesleep.admin"))
                .forEach(p -> say(p, "&2[Updates] " + legacyText));
    }

    @Override
    public void pause(Duration time) throws InterruptedException {
        Thread.sleep(time.toMillis());
    }

    @Override
    public synchronized void save(Properties state) {
        try (var out = Files.newBufferedWriter(stateFile)) {
            state.store(out, "LettuceSleep auto update state");
        } catch (IOException e) {
            log.warning("Couldn't save " + stateFile + ": " + e.getMessage());
        }
    }

    private static String get(Properties p, String key, String fallback) {
        return p.getProperty(key, fallback).trim();
    }

    @Subscribe
    public EventTask onPreConnect(ServerPreConnectEvent event) {
        SleepManager m = manager;
        if (m == null || !event.getResult().isAllowed()) return null;
        RegisteredServer target = event.getResult().getServer().orElse(null);
        if (target == null) return null;
        String name = target.getServerInfo().getName().toLowerCase();
        if (!m.manages(name)) return null;
        m.touched(name);
        return EventTask.resumeWhenComplete(ping(name).thenCompose(up -> {
            if (up && !m.isStopping(name)) return CompletableFuture.completedFuture(null);
            Player player = event.getPlayer();
            if (player.getCurrentServer().isPresent()) {
                event.setResult(ServerPreConnectEvent.ServerResult.denied());
                m.queue(name, player.getUniqueId());
                return CompletableFuture.completedFuture(null);
            }
            // joining the network straight into a sleeping server: wait in the lobby instead
            return firstUp(0).thenAccept(fallback -> {
                if (fallback == null) return;
                event.setResult(ServerPreConnectEvent.ServerResult.allowed(fallback));
                m.queue(name, player.getUniqueId());
            });
        }));
    }

    private CompletableFuture<RegisteredServer> firstUp(int i) {
        if (i >= FALLBACKS.size()) return CompletableFuture.completedFuture(null);
        return ping(FALLBACKS.get(i)).thenCompose(up -> up
                ? CompletableFuture.completedFuture(proxy.getServer(FALLBACKS.get(i)).orElse(null))
                : firstUp(i + 1));
    }

    @Subscribe
    public void onDisconnect(DisconnectEvent event) {
        SleepManager m = manager;
        if (m != null) m.forget(event.getPlayer().getUniqueId());
    }

    @Override
    public int players(String server) {
        return proxy.getServer(server).map(s -> s.getPlayersConnected().size()).orElse(0);
    }

    @Override
    public CompletableFuture<Boolean> ping(String server) {
        var s = proxy.getServer(server);
        if (s.isEmpty()) return CompletableFuture.completedFuture(false);
        return s.get().ping().orTimeout(2, TimeUnit.SECONDS).handle((result, error) -> error == null);
    }

    @Override
    public void tell(UUID player, String legacyText) {
        proxy.getPlayer(player).ifPresent(p -> say(p, legacyText));
    }

    @Override
    public void connect(UUID player, String server) {
        // a few seconds of slack so the backend has finished loading its plugins
        proxy.getScheduler().buildTask(this, () -> proxy.getPlayer(player).ifPresent(p ->
                proxy.getServer(server).ifPresent(target -> {
                    String at = p.getCurrentServer().map(c -> c.getServerInfo().getName().toLowerCase()).orElse("");
                    if (at.equals(server)) return;
                    if (!FALLBACKS.contains(at)) {
                        say(p, "&a" + SleepManager.label(server) + " is awake.");
                        return;
                    }
                    say(p, "&a" + SleepManager.label(server) + " is awake, sending you over.");
                    p.createConnectionRequest(target).fireAndForget();
                }))).delay(3, TimeUnit.SECONDS).schedule();
    }

    @Override
    public void warnPlayers(String server, String legacyText) {
        if (server.equals("proxy")) {
            proxy.getAllPlayers().forEach(p -> say(p, legacyText));
        } else {
            proxy.getServer(server).ifPresent(s -> s.getPlayersConnected().forEach(p -> say(p, legacyText)));
        }
    }

    @Override
    public void info(String msg) {
        log.info(msg);
    }

    @Override
    public void alert(String msg) {
        log.warning(msg);
        if (webhook.isEmpty()) return;
        try {
            JsonObject body = new JsonObject();
            body.addProperty("content", "LettuceSleep: " + msg);
            HttpClient.newHttpClient().sendAsync(HttpRequest.newBuilder(URI.create(webhook))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build(),
                    HttpResponse.BodyHandlers.discarding());
        } catch (IllegalArgumentException e) {
            log.warning("LettuceSleep discord-webhook isn't a valid URL");
        }
    }

    private static void say(CommandSource to, String legacyText) {
        to.sendMessage(LegacyComponentSerializer.legacyAmpersand().deserialize(legacyText));
    }

    private static List<String> matching(List<String> options, String typed) {
        return options.stream().filter(o -> o.startsWith(typed.toLowerCase())).toList();
    }

    /** /lupdate check [target], run <target> [now], status | help */
    private final class UpdateCommand implements SimpleCommand {
        private static final String USAGE = "&cUsage: /lupdate <check [server]|run <server|backends|all> [now]|status|help>";

        @Override
        public boolean hasPermission(Invocation inv) {
            return inv.source().hasPermission("lettucesleep.admin");
        }

        @Override
        public List<String> suggest(Invocation inv) {
            String[] a = inv.arguments();
            AutoUpdater u = updater;
            if (a.length <= 1) return matching(List.of("check", "run", "status", "help"), a.length == 0 ? "" : a[0]);
            String sub = a[0].toLowerCase();
            if (a.length == 2 && u != null && (sub.equals("check") || sub.equals("run"))) {
                var targets = new java.util.ArrayList<>(u.servers());
                targets.add("backends");
                targets.add("all");
                return matching(targets, a[1]);
            }
            return a.length == 3 && sub.equals("run") ? matching(List.of("now"), a[2]) : List.of();
        }

        @Override
        public void execute(Invocation inv) {
            CommandSource src = inv.source();
            String[] a = inv.arguments();
            String sub = a.length == 0 ? "help" : a[0].toLowerCase();
            if (sub.equals("help")) {
                say(src, "&aPlugin updates");
                say(src, "&f/lupdate check [server|backends|all] &7- compare with the latest release, changes nothing");
                say(src, "&f/lupdate run <server|backends|all> &7- download together, restart the empty ones, proxy last");
                say(src, "&f/lupdate run <target> now &7- restart even with players on");
                say(src, "&f/lupdate status &7- what the auto updater is doing");
                return;
            }
            AutoUpdater u = updater;
            if (u == null) {
                say(src, "&cAuto update isn't running" + (problem.isEmpty() ? ", check auto-update in config.properties." : ": " + problem));
                return;
            }
            if (sub.equals("status") && a.length == 1) {
                u.status().forEach(line -> say(src, line));
                return;
            }
            boolean check = sub.equals("check") && a.length <= 2;
            boolean run = sub.equals("run") && (a.length == 2 || a.length == 3 && a[2].equalsIgnoreCase("now"));
            List<String> names = check || run ? u.resolve(a.length < 2 ? "all" : a[1].toLowerCase()) : List.of();
            if (names.isEmpty()) {
                say(src, USAGE);
            } else if (check) {
                say(src, "&7Checking...");
                proxy.getScheduler().buildTask(LettuceSleep.this, () -> {
                    try {
                        u.report(names).forEach(line -> say(src, line));
                    } catch (Exception e) {
                        say(src, "&cCouldn't check: " + e.getMessage());
                    }
                }).schedule();
            } else if (restarter != null && restarter.active()) {
                say(src, "&cA /restart is going, try again when it's done.");
            } else {
                u.updateNow(names, a.length == 3, line -> say(src, line));
                say(src, "&aUpdating " + String.join(", ", names) + "...");
            }
        }
    }

    /** /restart <server|backends|all> [now], /restart status | cancel | help */
    private final class RestartCommand implements SimpleCommand {
        @Override
        public boolean hasPermission(Invocation inv) {
            return inv.source().hasPermission("lettucesleep.restart");
        }

        @Override
        public List<String> suggest(Invocation inv) {
            String[] a = inv.arguments();
            NetworkRestart r = restarter;
            if (a.length <= 1) {
                var options = new java.util.ArrayList<>(r == null ? List.<String>of() : r.targets());
                options.addAll(List.of("status", "cancel", "help"));
                return matching(options, a.length == 0 ? "" : a[0]);
            }
            boolean target = r != null && r.targets().contains(a[0].toLowerCase());
            return a.length == 2 && target ? matching(List.of("now"), a[1]) : List.of();
        }

        @Override
        public void execute(Invocation inv) {
            CommandSource src = inv.source();
            String[] a = inv.arguments();
            String sub = a.length == 0 ? "help" : a[0].toLowerCase();
            if (sub.equals("help")) {
                say(src, "&aNetwork restart");
                say(src, "&f/restart <server> [now] &7- restart one server, or the proxy");
                say(src, "&f/restart backends [now] &7- every server except the proxy, one at a time");
                say(src, "&f/restart all [now] &7- every server, then the proxy");
                say(src, "&f/restart status &7- what's being restarted");
                say(src, "&f/restart cancel &7- stop a restart that's waiting or in progress");
                return;
            }
            NetworkRestart r = restarter;
            if (r == null) {
                say(src, "&cLettuceSleep: " + problem);
                return;
            }
            if (sub.equals("status")) say(src, r.status());
            else if (sub.equals("cancel")) say(src, r.cancel());
            else if (a.length > 2 || (a.length == 2 && !a[1].equalsIgnoreCase("now"))) say(src, "&cUsage: /restart <server|backends|all> [now]");
            else if (updater != null && updater.working() != null) {
                say(src, "&cAuto update is working on " + updater.working() + ", try again in a minute.");
            } else {
                String who = src instanceof Player pl ? pl.getUsername() : "Console";
                log.info(who + " ran restart " + String.join(" ", a));
                say(src, r.request(sub, a.length == 2, text -> say(src, text)));
            }
        }
    }

    /** /lsleep status | wake | now | keepawake | reload | help */
    private final class SleepCommand implements SimpleCommand {
        @Override
        public boolean hasPermission(Invocation inv) {
            return inv.source().hasPermission("lettucesleep.admin");
        }

        @Override
        public List<String> suggest(Invocation inv) {
            String[] a = inv.arguments();
            SleepManager m = manager;
            if (a.length <= 1) {
                var subs = new java.util.ArrayList<>(SUBS);
                subs.add("help");
                return matching(subs, a.length == 0 ? "" : a[0]);
            }
            String sub = a[0].toLowerCase();
            if (a.length == 2 && sub.equals("updates")) return matching(List.of("check", "on", "off"), a[1]);
            if (a.length == 2 && m != null && (sub.equals("wake") || sub.equals("now") || sub.equals("keepawake"))) {
                return matching(m.names(), a[1]);
            }
            if (a.length == 3 && sub.equals("keepawake")) return matching(List.of("30", "60", "180", "on", "off"), a[2]);
            return List.of();
        }

        @Override
        public void execute(Invocation inv) {
            CommandSource src = inv.source();
            String[] a = inv.arguments();
            String sub = a.length == 0 ? "status" : a[0].toLowerCase();
            if (sub.equals("reload")) {
                load();
                say(src, problem.isEmpty() ? "&aLettuceSleep reloaded." : "&cLettuceSleep: " + problem);
                return;
            }
            if (sub.equals("help") || !SUBS.contains(sub)) {
                say(src, "&aLettuceSleep");
                say(src, "&f/lsleep status &7- what's awake and when it'll sleep");
                say(src, "&f/lsleep wake <server> &7- start a server");
                say(src, "&f/lsleep now <server> &7- put an empty server to sleep");
                say(src, "&f/lsleep keepawake <server> <minutes|on|off> &7- hold a server awake");
                say(src, "&f/lsleep updates [check|on|off] &7- plugin versions and auto update");
                say(src, "&f/lsleep reload &7- reload the config");
                return;
            }
            SleepManager m = manager;
            if (m == null) {
                say(src, "&cLettuceSleep: " + problem);
                return;
            }
            if (sub.equals("status")) {
                m.status().forEach(line -> say(src, line));
                return;
            }
            if (sub.equals("updates")) {
                AutoUpdater u = updater;
                String action = a.length < 2 ? "" : a[1].toLowerCase();
                if (u == null) say(src, "&cAuto update is disabled in config.properties.");
                else if (action.equals("check")) {
                    u.checkSoon();
                    say(src, "&aChecking for updates...");
                } else if (action.equals("on") || action.equals("off")) {
                    u.setEnabled(action.equals("on"));
                    say(src, "&aAuto update " + action + ".");
                } else if (action.isEmpty()) u.status().forEach(line -> say(src, line));
                else say(src, "&cUsage: /lsleep updates [check|on|off]");
                return;
            }
            if (a.length < 2) {
                say(src, "&cUsage: /lsleep " + sub + " <server>" + (sub.equals("keepawake") ? " <minutes|on|off>" : ""));
                return;
            }
            String name = a[1].toLowerCase();
            switch (sub) {
                case "wake" -> say(src, m.wakeNow(name));
                case "now" -> say(src, m.sleepNow(name));
                default -> {
                    String length = a.length < 3 ? "on" : a[2].toLowerCase();
                    if (!length.matches("on|off|[1-9]\\d{0,4}")) {
                        say(src, "&cUse minutes, on or off.");
                        return;
                    }
                    say(src, m.keepAwake(name, length.equals("on") ? null
                            : length.equals("off") ? Duration.ZERO : Duration.ofMinutes(Long.parseLong(length))));
                }
            }
        }
    }
}
