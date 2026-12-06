package xyz.foldedlettuce.lettucecore;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.logging.Logger;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Posts to a Discord webhook when this server stops ticking or runs slow. Watches from its own thread, because a
 * frozen server can't report itself from the main one. Off until alert-webhook.txt has a URL in it.
 */
final class TickWatchdog {
    private static final long FROZEN_MS = 30_000, SLOW_AGAIN_MS = 15 * 60_000;
    private static final double SLOW_TPS = 15;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final Logger log;
    private volatile long lastTick = System.currentTimeMillis();
    private volatile double tps = 20;
    private volatile boolean occupied;
    private volatile boolean running = true;

    private TickWatchdog(Logger log) {
        this.log = log;
    }

    static TickWatchdog start(JavaPlugin plugin) {
        Path file = plugin.getDataFolder().toPath().resolve("alert-webhook.txt");
        String url;
        try {
            if (!Files.exists(file)) {
                Files.createDirectories(file.getParent());
                Files.writeString(file, "");
            }
            url = Files.readString(file).trim();
        } catch (Exception e) {
            plugin.getLogger().warning("Could not read " + file + ": " + e.getMessage());
            return null;
        }
        if (!url.startsWith("https://discord.com/api/webhooks/")) return null;
        TickWatchdog w = new TickWatchdog(plugin.getLogger());
        String server = serverName(plugin);
        plugin.getServer().getScheduler().runTaskTimer(plugin, () -> {
            w.lastTick = System.currentTimeMillis();
            w.tps = plugin.getServer().getTPS()[0];
            w.occupied = !plugin.getServer().getOnlinePlayers().isEmpty();
        }, 1L, 20L);
        Thread t = new Thread(() -> w.watch(url, server), "LettuceCore-Watchdog");
        t.setDaemon(true);
        t.start();
        return w;
    }

    private static String serverName(JavaPlugin plugin) {
        try {
            return net.luckperms.api.LuckPermsProvider.get().getServerName();
        } catch (Throwable t) {
            return "port " + plugin.getServer().getPort();
        }
    }

    void stop() {
        running = false;
    }

    private void watch(String url, String server) {
        boolean frozen = false;
        long slowSaid = 0;
        // startup (world loading) isn't a freeze
        long armed = System.currentTimeMillis() + 120_000;
        while (running) {
            try {
                Thread.sleep(5000);
            } catch (InterruptedException e) {
                return;
            }
            long now = System.currentTimeMillis();
            if (!running || now < armed) continue;
            // an empty server pauses its ticks on purpose (pause-when-empty-seconds)
            boolean stuck = occupied && now - lastTick > FROZEN_MS;
            if (stuck && !frozen) {
                post(url, "🔥 **" + server + "** hasn't ticked in 30 seconds");
            } else if (!stuck && frozen) {
                post(url, "✅ **" + server + "** is ticking again");
            } else if (!stuck && tps < SLOW_TPS && now - slowSaid > SLOW_AGAIN_MS) {
                slowSaid = now;
                post(url, "⚠️ **" + server + "** is running slow: " + Math.round(tps * 10) / 10.0 + " TPS");
            }
            frozen = stuck;
        }
    }

    private void post(String url, String text) {
        try {
            String json = "{\"content\":\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\"}";
            HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(json)).build();
            int code = http.send(req, HttpResponse.BodyHandlers.discarding()).statusCode();
            if (code / 100 != 2) log.warning("Alert webhook returned HTTP " + code);
        } catch (Exception e) {
            log.warning("Alert webhook failed: " + e.getMessage());
        }
    }
}
