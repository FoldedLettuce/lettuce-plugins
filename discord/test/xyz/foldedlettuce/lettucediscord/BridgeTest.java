package xyz.foldedlettuce.lettucediscord;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;

/** Game chat pings, against a fake Discord. */
public final class BridgeTest {
    public static void main(String[] args) throws Exception {
        List<String> posts = new ArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", x -> {
            String path = x.getRequestURI().getPath(), body = new String(x.getRequestBody().readAllBytes(), "UTF-8");
            String out = "{\"guild_id\":\"5\"}";
            if (path.endsWith("/members/search")) {
                out = "[{\"nick\":\"lettuce\",\"user\":{\"id\":\"11\",\"username\":\"someone\"}}]";
            } else if (x.getRequestMethod().equals("POST")) posts.add(body);
            byte[] b = out.getBytes("UTF-8");
            x.sendResponseHeaders(200, b.length);
            x.getResponseBody().write(b);
            x.close();
        });
        server.start();
        Bridge bridge = new Bridge(new DiscordApi("http://127.0.0.1:" + server.getAddress().getPort(), "tok"), "9",
                List.of(), in -> { }, Runnable::run, Logger.getLogger("test"));
        bridge.linked = n -> n.equals("a_b") ? "22" : null;

        bridge.chat("Games", "", "bob", "hi @Lettuce and @a_b");
        check(posts.get(0).contains("<@11>") && posts.get(0).contains("<@22>")
                && posts.get(0).contains("\"users\":[\"11\",\"22\"]"), "pings both");
        bridge.chat("Games", "", "bob", "@everyone @here @nobody <@33> me@lettuce.com");
        check(!posts.get(1).contains("\"users\""), "pings nobody");
        bridge.say("@lettuce");
        check(!posts.get(2).contains("\"users\""), "notices never ping");
        server.stop(0);
        System.out.println("BridgeTest passed");
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}
