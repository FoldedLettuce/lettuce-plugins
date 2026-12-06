package xyz.foldedlettuce.lettucediscord;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Supplier;
import java.util.logging.Logger;

/** One message with join info, rules and live stats, edited in place. */
final class Welcome {
    static final String DEFAULT_RULES = """
            1. Be respectful. No harassment, slurs or hate.
            2. Keep work drama out.
            3. No griefing or stealing.
            4. No cheats, hacked clients or exploits.
            5. Builds, skins, names or talk may be removed if deemed inappropriate.
            6. Problems go in a ticket. Admins have the final say.

            Failure to follow these will result in mutes, bans, or further escalation as necessary. All actions are logged, saved, and able to be traced back to the individual. Anything you do in the server can and will be taken seriously if needed.
            """;

    private final DiscordApi discord;
    private final Path rules, where;
    private final Supplier<String> stats;
    private final Logger log;
    private String shown = "";
    /** which clients can join, from client-versions in the config */
    String clients = DEFAULT_CLIENTS;
    static final String DEFAULT_CLIENTS = "Java 1.9 to the newest release, and current Bedrock";

    Welcome(DiscordApi discord, Path dir, Supplier<String> stats, Logger log) {
        this.discord = discord;
        this.rules = dir.resolve("rules.txt");
        this.where = dir.resolve("welcome-message.txt");
        this.stats = stats;
        this.log = log;
    }

    private JsonObject message() {
        String text = DEFAULT_RULES;
        try {
            if (!Files.exists(rules)) Files.writeString(rules, DEFAULT_RULES);
            text = Files.readString(rules).trim();
        } catch (IOException e) {
            log.warning("LettuceDiscord: could not read " + rules);
        }
        JsonObject embed = Tickets.obj("title", "\uD83E\uDD6C Welcome to Lettuce MC", "color", 0x57F287, "description",
                "**IP:** `play.foldedlettuce.xyz`\n**Versions:** " + clients + "\n**To join:** open a **Get Whitelisted** ticket"
                        + "\n**Asked for a code?** Press **Link account** below");
        JsonArray fields = new JsonArray();
        fields.add(Tickets.obj("name", "Rules", "value", text.length() > 1024 ? text.substring(0, 1024) : text));
        fields.add(Tickets.obj("name", "Live Stats", "value", stats.get()));
        embed.add("fields", fields);
        JsonArray embeds = new JsonArray();
        embeds.add(embed);
        JsonObject m = new JsonObject();
        m.add("embeds", embeds);
        JsonObject button = Tickets.obj("type", 2, "style", 1, "label", "Link account", "custom_id", "link");
        button.add("emoji", Tickets.obj("name", "\uD83D\uDD17"));
        JsonArray parts = new JsonArray();
        parts.add(button);
        JsonObject row = Tickets.obj("type", 1);
        row.add("components", parts);
        JsonArray rows = new JsonArray();
        rows.add(row);
        m.add("components", rows);
        return m;
    }

    synchronized void post(String channel) {
        String id = discord.call("POST", "/channels/" + channel + "/messages", message())
                .getAsJsonObject().get("id").getAsString();
        try {
            Files.writeString(where, channel + " " + id);
        } catch (IOException e) {
            throw new IllegalStateException("posted, but couldn't save which message: " + e.getMessage());
        }
        shown = "";
    }

    synchronized void refresh() {
        try {
            if (!Files.exists(where)) return;
            String[] at = Files.readString(where).trim().split(" ");
            JsonObject m = message();
            if (m.toString().equals(shown)) return;
            discord.call("PATCH", "/channels/" + at[0] + "/messages/" + at[1], m);
            shown = m.toString();
        } catch (IOException | RuntimeException e) {
            log.warning("LettuceDiscord: could not update the welcome message: " + e.getMessage());
        }
    }
}
