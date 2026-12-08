package xyz.foldedlettuce.lettucesleep;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Watches the latest release and gets new Lettuce jars onto every server, never restarting one with players on it.
 * Blocking on purpose: run() belongs on its own thread. No Velocity classes, so it can be tested on its own.
 */
public final class AutoUpdater {

    public record Jar(String version, long size) {}

    public interface Platform extends SleepManager.Platform {
        /** Players on the whole network. */
        int networkPlayers();
        void tellAdmins(String legacyText);
        void warnPlayers(String server, String legacyText);
        void pause(Duration time) throws InterruptedException;
        void save(Properties state);
    }

    public interface Releases {
        /** Plugin name to the jar in the latest release. */
        Map<String, Jar> latest() throws Exception;
    }

    public record Settings(String command, Duration downloadTimeout, Duration bootTimeout, Duration releaseEvery, Duration retryAfter) {}

    private static final Pattern JAR = Pattern.compile("(Lettuce[A-Za-z]+)(?:-[0-9][0-9.]*)?\\.jar");
    private static final Duration STEP = Duration.ofSeconds(5);

    private final SleepManager.Panel panel;
    private final Platform platform;
    private final SleepManager manager;
    private final BooleanSupplier restartGoing;
    private final Releases releases;
    private final Clock clock;
    private final Settings settings;
    private final Map<String, String> ids = new LinkedHashMap<>();
    /** "server.Plugin" = version that's known to be installed, "done.server" = release it was last fully checked against */
    private final Properties state;
    private final Map<String, String> notes = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<String, Instant> retryAt = new java.util.HashMap<>();
    private final Map<String, String> failedOn = new java.util.HashMap<>();
    private volatile Map<String, Jar> release = Map.of();
    private record Request(List<String> names, boolean now, java.util.function.Consumer<String> reply) {}
    private final java.util.concurrent.atomic.AtomicReference<Request> request = new java.util.concurrent.atomic.AtomicReference<>();
    /** Set while a "/lupdate run ... now" pass is going. */
    private boolean evenWithPlayers;
    private Instant fetchedAt;
    private volatile boolean enabled = true, checkNow;
    private volatile String working;
    private volatile String releaseError = "";

    public AutoUpdater(SleepManager.Panel panel, Platform platform, SleepManager manager, BooleanSupplier restartGoing,
                       Releases releases, Clock clock, Settings settings, Map<String, String> configured, Properties state) {
        this.panel = panel;
        this.platform = platform;
        this.manager = manager;
        this.restartGoing = restartGoing;
        this.releases = releases;
        this.clock = clock;
        this.settings = settings;
        this.state = state;
        enabled = !"false".equals(state.getProperty("enabled"));
        // proxy last: restarting it ends this plugin
        configured.forEach((name, id) -> { if (!id.isBlank() && !name.equals("proxy")) ids.put(name, id); });
        if (!configured.getOrDefault("proxy", "").isBlank()) ids.put("proxy", configured.get("proxy"));
    }

    /** The server being updated right now, or null. */
    public String working() { return working; }

    public void setEnabled(boolean on) {
        enabled = on;
        state.setProperty("enabled", String.valueOf(on));
        platform.save(state);
    }

    public void checkSoon() {
        checkNow = true;
    }

    /** True after checkSoon() until the next run, so the loop can stop waiting. */
    public boolean takeCheckRequest() {
        return checkNow;
    }

    /** Server names in update order, proxy last. */
    public List<String> servers() {
        return List.copyOf(ids.keySet());
    }

    /** A server name, "backends" or "all". Empty if there's no such target. */
    public List<String> resolve(String target) {
        if (target.equals("all")) return servers();
        if (target.equals("backends")) return ids.keySet().stream().filter(n -> !n.equals("proxy")).toList();
        return ids.containsKey(target) ? List.of(target) : List.of();
    }

    /** Update these on the next pass. now = restart them even with players on. */
    public void updateNow(List<String> names, boolean now, java.util.function.Consumer<String> reply) {
        request.set(new Request(names, now, reply));
        checkNow = true;
    }

