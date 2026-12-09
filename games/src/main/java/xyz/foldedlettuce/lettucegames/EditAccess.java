package xyz.foldedlettuce.lettucegames;

import org.bukkit.entity.Player;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.plugin.Plugin;

import java.util.List;

/**
 * What someone gets while they're inside a map that's open for editing (an admin, or a helper who was invited), and
 * only for as long as they're in it: WorldEdit, switching game modes, and the /lg commands for setting that map up.
 * The map managers hold the attachment and drop it when the player leaves the map, quits or the map is saved.
 */
public final class EditAccess {
    /** Lets /lg through for the map commands only, see LettuceGames.editorMayRun. */
    public static final String EDIT_NODE = "lettucegames.edit";

    public static final List<String> NODES = List.of(
            "worldedit.*",
            EDIT_NODE,
            "essentials.gamemode",
            "essentials.gamemode.survival",
            "essentials.gamemode.creative",
            "essentials.gamemode.adventure",
            "essentials.gamemode.spectator");

    public static final String JOINED = "§7WorldEdit, /gmc /gms /gma /gmsp and the map commands are on while you're in this map.";

    private EditAccess() {
    }

    public static PermissionAttachment grant(Plugin plugin, Player p) {
        PermissionAttachment a = p.addAttachment(plugin);
        for (String node : NODES) a.setPermission(node, true);
        return a;
    }
}
