package xyz.foldedlettuce.lettucediscord;

import java.util.List;
import java.util.Set;

/** Who may join which server, and which Minecraft accounts belong to which Discord user. All calls may block. */
interface Whitelist {
    List<String> SERVERS = List.of("lobby", "games", "skyblock", "creative", "survival1", "survival2");
    /** hidden from people without access. Only their chat reaches Discord (the private chat channel) */
    Set<String> PRIVATE = Set.of("survival1", "survival2");

    Set<String> servers(String player);

    /** Ranks that can be handed out from Discord, highest first. */
    List<String> ranksAvailable();

    Set<String> ranks(String player);

    /** Replaces the ranks they have out of ranksAvailable. Other groups are left alone. */
    void setRanks(String player, Set<String> ranks);

    /** mute1h, mute1d, unmute, kick, ban1d, ban7d, ban or unban. Returns what happened. */
    String moderate(String player, String action);

    /** Replaces their access. discordId links the account when it isn't null. */
    void set(String player, Set<String> servers, String discordId);

    /** Links a Minecraft account to a Discord user without changing its access. */
    void link(String player, String discordId);

    /** "name: servers" for each account linked to this Discord user */
    List<String> accounts(String discordId);
}
