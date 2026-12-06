package xyz.foldedlettuce.lettucediscord;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.logging.Logger;

/** Collects log lines and posts them in batches, so a busy server doesn't hit Discord's rate limit. */
final class LogChannel {
    private final DiscordApi discord;
    private final String channel;
    private final Logger log;
    private final ConcurrentLinkedQueue<String> lines = new ConcurrentLinkedQueue<>();

    LogChannel(DiscordApi discord, String channel, Logger log) {
        this.discord = discord;
        this.channel = channel;
        this.log = log;
    }

    void add(String line) {
        if (channel.isEmpty() || lines.size() > 2000) return;
        String stamped = "<t:" + System.currentTimeMillis() / 1000 + ":T> " + Bridge.escape(line);
        lines.add(stamped.length() > 1900 ? stamped.substring(0, 1900) : stamped);
    }

    synchronized void flush() {
        while (!lines.isEmpty()) {
            StringBuilder batch = new StringBuilder();
            while (!lines.isEmpty() && batch.length() + lines.peek().length() < 1990) batch.append(lines.poll()).append('\n');
            JsonObject none = new JsonObject();
            none.add("parse", new JsonArray());
            JsonObject m = Tickets.obj("content", batch.toString());
            m.add("allowed_mentions", none);
            try {
                discord.call("POST", "/channels/" + channel + "/messages", m);
            } catch (RuntimeException e) {
                log.warning("LettuceDiscord: could not write a log channel: " + e.getMessage());
                return;
            }
        }
    }
}
