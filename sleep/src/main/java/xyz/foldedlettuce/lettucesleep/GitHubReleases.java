package xyz.foldedlettuce.lettucesleep;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The jars in the latest release. A token is only needed once the repo is private. */
final class GitHubReleases implements AutoUpdater.Releases {
    private static final Pattern ASSET = Pattern.compile("(Lettuce[A-Za-z]+)-([0-9][0-9.]*)\\.jar");
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final String repo, token;

    GitHubReleases(String repo, String token) {
        this.repo = repo;
        this.token = token;
    }

    @Override
    public Map<String, AutoUpdater.Jar> latest() throws Exception {
        var request = HttpRequest.newBuilder(URI.create("https://api.github.com/repos/" + repo + "/releases/latest"))
                .timeout(Duration.ofSeconds(15))
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "LettuceSleep");
        if (!token.isEmpty()) request.header("Authorization", "Bearer " + token);
        var response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) throw new IllegalStateException("GitHub answered " + response.statusCode());
        Map<String, AutoUpdater.Jar> found = new LinkedHashMap<>();
        for (JsonElement element : JsonParser.parseString(response.body()).getAsJsonObject().getAsJsonArray("assets")) {
            JsonObject asset = element.getAsJsonObject();
            Matcher m = ASSET.matcher(asset.get("name").getAsString());
            if (m.matches()) found.put(m.group(1), new AutoUpdater.Jar(m.group(2), asset.get("size").getAsLong()));
        }
        return found;
    }
}
