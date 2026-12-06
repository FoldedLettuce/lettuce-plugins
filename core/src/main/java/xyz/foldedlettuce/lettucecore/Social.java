package xyz.foldedlettuce.lettucecore;

import io.papermc.paper.event.player.AsyncChatEvent;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerInputEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * AFK (with auto AFK), /rules and /info, plus the backend half of the proxy's /msg and /mail.
 * Replaces those parts of EssentialsX and only switches on when Essentials isn't installed.
 */
final class Social implements Listener {
    private static final String CHANNEL = "lettuce:social";
    private static final long AUTO_AFK_MS = 300_000;
    private static final String RULES = """
            1. Be respectful. No harassment, slurs or hate.
            2. Keep work drama out.
            3. No griefing or stealing.
            4. No cheats, hacked clients or exploits.
            5. Builds, skins, names or talk may be removed if deemed inappropriate.
            6. Problems go in a ticket. Admins have the final say.

            Failure to follow these will result in mutes, bans, or further escalation as necessary. All actions are logged, saved, and able to be traced back to the individual. Anything you do in the server can and will be taken seriously if needed.
            """;

    private final LettuceCore plugin;
    private final Map<String, Cmd> commands = new LinkedHashMap<>();
    private final Map<UUID, Long> active = new ConcurrentHashMap<>();
    private final Set<UUID> afk = ConcurrentHashMap.newKeySet();
    private boolean on;

    Social(LettuceCore plugin) {
        this.plugin = plugin;
    }

    private static final class Cmd extends Command {
        private final String permission;
        private final BiConsumer<CommandSender, String[]> run;
        private final Supplier<List<String>> options;

        Cmd(String name, String usage, String description, String permission, BiConsumer<CommandSender, String[]> run,
            Supplier<List<String>> options) {
            super(name, description, usage, List.of());
            this.permission = permission;
            this.run = run;
            this.options = options;
        }

        @Override
        public boolean execute(CommandSender s, String label, String[] args) {
            if (!s.hasPermission(permission)) say(s, "&cYou don't have permission for that.");
            else run.accept(s, args);
            return true;
        }

        @Override
        public List<String> tabComplete(CommandSender s, String alias, String[] args) {
            if (!s.hasPermission(permission) || args.length != 1) return List.of();
            return options.get().stream().filter(o -> o.startsWith(args[0].toLowerCase(Locale.ROOT))).toList();
        }
    }