    /** What each server has on disk compared with the latest release. Changes nothing on the servers. */
    public List<String> report(List<String> names) throws Exception {
        release = releases.latest();
        List<String> out = new ArrayList<>();
        for (String name : names) {
            try {
                List<String> parts = new ArrayList<>();
                for (String plugin : installed(name)) {
                    String version = release.get(plugin).version();
                    String label = plugin.replace("Lettuce", "") + " " + version;
                    if (!downloaded(name, List.of(plugin))) parts.add("&c" + label + " not downloaded");
                    else if (!version.equals(state.getProperty(name + "." + plugin))) parts.add("&e" + label + " downloaded, needs restart");
                    else parts.add("&a" + label);
                }
                out.add("&f" + name + "&7: " + String.join("&8 | ", parts));
            } catch (InterruptedException e) {
                throw e;
            } catch (Exception e) {
                out.add("&f" + name + "&7: &ccouldn't check (" + e.getMessage() + ")");
            }
        }
        return out;
    }

    public List<String> status() {
        List<String> out = new ArrayList<>();
        out.add("&aAuto update: " + (enabled ? "&fon" : "&coff"));
        if (!releaseError.isEmpty()) out.add("&cCan't check GitHub: " + releaseError);
        for (String name : ids.keySet()) {
            Map<String, String> have = new TreeMap<>();
            for (String key : state.stringPropertyNames()) {
                if (key.startsWith(name + ".")) have.put(key.substring(name.length() + 1), state.getProperty(key));
            }
            StringBuilder line = new StringBuilder("&f" + name + "&7: " + notes.getOrDefault(name, have.isEmpty() ? "not checked yet" : "up to date"));
            have.forEach((plugin, version) -> line.append("&8 | &7").append(plugin.replace("Lettuce", "")).append(' ').append(version));
            out.add(line.toString());
        }
        return out;
    }

    /** What admins hear about when they join. */
    public List<String> pending() {
        List<String> out = new ArrayList<>();
        notes.forEach((name, note) -> out.add("&f" + name + "&7: " + note));
        out.sort(null);
        return out;
    }

    /** One pass over every server. Call about once a minute. */
    public void run() throws InterruptedException {
        Request asked = request.getAndSet(null);
        boolean forced = checkNow || asked != null;
        checkNow = false;
        if (!enabled && !forced) return;
        if (forced) { retryAt.clear(); fetchedAt = null; }
        if (!fetch()) {
            if (asked != null) asked.reply().accept("&cCan't check GitHub: " + releaseError);
            return;
        }
        String signature = new TreeMap<>(release).entrySet().stream()
                .map(e -> e.getKey() + "=" + e.getValue().version()).reduce("", (a, b) -> a + b + ";");
        List<String> names = asked == null ? servers() : asked.names();
        if (asked != null) names.forEach(this::forgetMissing);
        evenWithPlayers = asked != null && asked.now();
        try {
            downloadTogether(names, signature, asked != null);
            for (String name : names) {
                if (restartGoing.getAsBoolean() || (!enabled && !forced)) return;
                if (skip(name, signature)) continue;
                try {
                    check(name, signature);
                } catch (InterruptedException e) {
                    throw e;
                } catch (Exception e) {
                    Throwable cause = e.getCause() != null ? e.getCause() : e;
                    fail(name, signature, String.valueOf(cause.getMessage()));
                } finally {
                    working = null;
                }
            }
            if (asked != null) {
                names.forEach(name -> asked.reply().accept("&f" + name + "&7: " + notes.getOrDefault(name,
                        signature.equals(state.getProperty("done." + name)) ? "&aup to date" : "&enot finished, see /lupdate status")));
            }
        } finally {
            evenWithPlayers = false;
            working = null;
        }
    }

    private boolean skip(String name, String signature) {
        if (signature.equals(state.getProperty("done." + name))) return true;
        Instant later = retryAt.get(name);
        return later != null && signature.equals(failedOn.get(name)) && clock.instant().isBefore(later);
    }

    /** A manual run trusts the disk over what was recorded earlier. */
    private void forgetMissing(String name) {
        state.remove("done." + name);
        try {
            for (String plugin : installed(name)) {
                if (!downloaded(name, List.of(plugin))) state.remove(name + "." + plugin);
            }
        } catch (Exception e) {
            platform.info("Couldn't read " + name + ": " + e.getMessage()); // check() reports it
        }
    }

