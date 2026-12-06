package xyz.foldedlettuce.lettucediscord;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/**
 * What the bot does. Each ticket is a private channel whose topic is "ticket:&lt;userId&gt;:&lt;type&gt;", so
 * nothing needs saving: a proxy restart forgets nothing.
 */
final class Tickets {
    /** One question in a ticket's form. */
    record Question(String label, boolean longAnswer, boolean required, String hint) { }

    record Type(String id, String label, String emoji, List<Question> questions) { }

    static final List<Type> TYPES = List.of(
            new Type("whitelist", "Get Whitelisted", "✅", List.of(
                    new Question("Minecraft username", false, true, "Exactly as it's spelled in game"),
                    new Question("Java or Bedrock?", false, true, "Java = computer. Bedrock = console or phone"),
                    new Question("Who are you?", false, true, "Your name"))),
            new Type("issue", "Report an Issue", "🛠️", List.of(
                    new Question("Which server or game mode?", false, true, "Lobby, Games, Skyblock..."),
                    new Question("What happened?", true, true, "What you did, what you expected, what you got"))),
            new Type("suggestion", "Suggestion", "💡", List.of(
                    new Question("What's your idea?", true, true, "New mode, map, feature, change..."))),
            new Type("report", "Report a Player", "🚩", List.of(
                    new Question("Who are you reporting?", false, true, "Minecraft or Discord name"),
                    new Question("What happened?", true, true, "When and where. Add screenshots after"))),
            new Type("appeal", "Mute / Ban Appeal", "⚖️", List.of(
                    new Question("Minecraft username", false, true, ""),
                    new Question("Why should it be lifted?", true, true, ""))),
            new Type("other", "Something Else", "💬", List.of(
                    new Question("What's up?", true, true, ""))));

    static final int MAX_OPEN = 3;
    static final String CATEGORY = "Tickets", LOG_CHANNEL = "ticket-logs";
    private static final Pattern PLAYER = Pattern.compile("\\.?[A-Za-z0-9_]{3,16}");
    private static final Pattern JAVA_NAME = Pattern.compile("[A-Za-z0-9_]{3,16}");
    // view, send, embed, attach, read history
    private static final long TALK = (1L << 10) | (1L << 11) | (1L << 14) | (1L << 15) | (1L << 16);
    private static final long VIEW = 1L << 10;
    private static final int EPHEMERAL = 64;

    private final DiscordApi discord;
    private final String guildId, ownerId;
    private final Executor workers;
    private final Logger log;
    private final Whitelist whitelist;
    private final Set<String> busy = ConcurrentHashMap.newKeySet();
    private volatile String botId = "";
    java.util.function.Consumer<String> welcome = channel -> { };

    Tickets(DiscordApi discord, String guildId, String ownerId, Executor workers,
            Whitelist whitelist, Logger log) {
        this.discord = discord;
        this.guildId = guildId;
        this.ownerId = ownerId;
        this.workers = workers;
        this.whitelist = whitelist;
        this.log = log;
    }

    void onEvent(String type, JsonObject d) {
        if (type.equals("READY")) {
            botId = d.getAsJsonObject("user").get("id").getAsString();
            String appId = d.getAsJsonObject("application").get("id").getAsString();
            workers.execute(() -> guard("registering /ticketpanel", () -> {
                JsonArray commands = new JsonArray();
                commands.add(obj("name", "ticketpanel", "description", "Post the open-a-ticket buttons in this channel",
                        "default_member_permissions", "0"));
                JsonObject player = obj("type", 3, "name", "player", "description", "Minecraft username", "required", true);
                JsonObject member = obj("type", 6, "name", "member", "description", "Discord user", "required", true);
                commands.add(command("whitelist", "Choose which servers a player can join", player));
                commands.add(command("whois", "Minecraft accounts linked to a Discord user", member));
                JsonObject link = command("link", "Link a Minecraft account to a Discord user", member);
                link.getAsJsonArray("options").add(player);
                commands.add(link);
                commands.add(obj("name", "welcomepanel", "description", "Post the welcome message in this channel",
                        "default_member_permissions", "0"));
                discord.call("PUT", "/applications/" + appId + "/guilds/" + guildId + "/commands", commands);
                log.info("LettuceDiscord: online. Use /ticketpanel in your Discord to post the buttons");
            }));
        } else if (type.equals("INTERACTION_CREATE")) {
            // one server only
            if (!d.has("guild_id") || !d.get("guild_id").getAsString().equals(guildId)) return;
            workers.execute(() -> guard("handling a click", () -> interaction(d)));
        }
    }

