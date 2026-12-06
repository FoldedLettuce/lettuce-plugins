package xyz.foldedlettuce.lettucechat;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.event.ResultedEvent;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.LoginEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.function.BiConsumer;
import java.util.logging.Logger;
import java.util.regex.Pattern;
import net.kyori.adventure.text.Component;

/** /kick, /kickall, /banip, /tempbanip, /unbanip and /seen, network wide. Gated the same way as /msg. */
final class Moderation {
    private static final Pattern IP = Pattern.compile("[0-9]{1,3}(\\.[0-9]{1,3}){3}|[0-9a-fA-F:]+:[0-9a-fA-F:]+");

    private final ProxyServer proxy;
    private final Path seenFile, banFile;
    private final Logger log;
    private final BiConsumer<CommandSource, String> tell;
    private final PrivateMessages gate;
    /** lower case name -> "last seen millis;ip" */
    private final Properties seen = new Properties();
    /** ip -> "until millis (0 = forever);reason" */
    private final Properties bans = new Properties();

    Moderation(ProxyServer proxy, Path dir, Logger log, BiConsumer<CommandSource, String> tell, PrivateMessages gate) {
        this.proxy = proxy;
        this.seenFile = dir.resolve("seen.properties");
        this.banFile = dir.resolve("ipbans.properties");
        this.log = log;
        this.tell = tell;
        this.gate = gate;
    }

    void register(Object plugin) {
        load(seen, seenFile);
        load(bans, banFile);
        proxy.getEventManager().register(plugin, this);
        add(plugin, "kick", "essentials.kick", this::kick);
        add(plugin, "kickall", "essentials.kickall", this::kickAll);
        add(plugin, "banip", "essentials.banip", (s, a) -> ban(s, a, false));
        add(plugin, "tempbanip", "essentials.tempbanip", (s, a) -> ban(s, a, true));
        add(plugin, "unbanip", "essentials.unbanip", this::unban);
        add(plugin, "seen", "essentials.seen", this::seen);
    }

    private void add(Object plugin, String name, String permission, BiConsumer<CommandSource, String[]> run) {
        var cm = proxy.getCommandManager();
        cm.register(cm.metaBuilder(name).plugin(plugin).build(),
                gate.command(permission, run, !name.equals("kickall") && !name.equals("unbanip")));
    }

