package xyz.foldedlettuce.lettucediscord;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Supplier;
import java.util.logging.Logger;

/**
 * #audit-log for the public Discord. Joins, leaves, voice and message edits/deletes come from their own events.
 * Everything someone changes (roles, nicknames, channels, bans, timeouts, invites and so on) comes from Discord's
 * audit log, which also says who did it. {@link #onEvent} only touches memory, {@link #flush} does the posting.
 */
final class AuditLog {
    /** guilds, members (privileged), moderation (audit entries and bans), voice states, messages, message text */
    static final int INTENTS = 1 | 2 | 4 | 128 | 512 | 32768;
    static final String CHANNEL = "audit-log";
    private static final int GREEN = 0x57F287, RED = 0xED4245, YELLOW = 0xFEE75C, BLUE = 0x5865F2;
    private static final long VIEW = 1L << 10, SEND = 1L << 11, EMBED = 1L << 14, HISTORY = 1L << 16;

    private record Said(String author, String content, String files) { }
    private record Voice(String channel, boolean stream, boolean video) { }

    private final DiscordApi discord;
    private final String guild;
    private final Supplier<String> adminRole;
    private final Logger log;
    private final ConcurrentLinkedQueue<JsonObject> queue = new ConcurrentLinkedQueue<>();
    private final Map<String, Voice> voice = new HashMap<>();
    /** the last messages seen, so an edit or delete can show what was there */
    private final Map<String, Said> messages = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Said> eldest) {
            return size() > 5000;
        }
    };
    private String botId = "";
    private volatile String channel;

    AuditLog(DiscordApi discord, String guild, Supplier<String> adminRole, Logger log) {
        this.discord = discord;
        this.guild = guild;
        this.adminRole = adminRole;
        this.log = log;
    }

    void onEvent(String type, JsonObject d) {
        if (type.equals("READY")) {
            botId = text(d.getAsJsonObject("user"), "id");
            return;
        }
        if (type.equals("GUILD_CREATE")) {
            if (!text(d, "id").equals(guild)) return;
            voice.clear();
            if (d.has("voice_states")) {
                for (JsonElement e : d.getAsJsonArray("voice_states")) {
                    JsonObject v = e.getAsJsonObject();
                    voice.put(text(v, "user_id"), state(v));
                }
            }
            return;
        }
        if (!text(d, "guild_id").equals(guild)) return;
        switch (type) {
            case "GUILD_MEMBER_ADD" -> {
                JsonObject user = d.getAsJsonObject("user");
                String id = text(user, "id");
                long created = ((Long.parseLong(id) >> 22) + 1420070400000L) / 1000;
                add("Member joined", who(user) + "\nAccount made <t:" + created + ":R>", GREEN, id);
            }
            case "GUILD_MEMBER_REMOVE" -> {
                JsonObject user = d.getAsJsonObject("user");
                add("Member left", who(user), RED, text(user, "id"));
            }
            case "VOICE_STATE_UPDATE" -> voice(d);
            case "MESSAGE_CREATE" -> {
                if (!bot(d)) messages.put(text(d, "id"), said(d));
            }
            case "MESSAGE_UPDATE" -> edited(d);
            case "MESSAGE_DELETE" -> deleted(text(d, "id"), text(d, "channel_id"));
            case "MESSAGE_DELETE_BULK" -> {
                String in = text(d, "channel_id");
                add("Bulk delete", d.getAsJsonArray("ids").size() + " messages deleted in <#" + in + ">", RED, in);
                d.getAsJsonArray("ids").forEach(e -> deleted(e.getAsString(), in));
            }
            case "GUILD_AUDIT_LOG_ENTRY_CREATE" -> entry(d);
            default -> { }
        }
    }

    private static Voice state(JsonObject v) {
        return new Voice(text(v, "channel_id"), flag(v, "self_stream"), flag(v, "self_video"));
    }

    private void voice(JsonObject d) {
        String id = text(d, "user_id");
        Voice now = state(d), was = voice.getOrDefault(id, new Voice("", false, false));
        if (now.channel().isEmpty()) voice.remove(id);
        else voice.put(id, now);
        String user = "<@" + id + ">";
        if (!was.channel().equals(now.channel())) {
            if (was.channel().isEmpty()) add("Joined voice", user + " joined <#" + now.channel() + ">", GREEN, id);
            else if (now.channel().isEmpty()) add("Left voice", user + " left <#" + was.channel() + ">", RED, id);
            else add("Moved voice", user + " went from <#" + was.channel() + "> to <#" + now.channel() + ">", BLUE, id);
        }
        if (now.channel().isEmpty()) return;
        if (was.stream() != now.stream()) {
            add(now.stream() ? "Started streaming" : "Stopped streaming", user + " in <#" + now.channel() + ">", BLUE, id);
        }
        if (was.video() != now.video()) {
            add(now.video() ? "Camera on" : "Camera off", user + " in <#" + now.channel() + ">", BLUE, id);
        }
    }

    private static Said said(JsonObject d) {
        List<String> files = new ArrayList<>();
        if (d.has("attachments")) {
            d.getAsJsonArray("attachments").forEach(a -> files.add(text(a.getAsJsonObject(), "filename")));
        }
        return new Said(text(d.getAsJsonObject("author"), "id"), text(d, "content"), String.join(", ", files));
    }

    private void edited(JsonObject d) {
        // link previews also send updates, without an edit time
        if (!d.has("author") || bot(d) || text(d, "edited_timestamp").isEmpty()) return;
        String id = text(d, "id"), in = text(d, "channel_id");
        Said now = said(d), was = messages.put(id, now);
        if (was != null && was.content().equals(now.content()) && was.files().equals(now.files())) return;
        add("Message edited", "<@" + now.author() + "> in <#" + in + "> ([jump](https://discord.com/channels/" + guild
                + "/" + in + "/" + id + "))\n**Before:** " + (was == null ? "*not seen by the bot*" : quote(was))
                + "\n**After:** " + quote(now), YELLOW, now.author());
    }

    private void deleted(String id, String in) {
        Said was = messages.remove(id);
        add("Message deleted", was == null
                ? "In <#" + in + ">. *Sent before the bot was watching, or by a bot.*"
                : "By <@" + was.author() + "> in <#" + in + ">\n" + quote(was), RED, was == null ? id : was.author());
    }

    private static String quote(Said s) {
        String text = s.content().length() > 700 ? s.content().substring(0, 700) + "..." : s.content();
        return Bridge.escape(text) + (s.files().isEmpty() ? "" : " [files: " + Bridge.escape(s.files()) + "]");
    }

    private void entry(JsonObject d) {
        int action = d.get("action_type").getAsInt();
        String by = text(d, "user_id"), target = text(d, "target_id");
        JsonArray changes = d.has("changes") ? d.getAsJsonArray("changes") : new JsonArray();
        // the bot rewrites status channel descriptions every few minutes
        if (action == 11 && by.equals(botId) && changes.size() == 1
                && text(changes.get(0).getAsJsonObject(), "key").equals("topic")) return;
        StringBuilder body = new StringBuilder();
        if (!by.isEmpty()) body.append("**By:** <@").append(by).append(">");
        if (!target.isEmpty()) {
            body.append("\n**Target:** ");
            if (action >= 20 && action <= 28 || action == 72 || action == 74 || action == 75) body.append("<@").append(target).append(">");
            else if (action >= 10 && action <= 15 || action >= 110 && action <= 112) body.append("<#").append(target).append(">");
            else if (action >= 30 && action <= 32) body.append("<@&").append(target).append(">");
            else body.append('`').append(target).append('`');
        }
        if (d.has("options")) {
            JsonObject o = d.getAsJsonObject("options");
            if (o.has("channel_id")) body.append("\n**Channel:** <#").append(text(o, "channel_id")).append(">");
            if (o.has("count")) body.append("\n**Count:** ").append(text(o, "count"));
        }
        for (JsonElement e : changes) {
            JsonObject c = e.getAsJsonObject();
            String key = text(c, "key");
            if (key.equals("$add") || key.equals("$remove")) {
                List<String> roles = new ArrayList<>();
                c.getAsJsonArray("new_value").forEach(r -> roles.add("<@&" + text(r.getAsJsonObject(), "id") + ">"));
                body.append(key.equals("$add") ? "\n**Added:** " : "\n**Removed:** ").append(String.join(" ", roles));
            } else {
                body.append("\n**").append(key.replace('_', ' ')).append(":** ")
                        .append(value(c.get("old_value"))).append(" → ").append(value(c.get("new_value")));
            }
        }
        if (!text(d, "reason").isEmpty()) body.append("\n**Reason:** ").append(Bridge.escape(text(d, "reason")));
        boolean removal = action == 12 || action == 20 || action == 21 || action == 22 || action == 27 || action == 32
                || action == 42 || action == 52 || action == 62 || action == 72 || action == 73;
        add(title(action), body.toString().trim(), removal ? RED : BLUE, target.isEmpty() ? by : target);
    }

    private static String value(JsonElement e) {
        if (e == null || e.isJsonNull()) return "*none*";
        String s = e.isJsonPrimitive() ? e.getAsString() : e.toString();
        if (s.isEmpty()) return "*none*";
        return Bridge.escape(s.length() > 150 ? s.substring(0, 150) + "..." : s);
    }

    static String title(int action) {
        return switch (action) {
            case 1 -> "Server updated";
            case 10 -> "Channel created";
            case 11 -> "Channel updated";
            case 12 -> "Channel deleted";
            case 13 -> "Channel permission added";
            case 14 -> "Channel permission changed";
            case 15 -> "Channel permission removed";
            case 20 -> "Member kicked";
            case 21 -> "Members pruned";
            case 22 -> "Member banned";
            case 23 -> "Member unbanned";
            case 24 -> "Member updated (nickname, timeout, server mute or deafen)";
            case 25 -> "Roles changed";
            case 26 -> "Members moved in voice";
            case 27 -> "Members disconnected from voice";
            case 28 -> "Bot added";
            case 30 -> "Role created";
            case 31 -> "Role updated";
            case 32 -> "Role deleted";
            case 40 -> "Invite created";
            case 41 -> "Invite updated";
            case 42 -> "Invite deleted";
            case 50 -> "Webhook created";
            case 51 -> "Webhook updated";
            case 52 -> "Webhook deleted";
            case 60 -> "Emoji created";
            case 61 -> "Emoji updated";
            case 62 -> "Emoji deleted";
            case 72 -> "A moderator deleted messages";
            case 73 -> "Messages bulk deleted";
            case 74 -> "Message pinned";
            case 75 -> "Message unpinned";
            case 80, 81, 82 -> "Integration changed";
            case 90, 91, 92 -> "Sticker changed";
            case 100, 101, 102 -> "Event changed";
            case 110, 111, 112 -> "Thread changed";
            case 140, 141, 142 -> "AutoMod rule changed";
            case 143, 144, 145 -> "AutoMod action";
            case 192 -> "Voice channel status set";
            case 193 -> "Voice channel status cleared";
            default -> "Audit log action " + action;
        };
    }

    private void add(String title, String body, int color, String id) {
        if (queue.size() > 1000) return;
        JsonObject embed = Tickets.obj("title", title, "description",
                body.length() > 1800 ? body.substring(0, 1800) + "..." : body, "color", color,
                "timestamp", Instant.now().toString());
        embed.add("footer", Tickets.obj("text", "ID " + id));
        queue.add(embed);
    }

    /** Posts what's waiting, a few to a message. Makes the channel the first time. */
    synchronized void flush() {
        try {
            if (channel == null) channel = findOrMake();
            while (!queue.isEmpty()) {
                JsonArray embeds = new JsonArray();
                int size = 0;
                // Discord allows 6000 characters across one message's embeds
                while (!queue.isEmpty() && embeds.size() < 10) {
                    int next = queue.peek().toString().length();
                    if (embeds.size() > 0 && size + next > 5500) break;
                    size += next;
                    embeds.add(queue.poll());
                }
                JsonObject message = new JsonObject();
                message.add("embeds", embeds);
                JsonObject none = new JsonObject();
                none.add("parse", new JsonArray());
                message.add("allowed_mentions", none);
                discord.call("POST", "/channels/" + channel + "/messages", message);
            }
        } catch (RuntimeException e) {
            channel = null; // it may have been deleted
            log.warning("LettuceDiscord: could not write #" + CHANNEL + ": " + e.getMessage());
        }
    }

    private String findOrMake() {
        JsonArray channels = discord.get("/guilds/" + guild + "/channels").getAsJsonArray();
        String admin = "";
        for (JsonElement e : channels) {
            JsonObject c = e.getAsJsonObject();
            if (c.get("type").getAsInt() == 4 && text(c, "name").equalsIgnoreCase("Admin")) admin = text(c, "id");
        }
        for (JsonElement e : channels) {
            JsonObject c = e.getAsJsonObject();
            if (c.get("type").getAsInt() == 0 && text(c, "name").equalsIgnoreCase(CHANNEL)
                    && (admin.isEmpty() || text(c, "parent_id").equals(admin))) return text(c, "id");
        }
        JsonObject spec = Tickets.obj("name", CHANNEL, "type", 0);
        if (!admin.isEmpty()) spec.addProperty("parent_id", admin);
        JsonArray access = new JsonArray();
        access.add(overwrite(guild, 0, 0, VIEW)); // @everyone has the same id as the server
        access.add(overwrite(botId, 1, VIEW | SEND | EMBED | HISTORY, 0));
        String role = adminRole.get();
        if (role != null) access.add(overwrite(role, 0, VIEW | HISTORY, 0));
        spec.add("permission_overwrites", access);
        return text(discord.call("POST", "/guilds/" + guild + "/channels", spec).getAsJsonObject(), "id");
    }

    private static JsonObject overwrite(String id, int type, long allow, long deny) {
        return Tickets.obj("id", id, "type", type, "allow", String.valueOf(allow), "deny", String.valueOf(deny));
    }

    private static String who(JsonObject user) {
        return "<@" + text(user, "id") + "> " + Bridge.escape(text(user, "username"));
    }

    private static boolean bot(JsonObject message) {
        return !message.has("author") || flag(message.getAsJsonObject("author"), "bot") || message.has("webhook_id");
    }

    private static boolean flag(JsonObject o, String key) {
        return o.has(key) && !o.get(key).isJsonNull() && o.get(key).getAsBoolean();
    }

    private static String text(JsonObject o, String key) {
        return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : "";
    }
}
