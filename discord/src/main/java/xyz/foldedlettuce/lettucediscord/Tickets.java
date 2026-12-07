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
            new Type("staff", "Staff Application", "📋", List.of(
                    new Question("Minecraft username", false, true, ""),
                    new Question("How often are you usually on?", false, true, ""),
                    new Question("How long have you played with us?", false, true, ""),
                    new Question("Past staff or leadership experience?", true, true, ""),
                    new Question("Why do you want to be staff?", true, true, ""),
                    new Question("What would you want to help with?", true, true, ""),
                    new Question("What makes a good staff member?", true, true, ""),
                    new Question("Anything else we should know?", true, false, ""),
                    new Question("Two players are arguing in chat. You?", true, true, ""),
                    new Question("A friend of yours is breaking rules. You?", true, true, ""),
                    new Question("Someone says their build got griefed. You?", true, true, ""),
                    new Question("A staff member is abusing perms. You?", true, true, ""),
                    new Question("You're not sure if a rule was broken. You?", true, true, ""))),
            new Type("other", "Something Else", "💬", List.of(
                    new Question("What's up?", true, true, ""))));

    /** Questions on each page of a long form. Discord only fits 5 in one. */
    private static final int[] STAFF_PAGES = {4, 4, 5};
    /** Discord caps a whole embed at 6000 characters, so 13 answers have to be shorter than usual. */
    private static final int STAFF_ANSWER = 350;
    /** answers from the pages done so far, by Discord user. A proxy restart forgets half-filled applications. */
    private final java.util.Map<String, List<String>> drafts = new ConcurrentHashMap<>();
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
    Setup setup;
    PlayerBoard board;
    /** (code, Discord user id) -> what to tell them */
    java.util.function.BinaryOperator<String> verify = (code, user) -> "Linking is off right now.";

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
                JsonObject whitelisting = command("whitelist", "Choose which servers a player can join", player);
                whitelisting.getAsJsonArray("options").add(obj("type", 6, "name", "member",
                        "description", "Discord user to link them to", "required", false));
                commands.add(whitelisting);
                commands.add(command("whois", "Minecraft accounts linked to a Discord user", member));
                JsonObject link = command("link", "Link a Minecraft account to a Discord user", member);
                link.getAsJsonArray("options").add(player);
                commands.add(link);
                commands.add(obj("name", "welcomepanel", "description", "Post the welcome message in this channel",
                        "default_member_permissions", "0"));
                commands.add(obj("name", "setupserver", "description", "Make rank roles, set channel permissions and add #players",
                        "default_member_permissions", "0"));
                commands.add(obj("name", "playerpanel", "description", "Post the player list in this private channel",
                        "default_member_permissions", "0"));
                discord.call("PUT", "/applications/" + appId + "/guilds/" + guildId + "/commands", commands);
                log.info("LettuceDiscord: online. Use /ticketpanel in your Discord to post the buttons");
                guard("updating old ticket panels", this::refreshPanels);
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
                if (command.equals("setupserver")) {
                    respond(d, 5, obj("flags", EPHEMERAL));
                    try {
                        finish(d, cut(String.join("\n", setup.run(botId, board)), 1900));
                    } catch (RuntimeException e) {
                        finish(d, "Setup failed: " + e.getMessage());
                    }
                    return;
                }
                if (command.equals("playerpanel")) {
                    respond(d, 5, obj("flags", EPHEMERAL));
                    String here = d.get("channel_id").getAsString();
                    try {
                        if (!hidden(discord.get("/channels/" + here).getAsJsonObject())) {
                            finish(d, "Everyone can see this channel. Run it in a private one.");
                            return;
                        }
                        board.post(here);
                        finish(d, "Player list posted.");
                    } catch (RuntimeException e) {
                        finish(d, "Couldn't post it: " + e.getMessage());
                    }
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
                    String value = option(data, command.equals("whitelist") ? "player" : "member");
                    if (command.equals("whitelist")) choose(d, value.trim(), option(data, "member"));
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
        if (id.equals("link")) {
            respond(d, 9, linkForm());
        } else if (id.startsWith("open:")) {
            Type type = type(id.substring(5));
            if (type != null) respond(d, 9, modal(type, 0));
        } else if (id.startsWith("next:")) {
            int page = Integer.parseInt(id.substring(5));
            respond(d, 9, modal(type("staff"), page));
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
        } else if (id.startsWith("wlother:")) {
            if (!user.equals(ownerId)) reply(d, "Only the owner can approve this.");
            else respond(d, 9, nameForm(id.substring(8)));
        } else if (id.startsWith("pm:")) {
            if (!user.equals(ownerId)) reply(d, "Only the owner can manage players.");
            else choose(d, value(d), "");
        } else {
            manage(d, user, id.split(":", 3));
        }
    }

    private static String value(JsonObject d) {
        JsonObject data = d.getAsJsonObject("data");
        return data.has("values") && !data.getAsJsonArray("values").isEmpty()
                ? data.getAsJsonArray("values").get(0).getAsString() : "";
    }

    private boolean hidden(JsonObject channel) {
        if (!channel.has("permission_overwrites")) return false;
        for (JsonElement e : channel.getAsJsonArray("permission_overwrites")) {
            JsonObject o = e.getAsJsonObject();
            if (o.get("id").getAsString().equals(guildId) && (Long.parseLong(o.get("deny").getAsString()) & VIEW) != 0) return true;
        }
        return false;
    }

    private void submitted(JsonObject d, String user, JsonObject data) {
        if (data.get("custom_id").getAsString().equals("form:link")) {
            String code = data.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonArray("components")
                    .get(0).getAsJsonObject().get("value").getAsString();
            respond(d, 5, obj("flags", EPHEMERAL));
            try {
                finish(d, verify.apply(code, user));
            } catch (RuntimeException e) {
                finish(d, "Couldn't link, let the owner know.");
                throw e;
            }
            return;
        }
        if (data.get("custom_id").getAsString().startsWith("form:wlname:")) {
            String name = data.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonArray("components")
                    .get(0).getAsJsonObject().get("value").getAsString().trim();
            if (!user.equals(ownerId)) reply(d, "Only the owner can approve this.");
            else choose(d, name, data.get("custom_id").getAsString().substring("form:wlname:".length()));
            return;
        }
        String[] form = data.get("custom_id").getAsString().split(":");
        Type type = form.length < 2 ? null : type(form[1]);
        if (type == null) return;
        List<String> answers = new ArrayList<>();
        for (JsonElement row : data.getAsJsonArray("components")) {
            JsonObject input = row.getAsJsonObject().getAsJsonArray("components").get(0).getAsJsonObject();
            answers.add(input.get("value").getAsString().trim());
        }
        if (type.id().equals("staff")) {
            int page = form.length > 2 ? Integer.parseInt(form[2]) : 0, before = 0;
            for (int i = 0; i < page; i++) before += STAFF_PAGES[i];
            List<String> all = new ArrayList<>(page == 0 ? List.of() : drafts.getOrDefault(user, List.of()));
            if (all.size() < before) {
                reply(d, "That application got lost. Press Staff Application to start again.");
                return;
            }
            all = new ArrayList<>(all.subList(0, before));
            all.addAll(answers);
            if (page + 1 < STAFF_PAGES.length) {
                drafts.put(user, all);
                JsonObject m = obj("content", "Page " + (page + 1) + " of " + STAFF_PAGES.length + " saved.", "flags", EPHEMERAL);
                m.add("components", rows(List.of(button("next:" + (page + 1), "Continue", 1, null))));
                respond(d, 4, m);
                return;
            }
            drafts.remove(user);
            answers = all;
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
                note = "\n(No auto-whitelist button: not a plain Java username, so use the different name button or /whitelist.)";
            }
        }
        if (type.id().equals("whitelist")) buttons.add(button("wlother:" + user, "Use a different name", 2, null));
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

    /** Shows the player's menus: servers, ranks, moderation and the Discord link. */
    private void choose(JsonObject d, String name, String discordId) {
        if (!PLAYER.matcher(name).matches()) {
            reply(d, "That isn't a Minecraft name.");
            return;
        }
        respond(d, 5, obj("flags", EPHEMERAL));
        try {
            discord.call("PATCH", original(d), controls(name, discordId, ""));
        } catch (RuntimeException e) {
            finish(d, "Couldn't look them up: " + e.getMessage());
        }
    }

    /** Every custom_id in one message has to be different, or Discord refuses the whole thing. */
    private JsonObject controls(String name, String discordId, String note) {
        String key = name + ":" + discordId;
        Set<String> has = whitelist.servers(name), mine = whitelist.ranks(name);
        JsonArray rows = new JsonArray();

        List<JsonObject> servers = new ArrayList<>();
        for (String server : Whitelist.SERVERS) {
            boolean on = has.isEmpty() ? !Whitelist.PRIVATE.contains(server) : has.contains(server);
            servers.add(obj("label", server, "value", server, "default", on,
                    "description", Whitelist.PRIVATE.contains(server) ? "private" : "public"));
        }
        rows.add(row(List.of(menu("grant:" + key, "Servers", 0, Whitelist.SERVERS.size(), servers))));

        List<String> available = whitelist.ranksAvailable();
        if (!available.isEmpty()) {
            List<JsonObject> ranks = available.stream().limit(25)
                    .map(r -> obj("label", r, "value", r, "default", mine.contains(r))).toList();
            rows.add(row(List.of(menu("rank:" + key, "Ranks", 0, ranks.size(), ranks))));
        }

        String[][] actions = {{"mute1h", "Mute for 1 hour"}, {"mute1d", "Mute for 1 day"}, {"unmute", "Unmute"},
                {"kick", "Kick"}, {"ban1d", "Ban for 1 day"}, {"ban7d", "Ban for 7 days"}, {"ban", "Ban forever"},
                {"unban", "Unban"}};
        List<JsonObject> moderation = new ArrayList<>();
        for (String[] a : actions) moderation.add(obj("label", a[1], "value", a[0]));
        rows.add(row(List.of(menu("act:" + key, "Mute, kick or ban", 1, 1, moderation))));

        rows.add(row(List.of(obj("type", 5, "custom_id", "tie:" + key, "placeholder", "Link to a Discord user"))));
        rows.add(row(List.of(button("save:" + key, "Save servers as shown", 3, null))));

        JsonObject m = obj("content", (note.isEmpty() ? "" : note + "\n") + "**" + name.replace("_", "\\_") + "**: "
                + (has.isEmpty() ? "not whitelisted" : String.join(", ", has))
                + (mine.isEmpty() ? "" : " | " + String.join(", ", mine))
                + "\n-# Changing a menu saves it straight away.");
        m.add("components", rows);
        return m;
    }

    private static JsonObject menu(String id, String placeholder, int min, int max, List<JsonObject> options) {
        JsonObject menu = obj("type", 3, "custom_id", id, "placeholder", placeholder, "min_values", min, "max_values", max);
        JsonArray a = new JsonArray();
        options.forEach(a::add);
        menu.add("options", a);
        return menu;
    }

    /** One of the player menus was used. parts is action, player, and the ticket opener's id or "". */
    private void manage(JsonObject d, String user, String[] parts) {
        if (!user.equals(ownerId) || parts.length < 3 || !PLAYER.matcher(parts[1]).matches()) return;
        String action = parts[0], name = parts[1], extra = parts[2];
        if (!List.of("grant", "save", "rank", "act", "tie", "sure").contains(action)) return;
        String shown = name.replace("_", "\\_");
        // a ban asks first
        if (action.equals("act") && value(d).startsWith("ban")) {
            JsonObject m = obj("content", "Really ban **" + shown + "** (" + value(d) + ")?", "flags", EPHEMERAL);
            m.add("components", rows(List.of(button("sure:" + name + ":" + value(d), "Yes, ban", 4, null))));
            respond(d, 4, m);
            return;
        }
        respond(d, 6, new JsonObject());
        try {
            if (action.equals("sure")) {
                finish(d, whitelist.moderate(name, extra));
                return;
            }
            String discordId = extra.isEmpty() ? null : extra, note = "";
            JsonObject data = d.getAsJsonObject("data");
            Set<String> picked = new LinkedHashSet<>();
            if (data.has("values")) data.getAsJsonArray("values").forEach(v -> picked.add(v.getAsString()));
            switch (action) {
                case "grant", "save" -> {
                    Set<String> had = whitelist.servers(name);
                    if (action.equals("save")) {
                        picked.clear();
                        for (String s : Whitelist.SERVERS) {
                            if (had.isEmpty() ? !Whitelist.PRIVATE.contains(s) : had.contains(s)) picked.add(s);
                        }
                    }
                    picked.retainAll(Whitelist.SERVERS);
                    whitelist.set(name, picked, discordId);
                    note = picked.isEmpty() ? "Removed from the whitelist." : "\u2705 Saved servers.";
                    if (discordId != null && !picked.isEmpty() && had.isEmpty() && inTicketOf(d, discordId)) {
                        // tell them in the ticket, without naming any private server
                        JsonObject m = obj("content", "<@" + discordId + "> you're whitelisted! Join at `play.foldedlettuce.xyz`");
                        discord.call("POST", "/channels/" + d.get("channel_id").getAsString() + "/messages", m);
                    }
                }
                case "rank" -> {
                    picked.retainAll(whitelist.ranksAvailable());
                    whitelist.setRanks(name, picked);
                    if (discordId != null) whitelist.link(name, discordId);
                    note = "\u2705 Saved ranks.";
                }
                case "act" -> note = whitelist.moderate(name, value(d));
                case "tie" -> {
                    if (!value(d).matches("\\d{1,22}")) return;
                    whitelist.link(name, value(d));
                    discordId = value(d);
                    note = "Linked to <@" + value(d) + ">.";
                }
                default -> { }
            }
            discord.call("PATCH", original(d), controls(name, discordId == null ? "" : discordId, note));
        } catch (RuntimeException e) {
            log.warning("LettuceDiscord: managing " + name + " failed: " + e.getMessage());
            finish(d, "That failed: " + e.getMessage());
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

    private static JsonObject modal(Type type, int page) {
        boolean staff = type.id().equals("staff");
        int from = 0;
        for (int p = 0; staff && p < page; p++) from += STAFF_PAGES[p];
        JsonArray rows = new JsonArray();
        int i = 0;
        for (Question q : type.questions().subList(from, staff ? from + STAFF_PAGES[page] : type.questions().size())) {
            JsonObject input = obj("type", 4, "custom_id", "q" + i++, "label", q.label(), "style", q.longAnswer() ? 2 : 1,
                    "required", q.required(), "max_length", q.longAnswer() ? (staff ? STAFF_ANSWER : 1000) : 100);
            if (!q.hint().isEmpty()) input.addProperty("placeholder", q.hint());
            rows.add(row(List.of(input)));
        }
        JsonObject m = obj("custom_id", "form:" + type.id() + (staff ? ":" + page : ""),
                "title", type.label() + (staff ? " (" + (page + 1) + "/" + STAFF_PAGES.length + ")" : ""));
        m.add("components", rows);
        return m;
    }

    private static String option(JsonObject data, String name) {
        for (JsonElement o : data.getAsJsonArray("options")) {
            if (o.getAsJsonObject().get("name").getAsString().equals(name)) return o.getAsJsonObject().get("value").getAsString();
        }
        return "";
    }

    /** /whitelist can be run anywhere, so only announce inside that person's own ticket. */
    private boolean inTicketOf(JsonObject d, String member) {
        JsonObject channel = discord.get("/channels/" + d.get("channel_id").getAsString()).getAsJsonObject();
        return text(channel, "topic").startsWith("ticket:" + member + ":");
    }

    /** Panels posted by an older version don't have newer buttons, so redraw them. */
    private void refreshPanels() {
        String title = panel().getAsJsonArray("embeds").get(0).getAsJsonObject().get("title").getAsString();
        for (JsonElement e : discord.get("/guilds/" + guildId + "/channels").getAsJsonArray()) {
            JsonObject c = e.getAsJsonObject();
            if (c.get("type").getAsInt() != 0 || text(c, "topic").startsWith("ticket:")) continue;
            String path = "/channels/" + c.get("id").getAsString() + "/messages";
            // channels the bot can't read are skipped
            guard("checking #" + text(c, "name") + " for a ticket panel", () -> {
                for (JsonElement m : discord.get(path + "?limit=50").getAsJsonArray()) {
                    JsonObject message = m.getAsJsonObject();
                    if (!text(message.getAsJsonObject("author"), "id").equals(botId)) continue;
                    JsonArray embeds = message.getAsJsonArray("embeds");
                    if (embeds == null || embeds.isEmpty()
                            || !text(embeds.get(0).getAsJsonObject(), "title").equals(title)) continue;
                    discord.call("PATCH", path + "/" + text(message, "id"), panel());
                }
            });
        }
    }

    private static JsonObject nameForm(String member) {
        JsonArray rows = new JsonArray();
        rows.add(row(List.of(obj("type", 4, "custom_id", "name", "label", "Correct Minecraft username",
                "style", 1, "required", true, "min_length", 3, "max_length", 17))));
        JsonObject m = obj("custom_id", "form:wlname:" + member, "title", "Whitelist a different name");
        m.add("components", rows);
        return m;
    }

    private static JsonObject linkForm() {
        JsonArray rows = new JsonArray();
        rows.add(row(List.of(obj("type", 4, "custom_id", "code", "label", "Code shown when you tried to join",
                "style", 1, "required", true, "min_length", 6, "max_length", 8))));
        JsonObject m = obj("custom_id", "form:link", "title", "Link your Minecraft account");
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
