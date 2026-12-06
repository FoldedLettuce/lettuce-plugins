package xyz.foldedlettuce.lettucediscord;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.function.Supplier;

/**
 * /setupserver: makes a Discord role for each rank, sets who can see and talk where, and adds the #players
 * channel. Safe to run again: it reuses what's there.
 */
final class Setup {
    /** A LuckPerms rank as Discord needs it. */
    record Rank(String group, String name, int color) { }

    private static final long VIEW = 1L << 10, SEND = 1L << 11, EMBED = 1L << 14, ATTACH = 1L << 15, HISTORY = 1L << 16;
    private static final long THREADS = (1L << 35) | (1L << 36) | (1L << 38);
    private static final long TALK = VIEW | SEND | EMBED | ATTACH | HISTORY;

    private final DiscordApi discord;
    private final String guild;
    /** highest first: new Discord roles go to the bottom, so this keeps the order */
    private final Supplier<List<Rank>> ranks;
    private final Path rolesFile;

    Setup(DiscordApi discord, String guild, Supplier<List<Rank>> ranks, Path rolesFile) {
        this.discord = discord;
        this.guild = guild;
        this.ranks = ranks;
        this.rolesFile = rolesFile;
    }

    /** group -> role id, as saved by the last run */
    static Map<String, String> saved(Path rolesFile) {
        Map<String, String> out = new LinkedHashMap<>();
        if (!Files.exists(rolesFile)) return out;
        Properties p = new Properties();
        try (var in = Files.newBufferedReader(rolesFile)) {
            p.load(in);
        } catch (IOException e) {
            return out;
        }
        p.stringPropertyNames().forEach(k -> out.put(k, p.getProperty(k)));
        return out;
    }

    /** Returns what happened, one line each. */
    List<String> run(String botId, PlayerBoard board) {
        List<String> report = new ArrayList<>();
        Map<String, String> roles = roles(report);
        JsonArray channels = discord.get("/guilds/" + guild + "/channels").getAsJsonArray();

        for (String name : List.of("welcome", "mc-joins")) {
            JsonObject c = find(channels, name, 0);
            if (c == null) {
                report.add("No #" + name + " channel, skipped");
                continue;
            }
            String id = c.get("id").getAsString();
            attempt(report, "#" + name + " is now read only", () -> {
                allow(id, botId, 1, TALK, 0); // the bot first, so it can't lock itself out
                try {
                    allow(id, guild, 0, 0, SEND | THREADS);
                } catch (RuntimeException e) { // no thread permissions to give away
                    allow(id, guild, 0, 0, SEND);
                }
            });
        }

        JsonObject category = find(channels, "Admin", 4);
        if (category == null) {
            report.add("No Admin category, so no private channels were set");
            return report;
        }
        String parent = category.get("id").getAsString();
        List<JsonObject> private_ = new ArrayList<>(List.of(category));
        for (JsonElement e : channels) {
            JsonObject c = e.getAsJsonObject();
            if (c.has("parent_id") && !c.get("parent_id").isJsonNull() && c.get("parent_id").getAsString().equals(parent)) {
                private_.add(c);
            }
        }
        JsonObject players = find(channels, "players", 0);
        if (players == null) {
            attempt(report, "Made #players", () -> {
                JsonObject spec = Tickets.obj("name", "players", "type", 0, "parent_id", parent);
                JsonArray access = new JsonArray();
                access.add(overwrite(guild, 0, 0, VIEW));
                access.add(overwrite(botId, 1, TALK, 0));
                spec.add("permission_overwrites", access);
                private_.add(discord.call("POST", "/guilds/" + guild + "/channels", spec).getAsJsonObject());
            });
        } else if (!private_.contains(players)) {
            private_.add(players);
        }
        for (JsonObject c : private_) {
            String id = c.get("id").getAsString(), name = c.get("name").getAsString();
            boolean ownerOnly = name.equalsIgnoreCase("players"); // the server owner sees everything anyway
            attempt(report, (c.get("type").getAsInt() == 4 ? "" : "#") + name + (ownerOnly ? " is just you" : " is staff only"), () -> {
                allow(id, botId, 1, TALK, 0);
                allow(id, guild, 0, 0, VIEW);
                if (roles.containsKey("admin")) {
                    allow(id, roles.get("admin"), 0, ownerOnly ? 0 : TALK, ownerOnly ? VIEW : 0);
                }
                if (name.equalsIgnoreCase("staff-chat") && roles.containsKey("helper")) {
                    allow(id, roles.get("helper"), 0, TALK, 0);
                }
            });
        }
        for (JsonObject c : private_) {
            if (c.get("name").getAsString().equalsIgnoreCase("players")) {
                attempt(report, "Player list posted in #players", () -> board.post(c.get("id").getAsString()));
            }
        }
        return report;
    }

    private Map<String, String> roles(List<String> report) {
        Map<String, String> out = saved(rolesFile);
        JsonArray existing = discord.get("/guilds/" + guild + "/roles").getAsJsonArray();
        for (Rank rank : ranks.get()) {
            String found = null;
            for (JsonElement e : existing) {
                if (e.getAsJsonObject().get("name").getAsString().equalsIgnoreCase(rank.name())) {
                    found = e.getAsJsonObject().get("id").getAsString();
                }
            }
            if (found == null) {
                try {
                    found = discord.call("POST", "/guilds/" + guild + "/roles",
                                    Tickets.obj("name", rank.name(), "color", rank.color(), "permissions", "0"))
                            .getAsJsonObject().get("id").getAsString();
                    report.add("Made role " + rank.name());
                } catch (RuntimeException e) {
                    report.add("Couldn't make role " + rank.name() + ": " + e.getMessage());
                    continue;
                }
            }
            out.put(rank.group(), found);
        }
        Properties p = new Properties();
        p.putAll(out);
        try (var w = Files.newBufferedWriter(rolesFile)) {
            p.store(w, "LuckPerms group = Discord role id, written by /setupserver");
        } catch (IOException e) {
            report.add("Couldn't save the role list: " + e.getMessage());
        }
        return out;
    }

    private static JsonObject find(JsonArray channels, String name, int type) {
        for (JsonElement e : channels) {
            JsonObject c = e.getAsJsonObject();
            if (c.get("type").getAsInt() == type && c.get("name").getAsString().equalsIgnoreCase(name)) return c;
        }
        return null;
    }

    private static void attempt(List<String> report, String done, Runnable r) {
        try {
            r.run();
            report.add(done);
        } catch (RuntimeException e) {
            report.add("Failed (" + done + "): " + e.getMessage());
        }
    }

    private static JsonObject overwrite(String id, int type, long allow, long deny) {
        return Tickets.obj("id", id, "type", type, "allow", String.valueOf(allow), "deny", String.valueOf(deny));
    }

    private void allow(String channel, String who, int type, long allow, long deny) {
        discord.call("PUT", "/channels/" + channel + "/permissions/" + who,
                Tickets.obj("type", type, "allow", String.valueOf(allow), "deny", String.valueOf(deny)));
    }
}