    private void guard(String what, Runnable r) {
        try {
            r.run();
        } catch (Throwable t) {
            log.warning("LettuceDiscord: " + what + " failed: " + t.getMessage());
        }
    }

    private void interaction(JsonObject d) {
        String user = d.getAsJsonObject("member").getAsJsonObject("user").get("id").getAsString();
        JsonObject data = d.getAsJsonObject("data");
        switch (d.get("type").getAsInt()) {
            case 2 -> {
                String command = data.get("name").getAsString();
                if (!user.equals(ownerId)) {
                    reply(d, "Only the owner can use that.");
                    return;
                }
                if (command.equals("welcomepanel")) {
                    respond(d, 5, obj("flags", EPHEMERAL));
                    welcome.accept(d.get("channel_id").getAsString());
                    finish(d, "Welcome message posted.");
                    return;
                }
                if (command.equals("link")) {
                    JsonArray options = data.getAsJsonArray("options");
                    String who = "", name = "";
                    for (JsonElement o : options) {
                        String v = o.getAsJsonObject().get("value").getAsString();
                        if (o.getAsJsonObject().get("name").getAsString().equals("member")) who = v;
                        else name = v.trim();
                    }
                    respond(d, 5, obj("flags", EPHEMERAL));
                    try {
                        whitelist.link(name, who);
                        finish(d, "Linked **" + name.replace("_", "\\_") + "** to <@" + who + ">.");
                    } catch (RuntimeException e) {
                        finish(d, "Couldn't link: " + e.getMessage());
                    }
                    return;
                }
                if (!command.equals("ticketpanel")) {
                    String value = data.getAsJsonArray("options").get(0).getAsJsonObject().get("value").getAsString();
                    if (command.equals("whitelist")) choose(d, value.trim(), "");
                    else {
                        List<String> found = whitelist.accounts(value);
                        reply(d, found.isEmpty() ? "No linked accounts."
                                : String.join("\n", found).replace("_", "\\_"));
                    }
                    return;
                }
                discord.call("POST", "/channels/" + d.get("channel_id").getAsString() + "/messages", panel());
                reply(d, "Panel posted.");
            }
            case 3 -> button(d, user, data.get("custom_id").getAsString());
            case 5 -> submitted(d, user, data);
            default -> { }
        }
    }

    private void button(JsonObject d, String user, String id) {
        if (id.startsWith("open:")) {
            Type type = type(id.substring(5));
            if (type != null) respond(d, 9, modal(type));
        } else if (id.startsWith("close:") || id.startsWith("confirm:")) {
            String opener = id.substring(id.indexOf(':') + 1);
            if (!user.equals(opener) && !user.equals(ownerId)) {
                reply(d, "Only the person who opened this ticket can close it.");
            } else if (id.startsWith("close:")) {
                JsonObject m = obj("content", "Close this ticket? The channel gets deleted.", "flags", EPHEMERAL);
                m.add("components", rows(List.of(button("confirm:" + opener, "Yes, close it", 4, null))));
                respond(d, 4, m);
            } else {
                close(d, user, opener);
            }
        } else if (id.startsWith("wl:")) {
            // wl:<name>:<discord id of the ticket opener>
            String[] parts = id.split(":", 3);
            if (!user.equals(ownerId)) reply(d, "Only the owner can approve this.");
            else choose(d, parts[1], parts.length > 2 ? parts[2] : "");
        } else if (id.startsWith("grant:")) {
            grant(d, user, id.split(":", 3));
        }
    }

    private void submitted(JsonObject d, String user, JsonObject data) {
        Type type = type(data.get("custom_id").getAsString().replaceFirst("^form:", ""));
        if (type == null) return;
        List<String> answers = new ArrayList<>();
        for (JsonElement row : data.getAsJsonArray("components")) {
            JsonObject input = row.getAsJsonObject().getAsJsonArray("components").get(0).getAsJsonObject();
            answers.add(input.get("value").getAsString().trim());
        }
        respond(d, 5, obj("flags", EPHEMERAL)); // "thinking...", channel setup can take more than 3 seconds
        if (!busy.add(user)) {
            finish(d, "Hang on, your last ticket is still being made.");
            return;
        }
        try {
            int open = 0;
            JsonArray channels = discord.get("/guilds/" + guildId + "/channels").getAsJsonArray();
            for (JsonElement e : channels) {
                String topic = text(e.getAsJsonObject(), "topic");
                if (!topic.startsWith("ticket:" + user + ":")) continue;
                if (topic.endsWith(":" + type.id())) {
                    finish(d, "You already have that kind of ticket open: <#" + e.getAsJsonObject().get("id").getAsString() + ">");
                    return;
                }
                open++;
            }
            if (open >= MAX_OPEN) {
                finish(d, "You have " + open + " tickets open already. Close one first.");
                return;
            }
            String channel = create(d, user, type, answers, channels);
            finish(d, "Ticket opened: <#" + channel + ">");
        } catch (RuntimeException e) {
            finish(d, "Couldn't open the ticket, let the owner know.");
            throw e;
        } finally {
            busy.remove(user);
        }
    }

