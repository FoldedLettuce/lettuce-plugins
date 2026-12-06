package xyz.foldedlettuce.lettucechat;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.logging.Logger;

/**
 * /msg, /r, /mail and /socialspy across the whole network (replaces EssentialsX's).
 * Only takes over for players on a server that reports Essentials is gone. Everywhere else the command goes
 * through to the server as before.
 */
final class PrivateMessages {
    static final MinecraftChannelIdentifier CHANNEL = MinecraftChannelIdentifier.create("lettuce", "social");
    private static final int INBOX = 50;
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("MMM d h:mm a", Locale.US)
            .withZone(ZoneId.systemDefault());
    private static final UUID CONSOLE = new UUID(0, 0);

    private final ProxyServer proxy;
    Filtering filter;
    private final Path mailFile, spyFile;
    private final Logger log;
    private final BiConsumer<CommandSource, String> tell;
    private final Set<String> ours = ConcurrentHashMap.newKeySet();
    private final Set<UUID> told = ConcurrentHashMap.newKeySet();
    private final Set<UUID> spies = ConcurrentHashMap.newKeySet();
    private final Map<UUID, UUID> replyTo = new ConcurrentHashMap<>();
    /** lines of recipient, sender, time, message separated by tabs */
    private final List<String> mail = new ArrayList<>();

    PrivateMessages(ProxyServer proxy, Path dir, Logger log, BiConsumer<CommandSource, String> tell) {
        this.proxy = proxy;
        this.mailFile = dir.resolve("mail.txt");
        this.spyFile = dir.resolve("socialspy.txt");
        this.log = log;
        this.tell = tell;
    }

    void register(Object plugin) {
        try {
            if (Files.exists(mailFile)) mail.addAll(Files.readAllLines(mailFile, StandardCharsets.UTF_8));
            if (Files.exists(spyFile)) {
                for (String line : Files.readAllLines(spyFile)) if (!line.isBlank()) spies.add(UUID.fromString(line.trim()));
            }
        } catch (IOException | IllegalArgumentException e) {
            log.warning("LettuceChat couldn't read saved mail: " + e);
        }
        proxy.getChannelRegistrar().register(CHANNEL);
        proxy.getEventManager().register(plugin, this);
        var cm = proxy.getCommandManager();
        cm.register(cm.metaBuilder("msg").aliases("tell", "w", "whisper", "pm").plugin(plugin).build(),
                command("essentials.msg", this::msg, true));
        cm.register(cm.metaBuilder("r").aliases("reply").plugin(plugin).build(), command("essentials.msg", this::reply, false));
        cm.register(cm.metaBuilder("mail").plugin(plugin).build(), command("essentials.mail", this::mail, false));
        cm.register(cm.metaBuilder("socialspy").plugin(plugin).build(), command("essentials.socialspy", this::spy, false));
    }

    private static String server(Player p) {
        return p.getCurrentServer().map(c -> c.getServerInfo().getName().toLowerCase(Locale.ROOT)).orElse("");
    }

    /** hasPermission false makes Velocity hand the command to the server, which is what we want elsewhere. */
    SimpleCommand command(String permission, BiConsumer<CommandSource, String[]> run, boolean names) {
        return new SimpleCommand() {
            @Override
            public boolean hasPermission(Invocation inv) {
                return !(inv.source() instanceof Player p) || ours.contains(server(p)) && p.hasPermission(permission);
            }

            @Override
            public void execute(Invocation inv) {
                run.accept(inv.source(), inv.arguments());
            }

            @Override
            public List<String> suggest(Invocation inv) {
                String[] a = inv.arguments();
                String typed = a.length == 0 ? "" : a[a.length - 1].toLowerCase(Locale.ROOT);
                List<String> options = List.of();
                if (names && a.length <= 1) options = visible(inv.source());
                else if (permission.equals("essentials.mail")) {
                    if (a.length <= 1) options = List.of("read", "send", "clear");
                    else if (a.length == 2 && a[0].equalsIgnoreCase("send")) options = visible(inv.source());
                }
                return options.stream().filter(o -> o.toLowerCase(Locale.ROOT).startsWith(typed)).toList();
            }
        };
    }

    boolean canSee(CommandSource viewer, Player other) {
        return !(viewer instanceof Player p) || NetworkTab.sees(p, server(other))
                && (!LettuceChat.vanished(other.getUniqueId()) || p.hasPermission("essentials.vanish.see"));
    }

    private List<String> visible(CommandSource viewer) {
        return proxy.getAllPlayers().stream().filter(o -> canSee(viewer, o)).map(Player::getUsername).toList();
    }

    private static UUID id(CommandSource s) {
        return s instanceof Player p ? p.getUniqueId() : CONSOLE;
    }

    private static String name(CommandSource s) {
        return s instanceof Player p ? p.getUsername() : "Console";
    }

    private static String clean(String[] words, int from) {
        return String.join(" ", Arrays.copyOfRange(words, from, words.length)).replace("&", "&​").replace('\t', ' ');
    }

    private boolean muted(CommandSource s) {
        if (!(s instanceof Player p) || !LettuceChat.isMuted(p.getUniqueId())) return false;
        tell.accept(s, "&cYou're muted right now.");
        return true;
    }

    private void msg(CommandSource from, String[] a) {
        if (a.length < 2) {
            tell.accept(from, "&cUsage: /msg <player> <message>");
            return;
        }
        Player to = proxy.getPlayer(a[0]).filter(p -> canSee(from, p)).orElse(null);
        if (to == null) tell.accept(from, "&cThat player isn't online.");
        else send(from, to, clean(a, 1));
    }

