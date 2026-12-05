package xyz.foldedlettuce.lettucegames;

import org.bukkit.ChatColor;
import org.bukkit.Material;

import java.util.List;

public enum TeamColor {
    RED("Red", "§c", ChatColor.RED, Material.RED_WOOL),
    BLUE("Blue", "§9", ChatColor.BLUE, Material.BLUE_WOOL),
    GREEN("Green", "§a", ChatColor.GREEN, Material.LIME_WOOL),
    YELLOW("Yellow", "§e", ChatColor.YELLOW, Material.YELLOW_WOOL);

    public final String display;
    public final String code;
    public final ChatColor chat;
    public final Material wool;

    TeamColor(String display, String code, ChatColor chat, Material wool) {
        this.display = display;
        this.code = code;
        this.chat = chat;
        this.wool = wool;
    }

    public String tag() {
        return code + "§l" + display.toUpperCase();
    }

    /** Whether this mode names its sides (Cops/Robbers, Runners/Hunters) instead of using colors. */
    public static boolean named(Mode m) {
        return m == Mode.COPSANDROBBERS || m == Mode.HIDEANDSEEK || m.isHunt();
    }

    /** The teams players can pick from in the team menu for this mode. */
    public static List<TeamColor> pickable(Mode m) {
        if (m == Mode.COPSANDROBBERS) return List.of(Match.COPS, Match.ROBBERS);
        if (m == Mode.HIDEANDSEEK) return List.of(HideAndSeek.SEEKERS, HideAndSeek.HIDERS);
        return List.of(values());
    }

    /** What this team is called in the given mode: Cops/Robbers, Runners/Hunters, or its color. */
    public String label(Mode m) {
        if (m == Mode.COPSANDROBBERS) {
            if (this == Match.COPS) return "Cops";
            if (this == Match.ROBBERS) return "Robbers";
        }
        if (m == Mode.HIDEANDSEEK) {
            if (this == HideAndSeek.SEEKERS) return "Seekers";
            if (this == HideAndSeek.HIDERS) return "Hiders";
        }
        if (m.isHunt()) {
            if (this == Role.RUNNER.team) return m.runners();
            if (this == Role.HUNTER.team) return m.hunters();
        }
        return display;
    }

    /** "the Red team" / "the Cops", for sentences like "joined the ..." (no leading "the"). */
    public String phrase(Mode m) {
        return code + "§l" + label(m) + (named(m) ? "" : " §7team");
    }

    public String tag(Mode m) {
        return code + "§l" + label(m).toUpperCase();
    }

    /** The team this player picked, or null if they picked nothing or a team this mode doesn't have. */
    public static TeamColor picked(Party party, java.util.UUID id) {
        TeamColor t = party.teams.get(id);
        return t != null && pickable(party.mode).contains(t) ? t : null;
    }
}
