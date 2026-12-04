package xyz.foldedlettuce.lettucegames;

import io.papermc.paper.advancement.AdvancementDisplay;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerAdvancementDoneEvent;

import java.util.Locale;

/** Shows advancements earned in a game to that game's chat only. */
public class AdvancementChat implements Listener {
    private final LettuceGames plugin;

    public AdvancementChat(LettuceGames plugin) {
        this.plugin = plugin;
    }

    // HIGHEST so the other advancement handlers have already had their say
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onAdvancement(PlayerAdvancementDoneEvent e) {
        Player p = e.getPlayer();
        Match m = plugin.matchFor(p.getWorld());
        if (m == null) return;
        Component vanilla = e.message();
        e.message(null); // otherwise it goes to the whole server, other games included
        AdvancementDisplay display = e.getAdvancement().getDisplay();
        if (display == null || !display.doesAnnounceToChat() || !m.alive.contains(p.getUniqueId())) return;
        // Assassins Mode keeps hunter advancements hidden
        if (m.mode.isHunt() && m.s.on(Setting.ASSASSINS) && m.isHunter(p.getUniqueId())) return;
        Component message = vanilla != null ? vanilla : Component.translatable(
                "chat.type.advancement." + display.frame().name().toLowerCase(Locale.ROOT),
                p.displayName(), e.getAdvancement().displayName());
        for (Player viewer : m.viewers()) viewer.sendMessage(message);
    }
}
