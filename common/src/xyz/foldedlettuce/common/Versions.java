package xyz.foldedlettuce.common;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Compares the running Lettuce plugins with the jars in the latest GitHub release. Plain JDK, shared by LettuceCore
 * (backends) and LettuceChat (proxy). Messages use '&amp;' colour codes.
 */
public final class Versions {
    public static final String PERMISSION = "lettuce.updates";
    private static final URI LATEST = URI.create("https://api.github.com/repos/FoldedLettuce/lettuce-plugins/releases/latest");
    private static final Pattern ASSET = Pattern.compile("\"name\"\\s*:\\s*\"(Lettuce[A-Za-z]+)-(\\d+(?:\\.\\d+)*)\\.jar\"");
    /** GitHub allows 60 anonymous requests an hour for the whole house, so answers are reused */
    private static final long KEEP_MS = Duration.ofMinutes(15).toMillis();
    private static final long FORCED_KEEP_MS = Duration.ofMinutes(1).toMillis();

    private final Path pluginsDir;
    private Map<String, String> latest;
    private String error = "";
    private long checkedAt;

    public record Report(List<String> all, List<String> outdated, String error) { }

    public Versions(Path pluginsDir) {
        this.pluginsDir = pluginsDir;
    }

    /** Never blocks the caller. fresh = someone asked by command, so only reuse a very recent answer. */
    public CompletableFuture<Report> check(Map<String, String> running, boolean fresh) {
        Map<String, String> copy = new TreeMap<>(running);
        return CompletableFuture.supplyAsync(() -> {
            synchronized (this) {
                long age = System.currentTimeMillis() - checkedAt;
                if (checkedAt == 0 || age > (fresh ? FORCED_KEEP_MS : KEEP_MS)) fetch();
                return report(copy, latest, error);
            }
        });
    }

    static Report report(Map<String, String> running, Map<String, String> latest, String error) {
        List<String> all = new ArrayList<>(), outdated = new ArrayList<>();
        running.forEach((name, have) -> {
            String newest = latest == null ? null : latest.get(name);
            if (newest == null) {
                all.add("&f" + name + " " + have + " &7(couldn't check)");
            } else if (newer(newest, have)) {
                String line = "&f" + name + " &c" + have + " &7-> &a" + newest;
                all.add(line + " &e(needs update)");
                outdated.add(line);
            } else {
                all.add("&f" + name + " &a" + have + " &7(up to date)");
            }
        });
        return new Report(all, outdated, error);
    }

    static Map<String, String> parse(String json) {
        Map<String, String> found = new TreeMap<>();
        Matcher m = ASSET.matcher(json);
        while (m.find()) found.put(m.group(1), m.group(2));
        return found;
    }

    static boolean newer(String a, String b) {
        String[] x = a.split("[.-]"), y = b.split("[.-]");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int l = number(x, i), r = number(y, i);
            if (l != r) return l > r;
        }
        return false;
    }

    private static int number(String[] parts, int i) {
        if (i >= parts.length || !parts[i].matches("\\d{1,9}")) return 0;
        return Integer.parseInt(parts[i]);
    }

    private void fetch() {
        checkedAt = System.currentTimeMillis();
        try (HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()) {
            HttpRequest.Builder request = HttpRequest.newBuilder(LATEST).timeout(Duration.ofSeconds(15))
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "lettuce-plugins");
            String token = token(pluginsDir);
            if (!token.isEmpty()) request.header("Authorization", "Bearer " + token);
            HttpResponse<String> response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                latest = null;
                error = "GitHub answered " + response.statusCode()
                        + (response.statusCode() == 404 || response.statusCode() == 401 ? " (check updates.key in AutoUpdatePlugins)" : "");
                return;
            }
            latest = parse(response.body());
            error = "";
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            latest = null;
            error = "interrupted";
        } catch (Exception e) {
            latest = null;
            error = "couldn't reach GitHub: " + e.getClass().getSimpleName();
        }
    }

    /** The private repo needs a token. This reuses the one AutoUpdatePlugins downloads the jars with. */
    static String token(Path pluginsDir) {
        try (DirectoryStream<Path> dirs = Files.newDirectoryStream(pluginsDir)) {
            for (Path dir : dirs) {
                Path config = dir.resolve("config.yml");
                if (dir.getFileName().toString().equalsIgnoreCase("AutoUpdatePlugins") && Files.isRegularFile(config)) {
                    return updatesKey(Files.readAllLines(config));
                }
            }
        } catch (Exception ignored) {
            // no token just means an anonymous check
        }
        return "";
    }

    static String updatesKey(List<String> lines) {
        boolean inUpdates = false;
        for (String line : lines) {
            if (line.isBlank() || line.strip().startsWith("#")) continue;
            if (!Character.isWhitespace(line.charAt(0))) {
                inUpdates = line.startsWith("updates:");
            } else if (inUpdates && line.strip().startsWith("key:")) {
                String value = line.strip().substring(4).replaceAll("\\s+#.*$", "").strip().replaceAll("^[\"']|[\"']$", "");
                return value.matches("(gh[a-z]_|github_pat_)[A-Za-z0-9_]+") ? value : "";
            }
        }
        return "";
    }
}