    private String create(JsonObject d, String user, Type type, List<String> answers, JsonArray channels) {
        JsonArray access = new JsonArray();
        access.add(overwrite(guildId, 0, 0, VIEW)); // @everyone has the same id as the server
        access.add(overwrite(user, 1, TALK, 0));
        access.add(overwrite(ownerId, 1, TALK, 0));
        access.add(overwrite(botId, 1, TALK, 0));
        String name = d.getAsJsonObject("member").getAsJsonObject("user").get("username").getAsString();
        JsonObject spec = obj("name", type.id() + "-" + name, "type", 0, "topic", "ticket:" + user + ":" + type.id(),
                "parent_id", find(channels, CATEGORY, 4, null));
        spec.add("permission_overwrites", access);
        String channel = discord.call("POST", "/guilds/" + guildId + "/channels", spec).getAsJsonObject().get("id").getAsString();

        JsonArray fields = new JsonArray();
        for (int i = 0; i < answers.size() && i < type.questions().size(); i++) {
            fields.add(obj("name", type.questions().get(i).label(), "value",
                    answers.get(i).isEmpty() ? "-" : cut(answers.get(i), 1024)));
        }
        JsonObject embed = obj("title", type.emoji() + " " + type.label(), "color", 0x57F287);
        embed.add("fields", fields);

        List<JsonObject> buttons = new ArrayList<>();
        String note = "";
        if (type.id().equals("whitelist") && answers.size() > 1) {
            String mc = answers.get(0);
            if (answers.get(1).toLowerCase().startsWith("j") && JAVA_NAME.matcher(mc).matches()) {
                buttons.add(button("wl:" + mc + ":" + user, "Approve " + mc, 3, null));
            } else {
                note = "\n(No auto-whitelist button: not a plain Java username, so add this one by hand.)";
            }
        }
        buttons.add(button("close:" + user, "Close ticket", 4, null));

        JsonObject message = obj("content", "<@" + ownerId + "> new ticket from <@" + user + ">" + note);
        JsonArray embeds = new JsonArray();
        embeds.add(embed);
        message.add("embeds", embeds);
        message.add("components", rows(buttons));
        // ping only these two, whatever people type into the form
        JsonObject mentions = new JsonObject();
        JsonArray users = new JsonArray();
        users.add(ownerId);
        if (!user.equals(ownerId)) users.add(user);
        mentions.add("users", users);
        message.add("allowed_mentions", mentions);
        discord.call("POST", "/channels/" + channel + "/messages", message);
        return channel;
    }

    /** Id of the named category or channel, made if it isn't there. */
    private synchronized String find(JsonArray channels, String name, int kind, JsonArray access) {
        for (JsonElement e : channels) {
            JsonObject c = e.getAsJsonObject();
            if (c.get("type").getAsInt() == kind && text(c, "name").equalsIgnoreCase(name)) return c.get("id").getAsString();
        }
        JsonObject spec = obj("name", name, "type", kind);
        if (access != null) spec.add("permission_overwrites", access);
        JsonObject made = discord.call("POST", "/guilds/" + guildId + "/channels", spec).getAsJsonObject();
        channels.add(made);
        return made.get("id").getAsString();
    }

    /** Shows the server picker, ticked with what they have now (or the public servers for someone new). */
    private void choose(JsonObject d, String name, String discordId) {
        if (!PLAYER.matcher(name).matches()) {
            reply(d, "That isn't a Minecraft name.");
            return;
        }
        respond(d, 5, obj("flags", EPHEMERAL));
        try {
            Set<String> has = whitelist.servers(name);
            JsonArray options = new JsonArray();
            for (String server : Whitelist.SERVERS) {
                boolean on = has.isEmpty() ? !Whitelist.PRIVATE.contains(server) : has.contains(server);
                options.add(obj("label", server, "value", server, "default", on,
                        "description", Whitelist.PRIVATE.contains(server) ? "private" : "public"));
            }
            JsonObject menu = obj("type", 3, "custom_id", "grant:" + name + ":" + discordId,
                    "min_values", 0, "max_values", Whitelist.SERVERS.size());
            menu.add("options", options);
            JsonArray rows = new JsonArray();
            rows.add(row(List.of(menu)));
            rows.add(row(List.of(button("grant:" + name + ":" + discordId, "Save as shown", 3, null))));
            JsonObject m = obj("content", "Servers for **" + name.replace("_", "\\_")
                    + "**. Changing the list saves it, unticking everything removes them.");
            m.add("components", rows);
            discord.call("PATCH", original(d), m);
        } catch (RuntimeException e) {
            finish(d, "Couldn't look them up: " + e.getMessage());
        }
    }

