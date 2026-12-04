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

    static SleepManager make(LocalTime maintenance) {
        state = "running"; up = true; broken = false; players = 0; sent.clear(); moved.clear(); alerts.clear();
        var panel = new SleepManager.Panel() {
            public CompletableFuture<String> state(String id) {
                return broken ? CompletableFuture.failedFuture(new IllegalStateException("down")) : CompletableFuture.completedFuture(state);
            }
            public CompletableFuture<Void> power(String id, String signal) { sent.add(signal); return CompletableFuture.completedFuture(null); }
        };
        var platform = new SleepManager.Platform() {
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
        return new SleepManager(panel, platform, clock, settings, Map.of("skyblock", "abc", "lobby", "never"));
    }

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
    }
}