    private void reply(CommandSource from, String[] a) {
        if (a.length == 0) {
            tell.accept(from, "&cUsage: /r <message>");
            return;
        }
        UUID last = replyTo.get(id(from));
        Player to = last == null ? null : proxy.getPlayer(last).filter(p -> canSee(from, p)).orElse(null);
        if (to == null) tell.accept(from, "&7Nobody to reply to.");
        else send(from, to, clean(a, 0));
    }

    private boolean refused(CommandSource s, String text) {
        if (filter == null || !(s instanceof Player p) || p.hasPermission(xyz.foldedlettuce.common.ChatFilter.BYPASS)) return false;
        var v = filter.filter.check(text);
        if (v.blocked()) tell.accept(s, "&cNot sent: " + v.reason() + ".");
        return v.blocked();
    }

    private void send(CommandSource from, Player to, String text) {
        if (muted(from) || refused(from, text)) return;
        tell.accept(from, "&6[me -> " + to.getUsername() + "] &f" + text);
        tell.accept(to, "&6[" + name(from) + " -> me] &f" + text);
        replyTo.put(to.getUniqueId(), id(from));
        replyTo.put(id(from), to.getUniqueId());
        watch(from, to.getUniqueId(), "&8[spy] &7" + name(from) + " -> " + to.getUsername() + ": " + text);
    }

    private void watch(CommandSource from, UUID to, String line) {
        for (Player p : proxy.getAllPlayers()) {
            if (spies.contains(p.getUniqueId()) && !p.getUniqueId().equals(id(from)) && !p.getUniqueId().equals(to)
                    && p.hasPermission("essentials.socialspy")) tell.accept(p, line);
        }
    }

    private void spy(CommandSource s, String[] a) {
        if (!(s instanceof Player p)) return;
        boolean on = !spies.remove(p.getUniqueId());
        if (on) spies.add(p.getUniqueId());
        try {
            Files.createDirectories(spyFile.getParent());
            Files.write(spyFile, spies.stream().map(UUID::toString).toList());
        } catch (IOException e) {
            log.warning("LettuceChat couldn't save " + spyFile + ": " + e);
        }
        tell.accept(s, on ? "&aSocialspy on: you'll see private messages and mail." : "&7Socialspy off.");
    }

    private synchronized List<String[]> inbox(UUID id) {
        return mail.stream().map(l -> l.split("\t", 4)).filter(l -> l.length == 4 && l[0].equals(id.toString())).toList();
    }

    private void mail(CommandSource s, String[] a) {
        String sub = a.length == 0 ? "read" : a[0].toLowerCase(Locale.ROOT);
        if (sub.equals("read")) {
            List<String[]> mine = inbox(id(s));
            if (mine.isEmpty()) tell.accept(s, "&7You have no mail.");
            for (String[] m : mine) {
                tell.accept(s, "&8" + WHEN.format(Instant.ofEpochMilli(Long.parseLong(m[2]))) + " &6" + m[1] + "&7: &f" + m[3]);
            }
            if (!mine.isEmpty()) tell.accept(s, "&7Clear it with &f/mail clear");
        } else if (sub.equals("clear")) {
            synchronized (this) {
                mail.removeIf(l -> l.startsWith(id(s) + "\t"));
                save();
            }
            tell.accept(s, "&aMail cleared.");
        } else if (sub.equals("send") && a.length >= 3) {
            if (muted(s) || (s instanceof Player p && !p.hasPermission("essentials.mail.send"))) return;
            String to = a[1], text = clean(a, 2);
            if (refused(s, String.join(" ", Arrays.copyOfRange(a, 2, a.length)))) return;
            net.luckperms.api.LuckPermsProvider.get().getUserManager().lookupUniqueId(to).thenAccept(uuid -> {
                if (uuid == null) tell.accept(s, "&cNobody called " + to + " has played here.");
                else if (!deliver(uuid, name(s), text)) tell.accept(s, "&cTheir mailbox is full.");
                else {
                    tell.accept(s, "&aMail sent to " + to + ".");
                    proxy.getPlayer(uuid).ifPresent(p -> tell.accept(p, "&eYou have new mail. &f/mail read"));
                    watch(s, uuid, "&8[spy] &7mail " + name(s) + " -> " + to + ": " + text);
                }
            });
        } else tell.accept(s, "&cUsage: /mail read, /mail send <player> <message>, /mail clear");
    }

    private synchronized boolean deliver(UUID to, String from, String text) {
        if (inbox(to).size() >= INBOX) return false;
        mail.add(to + "\t" + from + "\t" + System.currentTimeMillis() + "\t" + text);
        save();
        return true;
    }

    private void save() {
        try {
            Files.createDirectories(mailFile.getParent());
            Files.write(mailFile, mail, StandardCharsets.UTF_8);
        } catch (IOException e) {
            log.warning("LettuceChat couldn't save " + mailFile + ": " + e);
        }
    }

    @Subscribe
    public void onReport(PluginMessageEvent event) {
        if (!event.getIdentifier().equals(CHANNEL)) return;
        event.setResult(PluginMessageEvent.ForwardResult.handled());
        if (!(event.getSource() instanceof ServerConnection conn)) return; // never trust a client
        String name = conn.getServerInfo().getName().toLowerCase(Locale.ROOT);
        if (event.getData().length < 1 || event.getData()[0] == 0) {
            ours.remove(name);
            return;
        }
        ours.add(name);
        Player p = conn.getPlayer();
        int waiting = inbox(p.getUniqueId()).size();
        if (told.add(p.getUniqueId()) && waiting > 0) tell.accept(p, "&eYou have " + waiting + " mail. &f/mail read");
    }

    @Subscribe
    public void onLeave(DisconnectEvent event) {
        told.remove(event.getPlayer().getUniqueId());
        replyTo.remove(event.getPlayer().getUniqueId());
    }
}