    private void grant(JsonObject d, String user, String[] parts) {
        if (!user.equals(ownerId) || parts.length < 2 || !PLAYER.matcher(parts[1]).matches()) return;
        String name = parts[1], discordId = parts.length > 2 && !parts[2].isEmpty() ? parts[2] : null;
        JsonObject data = d.getAsJsonObject("data");
        respond(d, 6, new JsonObject());
        try {
            Set<String> servers = new LinkedHashSet<>();
            if (data.has("values")) {
                data.getAsJsonArray("values").forEach(v -> servers.add(v.getAsString()));
            } else { // the Save button
                Set<String> has = whitelist.servers(name);
                for (String s : Whitelist.SERVERS) {
                    if (has.isEmpty() ? !Whitelist.PRIVATE.contains(s) : has.contains(s)) servers.add(s);
                }
            }
            servers.retainAll(Whitelist.SERVERS);
            whitelist.set(name, servers, discordId);
            finish(d, servers.isEmpty() ? "Removed **" + name.replace("_", "\\_") + "** from the whitelist."
                    : "\u2705 **" + name.replace("_", "\\_") + "** can join: " + String.join(", ", servers));
            if (discordId != null && !servers.isEmpty()) {
                // tell them in the ticket, without naming any private server
                JsonObject m = obj("content", "<@" + discordId + "> you're whitelisted! Join at `play.foldedlettuce.xyz`");
                discord.call("POST", "/channels/" + d.get("channel_id").getAsString() + "/messages", m);
            }
        } catch (RuntimeException e) {
            log.warning("LettuceDiscord: whitelisting " + name + " failed: " + e.getMessage());
            finish(d, "Whitelisting failed: " + e.getMessage());
        }
    }

    /** Saves the conversation to the log channel, then deletes the ticket. Keeps the ticket if saving fails. */
    private void close(JsonObject d, String user, String opener) {
        String channel = d.get("channel_id").getAsString();
        if (!busy.add(channel)) return;
        try {
            respond(d, 5, obj("flags", EPHEMERAL));
            JsonObject info = discord.get("/channels/" + channel).getAsJsonObject();
            if (!text(info, "topic").startsWith("ticket:" + opener + ":")) {
                finish(d, "This isn't a ticket channel.");
                return;
            }
            JsonArray private_ = new JsonArray();
            private_.add(overwrite(guildId, 0, 0, VIEW));
            private_.add(overwrite(ownerId, 1, TALK, 0));
            private_.add(overwrite(botId, 1, TALK, 0));
            String logs = find(discord.get("/guilds/" + guildId + "/channels").getAsJsonArray(), LOG_CHANNEL, 0, private_);
            JsonObject note = obj("content", "Closed **" + text(info, "name") + "** (opened by <@" + opener
                    + ">, closed by <@" + user + ">)");
            JsonObject none = new JsonObject();
            none.add("parse", new JsonArray());
            note.add("allowed_mentions", none);
            discord.upload("/channels/" + logs + "/messages", note, text(info, "name") + ".txt", transcript(channel));
            discord.call("DELETE", "/channels/" + channel, (JsonObject) null);
        } catch (RuntimeException e) {
            finish(d, "Couldn't close it, the ticket is still here.");
            throw e;
        } finally {
            busy.remove(channel);
        }
    }

    private String transcript(String channel) {
        List<String> lines = new ArrayList<>();
        String before = "";
        for (int page = 0; page < 20; page++) {
            JsonArray batch = discord.get("/channels/" + channel + "/messages?limit=100" + before).getAsJsonArray();
            for (JsonElement e : batch) {
                JsonObject m = e.getAsJsonObject();
                StringBuilder line = new StringBuilder("[" + text(m, "timestamp") + "] "
                        + text(m.getAsJsonObject("author"), "username") + ": " + text(m, "content"));
                if (m.has("embeds")) for (JsonElement em : m.getAsJsonArray("embeds")) {
                    JsonObject o = em.getAsJsonObject();
                    if (o.has("fields")) for (JsonElement f : o.getAsJsonArray("fields")) {
                        line.append("\n    ").append(text(f.getAsJsonObject(), "name")).append(": ")
                                .append(text(f.getAsJsonObject(), "value"));
                    }
                }
                if (m.has("attachments")) for (JsonElement a : m.getAsJsonArray("attachments")) {
                    line.append("\n    attachment: ").append(text(a.getAsJsonObject(), "filename"));
                }
                lines.add(line.toString());
            }
            if (batch.size() < 100) break;
            before = "&before=" + batch.get(batch.size() - 1).getAsJsonObject().get("id").getAsString();
        }
        Collections.reverse(lines); // Discord returns newest first
        return String.join("\n", lines) + "\n";
    }

