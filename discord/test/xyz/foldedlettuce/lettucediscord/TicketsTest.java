package xyz.foldedlettuce.lettucediscord;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;

/** Runs the ticket flow against a fake Discord. */
public final class TicketsTest {
    static final List<String> calls = new ArrayList<>();
    static String channels = "[]", topic = "";
    static boolean failUpload;

    public static void main(String[] args) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", x -> {
            String path = x.getRequestURI().getPath(), method = x.getRequestMethod();
            String body = new String(x.getRequestBody().readAllBytes(), "UTF-8");
            calls.add(method + " " + path + " " + body);
            String out = "{}";
            int code = 200;
            if (method.equals("GET") && path.endsWith("/channels")) out = channels;
            else if (method.equals("GET") && path.endsWith("/messages")) {
                out = "[{\"id\":\"2\",\"timestamp\":\"t2\",\"content\":\"second\",\"author\":{\"username\":\"liam\"}},"
                        + "{\"id\":\"1\",\"timestamp\":\"t1\",\"content\":\"first\",\"author\":{\"username\":\"bob\"}}]";
            } else if (method.equals("GET")) out = "{\"name\":\"issue-bob\",\"topic\":\"" + topic + "\"}";
            else if (method.equals("POST") && path.endsWith("/channels")) out = "{\"id\":\"900\",\"type\":0,\"name\":\"x\"}";
            else if (failUpload && body.contains("payload_json")) code = 500;
            byte[] b = out.getBytes("UTF-8");
            x.sendResponseHeaders(code, b.length);
            x.getResponseBody().write(b);
            x.close();
        });
        server.start();
        List<String> listed = new ArrayList<>();
        Whitelist fake = new Whitelist() {
            public java.util.Set<String> servers(String p) { return java.util.Set.of(); }
            public void set(String p, java.util.Set<String> s, String d) { listed.add(p + s + d); }
            public List<String> accounts(String d) { return List.of(); }
            public void link(String p, String d) { }
            public List<String> ranksAvailable() { return List.of("unit-sup", "guest"); }
            public java.util.Set<String> ranks(String p) { return java.util.Set.of(); }
            public void setRanks(String p, java.util.Set<String> r) { listed.add("ranks " + p + r); }
            public String moderate(String p, String a) { listed.add(a + " " + p); return "ok"; }
        };
        Tickets t = new Tickets(new DiscordApi("http://127.0.0.1:" + server.getAddress().getPort(), "tok"), "1", "50",
                Runnable::run, fake, Logger.getLogger("test"));
        t.onEvent("READY", json("{'user':{'id':'7'},'application':{'id':'8'}}"));
        check(seen("PUT /applications/8/guilds/1/commands"), "registers the command");

        click(t, "99", "open:whitelist");
        check(seen("custom_id\":\"form:whitelist"), "button opens the form");

        submit(t, "99", "whitelist", "Steve_1", "Java", "@everyone");
        check(seen("\"topic\":\"ticket:99:whitelist\""), "makes a ticket channel");
        check(seen("\"id\":\"1\",\"type\":0,\"allow\":\"0\",\"deny\":\"1024\""), "hidden from everyone else");
        check(seen("wl:Steve_1") && seen("\"allowed_mentions\":{\"users\":[\"50\",\"99\"]}"), "approve button, safe pings");

        calls.clear();
        submit(t, "99", "whitelist", "x; stop", "Java", "me");
        check(!seen("wl:"), "no button for a bad name");

        calls.clear();
        channels = "[{\"id\":\"5\",\"type\":0,\"topic\":\"ticket:99:issue\",\"name\":\"issue-bob\"}]";
        submit(t, "99", "issue", "Games", "broke");
        check(!seen("POST /guilds/1/channels") && seen("already have"), "no duplicate tickets");

        click(t, "99", "wl:Steve_1");
        check(listed.isEmpty(), "only the owner approves");
        calls.clear();
        click(t, "50", "wl:Steve_1:99");
        check(seen("grant:Steve_1:99") && listed.isEmpty(), "owner gets the server picker");
        click(t, "99", "grant:Steve_1:99");
        check(listed.isEmpty(), "only the owner grants");
        click(t, "50", "grant:Steve_1:99");
        check(listed.isEmpty() == false && listed.get(0).startsWith("Steve_1["), "a server pick saves");
        listed.clear();
        click(t, "50", "save:Steve_1:99");
        check(listed.equals(List.of("Steve_1[lobby, games, skyblock, creative]99")), "public servers and the link");
        check(uniqueIds(), "no custom id is used twice");
        listed.clear();
        pick(t, "50", "rank:Steve_1:", "guest");
        check(listed.equals(List.of("ranks Steve_1[guest]")), "sets ranks");
        listed.clear();
        pick(t, "50", "act:Steve_1:", "ban");
        check(listed.isEmpty() && seen("sure:Steve_1:ban"), "a ban asks first");
        click(t, "99", "sure:Steve_1:ban");
        check(listed.isEmpty(), "only the owner bans");
        click(t, "50", "sure:Steve_1:ban");
        check(listed.equals(List.of("ban Steve_1")), "then bans");

        calls.clear();
        channels = "[]";
        submit(t, "42", "staff:0", "Steve", "daily", "a month", "none");
        check(seen("next:1") && !seen("POST /guilds/1/channels"), "page 1 is saved");
        click(t, "42", "next:1");
        check(seen("form:staff:1"), "continue opens page 2");
        submit(t, "42", "staff:1", "why", "help", "good", "");
        submit(t, "42", "staff:2", "a", "b", "c", "d", "e");
        check(seen("\"topic\":\"ticket:42:staff\"") && seen("A staff member is abusing perms"), "application opens a ticket");
        calls.clear();
        submit(t, "43", "staff:2", "a", "b", "c", "d", "e");
        check(!seen("POST /guilds/1/channels") && seen("got lost"), "no half applications");

        PlayerBoard board = new PlayerBoard(null, null, () -> List.of(new PlayerBoard.Entry("a_b", "1234abcd", "games",
                List.of("guest"), List.of("lobby"), "99", 5, 5, 3700, 2, "MUTED")), Logger.getLogger("test"));
        String shown = board.message().toString();
        check(shown.contains("1 online, 1 total") && shown.contains("1h 1m played") && shown.contains("pm:0"), "player list");

        var filter = new xyz.foldedlettuce.common.ChatFilter();
        check(filter.check("you F4GG0T").blocked() && filter.check("f a g").blocked() && filter.check("k.y.s").blocked(), "tricks");
        check(!filter.check("spicy snigger, I got a flame retardant").blocked(), "whole words only");
        check(filter.check("join discord.gg/abc").blocked() && filter.check("1.2.3.4").blocked(), "ads");
        check(filter.check("WHY IS EVERYONE YELLING").text().equals("why is everyone yelling"), "caps");
        var who = java.util.UUID.randomUUID();
        check(!filter.chat(who, "gg", 0).blocked() && !filter.chat(who, "gg", 1000).blocked()
                && filter.chat(who, "gg", 2000).blocked() && !filter.chat(who, "gg", 60000).blocked(), "repeats");

        calls.clear();
        click(t, "42", "confirm:99");
        check(!seen("DELETE"), "strangers can't close");
        topic = "ticket:99:issue";
        failUpload = true;
        click(t, "99", "confirm:99");
        check(!seen("DELETE"), "kept when the transcript fails");
        failUpload = false;
        calls.clear();
        click(t, "99", "confirm:99");
        check(seen("bob: first\n") && seen("DELETE /channels/900"), "saves transcript then deletes");
        check(calls.toString().indexOf("bob: first") < calls.toString().indexOf("liam: second"), "oldest first");

        LinkCodes codes = new LinkCodes();
        var id = java.util.UUID.randomUUID();
        String code = codes.issue(id, "Steve_1", 0);
        check(codes.issue(id, "Steve_1", 5).equals(code), "same code while it lasts");
        check(codes.redeem("nope00", 5) == null && codes.redeem(" " + code.toLowerCase(), 5).id().equals(id), "redeems");
        check(codes.redeem(code, 5) == null, "only once");
        check(codes.redeem(codes.issue(id, "Steve_1", 0), LinkCodes.LASTS_MS + 1) == null, "runs out");
        t.verify = (typed, user) -> "linked " + typed + " " + user;
        calls.clear();
        click(t, "99", "link");
        check(seen("form:link"), "anyone can open the link form");
        submit(t, "99", "link", "ABC234");
        check(seen("linked ABC234 99"), "the code goes through with who typed it");

        calls.clear();
        t.onEvent("INTERACTION_CREATE", json("{'guild_id':'2'}"));
        check(calls.isEmpty(), "ignores other servers");
        calls.clear();
        List<Bridge.Incoming> game = new ArrayList<>();
        Bridge b = new Bridge(new DiscordApi("http://127.0.0.1:" + server.getAddress().getPort(), "tok"), "77",
                List.of(), game::add, Runnable::run, Logger.getLogger("test"));
        b.chat("Games", "&c[Admin] ", "a_b", "@everyone hi");
        check(seen("[Admin") && seen("a\\\\_b") && seen("\"parse\":[]"), "game chat is escaped and can't ping");
        b.onMessage(json("{'channel_id':'77','content':'yo <@5>','author':{'username':'x'},'mentions':[{'id':'5','username':'zed'}]}"));
        b.onMessage(json("{'channel_id':'77','content':'echo','author':{'username':'bot','bot':true}}"));
        b.onMessage(json("{'channel_id':'78','content':'elsewhere','author':{'username':'x'}}"));
        check(game.size() == 1 && game.get(0).text().equals("yo @zed"), "only people in the chat channel");
        calls.clear();
        b.ping("Games", true);
        b.ping("Games", false);
        check(calls.isEmpty(), "one missed ping is nothing");
        b.ping("Games", false);
        check(seen("is offline"), "two is offline");
        b.ping("Games", true);
        check(seen("is online"), "back online");
        server.stop(0);
        System.out.println("tickets tests passed");
    }

    static JsonObject json(String s) {
        return JsonParser.parseString(s.replace('\'', '"')).getAsJsonObject();
    }

    static JsonObject base(String user, int type) {
        return json("{'guild_id':'1','id':'i','token':'k','application_id':'8','channel_id':'900','type':" + type
                + ",'member':{'user':{'id':'" + user + "','username':'bob'}}}");
    }

    static void click(Tickets t, String user, String id) {
        JsonObject d = base(user, 3);
        d.add("data", json("{'custom_id':'" + id + "'}"));
        t.onEvent("INTERACTION_CREATE", d);
    }

    static void pick(Tickets t, String user, String id, String value) {
        JsonObject d = base(user, 3);
        d.add("data", json("{'custom_id':'" + id + "','values':['" + value + "']}"));
        t.onEvent("INTERACTION_CREATE", d);
    }

    /** Discord refuses a message that reuses a custom_id. */
    static boolean uniqueIds() {
        for (String call : calls) {
            var ids = new java.util.HashSet<String>();
            var m = java.util.regex.Pattern.compile("\"custom_id\":\"([^\"]*)\"").matcher(call);
            while (m.find()) if (!ids.add(m.group(1))) return false;
        }
        return true;
    }

    static void submit(Tickets t, String user, String type, String... answers) {
        StringBuilder rows = new StringBuilder();
        for (String a : answers) rows.append(rows.length() == 0 ? "" : ",").append("{'components':[{'value':'").append(a).append("'}]}");
        JsonObject d = base(user, 5);
        d.add("data", json("{'custom_id':'form:" + type + "','components':[" + rows + "]}"));
        t.onEvent("INTERACTION_CREATE", d);
    }

    static boolean seen(String part) {
        return calls.stream().anyMatch(c -> c.contains(part));
    }

    static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what + "\n" + String.join("\n", calls));
    }
}
