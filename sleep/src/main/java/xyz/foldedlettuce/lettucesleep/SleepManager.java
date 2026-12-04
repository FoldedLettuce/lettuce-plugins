package xyz.foldedlettuce.lettucesleep;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Decides when servers sleep and wake. No Velocity classes in here, so it can be tested on its own. */
public final class SleepManager {

    public interface Panel {
        /** offline, starting, running or stopping */
        CompletableFuture<String> state(String id);
        CompletableFuture<Void> power(String id, String signal);
        /** Type a command into the server's console. */
        default CompletableFuture<Void> command(String id, String command) { return CompletableFuture.completedFuture(null); }
        /** File names and sizes in a folder on the server. */
        default CompletableFuture<Map<String, Long>> files(String id, String directory) { return CompletableFuture.completedFuture(Map.of()); }
    }

    public interface Platform {
        int players(String server);
        CompletableFuture<Boolean> ping(String server);
        void tell(UUID player, String legacyText);
        /** Move a queued player in, if they're still where they were waiting. */
        void connect(UUID player, String server);
        void info(String msg);
        void alert(String msg);
    }

    public record Settings(Duration idle, Duration wakeTimeout, LocalTime maintenance, Duration maintenanceLength) {}

    /** Never put to sleep, even if someone adds them to the config. */
    public static final Set<String> ALWAYS_ON = Set.of("lobby", "games", "proxy");

    static final Duration START_RETRY = Duration.ofSeconds(30);
    static final Duration STOP_GRACE = Duration.ofSeconds(90);

    private static final class Server {
        final String name, id, label;
        String state = "unknown";
        String error = "";
        Instant emptySince, wakeSince, lastStart, stopSent, awakeUntil, updateSent;
        boolean busy, restarting;
        final Map<UUID, Instant> waiting = new LinkedHashMap<>();
        Server(String name, String id, String label) { this.name = name; this.id = id; this.label = label; }
    }

    private final Panel panel;
    private final Platform platform;
    private final Clock clock;
    private final Settings settings;
    private final Map<String, Server> servers = new LinkedHashMap<>();
    private LocalDate maintenanceDone;
    private String updateCommand = "";
    private Duration updateWait = Duration.ZERO;

    /** Run this on a server's console and give it this long before stopping it. Blank = off. */
    public synchronized void updateBeforeStop(String command, Duration wait) {
        updateCommand = command;
        updateWait = wait;
    }

    public SleepManager(Panel panel, Platform platform, Clock clock, Settings settings, Map<String, String> ids) {
        this.panel = panel;
        this.platform = platform;
        this.clock = clock;
        this.settings = settings;
        ids.forEach((name, id) -> {
            if (!ALWAYS_ON.contains(name) && !id.isBlank()) servers.put(name, new Server(name, id, label(name)));
        });
    }

    static String label(String name) {
        String spaced = name.replaceAll("(\\D)(\\d)", "$1 $2");
        return spaced.isEmpty() ? spaced : Character.toUpperCase(spaced.charAt(0)) + spaced.substring(1);
    }

    public List<String> names() { return List.copyOf(servers.keySet()); }

    public synchronized boolean manages(String name) { return servers.containsKey(name); }

    /** True right after we told a server to stop, when it may still answer pings. */
    public synchronized boolean isStopping(String name) {
        Server s = servers.get(name);
        return s != null && (s.stopSent != null || s.restarting);
    }

    /** While a network restart owns a server, don't start or stop it, and queue anyone who tries to join. */
    public synchronized void hold(String name, boolean held) {
        Server s = servers.get(name);
        if (s == null) return;
        s.restarting = held;
        s.emptySince = null;
        if (held) s.stopSent = null;
    }

    /** Players queued for this server. */
    public synchronized int waiting(String name) {
        Server s = servers.get(name);
        return s == null ? 0 : s.waiting.size();
    }

    /** Someone is being let through to this server, so restart its idle timer. */
    public synchronized void touched(String name) {
        Server s = servers.get(name);
        if (s != null) s.emptySince = null;
    }

