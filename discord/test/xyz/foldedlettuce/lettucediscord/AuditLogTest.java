package xyz.foldedlettuce.lettucediscord;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;

public class AuditLogTest {
    public static void main(String[] args) {
        List<String> sent = new ArrayList<>();
        DiscordApi fake = new DiscordApi("http://unused", "x") {
            @Override
            JsonElement get(String path) {
                return JsonParser.parseString("[{\"id\":\"9\",\"type\":4,\"name\":\"Admin\"}]");
            }

            @Override
            JsonElement call(String method, String path, JsonObject body) {
                sent.add(path + " " + body);
                return Tickets.obj("id", "77");
            }
        };
        AuditLog audit = new AuditLog(fake, "1", () -> "5", Logger.getLogger("test"));
        audit.onEvent("READY", json("{'user':{'id':'2'}}"));
        audit.onEvent("MESSAGE_CREATE", json("{'guild_id':'1','id':'100','channel_id':'3','content':'hello','author':{'id':'4'}}"));
        audit.onEvent("MESSAGE_DELETE", json("{'guild_id':'1','id':'100','channel_id':'3'}"));
        audit.onEvent("VOICE_STATE_UPDATE", json("{'guild_id':'1','user_id':'4','channel_id':'6'}"));
        audit.onEvent("VOICE_STATE_UPDATE", json("{'guild_id':'1','user_id':'4','channel_id':'7'}"));
        audit.onEvent("VOICE_STATE_UPDATE", json("{'guild_id':'1','user_id':'4','channel_id':null}"));
        audit.onEvent("GUILD_AUDIT_LOG_ENTRY_CREATE", json("{'guild_id':'1','action_type':25,'user_id':'2','target_id':'4',"
                + "'changes':[{'key':'$add','new_value':[{'id':'8','name':'helper'}]}]}"));
        // the other Discord, and the bot's own status updates, stay out
        audit.onEvent("VOICE_STATE_UPDATE", json("{'guild_id':'999','user_id':'4','channel_id':'6'}"));
        audit.onEvent("GUILD_AUDIT_LOG_ENTRY_CREATE", json("{'guild_id':'1','action_type':11,'user_id':'2','target_id':'3',"
                + "'changes':[{'key':'topic','old_value':'a','new_value':'b'}]}"));
        audit.flush();

        check(sent.get(0).startsWith("/guilds/1/channels ") && sent.get(0).contains("\"parent_id\":\"9\""), "channel made in Admin");
        JsonArray embeds = new JsonArray();
        for (String s : sent.subList(1, sent.size())) {
            check(s.startsWith("/channels/77/messages "), "posts to it");
            embeds.addAll(JsonParser.parseString(s.substring(s.indexOf(' ') + 1)).getAsJsonObject().getAsJsonArray("embeds"));
        }
        List<String> titles = new ArrayList<>();
        embeds.forEach(e -> titles.add(e.getAsJsonObject().get("title").getAsString()));
        check(titles.equals(List.of("Message deleted", "Joined voice", "Moved voice", "Left voice", "Roles changed")), titles.toString());
        check(embeds.get(0).toString().contains("hello"), "deleted text shown");
        System.out.println("AuditLog OK");
    }

    private static JsonObject json(String s) {
        return JsonParser.parseString(s.replace('\'', '"')).getAsJsonObject();
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}