    // ---------- building blocks ----------

    static JsonObject panel() {
        List<JsonObject> buttons = TYPES.stream().map(t -> button("open:" + t.id(), t.label(), 2, t.emoji())).toList();
        JsonObject embed = obj("title", "🥬 Lettuce MC Tickets", "color", 0x57F287, "description",
                "Pick a button to open a private ticket. Only you and the owner can see it.");
        JsonArray embeds = new JsonArray();
        embeds.add(embed);
        JsonObject m = new JsonObject();
        m.add("embeds", embeds);
        m.add("components", rows(buttons));
        return m;
    }

    private static JsonObject modal(Type type) {
        JsonArray rows = new JsonArray();
        int i = 0;
        for (Question q : type.questions()) {
            JsonObject input = obj("type", 4, "custom_id", "q" + i++, "label", q.label(), "style", q.longAnswer() ? 2 : 1,
                    "required", q.required(), "max_length", q.longAnswer() ? 1000 : 100);
            if (!q.hint().isEmpty()) input.addProperty("placeholder", q.hint());
            rows.add(row(List.of(input)));
        }
        JsonObject m = obj("custom_id", "form:" + type.id(), "title", type.label());
        m.add("components", rows);
        return m;
    }

    static Type type(String id) {
        return TYPES.stream().filter(t -> t.id().equals(id)).findFirst().orElse(null);
    }

    private static JsonObject button(String id, String label, int style, String emoji) {
        JsonObject b = obj("type", 2, "style", style, "label", label, "custom_id", id);
        if (emoji != null) b.add("emoji", obj("name", emoji));
        return b;
    }

    private static JsonObject row(List<JsonObject> parts) {
        JsonArray a = new JsonArray();
        parts.forEach(a::add);
        JsonObject r = obj("type", 1);
        r.add("components", a);
        return r;
    }

    /** Discord allows 5 buttons a row, 3 a row looks better. */
    private static JsonArray rows(List<JsonObject> buttons) {
        JsonArray a = new JsonArray();
        for (int i = 0; i < buttons.size(); i += 3) a.add(row(buttons.subList(i, Math.min(i + 3, buttons.size()))));
        return a;
    }

    private static JsonObject overwrite(String id, int kind, long allow, long deny) {
        return obj("id", id, "type", kind, "allow", String.valueOf(allow), "deny", String.valueOf(deny));
    }

    private void respond(JsonObject d, int type, JsonObject data) {
        JsonObject body = obj("type", type);
        body.add("data", data);
        discord.call("POST", "/interactions/" + d.get("id").getAsString() + "/" + d.get("token").getAsString() + "/callback", body);
    }

    private void reply(JsonObject d, String text) {
        respond(d, 4, obj("content", text, "flags", EPHEMERAL));
    }

    private static JsonObject command(String name, String description, JsonObject option) {
        JsonObject c = obj("name", name, "description", description, "default_member_permissions", "0");
        JsonArray options = new JsonArray();
        options.add(option);
        c.add("options", options);
        return c;
    }

    private static String original(JsonObject d) {
        return "/webhooks/" + d.get("application_id").getAsString() + "/" + d.get("token").getAsString() + "/messages/@original";
    }

    /** Fills in an earlier "thinking..." response. */
    private void finish(JsonObject d, String text) {
        JsonObject m = obj("content", text);
        m.add("components", new JsonArray());
        discord.call("PATCH", original(d), m);
    }

    static JsonObject obj(Object... pairs) {
        JsonObject o = new JsonObject();
        for (int i = 0; i < pairs.length; i += 2) {
            Object v = pairs[i + 1];
            JsonElement e = v instanceof Number n ? new JsonPrimitive(n)
                    : v instanceof Boolean b ? new JsonPrimitive(b) : new JsonPrimitive(String.valueOf(v));
            o.add((String) pairs[i], e);
        }
        return o;
    }

    private static String text(JsonObject o, String key) {
        return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : "";
    }

    private static String cut(String s, int max) {
        return s.length() > max ? s.substring(0, max) : s;
    }
}
