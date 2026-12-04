package xyz.foldedlettuce.lettucesleep;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Restarts servers through the panel, one at a time, with the proxy always last. */
public final class NetworkRestart {

    public interface Platform extends SleepManager.Platform {
        /** Message everyone on a server, or the whole network for "proxy". */
        void warnPlayers(String server, String legacyText);
    }

    /** Lobby goes after Games so there's always somewhere to send people. */
    private static final List<String> ORDER = List.of("survival1", "survival2", "skyblock", "creative", "games", "lobby", "proxy");
    static final Duration MUST_GO_DOWN = Duration.ofSeconds(60);

    private final SleepManager.Panel panel;
    private final Platform platform;
    private final SleepManager manager;
    private final Clock clock;
    private final Duration timeout, warning;
    private final Map<String, String> ids = new LinkedHashMap<>();

    private final Deque<String> queue = new ArrayDeque<>();
    private Consumer<String> reply = text -> {};
    private String current;
    private Instant dueAt, sentAt, updateAt;
    private String updateCommand = "";
    private Duration updateWait = Duration.ZERO;
    private boolean wentDown, busy;
    private int run;

    public NetworkRestart(SleepManager.Panel panel, Platform platform, SleepManager manager, Clock clock,
                          Duration timeout, Duration warning, Map<String, String> configured) {
        this.panel = panel;
        this.platform = platform;
        this.manager = manager;
        this.clock = clock;
        this.timeout = timeout;
        this.warning = warning;
        for (String name : ORDER) {
            String id = configured.getOrDefault(name, "");
            if (!id.isBlank()) ids.put(name, id);
        }
        // anything added to the config later goes first, so Lobby and proxy stay at the end
        configured.forEach((name, id) -> { if (!ORDER.contains(name) && !id.isBlank()) ids.put(name, id); });
    }

    /** Run this on each server's console and give it this long before restarting it. Blank = off. */
    public synchronized void updateBeforeRestart(String command, Duration wait) {
        updateCommand = command;
        updateWait = wait;
    }

    /** Starts the update the first time through. True once it's had its time (or updates are off). */
    private boolean updated(String name) {
        if (updateCommand.isEmpty()) return true;
        if (updateAt == null) {
            updateAt = clock.instant();
            say("&7Updating " + name + " first, restarting it in " + updateWait.toSeconds() + "s...");
            panel.command(ids.get(name), updateCommand).whenComplete((x, error) -> {
                if (error != null) platform.info("Couldn't run '" + updateCommand + "' on " + name + ": " + error.getMessage());
            });
        }
        return Duration.between(updateAt, clock.instant()).compareTo(updateWait) >= 0;
    }

    public List<String> targets() {
        List<String> out = new ArrayList<>(ids.keySet());
        out.add("backends");
        out.add("all");
        return out;
    }

    public synchronized String request(String target, boolean immediately, Consumer<String> replyTo) {
        if (current != null || !queue.isEmpty()) return "&cA restart is already going. &7/restart status or /restart cancel";
        List<String> names = new ArrayList<>();
        if (target.equals("all") || target.equals("backends")) {
            List<String> order = new ArrayList<>(ids.keySet());
            order.sort((a, b) -> Integer.compare(ORDER.indexOf(a), ORDER.indexOf(b)));
            if (target.equals("backends")) order.remove("proxy");
            names.addAll(order);
        } else if (ids.containsKey(target)) {
            names.add(target);
        }
        if (names.isEmpty()) return "&cNo server ID set up for " + target + ". Check config.properties.";
        queue.addAll(names);
        reply = replyTo;
        Duration wait = immediately ? Duration.ZERO : warning;
        dueAt = clock.instant().plus(wait);
        if (!wait.isZero()) {
            for (String name : names) {
                platform.warnPlayers(name, "&e" + (name.equals("proxy") ? "The network" : SleepManager.label(name))
                        + " is restarting " + (names.size() > 1 ? "shortly." : "in " + wait.toSeconds() + " seconds."));
            }
        }
        return "&aRestarting " + String.join(", ", names) + (wait.isZero() ? "." : " in " + wait.toSeconds() + "s. &7/restart cancel to stop");
    }

    public synchronized boolean active() {
        return current != null || !queue.isEmpty();
    }

    public synchronized String status() {
        if (current == null && queue.isEmpty()) return "&7Nothing is restarting.";
        return "&aRestarting: &f" + (current == null ? "starting soon" : current)
                + (queue.isEmpty() ? "" : "&7, then " + String.join(", ", queue));
    }

    public synchronized String cancel() {
        if (current == null && queue.isEmpty()) return "&7Nothing to cancel.";
        boolean sent = current != null && sentAt != null;
        String was = current;
        finishCurrent();
        queue.clear();
        run++;
        busy = false;
        return sent ? "&eCancelled the rest. " + was + " was already told to restart." : "&aRestart cancelled.";
    }

    /** Call every few seconds. */
    public synchronized void tick() {
        if (busy) return;
        if (current == null) {
            if (queue.isEmpty() || clock.instant().isBefore(dueAt)) return;
            current = queue.poll();
            sentAt = null;
            wentDown = false;
            manager.hold(current, true);
        }
        if (current.equals("proxy")) {
            if (!updated("proxy")) return;
            // nothing left to watch: this takes the plugin down with it
            say("&eRestarting the proxy now.");
            send("proxy");
            finishCurrent();
            return;
        }
        String name = current;
        int mine = run;
        busy = true;
        panel.state(ids.get(name))
                .thenCombine(platform.ping(name), (state, up) -> {
                    synchronized (this) {
                        if (mine == run) update(name, state, up);
                    }
                    return null;
                })
                .whenComplete((x, error) -> {
                    synchronized (this) {
                        if (mine != run) return;
                        busy = false;
                        if (error == null || current == null) return;
                        if (sentAt == null) abort(name + ": can't reach the panel");
                        else checkTimeout();
                    }
                });
    }

    private void update(String name, String state, boolean up) {
        if (sentAt == null) {
            if (state.equals("offline")) {
                say("&7Skipping " + name + ", it isn't running.");
                finishCurrent();
                return;
            }
            if (!updated(name)) return;
            sentAt = clock.instant();
            say("&7Restarting " + name + "...");
            send(name);
            return;
        }
        if (!state.equals("running") || !up) wentDown = true;
        else if (wentDown) {
            say("&a" + SleepManager.label(name) + " is back.");
            finishCurrent();
            dueAt = clock.instant();
            return;
        }
        checkTimeout();
    }

    private void checkTimeout() {
        Duration waited = Duration.between(sentAt, clock.instant());
        if (!wentDown && waited.compareTo(MUST_GO_DOWN) >= 0) abort(current + " never went down");
        else if (waited.compareTo(timeout) >= 0) abort(current + " didn't come back within " + timeout.toSeconds() + "s");
    }

    private void send(String name) {
        platform.info("Sending restart to " + name);
        int mine = run;
        panel.power(ids.get(name), "restart").whenComplete((x, error) -> {
            if (error == null) return;
            synchronized (this) {
                if (mine == run) abort(name + ": the panel refused the restart (" + error.getMessage() + ")");
            }
        });
    }

    private void abort(String why) {
        say("&cRestart stopped: " + why);
        platform.alert("Restart stopped: " + why);
        finishCurrent();
        queue.clear();
        run++;
        busy = false;
    }

    private void finishCurrent() {
        if (current != null) manager.hold(current, false);
        current = null;
        sentAt = null;
        updateAt = null;
    }

    private void say(String text) {
        platform.info(text.replaceAll("&.", ""));
        reply.accept(text);
    }
}
