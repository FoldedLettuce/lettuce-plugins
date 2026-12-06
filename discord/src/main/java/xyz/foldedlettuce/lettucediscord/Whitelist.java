package xyz.foldedlettuce.lettucediscord;

import java.util.List;
import java.util.Set;

/** Who may join which server, and which Minecraft accounts belong to which Discord user. All calls may block. */
interface Whitelist {
    List<String> SERVERS = List.of("lobby", "games", "skyblock", "creative", "survival1", "survival2");
    /** hidden from people without access, and never mentioned in Discord */
    Set<String> PRIVATE = Set.of("survival1", "survival2");

    Set<String> servers(String player);

    /** Replaces their access. discordId links the account when it isn't null. */
    void set(String player, Set<String> servers, String discordId);

    /** Links a Minecraft account to a Discord user without changing its access. */
    void link(String player, String discordId);

    /** "name: servers" for each account linked to this Discord user */
    List<String> accounts(String discordId);
}
