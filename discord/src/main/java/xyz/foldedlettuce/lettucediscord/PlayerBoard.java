package xyz.foldedlettuce.lettucediscord;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Supplier;
import java.util.logging.Logger;

/** The #players message: everyone, what they can join and their stats, with a menu to manage one. */
final class PlayerBoard {
    /** server is "" when offline. name is "" when nobody knows it yet. Times are epoch seconds, 0 for never. */
    record Entry(String name, String id, String server, List<String> ranks, List<String> access, String discordId,
                 long lastSeen, long firstSeen, long playedSeconds, int joins, String flags) { }

    private static final int PER_MENU = 25, MENUS = 5, PAGE = 3900, PAGES = 10;

    private final DiscordApi discord;
    private final Path where;
    private final Supplier<List<Entry>> players;
    private final Logger log;
    private String shown = "";

    PlayerBoard(DiscordApi discord, Path where, Supplier<List<Entry>> players, Logger log) {
        this.discord = discord;
        this.where = where;
        this.players = players;
        this.log = log;
    }

    private static String line(Entry e) {
        String name = e.name().isEmpty() ? "unknown " + e.id() : e.name().replace("_", "\\_");
        StringBuilder out = new StringBuilder(e.server().isEmpty() ? "⚫ " : "🟢 ").append("**").append(name).append("**");
        if (!e.discordId().isEmpty()) out.append(" <@").append(e.discordId()).append('>');
        if (!e.server().isEmpty()) out.append(" on ").append(e.server());
        else if (e.lastSeen() > 0) out.append(" seen <t:").append(e.lastSeen()).append(":R>");
        if (!e.flags().isEmpty()) out.append(" **").append(e.flags()).append("**");
        out.append("\n-# ").append(e.ranks().isEmpty() ? "no rank" : String.join(", ", e.ranks()));
        out.append(" · ").append(e.access().isEmpty() ? "not whitelisted" : String.join(", ", e.access()));
        if (e.joins() > 0) {
            long minutes = e.playedSeconds() / 60;
            out.append(" · ").append(minutes < 60 ? minutes + "m" : minutes / 60 + "h " + minutes % 60 + "m")
                    .append(" played, ").append(e.joins()).append(e.joins() == 1 ? " join" : " joins")
                    .append(", first <t:").append(e.firstSeen()).append(":d>");
        }
        return out.toString();
    }

    JsonObject message() {
        List<Entry> all = new ArrayList<>(players.get());
        all.sort(Comparator.comparing((Entry e) -> e.server().isEmpty()).thenComparing(e -> e.name().toLowerCase()));
        List<String> pages = new ArrayList<>();
        StringBuilder page = new StringBuilder();
        for (Entry e : all) {
            String line = line(e);
            if (page.length() + line.length() + 1 > PAGE) {
                pages.add(page.toString());
                page = new StringBuilder();
            }
            page.append(line).append('\n');
        }
        pages.add(page.length() == 0 ? "Nobody yet." : page.toString());
        // Discord caps all embeds of one message at 6000 characters together, so one embed per message part
        JsonArray embeds = new JsonArray();
        int used = 0;
        long online = all.stream().filter(e -> !e.server().isEmpty()).count();
        for (int i = 0; i < pages.size() && i < PAGES; i++) {
            String text = pages.get(i);
            if (used + text.length() > 5800) text = text.substring(0, Math.max(0, 5800 - used - 40)) + "\n…more in the menus below";
            used += text.length();
            JsonObject embed = Tickets.obj("color", 0x57F287, "description", text);
            if (i == 0) embed.addProperty("title", "Players: " + online + " online, " + all.size() + " total");
            embeds.add(embed);
            if (used >= 5700) break;
        }

        List<Entry> named = all.stream().filter(e -> !e.name().isEmpty()).toList();
        JsonArray rows = new JsonArray();
        for (int i = 0; i < named.size() && i < PER_MENU * MENUS; i += PER_MENU) {
            JsonArray options = new JsonArray();
            for (Entry e : named.subList(i, Math.min(i + PER_MENU, named.size()))) {
                options.add(Tickets.obj("label", e.name(), "value", e.name()));
            }
            JsonObject menu = Tickets.obj("type", 3, "custom_id", "pm:" + i / PER_MENU, "placeholder",
                    named.size() > PER_MENU ? "Manage a player (" + (i + 1) + " on)" : "Manage a player");
            menu.add("options", options);
            JsonArray parts = new JsonArray();
            parts.add(menu);
            JsonObject row = Tickets.obj("type", 1);
            row.add("components", parts);
            rows.add(row);
        }
        JsonObject m = new JsonObject();
        m.add("embeds", embeds);
        m.add("components", rows);
        JsonObject none = new JsonObject();
        none.add("parse", new JsonArray());
        m.add("allowed_mentions", none);
        return m;
    }

    synchronized void post(String channel) {
        JsonObject m = message();
        try {
            if (Files.exists(where)) {
                String[] at = Files.readString(where).trim().split(" ");
                if (at[0].equals(channel)) {
                    try {
                        discord.call("PATCH", "/channels/" + channel + "/messages/" + at[1], m);
                        return;
                    } catch (RuntimeException deleted) {
                        // post a new one below
                    }
                }
            }
            String id = discord.call("POST", "/channels/" + channel + "/messages", m).getAsJsonObject().get("id").getAsString();
            Files.writeString(where, channel + " " + id);
            shown = m.toString();
        } catch (IOException e) {
            throw new IllegalStateException("couldn't save which message: " + e.getMessage());
        }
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
            log.warning("LettuceDiscord: could not update the player list: " + e.getMessage());
        }
    }
}
