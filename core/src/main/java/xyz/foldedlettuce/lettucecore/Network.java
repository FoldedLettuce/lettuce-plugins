package xyz.foldedlettuce.lettucecore;

import com.google.common.io.ByteArrayDataInput;
import com.google.common.io.ByteArrayDataOutput;
import com.google.common.io.ByteStreams;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.server.TabCompleteEvent;
import org.bukkit.plugin.messaging.PluginMessageListener;

/** Talks to LettuceChat on the proxy so commands can reach players on other servers. */
final class Network implements PluginMessageListener, Listener {
    private static final String CHANNEL = "lettuce:net";

    private final LettuceCore plugin;
    /** each player's list of everyone on the network they're allowed to see */
    private final Map<UUID, List<String>> visible = new ConcurrentHashMap<>();
    Admin admin;
    Teleports teleports;
    Heads heads;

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
                if (f[2].equals("heads")) heads.remote(reply, p, args);
                else if (!teleports.remote(f[1], p, f[2])) admin.remote(reply, p, f[2], args);
            }
            default -> { }
        }
    }

    /**
     * Any command from any plugin that suggests player names here also suggests the rest of the network. Whether
     * this argument takes a name is found by asking the command again with nothing typed in it.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onTab(TabCompleteEvent event) {
        if (!(event.getSender() instanceof Player me)) return;
        String line = event.getBuffer().startsWith("/") ? event.getBuffer().substring(1) : event.getBuffer();
        String[] parts = line.split(" ", -1);
        if (parts.length < 2) return;
        Command command = Bukkit.getCommandMap().getCommand(parts[0]);
        if (command == null) return;
        String[] args = Arrays.copyOfRange(parts, 1, parts.length);
        String typed = args[args.length - 1].toLowerCase(Locale.ROOT);
        args[args.length - 1] = "";
        List<String> all;
        try {
            all = command.tabComplete(me, parts[0], args);
        } catch (RuntimeException e) {
            return;
        }
        if (all.stream().noneMatch(name -> Bukkit.getPlayerExact(name) != null)) return;
        Set<String> out = new LinkedHashSet<>(event.getCompletions());
        for (String name : names(me)) {
            if (name.toLowerCase(Locale.ROOT).startsWith(typed)) out.add(name);
        }
        event.setCompletions(new ArrayList<>(out));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        visible.remove(event.getPlayer().getUniqueId());
    }
}
