package xyz.foldedlettuce.lettucecore;

import io.papermc.paper.event.player.AsyncChatEvent;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.plugin.java.JavaPlugin;
import xyz.foldedlettuce.common.ChatFilter;

/** Applies the proxy's chat filter on this server: chat, signs, /me and /nick. */
final class FilterListener implements Listener {
    private final ChatFilter filter = new ChatFilter();

    void start(JavaPlugin plugin) {
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        // the proxy drops anything a client sends on this channel, so this only comes from the proxy
        plugin.getServer().getMessenger().registerIncomingPluginChannel(plugin, ChatFilter.CHANNEL,
                (channel, player, data) -> filter.load(new String(data, StandardCharsets.UTF_8)));
    }

    private static void refuse(Player p, String reason) {
        p.sendMessage(Component.text("Not sent: " + reason + ".", NamedTextColor.RED));
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) {
        Player p = event.getPlayer();
        if (p.hasPermission(ChatFilter.BYPASS)) return;
        String said = PlainTextComponentSerializer.plainText().serialize(event.message());
        var v = filter.chat(p.getUniqueId(), said, System.currentTimeMillis());
        if (v.blocked()) {
            event.setCancelled(true);
            refuse(p, v.reason());
        } else if (!v.text().equals(said)) {
            event.message(Component.text(v.text()));
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onSign(SignChangeEvent event) {
        if (event.getPlayer().hasPermission(ChatFilter.BYPASS)) return;
        String all = String.join(" ", event.lines().stream().map(PlainTextComponentSerializer.plainText()::serialize).toList());
        var v = filter.check(all);
        if (v.blocked()) {
            event.setCancelled(true);
            refuse(event.getPlayer(), v.reason());
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        String[] parts = event.getMessage().substring(1).split(" ", 2);
        if (parts.length < 2 || event.getPlayer().hasPermission(ChatFilter.BYPASS)) return;
        if (!List.of("me", "nick", "nickname").contains(parts[0].toLowerCase(Locale.ROOT).replaceFirst("^.*:", ""))) return;
        var v = filter.check(parts[1]);
        if (v.blocked()) {
            event.setCancelled(true);
            refuse(event.getPlayer(), v.reason());
        }
    }
}