    /** Queue a player for a sleeping server and start waking it. */
    public synchronized void queue(String name, UUID player) {
        Server s = servers.get(name);
        if (s == null) return;
        for (Server other : servers.values()) if (other != s) other.waiting.remove(player);
        s.waiting.putIfAbsent(player, clock.instant());
        platform.tell(player, "&eWaking up " + s.label + ", you'll be moved over when it's ready...");
        wake(s);
        poll(s);
    }

    public synchronized void forget(UUID player) {
        for (Server s : servers.values()) s.waiting.remove(player);
    }

    private void wake(Server s) {
        if (s.wakeSince == null) {
            s.wakeSince = clock.instant();
            s.lastStart = null;
            platform.info("Waking " + s.name);
        }
        s.emptySince = null;
    }

    public synchronized String wakeNow(String name) {
        Server s = servers.get(name);
        if (s == null) return "&cThat server isn't managed by LettuceSleep.";
        wake(s);
        poll(s);
        return "&aWaking " + s.label + ".";
    }

    public synchronized String sleepNow(String name) {
        Server s = servers.get(name);
        if (s == null) return "&cThat server isn't managed by LettuceSleep.";
        if (s.restarting) return "&c" + s.label + " is restarting.";
        if (platform.players(name) > 0) return "&c" + s.label + " has players on it.";
        s.awakeUntil = null;
        s.wakeSince = null;
        s.waiting.clear();
        if (updateCommand.isEmpty()) {
            stop(s);
            return "&aPutting " + s.label + " to sleep.";
        }
        s.emptySince = clock.instant().minus(settings.idle());
        startUpdate(s);
        return "&aUpdating " + s.label + ", it'll sleep in " + updateWait.toSeconds() + "s.";
    }

    /** length null = until turned off or the proxy restarts. Zero = off. */
    public synchronized String keepAwake(String name, Duration length) {
        Server s = servers.get(name);
        if (s == null) return "&cThat server isn't managed by LettuceSleep.";
        s.emptySince = null;
        if (length != null && length.isZero()) {
            s.awakeUntil = null;
            return "&a" + s.label + " can sleep again.";
        }
        s.awakeUntil = length == null ? Instant.MAX : clock.instant().plus(length);
        wake(s);
        poll(s);
        return "&a" + s.label + " will stay awake" + (length == null ? " until you turn it off." : " for " + length.toMinutes() + " minutes.");
    }

    public synchronized List<String> status() {
        List<String> out = new ArrayList<>();
        Instant now = clock.instant();
        for (Server s : servers.values()) {
            String line = "&f" + s.name + "&7: " + s.state + ", " + platform.players(s.name) + " online";
            if (s.wakeSince != null) line += ", &ewaking&7 (" + s.waiting.size() + " waiting)";
            if (s.awakeUntil != null && s.awakeUntil.isAfter(now)) {
                line += ", &bkept awake&7" + (s.awakeUntil.equals(Instant.MAX) ? "" : " " + (Duration.between(now, s.awakeUntil).toMinutes() + 1) + "m");
            } else if (s.emptySince != null) {
                line += ", sleeps in " + Math.max(0, settings.idle().minus(Duration.between(s.emptySince, now)).toMinutes() + 1) + "m";
            }
            if (!s.error.isEmpty()) line += " &c(" + s.error + ")";
            out.add(line);
        }
        if (out.isEmpty()) out.add("&7No servers are set up yet. Add them to config.properties, then /lsleep reload.");
        return out;
    }

    /** Call every few seconds. */
    public synchronized void tick() {
        maintenance();
        servers.values().forEach(this::poll);
    }

    /** Once a day, wake everything for a while so updaters and LettuceRestart get to run. */
    private void maintenance() {
        if (settings.maintenance() == null) return;
        ZonedDateTime now = ZonedDateTime.now(clock);
        ZonedDateTime start = now.toLocalDate().atTime(settings.maintenance()).atZone(now.getZone());
        ZonedDateTime end = start.plus(settings.maintenanceLength());
        if (now.isBefore(start) || !now.isBefore(end) || now.toLocalDate().equals(maintenanceDone)) return;
        maintenanceDone = now.toLocalDate();
        platform.info("Maintenance window: waking all servers until " + end.toLocalTime());
        for (Server s : servers.values()) {
            if (s.awakeUntil == null || s.awakeUntil.isBefore(end.toInstant())) s.awakeUntil = end.toInstant();
            wake(s);
        }
    }

