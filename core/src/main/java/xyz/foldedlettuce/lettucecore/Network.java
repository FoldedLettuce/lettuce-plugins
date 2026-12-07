package xyz.foldedlettuce.lettucecore;

import com.google.common.io.ByteArrayDataInput;
import com.google.common.io.ByteArrayDataOutput;
import com.google.common.io.ByteStreams;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.messaging.PluginMessageListener;

/** Talks to LettuceChat on the proxy so commands can reach players on other servers. */
final class Network implements PluginMessageListener, Listener {
    private static final String CHANNEL = "lettuce:net";

    private final LettuceCore plugin;
    /** each player's list of everyone on the network they're allowed to see */
    private final Map<UUID, List<String>> visible = new ConcurrentHashMap<>();
    Admin admin;
    Teleports teleports;

    Network(LettuceCore plugin) {
        this.plugin = plugin;
    }

    void start() {
        plugin.getServer().getMessenger().registerOutgoingPluginChannel(plugin, CHANNEL);
        plugin.getServer().getMessenger().registerIncomingPluginChannel(plugin, CHANNEL, this);
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    /** Names for tab completion: this server's players plus the rest of the network. */
    List<String> names(CommandSender viewer) {
        Set<String> all = new LinkedHashSet<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!(viewer instanceof Player me) || me.canSee(p)) all.add(p.getName());
        }
        if (viewer instanceof Player me) all.addAll(visible.getOrDefault(me.getUniqueId(), List.of()));
        return new ArrayList<>(all);
    }

    /** The full name if they're on another server, otherwise null. Someone here with that start of a name wins
     *  unless the other server has the exact name. */
    String elsewhere(CommandSender viewer, String name) {
        if (!(viewer instanceof Player me) || Bukkit.getPlayerExact(name) != null) return null;
        for (String other : visible.getOrDefault(me.getUniqueId(), List.of())) {
            if (other.equalsIgnoreCase(name) && Bukkit.getPlayerExact(other) == null) return other;
        }
        return null;
    }

    void send(Player through, String... fields) {
        ByteArrayDataOutput out = ByteStreams.newDataOutput();
        out.writeShort(fields.length);
        for (String field : fields) out.writeUTF(field);
        through.sendPluginMessage(plugin, CHANNEL, out.toByteArray());
    }

    @Override
    public void onPluginMessageReceived(String channel, Player p, byte[] data) {
        if (!channel.equals(CHANNEL)) return;
        ByteArrayDataInput in = ByteStreams.newDataInput(data);
        String[] f = new String[in.readShort()];
        for (int i = 0; i < f.length; i++) f[i] = in.readUTF();
        switch (f[0]) {
            case "names" -> visible.put(p.getUniqueId(), List.of(Arrays.copyOfRange(f, 1, f.length)));
            case "chat" -> p.chat(f[1]);
            case "cmd" -> p.performCommand(f[1]);
            case "tp" -> {
                Player to = Bukkit.getPlayerExact(f[1]);
                if (to != null) p.teleportAsync(to.getLocation());
            }
            case "cancel" -> teleports.forget(f[1]);
            // run <who asked> <command> <args...>, with p as the player it's aimed at
            case "run" -> {
                CommandSender reply = Bukkit.getServer().createCommandSender(message -> send(p, "say", f[1],
                        LegacyComponentSerializer.legacyAmpersand().serialize(message)));
                String[] args = Arrays.copyOfRange(f, 3, f.length);
                if (!teleports.remote(f[1], p, f[2])) admin.remote(reply, p, f[2], args);
            }
            default -> { }
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        visible.remove(event.getPlayer().getUniqueId());
    }
}
