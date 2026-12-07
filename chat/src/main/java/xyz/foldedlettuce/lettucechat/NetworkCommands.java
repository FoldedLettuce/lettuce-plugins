package xyz.foldedlettuce.lettucechat;

import com.google.common.io.ByteArrayDataInput;
import com.google.common.io.ByteArrayDataOutput;
import com.google.common.io.ByteStreams;
import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.event.player.PlayerChatEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;

/**
 * The proxy half of cross-server commands: /sudo, the name lists the servers use for tab completion, and passing
 * admin commands and teleports on to the server the other player is on. LettuceCore is the other half.
 */
final class NetworkCommands {
    private static final MinecraftChannelIdentifier CHANNEL = MinecraftChannelIdentifier.create("lettuce", "net");

    private final ProxyServer proxy;
    private final BiConsumer<CommandSource, String> tell;
    private final PrivateMessages gate;
    private Object plugin;

    NetworkCommands(ProxyServer proxy, BiConsumer<CommandSource, String> tell, PrivateMessages gate) {
        this.proxy = proxy;
        this.tell = tell;
        this.gate = gate;
    }

    void register(Object plugin) {
        this.plugin = plugin;
        proxy.getChannelRegistrar().register(CHANNEL);
        proxy.getEventManager().register(plugin, this);
        var cm = proxy.getCommandManager();
        cm.register(cm.metaBuilder("sudo").plugin(plugin).build(), gate.command("essentials.sudo", this::sudo, true));
        proxy.getScheduler().buildTask(plugin, this::sendNames).repeat(1, TimeUnit.SECONDS).schedule();
    }

    private static boolean send(Player through, String... fields) {
        ByteArrayDataOutput out = ByteStreams.newDataOutput();
        out.writeShort(fields.length);
        for (String field : fields) out.writeUTF(field);
        return through.getCurrentServer().map(c -> c.sendPluginMessage(CHANNEL, out.toByteArray())).orElse(false);
    }

    /** Everyone each player is allowed to see, so vanished players and private servers stay hidden. */
    private void sendNames() {
        for (Player viewer : proxy.getAllPlayers()) {
            List<String> fields = new java.util.ArrayList<>(List.of("names"));
            for (Player other : proxy.getAllPlayers()) {
                if (gate.canSee(viewer, other)) fields.add(other.getUsername());
            }
            send(viewer, fields.toArray(String[]::new));
        }
    }

    private void sudo(CommandSource from, String[] a) {
        if (a.length < 2) {
            tell.accept(from, "&cUsage: /sudo <player> <command, or c:message>");
            return;
        }
        Player target = proxy.getPlayer(a[0]).filter(p -> gate.canSee(from, p)).orElse(null);
        if (target == null) {
            tell.accept(from, "&cThat player isn't online.");
            return;
        }
        if (from instanceof Player && target.hasPermission("essentials.sudo.exempt")) {
            tell.accept(from, "&cYou can't sudo them.");
            return;
        }
        String what = String.join(" ", Arrays.copyOfRange(a, 1, a.length));
        if (what.toLowerCase(Locale.ROOT).startsWith("c:")) {
            String said = what.substring(2).trim();
            if (said.isEmpty() || LettuceChat.isMuted(target.getUniqueId())) {
                tell.accept(from, said.isEmpty() ? "&cType a message after c:" : "&cThey're muted.");
                return;
            }
            send(target, "chat", said);
            // the same event real chat fires, so the other servers and Discord get it too
            proxy.getEventManager().fireAndForget(new PlayerChatEvent(target, said));
        } else {
            String line = what.startsWith("/") ? what.substring(1) : what;
            if (proxy.getCommandManager().hasCommand(line.split(" ")[0])) {
                // false means the proxy command is leaving it to their server
                proxy.getCommandManager().executeAsync(target, line).thenAccept(ran -> {
                    if (!ran) send(target, "cmd", line);
                });
            } else {
                send(target, "cmd", line);
            }
        }
        tell.accept(from, "&aMade " + target.getUsername() + " run: " + what.replace("&", "&\u200b"));
    }

    @Subscribe
    public void onMessage(PluginMessageEvent event) {
        if (!event.getIdentifier().equals(CHANNEL)) return;
        event.setResult(PluginMessageEvent.ForwardResult.handled()); // players can't send these to a server
        if (!(event.getSource() instanceof ServerConnection conn)) return;
        ByteArrayDataInput in = ByteStreams.newDataInput(event.getData());
        String[] f = new String[in.readShort()];
        for (int i = 0; i < f.length; i++) f[i] = in.readUTF();
        switch (f[0]) {
            // run <target> <command> <args...>: the player on this connection asked
            case "run" -> {
                Player from = conn.getPlayer();
                Player target = proxy.getPlayer(f[1]).filter(p -> gate.canSee(from, p)).orElse(null);
                String[] pass = f.clone();
                pass[1] = from.getUsername();
                if (target == null || !send(target, pass)) tell.accept(from, "&cThat player isn't online.");
            }
            // goto <mover> <destination player>
            case "goto" -> proxy.getPlayer(f[1]).ifPresent(mover -> proxy.getPlayer(f[2]).ifPresent(to -> move(mover, to)));
            // say <player> <text>: a reply from the other server
            case "say" -> proxy.getPlayer(f[1]).ifPresent(p -> tell.accept(p, f[2]));
            // cancel: drop this player's teleport requests everywhere
            case "cancel" -> proxy.getAllPlayers().forEach(p -> send(p, "cancel", conn.getPlayer().getUsername()));
            default -> { }
        }
    }

    private void move(Player mover, Player to) {
        var there = to.getCurrentServer().orElse(null);
        if (there == null) return;
        String name = there.getServerInfo().getName();
        if (mover.getCurrentServer().map(c -> c.getServerInfo().getName().equals(name)).orElse(false)) {
            send(mover, "tp", to.getUsername());
            return;
        }
        mover.createConnectionRequest(there.getServer()).connect().thenAccept(result -> {
            if (!result.isSuccessful()) tell.accept(mover, "&cCouldn't get you to their server.");
            // a moment for the join to finish, and for the Lobby's send-to-spawn
            else proxy.getScheduler().buildTask(plugin, () -> send(mover, "tp", to.getUsername()))
                    .delay(1, TimeUnit.SECONDS).schedule();
        });
    }
}