    private void poll(Server s) {
        if (s.busy) return;
        s.busy = true;
        panel.state(s.id)
                .thenCombine(platform.ping(s.name), (state, up) -> { update(s, state, up); return null; })
                .whenComplete((x, error) -> {
                    synchronized (this) {
                        s.busy = false;
                        if (error != null) failed(s, error);
                    }
                });
    }

    private void failed(Server s, Throwable error) {
        Throwable cause = error.getCause() != null ? error.getCause() : error;
        String why = String.valueOf(cause.getMessage());
        if (!why.equals(s.error)) platform.info("Panel check for " + s.name + " failed: " + why);
        s.error = why;
        s.state = "unknown";
        s.emptySince = null; // never stop a server we can't see
        giveUpIfLate(s);
    }

    private synchronized void update(Server s, String state, boolean up) {
        Instant now = clock.instant();
        s.state = state;
        s.error = "";
        if (s.restarting) {
            s.emptySince = null;
            if (s.wakeSince != null) s.wakeSince = now; // the wake timeout starts after the restart
            return;
        }
        if (s.stopSent != null && (state.equals("offline") || Duration.between(s.stopSent, now).compareTo(STOP_GRACE) > 0)) s.stopSent = null;

        if (s.wakeSince != null) {
            if (state.equals("running") && up && s.stopSent == null) {
                platform.info(s.name + " is up after " + Duration.between(s.wakeSince, now).toSeconds() + "s");
                s.wakeSince = null;
                s.emptySince = null;
                List<UUID> ready = List.copyOf(s.waiting.keySet());
                s.waiting.clear();
                ready.forEach(p -> platform.connect(p, s.name));
                return;
            }
            if (state.equals("offline") && (s.lastStart == null || Duration.between(s.lastStart, now).compareTo(START_RETRY) >= 0)) {
                s.lastStart = now;
                send(s, "start");
            }
            giveUpIfLate(s);
            return;
        }

        boolean held = s.awakeUntil != null && s.awakeUntil.isAfter(now);
        if (held || !state.equals("running") || s.stopSent != null || platform.players(s.name) > 0) {
            s.emptySince = null;
            return;
        }
        if (s.emptySince == null) {
            s.emptySince = now;
            s.updateSent = null; // anyone joining resets the timer, so update again next time
        } else if (Duration.between(s.emptySince, now).compareTo(settings.idle()) >= 0) {
            if (!updateCommand.isEmpty() && s.updateSent == null) {
                platform.info(s.name + " has been empty for " + settings.idle().toMinutes() + " minutes, updating before stopping");
                startUpdate(s);
            } else if (updateCommand.isEmpty() || Duration.between(s.updateSent, now).compareTo(updateWait) >= 0) {
                platform.info("Stopping empty server " + s.name);
                stop(s);
            }
        }
    }

    private void giveUpIfLate(Server s) {
        if (s.restarting || s.wakeSince == null || Duration.between(s.wakeSince, clock.instant()).compareTo(settings.wakeTimeout()) < 0) return;
        s.wakeSince = null;
        s.waiting.keySet().forEach(p -> platform.tell(p, "&c" + s.label + " didn't wake up in time. Try again, or tell an admin."));
        s.waiting.clear();
        platform.alert(s.label + " failed to wake within " + settings.wakeTimeout().toSeconds() + "s"
                + (s.error.isEmpty() ? " (state: " + s.state + ")" : " (" + s.error + ")"));
    }

    private void startUpdate(Server s) {
        s.updateSent = clock.instant();
        panel.command(s.id, updateCommand).whenComplete((x, error) -> {
            // a failed update never keeps a server awake
            if (error != null) platform.info("Couldn't run '" + updateCommand + "' on " + s.name + ": " + error.getMessage());
        });
    }

    private void stop(Server s) {
        s.stopSent = clock.instant();
        s.emptySince = null;
        send(s, "stop");
    }

    private void send(Server s, String signal) {
        panel.power(s.id, signal).whenComplete((x, error) -> {
            if (error == null) return;
            synchronized (this) {
                if (signal.equals("stop")) s.stopSent = null;
                failed(s, error);
            }
        });
    }
}
