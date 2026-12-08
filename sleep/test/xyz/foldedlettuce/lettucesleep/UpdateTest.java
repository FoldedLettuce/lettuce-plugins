package xyz.foldedlettuce.lettucesleep;

import java.time.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/** Auto updater against a fake network. Run with sleep/test.sh */
public final class UpdateTest {
    static Instant now;
    static Map<String, String> power;
    static Map<String, Long> disk;
    static int players;
    static boolean aupWorks;
    static final List<String> sent = new ArrayList<>(), alerts = new ArrayList<>();

    static AutoUpdater make(String initial, String server) {
        now = Instant.parse("2026-12-04T18:00:00Z");
        power = new HashMap<>(Map.of(server, initial));
        disk = new HashMap<>(Map.of(server, 100L));
        players = 0; aupWorks = true; sent.clear(); alerts.clear();
        var panel = new SleepManager.Panel() {
            public CompletableFuture<String> state(String id) { return CompletableFuture.completedFuture(power.get(id)); }
            public CompletableFuture<Void> power(String id, String signal) {
                sent.add(signal);
                power.put(id, signal.equals("stop") ? "offline" : signal.equals("restart") ? "starting" : "running");
                return CompletableFuture.completedFuture(null);
            }
            public CompletableFuture<Void> command(String id, String command) {
                sent.add(command);
                if (aupWorks) disk.put(id, 200L);
                return CompletableFuture.completedFuture(null);
            }
            public CompletableFuture<Map<String, Long>> files(String id, String dir) {
                return CompletableFuture.completedFuture(dir.equals("/plugins") ? Map.of("LettuceCore.jar", disk.get(id), "Other.jar", 5L) : Map.of());
            }
        };
        var platform = new AutoUpdater.Platform() {
            public int players(String s) { return players; }
            public int networkPlayers() { return players; }
            public CompletableFuture<Boolean> ping(String s) { return CompletableFuture.completedFuture(power.get(s).equals("running")); }
            public void tell(UUID p, String t) { }
            public void connect(UUID p, String s) { }
            public void info(String m) { }
            public void alert(String m) { alerts.add(m); }
            public void tellAdmins(String t) { }
            public void warnPlayers(String s, String t) { }
            public void pause(Duration d) {
                now = now.plus(d);
                power.replaceAll((k, v) -> v.equals("starting") ? "booting" : v.equals("booting") ? "running" : v);
            }
            public void save(Properties p) { }
        };
        Clock clock = new Clock() {
            public ZoneId getZone() { return ZoneId.of("UTC"); }
            public Clock withZone(ZoneId z) { return this; }
            public Instant instant() { return now; }
        };
        var sleep = new SleepManager(panel, platform, clock,
                new SleepManager.Settings(Duration.ofMinutes(20), Duration.ofSeconds(180), null, Duration.ZERO), Map.of("skyblock", "skyblock"));
        return new AutoUpdater(panel, platform, sleep, () -> false, () -> Map.of("LettuceCore", new AutoUpdater.Jar("2.0.0", 200)), clock,
                new AutoUpdater.Settings("aup update", Duration.ofMinutes(2), Duration.ofMinutes(3), Duration.ofMinutes(10), Duration.ofHours(6)),
                Map.of(server, server), new Properties());
    }

    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what + " " + sent); System.out.println("ok " + what); }

    public static void main(String[] args) throws Exception {
        var u = make("offline", "skyblock");
        u.run();
        check(sent.equals(List.of("start", "aup update", "stop")), "wakes, updates and sleeps");
        u.run();
        check(sent.size() == 3, "then leaves it alone");

        u = make("running", "lobby"); players = 1; u.run();
        check(sent.isEmpty() && u.pending().size() == 1, "never touches a server with players");
        players = 0; u.run();
        check(sent.equals(List.of("aup update", "restart")) && u.pending().isEmpty(), "updates once empty");

        u = make("running", "proxy"); players = 1; u.run();
        check(sent.isEmpty(), "proxy waits for an empty network");

        u = make("offline", "skyblock"); disk.put("skyblock", 200L); u.run();
        check(sent.isEmpty(), "doesn't wake a server that already has the jar");

        u = make("running", "lobby"); aupWorks = false; u.run(); u.run();
        check(sent.equals(List.of("aup update")) && alerts.size() == 1, "no restart if the download fails, alerts once");
        now = now.plus(Duration.ofHours(7)); aupWorks = true; u.run();
        check(sent.contains("restart"), "retries later");

        u = make("running", "lobby"); players = 1;
        check(u.report(List.of("lobby")).get(0).contains("not downloaded") && sent.isEmpty(), "check changes nothing");
        List<String> said = new ArrayList<>();
        u.updateNow(u.resolve("all"), false, said::add); u.run();
        check(sent.equals(List.of("aup update")) && said.size() == 1, "manual run downloads but leaves players alone");
        u.updateNow(u.resolve("lobby"), true, said::add); u.run();
        check(sent.equals(List.of("aup update", "restart")), "now restarts with players on");
    }
}