    private void load(Properties into, Path file) {
        if (!Files.exists(file)) return;
        try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            into.load(r);
        } catch (IOException e) {
            log.warning("LettuceChat couldn't read " + file + ": " + e);
        }
    }

    private synchronized void save(Properties from, Path file) {
        try {
            Files.createDirectories(file.getParent());
            try (Writer w = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
                from.store(w, null);
            }
        } catch (IOException e) {
            log.warning("LettuceChat couldn't save " + file + ": " + e);
        }
    }

    private static String rest(String[] a, int from) {
        return a.length > from ? String.join(" ", Arrays.copyOfRange(a, from, a.length)) : "";
    }

    private static String ip(Player p) {
        return p.getRemoteAddress().getAddress().getHostAddress();
    }

    private void kick(CommandSource s, String[] a) {
        Player p = a.length == 0 ? null : proxy.getPlayer(a[0]).orElse(null);
        if (p == null) tell.accept(s, a.length == 0 ? "&cUsage: /kick <player> [reason]" : "&cThat player isn't online.");
        else if (p.hasPermission("essentials.kick.exempt") && s instanceof Player) tell.accept(s, "&cYou can't kick them.");
        else {
            String reason = rest(a, 1);
            p.disconnect(Component.text("Kicked" + (reason.isEmpty() ? "." : ": " + reason)));
            tell.accept(s, "&aKicked " + p.getUsername() + ".");
        }
    }

    private void kickAll(CommandSource s, String[] a) {
        String reason = rest(a, 0);
        int n = 0;
        for (Player p : List.copyOf(proxy.getAllPlayers())) {
            if (p.equals(s) || p.hasPermission("essentials.kickall.exempt")) continue;
            p.disconnect(Component.text("Kicked" + (reason.isEmpty() ? "." : ": " + reason)));
            n++;
        }
        tell.accept(s, "&aKicked " + n + " player(s).");
    }

    /** An IP typed as is, or the current or last known IP of a name. */
    private String address(String who) {
        if (IP.matcher(who).matches()) return who;
        var online = proxy.getPlayer(who);
        if (online.isPresent()) return ip(online.get());
        String saved = seen.getProperty(who.toLowerCase(Locale.ROOT));
        return saved == null ? null : saved.substring(saved.indexOf(';') + 1);
    }

    private static Duration time(String text) {
        if (!text.matches("[0-9]{1,5}[mhdw]")) return null;
        long n = Long.parseLong(text.substring(0, text.length() - 1));
        return switch (text.charAt(text.length() - 1)) {
            case 'm' -> Duration.ofMinutes(n);
            case 'h' -> Duration.ofHours(n);
            case 'd' -> Duration.ofDays(n);
            default -> Duration.ofDays(n * 7);
        };
    }

    private void ban(CommandSource s, String[] a, boolean temp) {
        Duration length = temp && a.length >= 2 ? time(a[1]) : null;
        if (a.length == 0 || temp && length == null) {
            tell.accept(s, temp ? "&cUsage: /tempbanip <player or ip> <time like 1h, 7d> [reason]"
                    : "&cUsage: /banip <player or ip> [reason]");
            return;
        }
        String ip = address(a[0]);
        if (ip == null) {
            tell.accept(s, "&cI don't know an IP for " + a[0] + ".");
            return;
        }
        if (s instanceof Player me && ip(me).equals(ip)) {
            tell.accept(s, "&cThat's your own IP.");
            return;
        }
        String reason = rest(a, temp ? 2 : 1);
        bans.setProperty(ip, (length == null ? 0 : System.currentTimeMillis() + length.toMillis()) + ";" + reason);
        save(bans, banFile);
        for (Player p : List.copyOf(proxy.getAllPlayers())) {
            if (ip(p).equals(ip)) p.disconnect(Component.text("You've been banned." + (reason.isEmpty() ? "" : " Reason: " + reason)));
        }
        tell.accept(s, "&aIP banned" + (temp ? " for " + a[1] : "") + ": " + a[0]);
    }

    private void unban(CommandSource s, String[] a) {
        String ip = a.length == 0 ? null : address(a[0]);
        if (ip == null || bans.remove(ip) == null) {
            tell.accept(s, a.length == 0 ? "&cUsage: /unbanip <player or ip>" : "&cNo IP ban found for " + a[0] + ".");
            return;
        }
        save(bans, banFile);
        tell.accept(s, "&aIP unbanned: " + a[0]);
    }

    private void seen(CommandSource s, String[] a) {
        if (a.length == 0) {
            tell.accept(s, "&cUsage: /seen <player>");
            return;
        }
        Player online = proxy.getPlayer(a[0]).filter(p -> gate.canSee(s, p)).orElse(null);
        String saved = seen.getProperty(a[0].toLowerCase(Locale.ROOT));
        if (online != null) tell.accept(s, "&a" + online.getUsername() + " is online now.");
        else if (saved == null) tell.accept(s, "&7I haven't seen " + a[0] + " since this was added.");
        else {
            Duration ago = Duration.ofMillis(System.currentTimeMillis() - Long.parseLong(saved.substring(0, saved.indexOf(';'))));
            List<String> parts = new ArrayList<>();
            if (ago.toDays() > 0) parts.add(ago.toDays() + "d");
            if (ago.toHoursPart() > 0) parts.add(ago.toHoursPart() + "h");
            parts.add(ago.toMinutesPart() + "m");
            tell.accept(s, "&7" + a[0] + " was last on " + String.join(" ", parts) + " ago.");
        }
    }

    @Subscribe
    public void onLogin(LoginEvent event) {
        String ip = ip(event.getPlayer());
        String ban = bans.getProperty(ip);
        if (ban == null) return;
        long until = Long.parseLong(ban.substring(0, ban.indexOf(';')));
        if (until != 0 && until < System.currentTimeMillis()) {
            bans.remove(ip);
            save(bans, banFile);
            return;
        }
        String reason = ban.substring(ban.indexOf(';') + 1);
        event.setResult(ResultedEvent.ComponentResult.denied(
                Component.text("You're banned." + (reason.isEmpty() ? "" : " Reason: " + reason))));
    }

    @Subscribe
    public void onLeave(DisconnectEvent event) {
        Player p = event.getPlayer();
        if (event.getLoginStatus() != DisconnectEvent.LoginStatus.SUCCESSFUL_LOGIN) return;
        seen.setProperty(p.getUsername().toLowerCase(Locale.ROOT), System.currentTimeMillis() + ";" + ip(p));
        save(seen, seenFile);
    }
}
