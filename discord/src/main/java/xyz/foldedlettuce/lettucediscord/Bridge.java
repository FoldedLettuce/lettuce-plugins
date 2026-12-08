package xyz.foldedlettuce.lettucediscord;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Chat between the game and one Discord channel, server online/offline notices and channel descriptions. */
final class Bridge {
    /** A Discord message on its way into the game. role is "" when they have none. */
    record Incoming(String role, int color, String name, String text) { }

    private static final int MISSES = 2;

    private final DiscordApi discord;
    private final String chatChannel;
    private final List<String> statusChannels;
    private final Consumer<Incoming> toGame;
    private final Executor queue; // single thread, so messages stay in order
    private final Logger log;
    private final Map<String, Boolean> up = new HashMap<>();
    private final Map<String, Integer> misses = new HashMap<>();
    private JsonArray roles;
    private String guild; // the chat channel's server, looked up on the first @
    /** Discord id for an @name that is a linked Minecraft player, or null. */
    java.util.function.Function<String, String> linked = name -> null;

    private static final Pattern AT = Pattern.compile("(?<![\\w<@])@(\\w(?:[\\w.]{0,30}\\w)?)");
    private static final int MAX_PINGS = 3;

    Bridge(DiscordApi discord, String chatChannel, List<String> statusChannels, Consumer<Incoming> toGame,
           Executor queue, Logger log) {
        this.discord = discord;
        this.chatChannel = chatChannel;
        this.statusChannels = statusChannels;
        this.toGame = toGame;
        this.queue = queue;
        this.log = log;
    }

    /** Discord markdown characters escaped, so names like a_b_c show as typed. */
    static String escape(String s) {
        return s.replaceAll("([\\\\*_~`|>\\[\\]#-])", "\\\\$1");
    }

    /** Takes out Minecraft colour codes, both kinds. */
    static String plain(String s) {
        return s.replaceAll("(?i)[&§]#[0-9a-f]{6}|[&§][0-9a-fk-orx]", "");
    }

    /** A player's chat line. "@name" pings that person, never everyone, here or a role. */
    void chat(String server, String prefix, String player, String message) {
        if (chatChannel.isEmpty()) return;
        String who = plain(prefix).trim();
        String head = "**[" + server + "]** " + (who.isEmpty() ? "" : escape(who) + " ") + escape(player) + " » ";
        queue.execute(() -> {
            try {
                Set<String> pings = new LinkedHashSet<>();
                String body = mentions(message, pings);
                post(head + body, pings);
            } catch (RuntimeException e) {
                log.warning("LettuceDiscord: could not post to the chat channel: " + e.getMessage());
            }
        });
    }

    /** The message escaped for Discord, with each @name we can place swapped for a real mention. */
    private String mentions(String message, Set<String> pings) {
        Matcher m = AT.matcher(message);
        StringBuilder out = new StringBuilder();
        int done = 0, looked = 0;
        while (looked < MAX_PINGS && m.find()) {
            looked++;
            String id = find(m.group(1));
            if (id == null) continue;
            out.append(escape(message.substring(done, m.start()))).append("<@").append(id).append('>');
            pings.add(id);
            done = m.end();
        }
        return out.append(escape(message.substring(done))).toString();
    }

    private String find(String name) {
        if (name.equalsIgnoreCase("everyone") || name.equalsIgnoreCase("here")) return null;
        try {
            String id = linked.apply(name);
            if (id != null) return id;
            if (guild == null) guild = text(discord.get("/channels/" + chatChannel).getAsJsonObject(), "guild_id");
            if (guild.isEmpty()) return null;
            JsonArray found = discord.get("/guilds/" + guild + "/members/search?limit=20&query="
                    + URLEncoder.encode(name, StandardCharsets.UTF_8)).getAsJsonArray();
            // usernames are unique, so they win over a nickname somebody else picked
            for (String field : new String[] {"username", "nick", "global_name"}) {
                for (JsonElement e : found) {
                    JsonObject member = e.getAsJsonObject(), user = member.getAsJsonObject("user");
                    if (text(field.equals("nick") ? member : user, field).equalsIgnoreCase(name)) return text(user, "id");
                }
            }
        } catch (RuntimeException e) {
            log.warning("LettuceDiscord: could not look up who to ping: " + e.getMessage());
        }
        return null;
    }

    void say(String content) {
        if (chatChannel.isEmpty()) return;
        queue.execute(() -> {
            try {
                send(content);
            } catch (RuntimeException e) {
                log.warning("LettuceDiscord: could not post to the chat channel: " + e.getMessage());
            }
        });
    }

    /** Blocking send that pings nobody, used directly at shutdown. */
    void send(String content) {
        if (chatChannel.isEmpty()) return;
        post(content, Set.of());
    }

