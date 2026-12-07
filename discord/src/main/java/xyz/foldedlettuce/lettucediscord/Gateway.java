package xyz.foldedlettuce.lettucediscord;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.logging.Logger;

/**
 * Minimal Discord gateway: stays online and hands over events. Button clicks and slash commands need no
 * intents, reading chat does. Reconnects with a fresh identify, backing off up to a minute.
 * Everything runs on one thread.
 */
final class Gateway {
    private final String url, token;
    private int intents;
    private final BiConsumer<String, JsonObject> events;
    private final Logger log;
    private final HttpClient http = HttpClient.newHttpClient();
    private final ScheduledExecutorService thread = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "LettuceDiscord-Gateway");
        t.setDaemon(true);
        return t;
    });
    private WebSocket socket;
    private ScheduledFuture<?> heartbeat;
    private int generation, failures;
    private Long sequence;
    private boolean acked;
    private volatile boolean stopped;
    volatile String status = "connecting";

    Gateway(String url, String token, int intents, BiConsumer<String, JsonObject> events, Logger log) {
        this.url = url;
        this.token = token;
        this.intents = intents;
        this.events = events;
        this.log = log;
    }

    void start() {
        thread.execute(this::connect);
    }

    void stop() {
        stopped = true;
        status = "stopped";
        thread.execute(() -> {
            if (heartbeat != null) heartbeat.cancel(false);
            if (socket != null) socket.sendClose(WebSocket.NORMAL_CLOSURE, "bye");
        });
        thread.shutdown();
    }

    private void connect() {
        if (stopped) return;
        int mine = ++generation;
        sequence = null;
        http.newWebSocketBuilder().buildAsync(URI.create(url), new Listener(mine)).whenComplete((ws, error) -> {
            if (stopped) return;
            thread.execute(() -> {
                if (error != null) reconnect(mine, "could not connect: " + error.getMessage());
                else if (mine == generation) socket = ws;
            });
        });
    }

    private void reconnect(int from, String why) {
        if (stopped || from != generation) return;
        generation++;
        if (heartbeat != null) heartbeat.cancel(false);
        if (socket != null) socket.abort();
        socket = null;
        long wait = Math.min(60, 2L << Math.min(5, failures++));
        status = "reconnecting (" + why + ")";
        log.info("LettuceDiscord: Discord " + why + ", reconnecting in " + wait + "s");
        thread.schedule(this::connect, wait, TimeUnit.SECONDS);
    }

    private void send(WebSocket ws, int op, com.google.gson.JsonElement data) {
        JsonObject o = new JsonObject();
        o.addProperty("op", op);
        o.add("d", data);
        ws.sendText(o.toString(), true);
    }

    private void beat(WebSocket ws, int from) {
        if (from != generation) return;
        if (!acked) {
            reconnect(from, "stopped answering");
            return;
        }
        acked = false;
        send(ws, 1, sequence == null ? com.google.gson.JsonNull.INSTANCE : new com.google.gson.JsonPrimitive(sequence));
    }

    private void handle(WebSocket ws, int from, String text) {
        if (from != generation) return;
        socket = ws;
        JsonObject m = JsonParser.parseString(text).getAsJsonObject();
        if (m.has("s") && !m.get("s").isJsonNull()) sequence = m.get("s").getAsLong();
        switch (m.get("op").getAsInt()) {
            case 10 -> {
                long every = m.getAsJsonObject("d").get("heartbeat_interval").getAsLong();
                acked = true;
                heartbeat = thread.scheduleAtFixedRate(() -> beat(ws, from),
                        (long) (every * ThreadLocalRandom.current().nextDouble()), every, TimeUnit.MILLISECONDS);
                JsonObject props = new JsonObject();
                props.addProperty("os", "linux");
                props.addProperty("browser", "LettuceDiscord");
                props.addProperty("device", "LettuceDiscord");
                JsonObject identify = new JsonObject();
                identify.addProperty("token", token);
                identify.addProperty("intents", intents);
                identify.add("properties", props);
                send(ws, 2, identify);
            }
            case 11 -> acked = true;
            case 1 -> send(ws, 1, sequence == null ? com.google.gson.JsonNull.INSTANCE : new com.google.gson.JsonPrimitive(sequence));
            case 7, 9 -> reconnect(from, "asked for a reconnect");
            case 0 -> {
                String type = m.get("t").getAsString();
                if (type.equals("READY")) {
                    failures = 0;
                    status = "online";
                }
                events.accept(type, m.getAsJsonObject("d"));
            }
            default -> { }
        }
    }

    private final class Listener implements WebSocket.Listener {
        private final int mine;
        private final StringBuilder buffer = new StringBuilder();

        Listener(int mine) { this.mine = mine; }

        @Override
        public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
            buffer.append(data);
            if (last) {
                String text = buffer.toString();
                buffer.setLength(0);
                if (!stopped) thread.execute(() -> {
                    try {
                        handle(ws, mine, text);
                    } catch (Throwable t) {
                        log.warning("LettuceDiscord: bad gateway message: " + t);
                    }
                });
            }
            ws.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket ws, int code, String reason) {
            if (!stopped) thread.execute(() -> {
                // retrying a bad token forever gets the token reset by Discord
                if (code == 4014 && (intents & 2) != 0 && mine == generation) {
                    // better to run without join/leave logs than not at all
                    intents &= ~2;
                    log.warning("LettuceDiscord: turn on Server Members Intent in the Developer Portal, "
                            + "member joins and leaves aren't logged until then");
                    reconnect(mine, "refused the members intent");
                } else if ((code == 4004 || code == 4014) && mine == generation) {
                    status = (code == 4004 ? "bad bot token. Fix it" : "turn on Message Content Intent in the Developer Portal")
                            + " and run /lettucediscord reload";
                    log.severe("LettuceDiscord: " + status);
                    if (heartbeat != null) heartbeat.cancel(false);
                    generation++;
                } else {
                    reconnect(mine, "closed the connection (" + code + ")");
                }
            });
            return null;
        }

        @Override
        public void onError(WebSocket ws, Throwable error) {
            if (!stopped) thread.execute(() -> reconnect(mine, "connection error: " + error.getMessage()));
        }
    }
}