    /** Sends the update command to every running backend at once, then waits for all of them. Restarts come after. */
    private void downloadTogether(List<String> names, String signature, boolean manual) throws InterruptedException {
        Map<String, List<String>> waitingFor = new LinkedHashMap<>();
        for (String name : names) {
            // the proxy goes by itself, last. Sleeping servers are woken one at a time
            if (name.equals("proxy") || restartGoing.getAsBoolean() || skip(name, signature)) continue;
            try {
                if (!manual && busyWithPlayers(name)) continue;
                List<String> wanted = outdated(name);
                if (wanted.isEmpty() || !get(panel.state(ids.get(name))).equals("running") || downloaded(name, wanted)) continue;
                working = name;
                get(panel.command(ids.get(name), settings.command()));
                waitingFor.put(name, wanted);
            } catch (InterruptedException e) {
                throw e;
            } catch (Exception e) {
                platform.info("Couldn't start the update on " + name + ": " + e.getMessage());
            }
        }
        for (Duration waited = Duration.ZERO; !waitingFor.isEmpty() && waited.compareTo(settings.downloadTimeout()) < 0; waited = waited.plus(STEP)) {
            platform.pause(STEP);
            for (var it = waitingFor.entrySet().iterator(); it.hasNext(); ) {
                var entry = it.next();
                try {
                    if (downloaded(entry.getKey(), entry.getValue())) it.remove();
                } catch (InterruptedException e) {
                    throw e;
                } catch (Exception e) {
                    platform.info("Couldn't read " + entry.getKey() + ": " + e.getMessage());
                }
            }
        }
        // whatever never arrived is failed here, so it isn't sent the command a second time
        waitingFor.forEach((name, wanted) -> fail(name, signature, "'" + settings.command() + "' didn't bring in " + describe(wanted)));
    }

    private boolean fetch() {
        if (fetchedAt != null && Duration.between(fetchedAt, clock.instant()).compareTo(settings.releaseEvery()) < 0) return !release.isEmpty();
        fetchedAt = clock.instant();
        try {
            release = releases.latest();
            releaseError = "";
        } catch (Exception e) {
            releaseError = String.valueOf(e.getMessage());
            platform.info("Update check failed: " + releaseError);
        }
        return !release.isEmpty();
    }

    private void check(String name, String signature) throws Exception {
        List<String> wanted = outdated(name);
        if (wanted.isEmpty()) {
            done(name, signature, List.of());
            return;
        }
        boolean downloaded = downloaded(name, wanted);
        String power = get(panel.state(ids.get(name)));
        String what = describe(wanted);
        if (power.equals("offline")) {
            if (downloaded) done(name, signature, wanted); // loads on its next start
            else if (manager.manages(name)) wakeAndUpdate(name, signature, wanted);
            else notes.put(name, "&e" + what + " waiting, server is offline");
            return;
        }
        if (!power.equals("running")) return;
        if (!evenWithPlayers && busyWithPlayers(name)) {
            waiting(name, what);
            return;
        }
        working = name;
        if (!downloaded && !download(name, wanted)) {
            fail(name, signature, "'" + settings.command() + "' didn't bring in " + what);
            return;
        }
        if (busyWithPlayers(name)) {
            if (!evenWithPlayers) { // someone joined during the download
                waiting(name, what);
                return;
            }
            platform.warnPlayers(name, "&e" + (name.equals("proxy") ? "The network" : SleepManager.label(name))
                    + " is restarting for an update in 15 seconds.");
            platform.pause(Duration.ofSeconds(15));
        }
        restart(name, signature, wanted);
    }

    private void wakeAndUpdate(String name, String signature, List<String> wanted) throws Exception {
        working = name;
        notes.put(name, "&bwaking to update " + describe(wanted));
        platform.info("Waking " + name + " to update " + describe(wanted));
        boolean ok = false;
        manager.hold(name, true); // anyone who tries to join is queued until we're done
        try {
            get(panel.power(ids.get(name), "start"));
            if (!waitFor(name, true)) {
                fail(name, signature, "didn't start");
                return;
            }
            platform.pause(Duration.ofSeconds(15)); // let the updater plugin finish loading
            ok = download(name, wanted);
            if (platform.players(name) == 0 && manager.waiting(name) == 0) {
                get(panel.power(ids.get(name), "stop"));
                waitFor(name, false);
                if (ok) done(name, signature, wanted);
            } else if (ok) {
                waiting(name, describe(wanted)); // someone wants it, so it restarts once they leave
            }
            if (!ok) fail(name, signature, "'" + settings.command() + "' didn't bring in " + describe(wanted));
        } finally {
            manager.hold(name, false);
        }
    }

    private void restart(String name, String signature, List<String> wanted) throws Exception {
        String what = describe(wanted);
        platform.tellAdmins("&eUpdating " + name + ": " + what + ". Restarting it now.");
        platform.info("Restarting " + name + " for " + what);
        if (name.equals("proxy")) {
            done(name, signature, wanted); // saved first, we won't be around afterwards
            get(panel.power(ids.get(name), "restart"));
            return;
        }
        manager.hold(name, true);
        try {
            get(panel.power(ids.get(name), "restart"));
            if (!waitFor(name, false) || !waitFor(name, true)) {
                fail(name, signature, "didn't come back from its update restart");
                return;
            }
            done(name, signature, wanted);
            platform.tellAdmins("&a" + SleepManager.label(name) + " updated: " + what);
        } finally {
            manager.hold(name, false);
        }
    }

