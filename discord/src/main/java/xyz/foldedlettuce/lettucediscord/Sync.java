package xyz.foldedlettuce.lettucediscord;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.logging.Logger;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.node.NodeType;
import net.luckperms.api.node.types.InheritanceNode;
import net.luckperms.api.node.types.MetaNode;

/**
 * Keeps Discord in step with the game for linked accounts. A mute or ban becomes a timeout (stops text
 * and voice) in the public Discord only, and LuckPerms ranks become Discord roles. Works from what LuckPerms says now, so it doesn't matter
 * which command changed it.
 */
final class Sync {
    static final String MUTE = "lettucechat-muted", BAN = "lettuce-banned";
    private final DiscordApi discord;
    /** the public Discord, the only one that gets timeouts */
    private final String guild;
    /** older versions timed people out here too, so those get lifted once. Blank = there isn't one */
    private final String privateGuild;
    /** server id -> (LuckPerms group -> role id), asked each time so /setupserver takes effect at once */
    private final java.util.function.Supplier<Map<String, Map<String, String>>> roles;
    private final Path stateFile;
    private final Logger log;

    Sync(DiscordApi discord, String guild, String privateGuild, java.util.function.Supplier<Map<String, Map<String, String>>> roles,
         Path stateFile, Logger log) {
        this.discord = discord;
        this.guild = guild;
        this.privateGuild = privateGuild;
        this.roles = roles;
        this.stateFile = stateFile;
        this.log = log;
    }

    /** When their mute or ban ends: null for none, Instant.MAX for permanent. */
    static Instant until(UUID id, String key) {
        var user = LuckPermsProvider.get().getUserManager().loadUser(id).join();
        Instant end = null;
        for (MetaNode node : user.getNodes(NodeType.META)) {
            if (!node.getMetaKey().equals(key) || !node.getMetaValue().equalsIgnoreCase("true") || node.hasExpired()) continue;
            Instant e = node.hasExpiry() ? node.getExpiry() : Instant.MAX;
            if (end == null || e.isAfter(end)) end = e;
        }
        return end;
    }

    synchronized void run(Map<UUID, String> links) {
        Properties state = new Properties();
        try {
            if (Files.exists(stateFile)) {
                try (var in = Files.newBufferedReader(stateFile)) { state.load(in); }
            }
        } catch (IOException e) {
            log.warning("LettuceDiscord: could not read " + stateFile);
            return;
        }
        Map<String, Instant> muted = new HashMap<>();
        Map<String, java.util.Set<String>> ranks = new HashMap<>();
        links.forEach((uuid, discordId) -> {
            for (String key : List.of(MUTE, BAN)) {
                Instant end = until(uuid, key);
                if (end != null) muted.merge(discordId, end, (a, b) -> a.isAfter(b) ? a : b);
            }
            var user = LuckPermsProvider.get().getUserManager().loadUser(uuid).join();
            var set = ranks.computeIfAbsent(discordId, x -> new java.util.HashSet<>());
            for (InheritanceNode node : user.getNodes(NodeType.INHERITANCE)) {
                if (!node.hasExpired()) set.add(node.getGroupName());
            }
            // the admin role shouldn't come and go with /duty
            if (user.getNodes().stream().anyMatch(n -> n.getKey().equals("lettucechat.duty") && n.getValue())) set.add("admin");
        });

        if (!privateGuild.isEmpty() && !state.containsKey("private-timeouts-lifted")) {
            var clear = new com.google.gson.JsonObject();
            clear.add("communication_disabled_until", com.google.gson.JsonNull.INSTANCE);
            for (String key : state.stringPropertyNames()) {
                if (!key.startsWith("timeout.")) continue;
                attempt(() -> discord.call("PATCH", "/guilds/" + privateGuild + "/members/" + key.substring(8), clear));
            }
            state.setProperty("private-timeouts-lifted", "true");
        }

        Instant limit = Instant.now().plus(Duration.ofDays(27));
        for (String discordId : new java.util.HashSet<>(links.values())) {
            Instant end = muted.get(discordId);
            String key = "timeout." + discordId, was = state.getProperty(key);
            if (end == null && was == null) continue;
            String want = end == null ? null : end.isBefore(limit) ? end.toString() : "long";
            // a long one gets renewed daily, since Discord caps timeouts at 28 days
            String stamp = want == null ? null : want.equals("long") ? "long " + Instant.now().toString().substring(0, 10) : want;
            if (stamp != null && stamp.equals(was)) continue;
            var body = new com.google.gson.JsonObject();
            body.add("communication_disabled_until", want == null ? com.google.gson.JsonNull.INSTANCE
                    : new com.google.gson.JsonPrimitive(want.equals("long") ? limit.toString() : want));
            attempt(() -> discord.call("PATCH", "/guilds/" + guild + "/members/" + discordId, body));
            if (stamp == null) state.remove(key);
            else state.setProperty(key, stamp);
        }

        roles.get().forEach((roleGuild, rankRoles) -> ranks.forEach((discordId, groups) -> rankRoles.forEach((group, role) -> {
            String key = "role." + discordId + "." + role;
            boolean should = groups.contains(group), has = state.containsKey(key);
            if (should == has) return;
            // only ever removes roles it gave out itself
            if (attempt(() -> discord.call(should ? "PUT" : "DELETE",
                    "/guilds/" + roleGuild + "/members/" + discordId + "/roles/" + role, (com.google.gson.JsonObject) null))) {
                if (should) state.setProperty(key, group);
                else state.remove(key);
            }
        })));

        try (var out = Files.newBufferedWriter(stateFile)) {
            state.store(out, "what has been applied in Discord");
        } catch (IOException e) {
            log.warning("LettuceDiscord: could not save " + stateFile);
        }
    }

    private boolean attempt(Runnable r) {
        try {
            r.run();
            return true;
        } catch (RuntimeException e) {
            // not in that server is normal
            if (!e.getMessage().contains("Unknown Member")) log.warning("LettuceDiscord: sync failed: " + e.getMessage());
            return false;
        }
    }
}
