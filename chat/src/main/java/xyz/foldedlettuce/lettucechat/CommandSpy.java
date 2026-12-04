package xyz.foldedlettuce.lettucechat;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.command.CommandExecuteEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;

/**
 * /cmdspy: shows the commands players run, on any server, in the chat of whoever turned it on.
 * Needs lettucechat.commandspy. Off until switched on, and the choice survives proxy restarts.
 */
final class CommandSpy implements SimpleCommand {
    private static final String PERMISSION = "lettucechat.commandspy";

    interface Text {
        Component of(String legacyText) throws Exception;
    }

    private final ProxyServer proxy;
    private final Path file;
    private final Logger log;
    private final Text text;
    private final Set<UUID> watching = ConcurrentHashMap.newKeySet();

    CommandSpy(ProxyServer proxy, Path file, Logger log, Text text) {
        this.proxy = proxy;
        this.file = file;
        this.log = log;
        this.text = text;
        load();
    }

    @Subscribe
    public void onCommand(CommandExecuteEvent event) {
        try {
            if (!(event.getCommandSource() instanceof Player sender) || watching.isEmpty()) return;
            String server = sender.getCurrentServer().map(c -> c.getServerInfo().getName()).orElse("?");
            // no color codes from what the player typed
            String command = event.getCommand().replace("&", "&\u200B").replace("\u00A7", "");
            Component line = text.of("&8[&dSpy&8] &7" + server + " &f" + sender.getUsername() + "&7: /" + command);
            for (UUID id : watching) {
                if (id.equals(sender.getUniqueId())) continue;
                // checked every time, so removing the permission cuts it off right away
                proxy.getPlayer(id).filter(p -> p.hasPermission(PERMISSION)).ifPresent(p -> p.sendMessage(line));
            }
        } catch (Throwable t) {
            log.warning("LettuceChat command spy failed: " + t);
        }
    }

    @Override
    public boolean hasPermission(Invocation inv) {
        return inv.source().hasPermission(PERMISSION);
    }

    @Override
    public List<String> suggest(Invocation inv) {
        String[] args = inv.arguments();
        if (args.length > 1) return List.of();
        String typed = args.length == 0 ? "" : args[0].toLowerCase();
        return List.of("on", "off", "status", "help").stream().filter(o -> o.startsWith(typed)).toList();
    }

    @Override
    public void execute(Invocation inv) {
        if (!(inv.source() instanceof Player p)) {
            tell(inv.source(), "&cOnly players can use command spy.");
            return;
        }
        UUID id = p.getUniqueId();
        String sub = inv.arguments().length > 0 ? inv.arguments()[0].toLowerCase() : "toggle";
        switch (sub) {
            case "on", "off", "toggle" -> {
                boolean on = sub.equals("on") || sub.equals("toggle") && !watching.contains(id);
                if (on) watching.add(id);
                else watching.remove(id);
                save();
                tell(p, "&7Command spy " + (on ? "&aON" : "&cOFF") + "&7.");
            }
            case "status" -> tell(p, "&7Command spy is " + (watching.contains(id) ? "&aON" : "&cOFF") + "&7.");
            default -> tell(p, "&f/cmdspy &7- toggle seeing other players' commands. Also &f/cmdspy on|off|status");
        }
    }

    private void tell(CommandSource to, String legacyText) {
        try {
            to.sendMessage(text.of(legacyText));
        } catch (Exception e) {
            log.warning("LettuceChat command spy couldn't send a message: " + e);
        }
    }

    private void load() {
        try {
            if (!Files.exists(file)) return;
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8))
                if (!line.isBlank()) watching.add(UUID.fromString(line.trim()));
        } catch (IOException | IllegalArgumentException e) {
            log.warning("LettuceChat couldn't read " + file + ": " + e);
        }
    }

    private synchronized void save() {
        try {
            Files.createDirectories(file.getParent());
            Files.write(file, watching.stream().map(UUID::toString).toList(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            log.warning("LettuceChat couldn't save " + file + ": " + e);
        }
    }
}
