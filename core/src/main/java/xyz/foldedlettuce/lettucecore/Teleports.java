package xyz.foldedlettuce.lettucecore;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Pattern;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;

/**
 * Homes, warps, spawn and every kind of teleport (replaces those parts of EssentialsX). Only switches on when
 * Essentials isn't installed. Permission names are the old essentials.* ones, so LuckPerms needs no changes.
 * Homes, warps and spawn are copied out of plugins/Essentials the first time.
 */
final class Teleports implements Listener {
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_-]{1,32}");
    private static final long REQUEST_MS = 120_000;

    private interface Run {
        void run(CommandSender sender, String[] args);
    }

    private interface Complete {
        List<String> complete(CommandSender sender, String[] args);
    }

    /** from asked; here = true means "come to me" (tpahere), otherwise "let me come to you". */
    private record Request(String from, boolean here, long at) {}

    private final LettuceCore plugin;
    private final Map<String, Cmd> commands = new LinkedHashMap<>();
    private final Map<UUID, Map<String, Request>> requests = new java.util.HashMap<>();
    private final Map<UUID, Location> back = new java.util.HashMap<>();
    private File file;
    private YamlConfiguration data;
    private String server = "";

    private final Network network;

    Teleports(LettuceCore plugin, Network network) {
        this.plugin = plugin;
        this.network = network;
    }

    private final class Cmd extends Command {
        private final String permission;
        private final Run run;
        private final Complete complete;

        Cmd(String name, String usage, String description, String permission, Run run, Complete complete) {
            super(name, description, usage, List.of());
            this.permission = permission;
            this.run = run;
            this.complete = complete;
        }

        boolean allowed(CommandSender s) {
            return s.hasPermission(permission);
        }

        @Override
        public boolean execute(CommandSender s, String label, String[] args) {
            if (!allowed(s)) say(s, "&cYou don't have permission for that.");
            else run.run(s, args);
            return true;
        }

        @Override
        public List<String> tabComplete(CommandSender s, String alias, String[] args) {
            if (!allowed(s) || args.length == 0) return List.of();
            String typed = args[args.length - 1].toLowerCase(Locale.ROOT);
            return complete.complete(s, args).stream().filter(o -> o.toLowerCase(Locale.ROOT).startsWith(typed)).sorted().toList();
        }
    }

    void start() {
        if (plugin.getServer().getPluginManager().getPlugin("Essentials") != null) return;
        try {
            server = net.luckperms.api.LuckPermsProvider.get().getServerName().toLowerCase(Locale.ROOT);
        } catch (Throwable ignored) {
            // only used to leave Games and Skyblock respawns alone
        }
        load();
        register();
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        plugin.getLogger().info("Teleport commands ON");
    }

    /** Lines for /help. */
    List<String> help(Player p) {
        return commands.values().stream().filter(c -> c.allowed(p))
                .map(c -> "§f" + c.getUsage() + " §7- " + c.getDescription()).toList();
    }

    private void add(String name, String usage, String description, String permission, Run run, Complete complete) {
        commands.put(name, new Cmd(name, usage, description, permission, run, complete));
    }

    /** A command that only a player can run. */
    private void mine(String name, String usage, String description, java.util.function.BiConsumer<Player, String[]> run,
                      Complete complete) {
        add(name, usage, description, "essentials." + name, (s, a) -> {
            if (s instanceof Player p) run.accept(p, a);
            else say(s, "&cOnly players can use this.");
        }, complete);
    }

    private void register() {
        Complete none = (s, a) -> List.of();
        Complete player = (s, a) -> a.length == 1 ? network.names(s) : List.of();
        Complete homes = (s, a) -> a.length == 1 && s instanceof Player p ? homeNames(p.getUniqueId()) : List.of();
        Complete warps = (s, a) -> a.length == 1 ? keys("warps").stream().filter(w -> mayWarp(s, w)).toList() : List.of();

        mine("home", "/home [name]", "go to your home", this::home, homes);
        mine("sethome", "/sethome [name]", "set a home here", this::setHome, none);
        mine("delhome", "/delhome <name>", "delete a home", this::delHome, homes);
        mine("renamehome", "/renamehome <old> <new>", "rename a home", this::renameHome, homes);

        mine("tpa", "/tpa <player>", "ask to teleport to someone", (p, a) -> ask(p, a, false), player);
        mine("tpahere", "/tpahere <player>", "ask someone to come to you", (p, a) -> ask(p, a, true), player);
        mine("tpaall", "/tpaall", "ask everyone to come to you", (p, a) -> {
            for (Player other : Bukkit.getOnlinePlayers()) if (!other.equals(p)) request(p, other, true);
            say(p, "&aAsked everyone to come to you.");
        }, none);
        mine("tpaccept", "/tpaccept [player]", "accept a teleport request", (p, a) -> answer(p, a, true), player);
        mine("tpdeny", "/tpdeny [player]", "turn down a teleport request", (p, a) -> answer(p, a, false), player);
        mine("tpacancel", "/tpacancel", "cancel your teleport requests", (p, a) -> {
            forget(p.getName());
            network.send(p, "cancel");
            say(p, "&7Your teleport requests are cancelled.");
        }, none);
        mine("tpauto", "/tpauto", "accept requests automatically", (p, a) ->
                say(p, toggle("tpauto", p) ? "&aTeleport requests are now accepted automatically."
                        : "&7You'll be asked before anyone teleports."), none);
        mine("tptoggle", "/tptoggle", "block teleports to you", (p, a) ->
                say(p, toggle("tpoff", p) ? "&7Teleports to you are now blocked." : "&aTeleports to you are allowed again."), none);

        add("tp", "/tp <player> [other]", "teleport to a player", "essentials.tp", (s, a) -> tp(s, a, false), (s, a) -> network.names(s));
        add("tpo", "/tpo <player> [other]", "teleport even if blocked", "essentials.tpo", (s, a) -> tp(s, a, true), (s, a) -> network.names(s));
        mine("tphere", "/tphere <player>", "bring a player to you", (p, a) -> bring(p, a, false), player);
        mine("tpohere", "/tpohere <player>", "bring a player even if blocked", (p, a) -> bring(p, a, true), player);
        mine("tpall", "/tpall [player]", "teleport everyone to a player", (p, a) -> {
            Player to = a.length > 0 ? find(p, a[0]) : p;
            if (to == null) return;
            for (Player other : Bukkit.getOnlinePlayers()) if (!other.equals(to)) other.teleportAsync(to.getLocation());
            say(p, "&aTeleported everyone to " + to.getName() + ".");
        }, player);
        mine("tppos", "/tppos <x> <y> <z>", "teleport to coordinates", this::tppos, none);
        mine("tpoffline", "/tpoffline <player>", "go where a player logged out", this::tpOffline, (s, a) ->
                a.length == 1 ? keys("logout").stream().map(id -> data.getString("logout." + id + ".name", id)).toList() : List.of());
        mine("tpr", "/tpr", "teleport somewhere random", (p, a) -> random(p, 0), none);

        mine("back", "/back", "go back to where you were", (p, a) -> {
            Location to = back.get(p.getUniqueId());
            if (to == null || to.getWorld() == null) say(p, "&7Nowhere to go back to yet.");
            else go(p, to, "&aWent back.");
        }, none);
        if (!server.equals("games")) { // /top is the leaderboards there
            mine("top", "/top", "go to the highest block above you", (p, a) -> {
                Location l = p.getLocation();
                int y = l.getWorld().getHighestBlockYAt(l);
                go(p, new Location(l.getWorld(), l.getX(), y + 1, l.getZ(), l.getYaw(), l.getPitch()), "&aWent to the top.");
            }, none);
        }
        mine("bottom", "/bottom", "go to the lowest open spot below you", (p, a) -> bottom(p), none);
        mine("jump", "/jump", "jump to the block you're looking at", (p, a) -> {
            Block b = p.getTargetBlockExact(200);
            if (b == null) {
                say(p, "&cLook at a block first.");
                return;
            }
            Location l = b.getLocation().add(0.5, 1, 0.5);
            l.setYaw(p.getLocation().getYaw());
            l.setPitch(p.getLocation().getPitch());
            go(p, l, "&aJumped.");
        }, none);
        mine("world", "/world <name>", "switch worlds", (p, a) -> {
            World w = a.length > 0 ? Bukkit.getWorld(a[0]) : null;
            if (w == null) say(p, "&cWorlds: " + String.join(", ", worlds()));
            else go(p, w.getSpawnLocation().add(0.5, 0, 0.5), "&aWent to " + w.getName() + ".");
        }, (s, a) -> a.length == 1 ? worlds() : List.of());

        add("warp", "/warp [name]", "go to a warp, or list them", "essentials.warp.list", this::warp, warps);
        mine("setwarp", "/setwarp <name>", "make a warp here", (p, a) -> {
            if (a.length == 0 || !NAME.matcher(a[0]).matches()) {
                say(p, "&cUsage: /setwarp <name> (letters, numbers, _ and -)");
                return;
            }
            put("warps." + a[0].toLowerCase(Locale.ROOT), p.getLocation());
            say(p, "&aWarp " + a[0] + " set.");
        }, none);
        add("delwarp", "/delwarp <name>", "delete a warp", "essentials.delwarp", (s, a) -> {
            if (a.length == 0 || !data.contains("warps." + a[0].toLowerCase(Locale.ROOT))) say(s, "&cNo warp by that name.");
            else {
                data.set("warps." + a[0].toLowerCase(Locale.ROOT), null);
                save();
                say(s, "&aWarp deleted.");
            }
        }, (s, a) -> a.length == 1 ? keys("warps") : List.of());
        add("warpinfo", "/warpinfo <name>", "where a warp is", "essentials.warpinfo", (s, a) -> {
            ConfigurationSection w = a.length > 0 ? data.getConfigurationSection("warps." + a[0].toLowerCase(Locale.ROOT)) : null;
            if (w == null) say(s, "&cNo warp by that name.");
            else say(s, "&f" + a[0] + "&7: " + w.getString("world") + " " + Math.round(w.getDouble("x")) + " "
                    + Math.round(w.getDouble("y")) + " " + Math.round(w.getDouble("z")));
        }, (s, a) -> a.length == 1 ? keys("warps") : List.of());

        mine("spawn", "/spawn", "go to spawn", (p, a) -> go(p, spawn(p), "&aWent to spawn."), none);
        mine("setspawn", "/setspawn", "set spawn here", (p, a) -> {
            put("spawn", p.getLocation());
            p.getWorld().setSpawnLocation(p.getLocation());
            say(p, "&aSpawn set.");
        }, none);

        var map = plugin.getServer().getCommandMap();
        commands.forEach((name, cmd) -> {
            map.register("lettucecore", cmd);
            map.getKnownCommands().put(name, cmd); // take the plain name over vanilla's (/tp)
        });
    }

    // ---------- homes ----------

    private List<String> homeNames(UUID id) {
        return keys("homes." + id);
    }

    private int homeLimit(Player p) {
        if (p.hasPermission("essentials.sethome.multiple.unlimited")) return Integer.MAX_VALUE;
        return p.hasPermission("essentials.sethome.multiple") ? 3 : 1;
    }

    private void home(Player p, String[] a) {
        List<String> names = homeNames(p.getUniqueId());
        String name = a.length > 0 ? a[0].toLowerCase(Locale.ROOT)
                : names.contains("home") ? "home" : names.size() == 1 ? names.get(0) : null;
        if (name == null || !names.contains(name)) {
            say(p, names.isEmpty() ? "&7You have no home yet. Use &f/sethome&7." : "&7Your homes: &f" + String.join(", ", names));
            return;
        }
        Location to = get("homes." + p.getUniqueId() + "." + name);
        if (to == null) say(p, "&cThat home's world isn't loaded.");
        else go(p, to, "&aWelcome home.");
    }

    private void setHome(Player p, String[] a) {
        String name = a.length > 0 ? a[0].toLowerCase(Locale.ROOT) : "home";
        if (!NAME.matcher(name).matches()) {
            say(p, "&cHome names are letters, numbers, _ and -.");
            return;
        }
        List<String> names = homeNames(p.getUniqueId());
        int limit = homeLimit(p);
        if (!names.contains(name) && names.size() >= limit) {
            if (limit > 1) {
                say(p, "&cYou're at your limit of " + limit + " homes.");
                return;
            }
            data.set("homes." + p.getUniqueId(), null); // only one allowed, so this one replaces it
        }
        put("homes." + p.getUniqueId() + "." + name, p.getLocation());
        say(p, "&aHome " + name + " set.");
    }

    private void delHome(Player p, String[] a) {
        String path = a.length > 0 ? "homes." + p.getUniqueId() + "." + a[0].toLowerCase(Locale.ROOT) : null;
        if (path == null || !data.contains(path)) {
            say(p, "&cUsage: /delhome <name>");
            return;
        }
        data.set(path, null);
        save();
        say(p, "&aHome deleted.");
    }

    private void renameHome(Player p, String[] a) {
        String root = "homes." + p.getUniqueId() + ".";
        ConfigurationSection old = a.length == 2 ? data.getConfigurationSection(root + a[0].toLowerCase(Locale.ROOT)) : null;
        if (old == null || !NAME.matcher(a[1]).matches() || data.contains(root + a[1].toLowerCase(Locale.ROOT))) {
            say(p, "&cUsage: /renamehome <old> <new>");
            return;
        }
        data.createSection(root + a[1].toLowerCase(Locale.ROOT), old.getValues(false));
        data.set(root + a[0].toLowerCase(Locale.ROOT), null);
        save();
        say(p, "&aHome renamed.");
    }

    // ---------- requests and teleports ----------

    private boolean has(String list, Player p) {
        return data.getStringList(list).contains(p.getUniqueId().toString());
    }

    private boolean toggle(String list, Player p) {
        List<String> ids = new ArrayList<>(data.getStringList(list));
        boolean on = !ids.remove(p.getUniqueId().toString());
        if (on) ids.add(p.getUniqueId().toString());
        data.set(list, ids);
        save();
        return on;
    }

    private void ask(Player p, String[] a, boolean here) {
        String away = a.length > 0 ? network.elsewhere(p, a[0]) : null;
        if (away != null) {
            network.send(p, "run", away, here ? "tpahere" : "tpa");
            return;
        }
        Player to = a.length > 0 ? find(p, a[0]) : null;
        if (to == null) {
            if (a.length == 0) say(p, "&cUsage: " + (here ? "/tpahere" : "/tpa") + " <player>");
        } else if (to.equals(p)) say(p, "&7You're already there.");
        else if (request(p, to, here)) say(p, "&aRequest sent to " + to.getName() + ".");
        else say(p, "&c" + to.getName() + " has teleports blocked.");
    }

    private boolean request(Player from, Player to, boolean here) {
        if (has("tpoff", to)) return false;
        incoming(from.getName(), to, here);
        return true;
    }

    private void incoming(String from, Player to, boolean here) {
        requests.computeIfAbsent(to.getUniqueId(), k -> new LinkedHashMap<>())
                .put(from, new Request(from, here, System.currentTimeMillis()));
        if (has("tpauto", to)) {
            answer(to, new String[]{from}, true);
        } else {
            say(to, "&f" + from + (here ? " &ewants you to teleport to them." : " &ewants to teleport to you."));
            say(to, "&a/tpaccept &7or &c/tpdeny &7(2 minutes)");
        }
    }

    void forget(String from) {
        requests.values().forEach(m -> m.remove(from));
    }

    /** A teleport command from someone on another server, aimed at target here. False if it isn't one. */
    boolean remote(String from, Player target, String name) {
        boolean request = name.equals("tpa") || name.equals("tpahere");
        if (!request && !List.of("tp", "tpo", "tphere", "tpohere").contains(name)) return false;
        if (!name.startsWith("tpo") && has("tpoff", target)) {
            network.send(target, "say", from, "&c" + target.getName() + " has teleports blocked.");
        } else if (request) {
            network.send(target, "say", from, "&aRequest sent to " + target.getName() + ".");
            incoming(from, target, name.equals("tpahere"));
        } else if (name.endsWith("here")) {
            network.send(target, "goto", target.getName(), from);
        } else {
            network.send(target, "goto", from, target.getName());
        }
        return true;
    }

    private void answer(Player p, String[] a, boolean yes) {
        Map<String, Request> mine = requests.getOrDefault(p.getUniqueId(), Map.of());
        Request found = null;
        for (Request r : mine.values()) {
            if (System.currentTimeMillis() - r.at() > REQUEST_MS) continue;
            if (Bukkit.getPlayerExact(r.from()) == null && network.elsewhere(p, r.from()) == null) continue;
            if (a.length == 0 || r.from().equalsIgnoreCase(a[0])) found = r; // newest wins
        }
        if (found == null) {
            say(p, "&7No teleport request to answer.");
            return;
        }
        mine.remove(found.from());
        Player from = Bukkit.getPlayerExact(found.from());
        if (!yes) {
            say(p, "&7Request denied.");
            String no = "&c" + p.getName() + " denied your request.";
            if (from != null) say(from, no);
            else network.send(p, "say", found.from(), no);
            return;
        }
        say(p, "&aRequest accepted.");
        if (from == null) {
            network.send(p, "goto", found.here() ? p.getName() : found.from(), found.here() ? found.from() : p.getName());
            return;
        }
        Player mover = found.here() ? p : from;
        Player target = found.here() ? from : p;
        go(mover, target.getLocation(), "&aTeleported to " + target.getName() + ".");
    }

    private void tp(CommandSender s, String[] a, boolean force) {
        // coordinates and @selectors are vanilla's job
        boolean vanilla = a.length == 0 || a.length > 2 || a[0].startsWith("@") || (a.length == 2 && a[1].startsWith("@"));
        if (vanilla) {
            Bukkit.dispatchCommand(s, "minecraft:tp " + String.join(" ", a));
            return;
        }
        if (s instanceof Player me) {
            String one = network.elsewhere(me, a[0]), two = a.length == 2 ? network.elsewhere(me, a[1]) : null;
            if (a.length == 1 && one != null) {
                network.send(me, "run", one, force ? "tpo" : "tp");
                return;
            }
            if (one != null || two != null) {
                // moving someone else between servers skips their /tptoggle, so it takes /tpo's permission
                Player here = one == null ? find(me, a[0]) : two == null ? find(me, a[1]) : null;
                if (!me.hasPermission("essentials.tpo")) say(me, "&cYou can't move players between servers.");
                else if (one != null && two != null) network.send(me, "goto", one, two);
                else if (here != null) network.send(me, "goto", one != null ? one : here.getName(), two != null ? two : here.getName());
                return;
            }
        }
        Player first = find(s, a[0]);
        Player second = a.length == 2 && first != null ? find(s, a[1]) : null;
        if (first == null || (a.length == 2 && second == null)) return;
        Player mover = second == null ? (s instanceof Player p ? p : null) : first;
        Player target = second == null ? first : second;
        if (mover == null) say(s, "&cUsage: /tp <player> <other>");
        else if (!force && !mover.equals(s) && has("tpoff", mover)) say(s, "&c" + mover.getName() + " has teleports blocked.");
        else if (!force && !target.equals(s) && has("tpoff", target)) say(s, "&c" + target.getName() + " has teleports blocked.");
        else go(mover, target.getLocation(), "&aTeleported to " + target.getName() + ".");
    }

    private void bring(Player p, String[] a, boolean force) {
        String away = a.length > 0 ? network.elsewhere(p, a[0]) : null;
        if (away != null) {
            network.send(p, "run", away, force ? "tpohere" : "tphere");
            return;
        }
        Player who = a.length > 0 ? find(p, a[0]) : null;
        if (who == null) {
            if (a.length == 0) say(p, "&cUsage: /tphere <player>");
        } else if (!force && has("tpoff", who)) say(p, "&c" + who.getName() + " has teleports blocked.");
        else go(who, p.getLocation(), "&aTeleported to " + p.getName() + ".");
    }

    private void tppos(Player p, String[] a) {
        try {
            Location l = p.getLocation();
            double x = Double.parseDouble(a[0]), y = Double.parseDouble(a[1]), z = Double.parseDouble(a[2]);
            if (!Double.isFinite(x + y + z) || Math.abs(x) > 3e7 || Math.abs(z) > 3e7) throw new NumberFormatException();
            go(p, new Location(l.getWorld(), x, y, z, l.getYaw(), l.getPitch()), "&aTeleported.");
        } catch (NumberFormatException | ArrayIndexOutOfBoundsException e) {
            say(p, "&cUsage: /tppos <x> <y> <z>");
        }
    }

    private void tpOffline(Player p, String[] a) {
        for (String id : keys("logout")) {
            if (a.length > 0 && a[0].equalsIgnoreCase(data.getString("logout." + id + ".name"))) {
                Location to = get("logout." + id);
                if (to != null) go(p, to, "&aWent to where " + a[0] + " logged out.");
                else say(p, "&cThat world isn't loaded.");
                return;
            }
        }
        say(p, "&cNo logout spot saved for that player.");
    }

    private void bottom(Player p) {
        Location l = p.getLocation();
        World w = l.getWorld();
        for (int y = w.getMinHeight() + 1; y < l.getBlockY(); y++) {
            Block feet = w.getBlockAt(l.getBlockX(), y, l.getBlockZ());
            if (safe(feet)) {
                go(p, new Location(w, l.getX(), y, l.getZ(), l.getYaw(), l.getPitch()), "&aWent to the bottom.");
                return;
            }
        }
        say(p, "&7Nothing safe below you.");
    }

    private static boolean safe(Block feet) {
        Material floor = feet.getRelative(0, -1, 0).getType();
        return floor.isSolid() && floor != Material.MAGMA_BLOCK && feet.isPassable() && !feet.isLiquid()
                && feet.getRelative(0, 1, 0).isPassable() && !feet.getRelative(0, 1, 0).isLiquid();
    }

    private void random(Player p, int tries) {
        World w = p.getWorld();
        if (w.getEnvironment() == World.Environment.NETHER) {
            say(p, "&c/tpr doesn't work in the Nether.");
            return;
        }
        int x = w.getSpawnLocation().getBlockX() + ThreadLocalRandom.current().nextInt(-5000, 5001);
        int z = w.getSpawnLocation().getBlockZ() + ThreadLocalRandom.current().nextInt(-5000, 5001);
        w.getChunkAtAsync(x >> 4, z >> 4).thenAccept(chunk -> Bukkit.getScheduler().runTask(plugin, () -> {
            Block feet = w.getHighestBlockAt(x, z).getRelative(0, 1, 0);
            if (safe(feet) && w.getWorldBorder().isInside(feet.getLocation())) {
                go(p, feet.getLocation().add(0.5, 0, 0.5), "&aSomewhere new.");
            } else if (tries < 10) random(p, tries + 1);
            else say(p, "&cCouldn't find a safe spot, try again.");
        }));
    }

    // ---------- warps and spawn ----------

    private boolean mayWarp(CommandSender s, String warp) {
        return s.hasPermission("essentials.warp") || s.hasPermission("essentials.warp." + warp)
                || s.hasPermission("essentials.warps." + warp);
    }

    private void warp(CommandSender s, String[] a) {
        if (a.length == 0 || !(s instanceof Player p)) {
            List<String> names = keys("warps").stream().filter(w -> mayWarp(s, w)).sorted().toList();
            say(s, names.isEmpty() ? "&7No warps for you yet." : "&7Warps: &f" + String.join(", ", names));
            return;
        }
        String name = a[0].toLowerCase(Locale.ROOT);
        Location to = NAME.matcher(name).matches() && mayWarp(p, name) ? get("warps." + name) : null;
        if (to == null) say(p, "&cNo warp by that name.");
        else go(p, to, "&aWarped to " + name + ".");
    }

    private Location spawn(Player p) {
        Location set = get("spawn");
        return set != null ? set : p.getWorld().getSpawnLocation().add(0.5, 0, 0.5);
    }

    // ---------- events ----------

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        if (event.getCause() == PlayerTeleportEvent.TeleportCause.COMMAND
                || event.getCause() == PlayerTeleportEvent.TeleportCause.PLUGIN) {
            back.put(event.getPlayer().getUniqueId(), event.getFrom().clone());
        }
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent event) {
        if (event.getEntity().hasPermission("essentials.back.ondeath")) {
            back.put(event.getEntity().getUniqueId(), event.getEntity().getLocation());
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        Player p = event.getPlayer();
        requests.remove(p.getUniqueId());
        put("logout." + p.getUniqueId(), p.getLocation());
        data.set("logout." + p.getUniqueId() + ".name", p.getName());
        save();
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        Location to = get("spawn");
        if (to != null && (data.getBoolean("spawn-on-join") || !p.hasPlayedBefore())) p.teleportAsync(to);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onRespawn(PlayerRespawnEvent event) {
        // BentoBox handles Skyblock and the games handle their own
        if (server.equals("skyblock") || server.equals("games") || event.isBedSpawn() || event.isAnchorSpawn()) return;
        Location to = get("spawn");
        if (to != null) event.setRespawnLocation(to);
    }

    // ---------- storage ----------

    private void load() {
        file = new File(plugin.getDataFolder(), "teleports.yml");
        boolean first = !file.exists();
        data = YamlConfiguration.loadConfiguration(file);
        if (first) importEssentials();
    }

    /** Copies homes, warps, spawn and the spawn-on-join setting from the old EssentialsX folder. */
    private void importEssentials() {
        File old = new File(plugin.getDataFolder().getAbsoluteFile().getParentFile(), "Essentials");
        if (!old.isDirectory()) return;
        int homes = 0, warps = 0;
        File[] users = new File(old, "userdata").listFiles((d, n) -> n.endsWith(".yml"));
        for (File user : users == null ? new File[0] : users) {
            String id = user.getName().substring(0, user.getName().length() - 4);
            ConfigurationSection all = YamlConfiguration.loadConfiguration(user).getConfigurationSection("homes");
            if (all == null) continue;
            for (String name : all.getKeys(false)) {
                if (copy(all.getConfigurationSection(name), "homes." + id + "." + name.toLowerCase(Locale.ROOT))) homes++;
            }
        }
        File[] list = new File(old, "warps").listFiles((d, n) -> n.endsWith(".yml"));
        for (File warp : list == null ? new File[0] : list) {
            YamlConfiguration w = YamlConfiguration.loadConfiguration(warp);
            String name = w.getString("name", warp.getName().substring(0, warp.getName().length() - 4));
            if (copy(w, "warps." + name.toLowerCase(Locale.ROOT).replace('.', '_'))) warps++;
        }
        ConfigurationSection spawns = YamlConfiguration.loadConfiguration(new File(old, "spawn.yml")).getConfigurationSection("spawns");
        boolean spawn = spawns != null && copy(spawns.getConfigurationSection("default"), "spawn");
        String onJoin = String.valueOf(YamlConfiguration.loadConfiguration(new File(old, "config.yml")).get("spawn-on-join", false));
        data.set("spawn-on-join", !onJoin.equals("false") && !onJoin.equals("none") && !onJoin.equals("[]"));
        save();
        plugin.getLogger().info("Imported from Essentials: " + homes + " homes, " + warps + " warps, spawn "
                + (spawn ? "yes" : "no"));
    }

    private boolean copy(ConfigurationSection from, String path) {
        if (from == null) return false;
        String world = from.getString("world-name", from.getString("world"));
        if (world == null) return false;
        try {
            World w = Bukkit.getWorld(UUID.fromString(world));
            if (w != null) world = w.getName();
        } catch (IllegalArgumentException ignored) {
            // already a name
        }
        data.set(path + ".world", world);
        for (String key : Set.of("x", "y", "z", "yaw", "pitch")) data.set(path + "." + key, from.getDouble(key));
        return true;
    }

    private void put(String path, Location l) {
        data.set(path + ".world", l.getWorld().getName());
        data.set(path + ".x", l.getX());
        data.set(path + ".y", l.getY());
        data.set(path + ".z", l.getZ());
        data.set(path + ".yaw", (double) l.getYaw());
        data.set(path + ".pitch", (double) l.getPitch());
        save();
    }

    private Location get(String path) {
        ConfigurationSection s = data.getConfigurationSection(path);
        World w = s == null || s.getString("world") == null ? null : Bukkit.getWorld(s.getString("world"));
        return w == null ? null : new Location(w, s.getDouble("x"), s.getDouble("y"), s.getDouble("z"),
                (float) s.getDouble("yaw"), (float) s.getDouble("pitch"));
    }

    private List<String> keys(String path) {
        ConfigurationSection s = data.getConfigurationSection(path);
        return s == null ? List.of() : new ArrayList<>(s.getKeys(false));
    }

    private void save() {
        try {
            data.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("Couldn't save " + file + ": " + e.getMessage());
        }
    }

    // ---------- helpers ----------

    private static List<String> worlds() {
        return Bukkit.getWorlds().stream().map(World::getName).toList();
    }

    private static Player find(CommandSender viewer, String name) {
        Player found = Bukkit.getPlayer(name);
        if (found == null || (viewer instanceof Player p && !p.canSee(found))) {
            say(viewer, "&cThat player isn't on this server.");
            return null;
        }
        return found;
    }

    private static void go(Player p, Location to, String message) {
        p.teleportAsync(to, PlayerTeleportEvent.TeleportCause.COMMAND).thenAccept(ok -> {
            if (ok) say(p, message);
        });
    }

    private static void say(CommandSender to, String text) {
        to.sendMessage(text.replace('&', '§'));
    }
}