    private void post(String content, Set<String> pings) {
        JsonObject allowed = new JsonObject();
        allowed.add("parse", new JsonArray()); // only the ids listed below can be pinged
        if (!pings.isEmpty()) {
            JsonArray users = new JsonArray();
            pings.forEach(users::add);
            allowed.add("users", users);
        }
        JsonObject m = Tickets.obj("content", content.length() > 2000 ? content.substring(0, 2000) : content);
        m.add("allowed_mentions", allowed);
        discord.call("POST", "/channels/" + chatChannel + "/messages", m);
    }

    /** One ping result for a server. Says nothing until it has seen the server's first state. */
    synchronized void ping(String server, boolean answered) {
        Boolean was = up.get(server);
        if (answered) {
            misses.remove(server);
            up.put(server, true);
            if (was != null && !was) say("✅ **" + server + "** is online");
        } else if (was == null) {
            up.put(server, false);
        } else if (was && misses.merge(server, 1, Integer::sum) >= MISSES) {
            up.put(server, false);
            say("🛑 **" + server + "** is offline");
        }
    }

    private final Map<String, String> described = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Discord only allows two description changes per ten minutes per channel, so an unchanged one isn't sent,
     * and a rate limit (a restart can use both up) just waits for the next round.
     */
    void describe(String topic) {
        for (String channel : statusChannels) queue.execute(() -> {
            if (topic.equals(described.get(channel))) return;
            try {
                discord.call("PATCH", "/channels/" + channel, Tickets.obj("topic", topic));
                described.put(channel, topic);
            } catch (RuntimeException e) {
                if (!String.valueOf(e.getMessage()).contains("HTTP 429")) {
                    log.warning("LettuceDiscord: could not set a channel description: " + e.getMessage());
                }
            }
        });
    }

    void onMessage(JsonObject d) {
        if (!d.has("channel_id") || !d.get("channel_id").getAsString().equals(chatChannel)) return;
        JsonObject author = d.getAsJsonObject("author");
        // bots and webhooks would echo the game's own messages back
        if (d.has("webhook_id") || author.has("bot") && author.get("bot").getAsBoolean()) return;
        queue.execute(() -> {
            try {
                relay(d, author);
            } catch (RuntimeException e) {
                log.warning("LettuceDiscord: could not relay a Discord message: " + e.getMessage());
            }
        });
    }

    private void relay(JsonObject d, JsonObject author) {
        String text = text(d, "content");
        if (d.has("mentions")) for (JsonElement e : d.getAsJsonArray("mentions")) {
            JsonObject u = e.getAsJsonObject();
            text = text.replaceAll("<@!?" + u.get("id").getAsString() + ">",
                    Matcher.quoteReplacement("@" + display(u)));
        }
        text = text.replaceAll("<a?(:\\w+:)\\d+>", "$1").replaceAll("<#\\d+>", "#channel").replaceAll("<@&\\d+>", "@role");
        if (d.has("attachments") && !d.getAsJsonArray("attachments").isEmpty()) text = (text + " [attachment]").trim();
        text = plain(text.replaceAll("\\s+", " ")).replace('§', ' ').trim();
        if (text.isEmpty()) return;
        if (text.length() > 256) text = text.substring(0, 256) + "...";

        JsonObject member = d.has("member") ? d.getAsJsonObject("member") : new JsonObject();
        String name = text(member, "nick").isEmpty() ? display(author) : text(member, "nick");
        JsonObject top = topRole(text(d, "guild_id"), member);
        toGame.accept(new Incoming(top == null ? "" : text(top, "name"),
                top == null ? 0 : top.get("color").getAsInt(), name, text));
    }

    private JsonObject topRole(String guild, JsonObject member) {
        if (!member.has("roles") || member.getAsJsonArray("roles").isEmpty() || guild.isEmpty()) return null;
        if (roles == null || !knows(member.getAsJsonArray("roles"))) {
            roles = discord.get("/guilds/" + guild + "/roles").getAsJsonArray();
        }
        JsonObject best = null;
        for (JsonElement e : roles) {
            JsonObject r = e.getAsJsonObject();
            if (member.getAsJsonArray("roles").contains(r.get("id"))
                    && (best == null || r.get("position").getAsInt() > best.get("position").getAsInt())) best = r;
        }
        return best;
    }

    private boolean knows(JsonArray ids) {
        List<JsonElement> known = new ArrayList<>();
        roles.forEach(r -> known.add(r.getAsJsonObject().get("id")));
        for (JsonElement id : ids) if (!known.contains(id)) return false;
        return true;
    }

    private static String display(JsonObject user) {
        return text(user, "global_name").isEmpty() ? text(user, "username") : text(user, "global_name");
    }

    private static String text(JsonObject o, String key) {
        return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : "";
    }
}
