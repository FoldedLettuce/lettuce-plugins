package xyz.foldedlettuce.lettucecore;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

/** Chat on your own server as "prefix name: message" (replaces EssentialsXChat, and only runs without it). */
final class ChatFormat implements Listener {
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacyAmpersand();

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) {
        event.renderer((source, displayName, message, viewer) -> {
            String prefix = "";
            try {
                var user = net.luckperms.api.LuckPermsProvider.get().getUserManager().getUser(source.getUniqueId());
                String found = user == null ? null : user.getCachedData().getMetaData().getPrefix();
                if (found != null) prefix = found;
            } catch (Throwable ignored) {
                // no LuckPerms, no prefix
            }
            // one string so the prefix color carries onto the name, as it did before
            Component name = LEGACY.deserialize(prefix.replace('§', '&') + LEGACY.serialize(displayName).replace('§', '&'));
            return Component.empty()
                    .append(name)
                    .append(Component.text(": ", NamedTextColor.GRAY))
                    .append(Component.empty().color(NamedTextColor.WHITE).append(message));
        });
    }
}
