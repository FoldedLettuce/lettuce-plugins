package xyz.foldedlettuce.lettucesleep;

import java.time.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/** Plain JDK test with a fake panel. Run with sleep/test.sh */
public final class SleepTest {
    static Instant now = Instant.parse("2026-12-04T18:00:00Z");
    static String state = "running";
    static boolean up = true, broken = false;
    static int players = 0;
    static final List<String> sent = new ArrayList<>(), moved = new ArrayList<>(), alerts = new ArrayList<>();

    static SleepManager.Panel lastPanel;
    static NetworkRestart.Platform lastPlatform;
    static Clock lastClock;

    static SleepManager make(LocalTime maintenance) {
        state = "running"; up = true; broken = false; players = 0; sent.clear(); moved.clear(); alerts.clear();
        var panel = new SleepManager.Panel() {
            public CompletableFuture<String> state(String id) {
                return broken ? CompletableFuture.failedFuture(new IllegalStateException("down")) : CompletableFuture.completedFuture(state);
            }
            public CompletableFuture<Void> power(String id, String signal) { sent.add(signal); return CompletableFuture.completedFuture(null); }
        };
        var platform = new NetworkRestart.Platform() {
            public void warnPlayers(String s, String t) { }
            public int players(String s) { return players; }
            public CompletableFuture<Boolean> ping(String s) { return CompletableFuture.completedFuture(up); }
            public void tell(UUID p, String t) { }
            public void connect(UUID p, String s) { moved.add(s); }
            public void info(String m) { }
            public void alert(String m) { alerts.add(m); }
        };
        Clock clock = new Clock() {
            public ZoneId getZone() { return ZoneId.of("America/Chicago"); }
            public Clock withZone(ZoneId z) { return this; }
            public Instant instant() { return now; }
        };
        var settings = new SleepManager.Settings(Duration.ofMinutes(20), Duration.ofSeconds(180), maintenance, Duration.ofMinutes(45));
        lastPanel = panel; lastPlatform = platform; lastClock = clock;
        return new SleepManager(panel, platform, clock, settings, Map.of("skyblock", "abc", "lobby", "never"));
    }

    static NetworkRestart restarter(SleepManager m) {
        return new NetworkRestart(lastPanel, lastPlatform, m, lastClock, Duration.ofSeconds(180), Duration.ofSeconds(15),
                Map.of("proxy", "p", "lobby", "l", "skyblock", "abc"));
    }

    static void step(NetworkRestart r, long seconds) { now = now.plusSeconds(seconds); r.tick(); }
    static void pass(SleepManager m, long seconds) { now = now.plusSeconds(seconds); m.tick(); }
    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what + " " + sent); System.out.println("ok " + what); }

    public static void main(String[] args) {
        var m = make(null);
        check(m.names().equals(List.of("skyblock")), "lobby can't be managed");
        m.tick(); pass(m, 1199);
        check(sent.isEmpty(), "stays up before idle limit");
        pass(m, 2);
        check(sent.equals(List.of("stop")) && m.isStopping("skyblock"), "stops when idle");

        state = "stopping"; m.queue("skyblock", UUID.randomUUID());
        check(sent.size() == 1 && moved.isEmpty(), "waits while stopping");
        state = "offline"; up = false; pass(m, 5);
        check(sent.equals(List.of("stop", "start")), "starts once offline");
        state = "starting"; pass(m, 20);
        state = "running"; up = true; pass(m, 5);
        check(moved.equals(List.of("skyblock")), "moves queued player when up");

        m = make(null); players = 1; m.tick(); pass(m, 5000);
        check(sent.isEmpty(), "never stops with players");
        m = make(null); m.tick(); broken = true; pass(m, 600); broken = false; pass(m, 700);
        check(sent.isEmpty(), "panel errors reset idle timer");

        m = make(null); state = "offline"; up = false; m.queue("skyblock", UUID.randomUUID()); pass(m, 31); pass(m, 150);
        check(sent.size() >= 2 && alerts.size() == 1 && moved.isEmpty(), "retries, then alerts on timeout");

        m = make(null); m.keepAwake("skyblock", Duration.ofMinutes(60)); pass(m, 5); pass(m, 3000);
        check(sent.isEmpty(), "keepawake holds");

        now = Instant.parse("2026-12-04T11:44:00Z");
        m = make(LocalTime.of(5, 45)); state = "offline"; up = false; m.tick();
        check(sent.isEmpty(), "nothing before window");
        pass(m, 61);
        check(sent.equals(List.of("start")), "maintenance wakes");
        state = "running"; up = true; pass(m, 30); pass(m, 1500);
        check(sent.size() == 1, "held during window");
        pass(m, 1200); pass(m, 1201);
        check(sent.equals(List.of("start", "stop")), "sleeps after window");

        m = make(null);
        var r = restarter(m);
        r.request("all", false, x -> { });
        r.tick();
        check(sent.isEmpty(), "restart waits for warning");
        step(r, 16);
        check(sent.equals(List.of("restart")), "restarts first server");
        check(m.isStopping("skyblock"), "held while restarting");
        state = "offline"; up = false; m.queue("skyblock", UUID.randomUUID()); pass(m, 5); step(r, 5);
        check(sent.size() == 1, "sleep logic doesn't interfere");
        state = "running"; up = true; step(r, 30);
        check(!m.isStopping("skyblock"), "released when back");
        pass(m, 5);
        check(moved.equals(List.of("skyblock")), "queued player moved after restart");
        step(r, 20);
        check(sent.size() == 2, "then the lobby");
        state = "offline"; up = false; step(r, 5); state = "running"; up = true; step(r, 30); step(r, 20);
        check(sent.size() == 3, "proxy last");

        m = make(null); r = restarter(m); r.request("all", true, x -> { });
        step(r, 1); step(r, 70);
        check(sent.size() == 1 && alerts.size() == 1 && r.status().contains("Nothing"), "aborts if a server never goes down");

        m = make(null); r = restarter(m); state = "offline"; r.request("skyblock", true, x -> { }); step(r, 5);
        check(sent.isEmpty(), "skips sleeping servers");

        m = make(null); r = restarter(m); r.request("backends", false, x -> { }); r.cancel(); step(r, 60);
        check(sent.isEmpty(), "cancel works");
    }
}