    private boolean busyWithPlayers(String name) {
        return name.equals("proxy") ? platform.networkPlayers() > 0 : platform.players(name) > 0;
    }

    private void waiting(String name, String what) {
        String note = "&e" + what + " ready, restarting when " + (name.equals("proxy") ? "the network" : "it") + " is empty";
        if (!note.equals(notes.put(name, note))) platform.tellAdmins("&e" + SleepManager.label(name) + ": " + note);
    }

    private void done(String name, String signature, List<String> updated) {
        for (String plugin : updated) state.setProperty(name + "." + plugin, release.get(plugin).version());
        state.setProperty("done." + name, signature);
        notes.remove(name);
        retryAt.remove(name);
        platform.save(state);
    }

    private void fail(String name, String signature, String why) {
        retryAt.put(name, clock.instant().plus(settings.retryAfter()));
        boolean repeat = signature.equals(failedOn.put(name, signature));
        notes.put(name, "&cupdate failed: " + why);
        platform.info("Update of " + name + " failed: " + why);
        if (!repeat) {
            platform.tellAdmins("&cUpdate of " + name + " failed: " + why);
            platform.alert("Update of " + name + " failed: " + why);
        }
    }

    /** Lettuce plugins this server has whose recorded version isn't the released one. */
    private List<String> outdated(String name) throws Exception {
        return installed(name).stream()
                .filter(plugin -> !release.get(plugin).version().equals(state.getProperty(name + "." + plugin)))
                .toList();
    }

    /** Lettuce plugins in this server's plugins folder that the release has too. */
    private List<String> installed(String name) throws Exception {
        Map<String, Long> files = get(panel.files(ids.get(name), "/plugins"));
        List<String> out = new ArrayList<>();
        for (String file : files.keySet()) {
            Matcher m = JAR.matcher(file);
            if (!m.matches()) continue;
            String plugin = m.group(1);
            if (release.containsKey(plugin) && !out.contains(plugin)) out.add(plugin);
        }
        out.sort(null);
        return out;
    }

    /** True when every wanted jar is on disk, matched by size, in plugins/ or plugins/update/. */
    private boolean downloaded(String name, List<String> wanted) throws Exception {
        Map<String, Long> files = get(panel.files(ids.get(name), "/plugins"));
        Map<String, Long> staged;
        try {
            staged = get(panel.files(ids.get(name), "/plugins/update"));
        } catch (InterruptedException e) {
            throw e;
        } catch (Exception e) {
            staged = Map.of(); // no update folder
        }
        for (String plugin : wanted) {
            long size = release.get(plugin).size();
            boolean found = false;
            for (Map<String, Long> dir : List.of(files, staged)) {
                for (var file : dir.entrySet()) {
                    Matcher m = JAR.matcher(file.getKey());
                    if (m.matches() && m.group(1).equals(plugin) && file.getValue() == size) found = true;
                }
            }
            if (!found) return false;
        }
        return true;
    }

    private boolean download(String name, List<String> wanted) throws Exception {
        if (downloaded(name, wanted)) return true;
        get(panel.command(ids.get(name), settings.command()));
        for (Duration waited = Duration.ZERO; waited.compareTo(settings.downloadTimeout()) < 0; waited = waited.plus(STEP)) {
            platform.pause(STEP);
            if (downloaded(name, wanted)) {
                platform.pause(STEP); // let the write finish
                return true;
            }
        }
        return false;
    }

    private boolean waitFor(String name, boolean up) throws Exception {
        for (Duration waited = Duration.ZERO; waited.compareTo(settings.bootTimeout()) < 0; waited = waited.plus(STEP)) {
            platform.pause(STEP);
            String power = get(panel.state(ids.get(name)));
            boolean answers = get(platform.ping(name));
            if (up ? power.equals("running") && answers : !power.equals("running") || !answers) return true;
        }
        return false;
    }

    private String describe(List<String> wanted) {
        return String.join(", ", wanted.stream().map(p -> p + " " + release.get(p).version()).toList());
    }

    private static <T> T get(CompletableFuture<T> future) throws Exception {
        return future.get(30, TimeUnit.SECONDS);
    }
}