    void start() {
        on = plugin.getServer().getPluginManager().getPlugin("Essentials") == null;
        plugin.getServer().getMessenger().registerOutgoingPluginChannel(plugin, CHANNEL);
        plugin.getServer().getPluginManager().registerEvents(new Listener() {
            // tells the proxy whether /msg and /mail are ours to handle for players on this server
            @EventHandler
            public void onJoin(PlayerJoinEvent event) {
                Player p = event.getPlayer();
                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    if (p.isOnline()) p.sendPluginMessage(plugin, CHANNEL, new byte[]{(byte) (on ? 1 : 0)});
                }, 20L);
            }
        }, plugin);
        if (!on) return;

        add("afk", "/afk", "mark yourself away", "essentials.afk", (s, a) -> {
            if (s instanceof Player p) setAfk(p, !afk.contains(p.getUniqueId()));
        }, List::of);
        add("rules", "/rules", "the server rules", "essentials.rules", (s, a) -> {
            say(s, "&a&lLettuce MC rules");
            read("rules.txt").forEach(line -> say(s, "&f" + line));
        }, List::of);
        add("info", "/info [chapter]", "help for this server", "essentials.info", this::info,
                () -> new ArrayList<>(chapters().keySet()).stream().filter(c -> !c.isEmpty()).toList());
        // the proxy answers these. They're here so the client doesn't treat them as vanilla's signed /msg
        for (String name : new String[]{"msg", "tell", "w", "whisper", "pm", "r", "reply", "mail", "socialspy"}) {
            commands.put(name, new Cmd(name, "/" + name, "private messages", "essentials.msg",
                    (s, a) -> say(s, "&7Private messages aren't ready yet, try again in a second."), List::of));
        }
        var map = plugin.getServer().getCommandMap();
        commands.forEach((name, cmd) -> {
            map.register("lettucecore", cmd);
            map.getKnownCommands().put(name, cmd);
        });

        setUpFiles();
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        if (!isGames()) { // Games sits AFK players out itself
            Bukkit.getScheduler().runTaskTimer(plugin, () -> {
                long now = System.currentTimeMillis();
                for (Player p : Bukkit.getOnlinePlayers()) {
                    if (!afk.contains(p.getUniqueId()) && p.hasPermission("essentials.afk.auto")
                            && now - active.getOrDefault(p.getUniqueId(), now) > AUTO_AFK_MS) setAfk(p, true);
                }
            }, 100L, 100L);
        }
    }

    private static boolean isGames() {
        try {
            return net.luckperms.api.LuckPermsProvider.get().getServerName().equalsIgnoreCase("games");
        } catch (Throwable t) {
            return false;
        }
    }

    private void add(String name, String usage, String description, String permission,
                     BiConsumer<CommandSender, String[]> run, Supplier<List<String>> options) {
        commands.put(name, new Cmd(name, usage, description, permission, run, options));
    }

    /** Lines for /help. The proxy's commands are listed here because they only work where this is on. */
    List<String> help(Player p) {
        List<String> out = new ArrayList<>();
        if (!on) return out;
        for (String name : List.of("afk", "rules", "info")) {
            Cmd c = commands.get(name);
            if (p.hasPermission(c.permission)) out.add("§f" + c.getUsage() + " §7- " + c.getDescription());
        }
        if (p.hasPermission("essentials.msg")) {
            out.add("§f/msg <player> <message>§7, §f/r §7- private messages, any server");
        }
        if (p.hasPermission("essentials.mail")) out.add("§f/mail read|send|clear §7- leave messages for people");
        if (p.hasPermission("essentials.socialspy")) out.add("§f/socialspy §7- see private messages");
        return out;
    }

    // ---------- AFK ----------

    private void setAfk(Player p, boolean away) {
        if (away ? !afk.add(p.getUniqueId()) : !afk.remove(p.getUniqueId())) return;
        if (!away) active.put(p.getUniqueId(), System.currentTimeMillis());
        p.setSleepingIgnored(away); // AFK players don't hold up the night
        String line = "§7* " + p.getName() + (away ? " is now AFK." : " is back.");
        for (Player other : Bukkit.getOnlinePlayers()) if (other.canSee(p)) other.sendMessage(line);
    }

    private void touch(Player p) {
        active.put(p.getUniqueId(), System.currentTimeMillis());
        if (afk.contains(p.getUniqueId())) setAfk(p, false);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        active.put(event.getPlayer().getUniqueId(), System.currentTimeMillis());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        active.remove(event.getPlayer().getUniqueId());
        if (afk.remove(event.getPlayer().getUniqueId())) event.getPlayer().setSleepingIgnored(false);
    }

    // looking around and pressing keys count, being pushed by water doesn't
    @EventHandler
    public void onMove(PlayerMoveEvent event) {
        if (event.getFrom().getYaw() != event.getTo().getYaw() || event.getFrom().getPitch() != event.getTo().getPitch()) {
            touch(event.getPlayer());
        }
    }

    @EventHandler
    public void onInput(PlayerInputEvent event) {
        touch(event.getPlayer());
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent event) {
        touch(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onChat(AsyncChatEvent event) {
        Bukkit.getScheduler().runTask(plugin, () -> touch(event.getPlayer()));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        if (!event.getMessage().toLowerCase(Locale.ROOT).startsWith("/afk")) touch(event.getPlayer());
    }

    // ---------- rules and info ----------

    private void setUpFiles() {
        try {
            plugin.getDataFolder().mkdirs();
            File rules = new File(plugin.getDataFolder(), "rules.txt");
            if (!rules.exists()) Files.writeString(rules.toPath(), RULES);
            File info = new File(plugin.getDataFolder(), "info.txt");
            File old = new File(plugin.getDataFolder().getAbsoluteFile().getParentFile(), "Essentials/info.txt");
            if (!info.exists() && old.exists()) {
                Files.copy(old.toPath(), info.toPath());
                plugin.getLogger().info("Copied the /info text from Essentials");
            }
        } catch (IOException e) {
            plugin.getLogger().warning("Couldn't set up rules.txt or info.txt: " + e.getMessage());
        }
    }

    private List<String> read(String name) {
        File file = new File(plugin.getDataFolder(), name);
        try {
            return file.exists() ? Files.readAllLines(file.toPath(), StandardCharsets.UTF_8) : List.of();
        } catch (IOException e) {
            return List.of();
        }
    }

    /** EssentialsX's layout: a line starting with # begins a chapter. Lines before the first are the front page. */
    private Map<String, List<String>> chapters() {
        Map<String, List<String>> out = new LinkedHashMap<>();
        String chapter = "";
        for (String line : read("info.txt")) {
            if (line.startsWith("#")) {
                chapter = line.substring(1).trim().split(" ")[0].toLowerCase(Locale.ROOT);
                out.computeIfAbsent(chapter, k -> new ArrayList<>());
            } else out.computeIfAbsent(chapter, k -> new ArrayList<>()).add(line);
        }
        return out;
    }

    private void info(CommandSender s, String[] args) {
        Map<String, List<String>> all = chapters();
        String wanted = args.length > 0 ? args[0].toLowerCase(Locale.ROOT) : "";
        List<String> lines = all.get(wanted);
        List<String> names = all.keySet().stream().filter(c -> !c.isEmpty()).toList();
        if (lines != null) lines.forEach(l -> say(s, l.replace("{PLAYER}", s.getName()).replace("{USERNAME}", s.getName())));
        else if (!wanted.isEmpty()) say(s, "&cNo chapter called " + wanted + ".");
        if (wanted.isEmpty() || lines == null) {
            if (!names.isEmpty()) say(s, "&7Chapters: &f/info " + String.join("&7, &f/info ", names));
            else if (lines == null) say(s, "&7There's no info for this server yet.");
        }
    }

    private static void say(CommandSender to, String text) {
        to.sendMessage(text.replace('&', '§'));
    }
}
