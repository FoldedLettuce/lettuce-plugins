package xyz.foldedlettuce.lettucediscord;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/** The few Discord REST calls the ticket bot needs. Blocking, so only call it off the gateway thread. */
class DiscordApi {
    private final HttpClient http = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(10))
            .build();
    private final String base, token;

    DiscordApi(String base, String token) {
        this.base = base;
        this.token = token;
    }

    JsonElement get(String path) {
        return send("GET", path, null, null);
    }

    JsonElement call(String method, String path, JsonObject body) {
        return send(method, path, body == null ? null : body.toString().getBytes(StandardCharsets.UTF_8), "application/json");
    }

    JsonElement call(String method, String path, com.google.gson.JsonArray body) {
        return send(method, path, body.toString().getBytes(StandardCharsets.UTF_8), "application/json");
    }

    /** Posts a message with one text file attached. */
    JsonElement upload(String path, JsonObject message, String fileName, String text) {
        String boundary = "lettuce" + System.nanoTime();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"payload_json\"\r\n"
                + "Content-Type: application/json\r\n\r\n" + message + "\r\n--" + boundary
                + "\r\nContent-Disposition: form-data; name=\"files[0]\"; filename=\"" + fileName + "\"\r\n"
                + "Content-Type: text/plain; charset=utf-8\r\n\r\n" + text + "\r\n--" + boundary + "--\r\n")
                .getBytes(StandardCharsets.UTF_8));
        return send("POST", path, out.toByteArray(), "multipart/form-data; boundary=" + boundary);
    }

    private JsonElement send(String method, String path, byte[] body, String type) {
        HttpRequest.Builder req = HttpRequest.newBuilder(URI.create(base + path))
                .timeout(Duration.ofSeconds(15))
                .header("Authorization", "Bot " + token)
                .header("User-Agent", "DiscordBot (https://github.com/FoldedLettuce/lettuce-plugins, 1.0) LettuceDiscord");
        if (body != null) req.header("Content-Type", type);
        req.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofByteArray(body));
        // the route without ids or interaction tokens, safe to log
        String route = method + " " + path.replaceAll("\\?.*", "").replaceAll("/(interactions|webhooks)/\\d+/[^/]+", "/$1/..");
        try {
            for (int attempt = 1; ; attempt++) {
                HttpResponse<String> res = http.send(req.build(), HttpResponse.BodyHandlers.ofString());
                int code = res.statusCode();
                if (code == 429 && attempt < 4) {
                    double wait = 1;
                    try {
                        wait = JsonParser.parseString(res.body()).getAsJsonObject().get("retry_after").getAsDouble();
                    } catch (RuntimeException ignored) { }
                    if (wait <= 10) {
                        Thread.sleep((long) (Math.max(0.25, wait) * 1000));
                        continue;
                    }
                }
                if (code / 100 != 2) {
                    String why = res.body().replaceAll("\\s+", " ");
                    throw new IllegalStateException(route + " got HTTP " + code + " "
                            + (why.length() > 300 ? why.substring(0, 300) : why));
                }
                return res.body().isBlank() ? new JsonObject() : JsonParser.parseString(res.body());
            }
        } catch (java.io.IOException e) {
            throw new IllegalStateException(route + " failed: " + e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(route + " interrupted");
        }
    }
}
