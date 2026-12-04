package xyz.foldedlettuce.lettucesleep;

import com.google.gson.JsonParser;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/** The few Pterodactyl client API calls we need. */
final class PteroPanel implements SleepManager.Panel {
    private final HttpClient http = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(10))
            .build();
    private final String url, key;

    PteroPanel(String url, String key) {
        this.url = url.replaceAll("/+$", "");
        this.key = key;
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create(url + "/api/client/servers/" + path))
                .timeout(Duration.ofSeconds(10))
                .header("Authorization", "Bearer " + key)
                .header("Accept", "application/json")
                .header("Content-Type", "application/json")
                .header("User-Agent", "LettuceSleep");
    }

    private CompletableFuture<String> send(HttpRequest request) {
        return http.sendAsync(request, HttpResponse.BodyHandlers.ofString()).thenApply(res -> {
            if (res.statusCode() / 100 != 2) throw new IllegalStateException("panel returned HTTP " + res.statusCode());
            return res.body();
        });
    }

    @Override
    public CompletableFuture<String> state(String id) {
        return send(request(id + "/resources").GET().build()).thenApply(body ->
                JsonParser.parseString(body).getAsJsonObject().getAsJsonObject("attributes").get("current_state").getAsString());
    }

    @Override
    public CompletableFuture<Void> command(String id, String command) {
        String json = "{\"command\":\"" + command.replace("\\", "\\\\").replace("\"", "\\\"") + "\"}";
        return send(request(id + "/command").POST(HttpRequest.BodyPublishers.ofString(json)).build())
                .thenApply(body -> null);
    }

    @Override
    public CompletableFuture<Map<String, Long>> files(String id, String directory) {
        String query = URLEncoder.encode(directory, StandardCharsets.UTF_8);
        return send(request(id + "/files/list?directory=" + query).GET().build()).thenApply(body -> {
            Map<String, Long> out = new LinkedHashMap<>();
            for (var element : JsonParser.parseString(body).getAsJsonObject().getAsJsonArray("data")) {
                var file = element.getAsJsonObject().getAsJsonObject("attributes");
                if (file.get("is_file").getAsBoolean()) out.put(file.get("name").getAsString(), file.get("size").getAsLong());
            }
            return out;
        });
    }

    @Override
    public CompletableFuture<Void> power(String id, String signal) {
        return send(request(id + "/power")
                .POST(HttpRequest.BodyPublishers.ofString("{\"signal\":\"" + signal + "\"}")).build())
                .thenApply(body -> null);
    }
}
