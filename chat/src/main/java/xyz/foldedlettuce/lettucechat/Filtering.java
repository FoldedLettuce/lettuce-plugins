package xyz.foldedlettuce.lettucechat;

import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.logging.Logger;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.node.types.MetaNode;
import xyz.foldedlettuce.common.ChatFilter;

/** The proxy side of the chat filter: owns filter.txt, hands it to the backends, and auto-mutes repeat offenders. */
final class Filtering implements SimpleCommand {
    private static final int STRIKES = 3;
    private static final long WINDOW_MS = Duration.ofMinutes(10).toMillis();
    private static final MinecraftChannelIdentifier CHANNEL = MinecraftChannelIdentifier.from(ChatFilter.CHANNEL);

    final ChatFilter filter = new ChatFilter();
    private final ProxyServer proxy;
    private final Path file;
    private final Logger log;
    private final BiConsumer<com.velocitypowered.api.command.CommandSource, String> tell;
    private final Map<UUID, List<Long>> strikes = new ConcurrentHashMap<>();

    Filtering(ProxyServer proxy, Path file, Logger log,
              BiConsumer<com.velocitypowered.api.command.CommandSource, String> tell) {
        this.proxy = proxy;
        this.file = file;
        this.log = log;
        this.tell = tell;
    }

    void register(Object plugin) {
        load();
        proxy.getChannelRegistrar().register(CHANNEL);
        proxy.getEventManager().register(plugin, this);
        var cm = proxy.getCommandManager();
        cm.register(cm.metaBuilder("chatfilter").plugin(plugin).build(), this);
    }

    private void load() {
        try {
            if (!Files.exists(file)) {
                Files.createDirectories(file.getParent());
                Files.writeString(file, ChatFilter.DEFAULT);
            }
            filter.load(Files.readString(file));
        } catch (IOException e) {
            log.warning("LettuceChat couldn't read " + file + ", using the default filter: " + e);
        }
    }

    /** True when the message may be passed on. Counts bad words towards an automatic mute. */
    String allow(Player p, String message) {
        if (p.hasPermission(ChatFilter.BYPASS)) return message;
        var v = filter.chat(p.getUniqueId(), message, System.currentTimeMillis());
        if (!v.blocked()) return v.text();
        if (v.badWord()) strike(p);
        return null;
    }

    private void strike(Player p) {
        long now = System.currentTimeMillis();
        List<Long> list = strikes.computeIfAbsent(p.getUniqueId(), x -> new ArrayList<>());
        synchronized (list) {
            list.removeIf(t -> now - t > WINDOW_MS);
            list.add(now);
            if (list.size() < STRIKES) return;
            list.clear();
        }
        var luckperms = LuckPermsProvider.get();
        luckperms.getUserManager().modifyUser(p.getUniqueId(), user -> user.data().add(
                        MetaNode.builder(LettuceChat.MUTE_KEY, "true").expiry(Duration.ofMinutes(10)).build()))
                .thenRun(() -> luckperms.getMessagingService().ifPresent(m -> m.pushUpdate()));
        tell.accept(p, "&cYou've been muted for 10 minutes.");
        log.info("Chat filter muted " + p.getUsername() + " for 10 minutes");
    }

    private void send(com.velocitypowered.api.proxy.server.RegisteredServer server) {
        server.sendPluginMessage(CHANNEL, filter.source().getBytes(StandardCharsets.UTF_8));
    }

    @Subscribe
    public void onArrive(ServerPostConnectEvent event) {
        event.getPlayer().getCurrentServer().ifPresent(c -> send(c.getServer()));
    }

    /** Stops a modified client from pushing its own rules to a backend. */
    @Subscribe
    public void onMessage(PluginMessageEvent event) {
        if (event.getIdentifier().equals(CHANNEL)) event.setResult(PluginMessageEvent.ForwardResult.handled());
    }

    @Override
    public boolean hasPermission(Invocation inv) {
        return inv.source().hasPermission("lettucechat.admin");
    }

    @Override
    public List<String> suggest(Invocation inv) {
        String[] a = inv.arguments();
        String typed = a.length == 0 ? "" : a[a.length - 1].toLowerCase(Locale.ROOT);
        List<String> options = a.length <= 1 ? List.of("reload", "add", "remove", "list", "test")
                : a.length == 2 && a[0].equalsIgnoreCase("remove") ? words() : List.of();
        return options.stream().filter(o -> o.startsWith(typed)).toList();
    }

    private List<String> words() {
        return filter.source().lines().map(l -> l.trim().toLowerCase(Locale.ROOT))
                .filter(l -> !l.isEmpty() && !l.startsWith("#") && !l.contains("=")).toList();
    }

    @Override
    public void execute(Invocation inv) {
        String[] a = inv.arguments();
        var src = inv.source();
        String sub = a.length == 0 ? "" : a[0].toLowerCase(Locale.ROOT);
        String rest = a.length < 2 ? "" : String.join(" ", Arrays.copyOfRange(a, 1, a.length));
        try {
            if (sub.equals("reload")) {
                load();
                proxy.getAllServers().forEach(this::send);
                tell.accept(src, "&aChat filter reloaded.");
            } else if (sub.equals("list")) {
                tell.accept(src, "&7Blocked words: &f" + String.join(", ", words()));
            } else if (sub.equals("test") && !rest.isEmpty()) {
                var v = filter.check(rest);
                tell.accept(src, v.blocked() ? "&cBlocked: " + v.reason() : "&aAllowed as: &f" + v.text());
            } else if ((sub.equals("add") || sub.equals("remove")) && a.length == 2 && !a[1].contains("=")) {
                String word = a[1].toLowerCase(Locale.ROOT);
                List<String> lines = new ArrayList<>(Files.readAllLines(file));
                lines.removeIf(l -> l.trim().equalsIgnoreCase(word));
                if (sub.equals("add")) lines.add(word);
                Files.write(file, lines);
                load();
                proxy.getAllServers().forEach(this::send);
                tell.accept(src, sub.equals("add") ? "&aBlocked " + word : "&aUnblocked " + word);
            } else {
                tell.accept(src, "&f/chatfilter reload|list|add <word>|remove <word>|test <message>");
            }
        } catch (IOException e) {
            tell.accept(src, "&cCouldn't update the filter: " + e.getMessage());
        }
    }
}
