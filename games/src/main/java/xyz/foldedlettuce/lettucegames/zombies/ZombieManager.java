package xyz.foldedlettuce.lettucegames.zombies;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.entity.Zombie;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityCombustEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityRegainHealthEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.permissions.PermissionAttachment;
import xyz.foldedlettuce.lettucegames.EditAccess;
import xyz.foldedlettuce.lettucegames.LettuceGames;
import xyz.foldedlettuce.lettucegames.Party;
import xyz.foldedlettuce.lettucegames.Setting;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Everything Zombies. Kept in its own package with only a few hooks into the rest of the plugin, so it could move
 * to a server of its own later.
 */
public class ZombieManager implements Listener {
    private static final String CMD = "/lg zombies ";

    private final LettuceGames plugin;
    private final ZombieMaps maps;
    private final List<ZombieGame> games = new ArrayList<>();
    private final Map<UUID, PermissionAttachment> editPerms = new HashMap<>();
    private final Map<UUID, Block[]> corners = new HashMap<>();

    public ZombieManager(LettuceGames plugin) {
        this.plugin = plugin;
        this.maps = new ZombieMaps(plugin);
        refreshMenu();
        // catches going on or off /duty while standing in the map
        Bukkit.getScheduler().runTaskTimer(plugin, () -> Bukkit.getOnlinePlayers().forEach(this::syncPerms), 40L, 40L);
    }

    private void refreshMenu() {
        List<String> labels = new ArrayList<>(List.of("Random"));
        labels.addAll(maps.names());
        Setting.ZM_MAP.options(labels.toArray(new String[0]));
    }

    private ZombieGame gameIn(World w) {
        for (ZombieGame g : games) if (w != null && w.equals(g.world)) return g;
        return null;
    }

    private ZombieGame gameOf(Player p) {
        for (ZombieGame g : games) if (g.players.containsKey(p.getUniqueId())) return g;
        return null;
    }

    public boolean isGameWorld(World w) {
        return gameIn(w) != null;
    }

    /** In a Zombies game, or about to be. */
    public boolean busy(Player p) {
        return gameOf(p) != null;
    }

    /** Standing and playing, as far as the AFK check cares. */
    public boolean playing(Player p) {
        ZombieGame g = gameOf(p);
        return g != null && !g.ended && g.isStanding(p);
    }

    public int activeGames() {
        return games.size();
    }

    private World editing() {
        String n = maps.data.getString("editing", "");
        return n.isEmpty() ? null : Bukkit.getWorld(n);
    }

    public boolean inEditMap(Player p) {
        World w = editing();
        return w != null && p.getWorld().equals(w);
    }

    public boolean isEditor(Player p) {
        return inEditMap(p) && (p.hasPermission("lettucegames.admin") || invited.contains(p.getUniqueId()));
    }

    /** non-admins an admin has let in to help, until they're uninvited, disconnect or the map is saved */
    private final Set<UUID> invited = new HashSet<>();

    // ------------------------------------------------------------------ games

    public void start(Party party) {
        List<Player> joining = new ArrayList<>();
        for (Player p : party.online()) {
            if (Party.sittingOut(p.getUniqueId()) || (party.everyone && !party.ready.contains(p.getUniqueId()))) continue;
            if (busy(p) || inEditMap(p) || plugin.sg().inEditMap(p) || plugin.football().busy(p) || plugin.football().inEditMap(p) || plugin.matchFor(p.getWorld()) != null) continue;
            if (plugin.partyGames().busy(p) || plugin.baseball().busy(p) || plugin.baseball().inEditMap(p)) continue;
            joining.add(p);
        }
        party.ready.clear();
        party.online().forEach(plugin::lobbyItems);
        String map = maps.pick(party.settings.label(Setting.ZM_MAP));
        if (map == null) {
            party.broadcast("§cNo Zombies map is ready (" + CMD + "list).");
            joining.forEach(plugin::lobbyItems);
            return;
        }
        int max = Math.max(1, plugin.getConfig().getInt("zombies.max-players", 4));
        while (joining.size() > max) joining.remove(joining.size() - 1).sendMessage(ZombieGame.TAG + "That game is full.");
        if (joining.isEmpty()) return;

        ZombieGame game = new ZombieGame(plugin, this, map);
        for (Player p : joining) {
            game.players.put(p.getUniqueId(), new ZombieGame.Data());
            p.sendMessage(ZombieGame.TAG + "Loading §f" + map + "§7...");
        }
        games.add(game);
        Path from = new File(maps.folder(map)).toPath().toAbsolutePath();
        String name = plugin.worldPrefix() + "zm_" + Long.toString(System.currentTimeMillis() % 1_000_000_000L, 36);
        Path to = from.resolveSibling(name);
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            boolean ok = copy(from, to);
            Bukkit.getScheduler().runTask(plugin, () -> launch(game, name, to, ok));
        });
    }

    private boolean copy(Path from, Path to) {
        try (Stream<Path> walk = Files.walk(from)) {
            for (Path p : (Iterable<Path>) walk::iterator) {
                String r = from.relativize(p).toString().replace('\\', '/');
                // identity files must not be copied or the server thinks it's the same world twice
                if (r.equals("uid.dat") || r.equals("session.lock") || r.equals("data/paper/metadata.dat")) continue;
                Path target = to.resolve(from.relativize(p));
                if (Files.isDirectory(p)) Files.createDirectories(target);
                else Files.copy(p, target, StandardCopyOption.REPLACE_EXISTING);
            }
            return true;
        } catch (IOException e) {
            plugin.getLogger().warning("Couldn't copy the Zombies map: " + e);
            return false;
        }
    }

    private void launch(ZombieGame game, String name, Path folder, boolean copied) {
        List<Player> waiting = new ArrayList<>();
        for (Player p : game.online()) if (plugin.matchFor(p.getWorld()) == null) waiting.add(p);
        game.players.clear();
        World w = copied && !waiting.isEmpty() ? Bukkit.createWorld(new WorldCreator(name)) : null;
        if (w == null) {
            games.remove(game);
            plugin.deleteFolder(folder.toFile());
            waiting.forEach(p -> {
                p.sendMessage(ZombieGame.TAG + "§cCouldn't load the map. Check the console.");
                plugin.lobbyItems(p);
            });
            return;
        }
        w.setAutoSave(false);
        w.setDifficulty(org.bukkit.Difficulty.NORMAL);
        w.setTime(18000);
        game.world = w;
        try {
            game.begin(maps, waiting);
        } catch (RuntimeException e) {
            plugin.getLogger().severe("Zombies failed to start, check zombies.yml: " + e);
            e.printStackTrace();
            game.ended = true;
            close(game);
        }
    }

    void close(ZombieGame game) {
        games.remove(game);
        World w = game.world;
        if (w == null) return;
        for (Player p : new ArrayList<>(w.getPlayers())) {
            game.release(p);
            plugin.sendToLobby(p);
        }
        game.players.clear();
        File folder = w.getWorldFolder();
        if (Bukkit.unloadWorld(w, false)) {
            Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> plugin.deleteFolder(folder));
        } else {
            plugin.getLogger().warning("Couldn't unload " + w.getName());
        }
    }

    public void shutdown() {
        for (ZombieGame g : new ArrayList<>(games)) {
            g.ended = true;
            if (g.world == null) continue;
            for (Player p : new ArrayList<>(g.world.getPlayers())) {
                g.release(p);
                p.teleport(plugin.lobby());
            }
            File folder = g.world.getWorldFolder();
            Bukkit.unloadWorld(g.world, false);
            plugin.deleteFolder(folder);
        }
        games.clear();
    }

    /** /leave, AFK and admin sit-outs. True if they were in a game or the map editor. */
    public boolean leave(Player p) {
        ZombieGame g = gameOf(p);
        if (g == null && !inEditMap(p)) return false;
        if (g != null) g.remove(p);
        plugin.sendToLobby(p);
        return true;
    }

    // ------------------------------------------------------------------ events

    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent e) {
        Player p = e.getPlayer();
        syncPerms(p);
        ZombieGame g = gameOf(p);
        // only a player leaving the game's own world, not the trip into it
        if (g != null && g.world != null && e.getFrom().equals(g.world)) {
            g.remove(p);
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (p.isOnline() && p.getWorld().equals(plugin.lobby().getWorld())) plugin.sendToLobby(p);
            });
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        ZombieGame g = gameOf(p);
        if (g != null) g.remove(p);
        corners.remove(p.getUniqueId());
        invited.remove(p.getUniqueId());
        PermissionAttachment a = editPerms.remove(p.getUniqueId());
        if (a != null) p.removeAttachment(a);
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onInteract(PlayerInteractEvent e) {
        Player p = e.getPlayer();
        ZombieGame g = gameIn(p.getWorld());
        if (g == null) return;
        Action a = e.getAction();
        if (a == Action.PHYSICAL) return;
        e.setCancelled(true);
        if (e.getHand() != EquipmentSlot.HAND || (a != Action.RIGHT_CLICK_AIR && a != Action.RIGHT_CLICK_BLOCK)) return;
        if (e.getClickedBlock() != null && g.use(p, e.getClickedBlock())) return;
        g.shoot(p);
    }

    /** Right-clicking a zombie that's up close doesn't count as a normal interact. */
    @EventHandler
    public void onInteractEntity(PlayerInteractEntityEvent e) {
        ZombieGame g = gameIn(e.getPlayer().getWorld());
        if (g == null) return;
        e.setCancelled(true);
        if (e.getHand() == EquipmentSlot.HAND) g.shoot(e.getPlayer());
    }

    @EventHandler
    public void onDrop(PlayerDropItemEvent e) {
        ZombieGame g = gameIn(e.getPlayer().getWorld());
        if (g == null) return;
        e.setCancelled(true);
        // the item is still out of the hand during the event
        Bukkit.getScheduler().runTask(plugin, () -> g.reload(e.getPlayer()));
    }

    @EventHandler
    public void onSwap(PlayerSwapHandItemsEvent e) {
        if (isGameWorld(e.getPlayer().getWorld())) e.setCancelled(true);
    }

    @EventHandler
    public void onSlot(PlayerItemHeldEvent e) {
        ZombieGame g = gameIn(e.getPlayer().getWorld());
        if (g != null && g.isDown(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler
    public void onInventory(InventoryClickEvent e) {
        if (isGameWorld(e.getWhoClicked().getWorld())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onDamage(EntityDamageEvent e) {
        ZombieGame g = gameIn(e.getEntity().getWorld());
        if (g == null) return;
        if (e.getEntity() instanceof Zombie z) {
            // all zombie damage goes through the game's own health numbers
            if (e.getCause() == EntityDamageEvent.DamageCause.KILL || e.getCause() == EntityDamageEvent.DamageCause.VOID) return;
            e.setCancelled(true);
            if (e instanceof EntityDamageByEntityEvent be && be.getDamager() instanceof Player p) g.knife(p, z);
            return;
        }
        if (!(e.getEntity() instanceof Player p)) return;
        if (e.getCause() == EntityDamageEvent.DamageCause.VOID) {
            e.setCancelled(true);
            p.teleport(g.world.getSpawnLocation());
            return;
        }
        boolean fromPlayer = e instanceof EntityDamageByEntityEvent be && be.getDamager() instanceof Player;
        if (fromPlayer || g.ended || !g.isStanding(p)) {
            e.setCancelled(true);
            return;
        }
        if (e instanceof EntityDamageByEntityEvent be && be.getDamager() instanceof Zombie z) {
            if (g.outside(z)) {
                e.setCancelled(true);
                return;
            }
            e.setDamage(plugin.getConfig().getDouble("zombies.hit-damage", 8));
        }
        g.hurt(p);
        if (e.getFinalDamage() >= p.getHealth()) {
            e.setCancelled(true);
            g.goDown(p);
        }
    }

    @EventHandler
    public void onRegen(EntityRegainHealthEvent e) {
        if (e.getEntity() instanceof Player p && isGameWorld(p.getWorld())) e.setCancelled(true);
    }

    @EventHandler
    public void onTarget(EntityTargetEvent e) {
        ZombieGame g = gameIn(e.getEntity().getWorld());
        if (g == null || !(e.getTarget() instanceof Player p)) return;
        if (!g.isStanding(p) || g.outside(e.getEntity())) e.setCancelled(true);
    }

    @EventHandler
    public void onSpawn(CreatureSpawnEvent e) {
        if (e.getSpawnReason() != CreatureSpawnEvent.SpawnReason.CUSTOM && isGameWorld(e.getLocation().getWorld())) {
            e.setCancelled(true);
        }
    }

    @EventHandler
    public void onCombust(EntityCombustEvent e) {
        if (e.getEntity() instanceof Zombie && isGameWorld(e.getEntity().getWorld())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDeath(EntityDeathEvent e) {
        if (e.getEntity() instanceof Zombie && isGameWorld(e.getEntity().getWorld())) {
            e.getDrops().clear();
            e.setDroppedExp(0);
        }
    }

    // ------------------------------------------------------------------ editing

    private void syncPerms(Player p) {
        boolean should = isEditor(p);
        PermissionAttachment held = editPerms.get(p.getUniqueId());
        if (should == (held != null)) return;
        if (should) {
            editPerms.put(p.getUniqueId(), EditAccess.grant(plugin, p));
            p.sendMessage(EditAccess.JOINED);
        } else {
            editPerms.remove(p.getUniqueId());
            p.removeAttachment(held);
        }
        p.updateCommands();
    }

    private static void help(CommandSender s) {
        String c = "§f" + CMD;
        s.sendMessage("§2§lZombies maps");
        s.sendMessage(c + "list §7- maps and what they're missing");
        s.sendMessage(c + "edit <map> §7- open a map (folder name starting with zm_), or join the open one");
        s.sendMessage(c + "invite <player> §7- bring someone in to help edit (WorldEdit, game modes, these commands)");
        s.sendMessage(c + "uninvite <player> §7- remove a helper");
        s.sendMessage(c + "set spawn §7- player spawn where you stand");
        s.sendMessage(c + "set spawner [zone] §7- zombie spawner where you stand");
        s.sendMessage(c + "set window [zone] §7- stand in the opening, facing outside");
        s.sendMessage(c + "set door pos1|pos2 §7- mark the two corners of a door by looking at them");
        s.sendMessage(c + "set door add <price> <zone> §7- save that door, buying it opens the zone");
        s.sendMessage(c + "set wallbuy <gun> §7- make the block you're looking at sell a gun");
        s.sendMessage(c + "set box §7- make the block you're looking at a mystery box");
        s.sendMessage(c + "undo <spawn|spawner|window|door|wallbuy|box> §7- remove the last one");
        s.sendMessage(c + "items [type] §7- numbered list of everything you've set up in the open map");
        s.sendMessage(c + "delete <type> [number] §7- delete one (no number: the door, wall buy or box you're looking at)");
        s.sendMessage(c + "tp <type> <number> §7- go to one");
        s.sendMessage(c + "change <type> <number> <value> §7- door: <price> [zone], wallbuy: <gun>, spawner or window: <zone>");
        s.sendMessage(c + "check [map] §7- what's still missing");
        s.sendMessage(c + "save §7- save and close the map");
        s.sendMessage(c + "remove <map> §7- take a map off the list");
        s.sendMessage(c + "skip <round> §7- testing: jump your game to a round");
        s.sendMessage(c + "end §7- end every Zombies game");
    }

    private List<String> zoneNames() {
        List<String> out = new ArrayList<>(List.of(ZombieMaps.START));
        World w = editing();
        if (w == null) return out;
        for (String what : new String[]{"spawners", "windows", "doors"}) {
            for (String s : maps.list(w.getName(), what)) {
                String z = s.substring(s.lastIndexOf(';') + 1);
                if (!out.contains(z)) out.add(z);
            }
        }
        return out;
    }

    /** Tab completion, args as typed after /lg. */
    public List<String> complete(String[] args) {
        List<String> out = new ArrayList<>();
        String sub = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
        String third = args.length > 2 ? args[2].toLowerCase(Locale.ROOT) : "";
        if (args.length == 2) {
            out.addAll(List.of("list", "edit", "invite", "uninvite", "set", "undo", "items", "delete", "tp", "change", "check", "save", "remove", "skip", "end", "help"));
        } else if (args.length == 3) {
            switch (sub) {
                case "edit" -> {
                    out.addAll(maps.names());
                    for (String n : plugin.worldFolders("zm_")) if (!out.contains(n)) out.add(n);
                }
                case "check", "remove" -> out.addAll(maps.names());
                case "invite" -> Bukkit.getOnlinePlayers().forEach(o -> {
                    if (!isEditor(o)) out.add(o.getName());
                });
                case "uninvite" -> Bukkit.getOnlinePlayers().forEach(o -> {
                    if (invited.contains(o.getUniqueId())) out.add(o.getName());
                });
                case "set", "undo", "items", "delete", "tp", "change" -> out.addAll(TYPES);
                case "skip" -> out.addAll(List.of("5", "10", "15", "20"));
                default -> {
                }
            }
        } else if (List.of("delete", "tp", "change").contains(sub)) {
            String type = type(args[2]);
            if (type == null) {
                // nothing to suggest
            } else if (args.length == 4) {
                int n = maps.list(editingName(), listKey(type)).size();
                for (int i = 1; i <= n; i++) out.add(String.valueOf(i));
            } else if (sub.equals("change") && args.length == 5) {
                switch (type) {
                    case "door" -> out.addAll(List.of("750", "1000", "1250", "1500", "2000"));
                    case "wallbuy" -> {
                        for (Gun g : Gun.values()) out.add(g.id());
                    }
                    case "spawner", "window" -> out.addAll(zoneNames());
                    default -> {
                    }
                }
            } else if (sub.equals("change") && args.length == 6 && type.equals("door")) {
                out.addAll(zoneNames());
            }
        } else if (sub.equals("set")) {
            if (args.length == 4) {
                switch (third) {
                    case "spawner", "window" -> out.addAll(zoneNames());
                    case "door" -> out.addAll(List.of("pos1", "pos2", "add"));
                    case "wallbuy" -> {
                        for (Gun g : Gun.values()) out.add(g.id());
                    }
                    default -> {
                    }
                }
            } else if (third.equals("door") && args[3].equalsIgnoreCase("add")) {
                if (args.length == 5) out.addAll(List.of("750", "1000", "1250", "1500"));
                else if (args.length == 6) out.addAll(zoneNames());
            }
        }
        String typed = args[args.length - 1].toLowerCase(Locale.ROOT);
        out.removeIf(o -> !o.toLowerCase(Locale.ROOT).startsWith(typed));
        return out;
    }

    public void command(CommandSender s, String[] args) {
        String sub = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "help";
        String arg = args.length > 2 ? args[2] : "";
        switch (sub) {
            case "list" -> {
                if (maps.names().isEmpty()) s.sendMessage("§eNo Zombies maps yet. " + CMD + "edit <zm_folder>");
                maps.names().forEach(n -> describe(s, n));
                return;
            }
            case "check" -> {
                String n = !arg.isEmpty() ? arg : maps.data.getString("editing", "");
                if (maps.names().contains(n)) describe(s, n);
                else s.sendMessage("§c" + CMD + "check <map>");
                return;
            }
            case "remove" -> {
                if (!maps.names().contains(arg) || arg.equals(maps.data.getString("editing", ""))) {
                    s.sendMessage("§c" + CMD + "remove <map> §7(not the one that's open)");
                    return;
                }
                maps.data.set("maps." + arg, null);
                maps.save();
                refreshMenu();
                s.sendMessage("§eRemoved " + arg + " from the list. Its world folder is still on the server.");
                return;
            }
            case "end" -> {
                s.sendMessage("§aEnding " + games.size() + " game(s).");
                for (ZombieGame g : new ArrayList<>(games)) g.end("Ended by an admin.");
                return;
            }
            case "invite", "uninvite" -> {
                invite(s, arg, sub.equals("invite"));
                return;
            }
            case "edit", "set", "undo", "items", "delete", "tp", "change", "save", "skip" -> {
            }
            default -> {
                help(s);
                return;
            }
        }
        if (!(s instanceof Player p)) {
            s.sendMessage("Run this in game.");
            return;
        }
        if (sub.equals("skip")) {
            ZombieGame g = gameOf(p);
            try {
                int r = Integer.parseInt(arg);
                if (g == null || g.world == null || g.ended || r < 1 || r > 255) throw new NumberFormatException();
                g.testing = true;
                g.startRound(r);
            } catch (NumberFormatException e) {
                p.sendMessage("§c" + CMD + "skip <round> §7(while you're in a game)");
            }
            return;
        }
        if (sub.equals("edit")) {
            edit(p, arg);
            return;
        }
        World w = editing();
        if (w == null || !p.getWorld().equals(w)) {
            p.sendMessage("§cStand in the open map first (" + CMD + "edit <map>).");
            return;
        }
        String map = w.getName();
        if (sub.equals("save")) {
            w.save();
            maps.data.set(ZombieMaps.key(map, "folder"), w.getWorldFolder().getAbsolutePath());
            maps.data.set("editing", null);
            invited.clear();
            for (Player o : new ArrayList<>(w.getPlayers())) plugin.sendToLobby(o);
            if (!Bukkit.unloadWorld(w, true)) {
                maps.data.set("editing", map);
                p.sendMessage("§cCouldn't unload the map, try save again.");
            } else {
                p.sendMessage("§aSaved " + map + ".");
                describe(p, map);
            }
            maps.save();
            refreshMenu();
            return;
        }
        if (List.of("items", "delete", "tp", "change").contains(sub)) {
            entries(p, map, sub, args);
            return;
        }
        if (sub.equals("undo")) {
            String type = type(arg);
            if (type == null) {
                p.sendMessage("§c" + CMD + "undo <spawn|spawner|window|door|wallbuy|box>");
                return;
            }
            String what = listKey(type);
            List<String> l = maps.list(map, what);
            if (!l.isEmpty()) l.remove(l.size() - 1);
            maps.data.set(ZombieMaps.key(map, what), l);
            maps.save();
            p.sendMessage("§e" + l.size() + " " + what + " left.");
            return;
        }
        set(p, map, args);
    }

    private static final List<String> TYPES = List.of("spawn", "spawner", "window", "door", "wallbuy", "box");

    /** spawn, spawners, Window... all mean the same thing. Null if it isn't one of the types. */
    private static String type(String s) {
        String t = s == null ? "" : s.toLowerCase(Locale.ROOT);
        if (t.equals("boxes")) t = "box";
        else if (t.endsWith("s")) t = t.substring(0, t.length() - 1);
        return TYPES.contains(t) ? t : null;
    }

    private static String listKey(String type) {
        return type.equals("box") ? "boxes" : type + "s";
    }

    private String editingName() {
        return maps.data.getString("editing", "");
    }

    private static String pos(String xyz) {
        String[] c = xyz.split(",");
        return "§f" + (int) Math.floor(Double.parseDouble(c[0])) + " " + (int) Math.floor(Double.parseDouble(c[1])) + " "
                + (int) Math.floor(Double.parseDouble(c[2]));
    }

    private String describeEntry(String type, String raw) {
        String[] part = raw.split(";");
        switch (type) {
            case "spawner":
                return pos(part[0]) + " §7zone §f" + part[1];
            case "window":
                return pos(part[0]) + " §7zone §f" + part[2];
            case "door": {
                String[] c = part[0].split(",");
                return pos(c[0] + "," + c[1] + "," + c[2]) + " §7to " + pos(c[3] + "," + c[4] + "," + c[5])
                        + " §7price §f" + part[1] + " §7zone §f" + part[2];
            }
            case "wallbuy": {
                Gun g = Gun.byId(part[1]);
                return pos(part[0]) + " " + (g == null ? "§c" + part[1] + " (not a gun)" : "§f" + g.display + " §7price §f" + g.price(plugin.getConfig()));
            }
            default:
                return pos(part[0]);
        }
    }

    /** Where to stand to look at an entry. */
    private Location entryPlace(World w, String type, String raw) {
        String[] part = raw.split(";");
        String[] c = part[0].split(",");
        if (type.equals("door")) {
            double x = (Double.parseDouble(c[0]) + Double.parseDouble(c[3])) / 2 + 0.5;
            double z = (Double.parseDouble(c[2]) + Double.parseDouble(c[5])) / 2 + 0.5;
            return new Location(w, x, Math.max(Double.parseDouble(c[1]), Double.parseDouble(c[4])) + 1, z);
        }
        if (type.equals("wallbuy") || type.equals("box")) {
            return new Location(w, Double.parseDouble(c[0]) + 0.5, Double.parseDouble(c[1]) + 1, Double.parseDouble(c[2]) + 0.5);
        }
        return ZombieMaps.read(w, part[0]);
    }

    /** Whether the block is the one an entry sits on (or inside, for doors). */
    private static boolean entryAt(String type, String raw, Block b) {
        String[] c = raw.split(";")[0].split(",");
        if (type.equals("door")) {
            return b.getX() >= Integer.parseInt(c[0]) && b.getY() >= Integer.parseInt(c[1]) && b.getZ() >= Integer.parseInt(c[2])
                    && b.getX() <= Integer.parseInt(c[3]) && b.getY() <= Integer.parseInt(c[4]) && b.getZ() <= Integer.parseInt(c[5]);
        }
        return type.equals("wallbuy") || type.equals("box")
                ? b.getX() == Integer.parseInt(c[0]) && b.getY() == Integer.parseInt(c[1]) && b.getZ() == Integer.parseInt(c[2])
                : false;
    }

    /** /lg zombies items, delete, tp and change: look at, jump to, remove or retune what's already in the map. */
    private void entries(Player p, String map, String sub, String[] args) {
        String arg = args.length > 2 ? args[2] : "";
        if (sub.equals("items") && arg.isEmpty()) {
            for (String t : TYPES) listEntries(p, map, t);
            return;
        }
        String type = type(arg);
        if (type == null) {
            p.sendMessage("§c" + CMD + sub + " <spawn|spawner|window|door|wallbuy|box>" + (sub.equals("items") ? "" : " <number>"));
            return;
        }
        if (sub.equals("items")) {
            listEntries(p, map, type);
            return;
        }
        List<String> l = maps.list(map, listKey(type));
        int at = -1;
        if (args.length > 3) {
            try {
                at = Integer.parseInt(args[3]) - 1;
            } catch (NumberFormatException e) {
                at = -2;
            }
        } else if (sub.equals("delete")) {
            Block look = p.getTargetBlockExact(6);
            for (int i = 0; look != null && i < l.size(); i++) if (entryAt(type, l.get(i), look)) at = i;
            if (at < 0) {
                p.sendMessage("§c" + CMD + "delete " + type + " <number> §7(" + CMD + "items " + type + " lists them"
                        + (type.equals("door") || type.equals("wallbuy") || type.equals("box") ? ", or look at one" : "") + ")");
                return;
            }
        }
        if (at < 0 || at >= l.size()) {
            p.sendMessage("§c" + CMD + sub + " " + type + " <number 1-" + l.size() + ">");
            return;
        }
        String raw = l.get(at);
        switch (sub) {
            case "tp" -> {
                p.teleport(entryPlace(p.getWorld(), type, raw));
                p.sendMessage("§a" + type + " #" + (at + 1) + ": " + describeEntry(type, raw));
            }
            case "delete" -> {
                l.remove(at);
                maps.data.set(ZombieMaps.key(map, listKey(type)), l);
                maps.save();
                p.sendMessage("§eDeleted " + type + " #" + (at + 1) + ": " + describeEntry(type, raw) + " §7(" + l.size() + " left, the numbers after it moved up)");
            }
            default -> change(p, map, type, l, at, args);
        }
    }

    private void listEntries(Player p, String map, String type) {
        List<String> l = maps.list(map, listKey(type));
        p.sendMessage("§2" + type + "s §7(" + l.size() + ")");
        for (int i = 0; i < l.size() && i < 40; i++) p.sendMessage("§7 #" + (i + 1) + " " + describeEntry(type, l.get(i)));
        if (l.size() > 40) p.sendMessage("§7 ...and " + (l.size() - 40) + " more");
    }

    /** /lg zombies change <type> <number> <value>: door price and zone, wall buy gun, spawner or window zone. */
    private void change(Player p, String map, String type, List<String> l, int at, String[] args) {
        String[] part = l.get(at).split(";");
        String value = args.length > 4 ? args[4] : "";
        switch (type) {
            case "door" -> {
                int price;
                try {
                    price = Math.max(0, Integer.parseInt(value));
                } catch (NumberFormatException e) {
                    p.sendMessage("§c" + CMD + "change door <number> <price> [zone]");
                    return;
                }
                part[1] = String.valueOf(price);
                if (args.length > 5) part[2] = zone(args, 5);
            }
            case "wallbuy" -> {
                Gun g = Gun.byId(value);
                if (g == null) {
                    p.sendMessage("§c" + CMD + "change wallbuy <number> <gun>");
                    return;
                }
                part[1] = g.id();
            }
            case "spawner", "window" -> {
                if (value.isEmpty()) {
                    p.sendMessage("§c" + CMD + "change " + type + " <number> <zone>");
                    return;
                }
                part[type.equals("spawner") ? 1 : 2] = zone(args, 4);
            }
            default -> {
                p.sendMessage("§cThere's nothing to change on a " + type + ". Delete it and set it again.");
                return;
            }
        }
        l.set(at, String.join(";", part));
        maps.data.set(ZombieMaps.key(map, listKey(type)), l);
        maps.save();
        p.sendMessage("§aChanged " + type + " #" + (at + 1) + ": " + describeEntry(type, l.get(at)));
    }

    private void describe(CommandSender s, String n) {
        List<String> missing = maps.problems(n);
        s.sendMessage("§f" + n + " §7spawns §f" + maps.list(n, "spawns").size() + " §7spawners §f" + maps.list(n, "spawners").size()
                + " §7windows §f" + maps.list(n, "windows").size() + " §7doors §f" + maps.list(n, "doors").size()
                + " §7wall buys §f" + maps.list(n, "wallbuys").size() + " §7boxes §f" + maps.list(n, "boxes").size()
                + (missing.isEmpty() ? " §aready" : " §enot ready: " + String.join(", ", missing)));
    }

    private void add(Player p, String map, String what, String value) {
        List<String> l = maps.list(map, what);
        l.add(value);
        maps.data.set(ZombieMaps.key(map, what), l);
        maps.save();
        p.sendMessage("§aAdded. " + map + " now has " + l.size() + " " + what + ".");
    }

    private static String zone(String[] args, int i) {
        return args.length > i ? args[i].toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_\\-]", "") : ZombieMaps.START;
    }

    private void set(Player p, String map, String[] args) {
        String what = args.length > 2 ? args[2].toLowerCase(Locale.ROOT) : "";
        Location at = p.getLocation();
        switch (what) {
            case "spawn" -> {
                if (maps.list(map, "spawns").isEmpty()) p.getWorld().setSpawnLocation(at);
                add(p, map, "spawns", ZombieMaps.write(at));
            }
            case "spawner" -> add(p, map, "spawners", ZombieMaps.write(at) + ";" + zone(args, 3));
            case "window" -> {
                org.bukkit.block.BlockFace f = p.getFacing();
                add(p, map, "windows", ZombieMaps.write(at.getBlock().getLocation()) + ";" + f.getModX() + "," + f.getModZ()
                        + ";" + zone(args, 3));
            }
            case "wallbuy" -> {
                Gun g = args.length > 3 ? Gun.byId(args[3]) : null;
                Block b = p.getTargetBlockExact(6);
                if (g == null || b == null) {
                    p.sendMessage("§cLook at a block and run " + CMD + "set wallbuy <gun>");
                    return;
                }
                add(p, map, "wallbuys", b.getX() + "," + b.getY() + "," + b.getZ() + ";" + g.id());
            }
            case "box" -> {
                Block b = p.getTargetBlockExact(6);
                if (b == null) {
                    p.sendMessage("§cLook at the block the mystery box should be (a chest looks right) and run " + CMD + "set box");
                    return;
                }
                add(p, map, "boxes", b.getX() + "," + b.getY() + "," + b.getZ());
            }
            case "door" -> door(p, map, args);
            default -> help(p);
        }
    }

    private void door(Player p, String map, String[] args) {
        String step = args.length > 3 ? args[3].toLowerCase(Locale.ROOT) : "";
        Block[] c = corners.computeIfAbsent(p.getUniqueId(), k -> new Block[2]);
        if (step.equals("pos1") || step.equals("pos2")) {
            Block b = p.getTargetBlockExact(6);
            if (b == null) {
                p.sendMessage("§cLook at a block.");
                return;
            }
            c[step.equals("pos1") ? 0 : 1] = b;
            p.sendMessage("§aDoor " + step + " set.");
            return;
        }
        int price;
        try {
            price = Math.max(0, Integer.parseInt(args[4]));
        } catch (RuntimeException e) {
            price = -1;
        }
        if (!step.equals("add") || price < 0 || args.length < 6) {
            p.sendMessage("§c" + CMD + "set door pos1, pos2, then add <price> <zone>");
            return;
        }
        if (c[0] == null || c[1] == null || !c[0].getWorld().equals(p.getWorld()) || !c[1].getWorld().equals(p.getWorld())) {
            p.sendMessage("§cSet pos1 and pos2 in this map first.");
            return;
        }
        int[] lo = {Math.min(c[0].getX(), c[1].getX()), Math.min(c[0].getY(), c[1].getY()), Math.min(c[0].getZ(), c[1].getZ())};
        int[] hi = {Math.max(c[0].getX(), c[1].getX()), Math.max(c[0].getY(), c[1].getY()), Math.max(c[0].getZ(), c[1].getZ())};
        if ((long) (hi[0] - lo[0] + 1) * (hi[1] - lo[1] + 1) * (hi[2] - lo[2] + 1) > 1000) {
            p.sendMessage("§cThat's too big for a door (1000 blocks max).");
            return;
        }
        add(p, map, "doors", lo[0] + "," + lo[1] + "," + lo[2] + "," + hi[0] + "," + hi[1] + "," + hi[2] + ";" + price + ";" + zone(args, 5));
        corners.remove(p.getUniqueId());
    }

    private void invite(CommandSender s, String name, boolean add) {
        Player t = name.isEmpty() ? null : Bukkit.getPlayerExact(name);
        String word = add ? "invite" : "uninvite";
        if (t == null) {
            s.sendMessage("§c" + CMD + word + " <player> §7(they need to be on this server)");
            return;
        }
        World w = editing();
        if (!add) {
            if (!invited.remove(t.getUniqueId())) {
                s.sendMessage("§e" + t.getName() + " isn't an invited helper.");
                return;
            }
            if (inEditMap(t) && !t.hasPermission("lettucegames.admin")) {
                plugin.sendToLobby(t);
                t.sendMessage("§eYou're no longer editing the map.");
            }
            syncPerms(t);
            s.sendMessage("§eRemoved " + t.getName() + " from the edit.");
            return;
        }
        if (w == null) {
            s.sendMessage("§cOpen a map first. §7" + CMD + "edit <map>");
            return;
        }
        if (isEditor(t)) {
            s.sendMessage("§e" + t.getName() + " is already editing.");
            return;
        }
        if (busy(t) || plugin.matchFor(t.getWorld()) != null) {
            s.sendMessage("§c" + t.getName() + " is in a game. They need to /leave first.");
            return;
        }
        invited.add(t.getUniqueId());
        plugin.parties().unready(t);
        plugin.resetPlayer(t, GameMode.CREATIVE);
        List<String> spawns = maps.list(w.getName(), "spawns");
        t.teleport(spawns.isEmpty() ? w.getSpawnLocation() : ZombieMaps.read(w, spawns.get(0)));
        syncPerms(t);
        t.sendMessage("§a" + s.getName() + " invited you to edit " + w.getName() + ". §f/leave §ato head back.");
        s.sendMessage("§aBrought " + t.getName() + " in to edit " + w.getName() + ".");
    }

    private void edit(Player p, String name) {
        if (!name.startsWith("zm_") || !name.matches("[a-z0-9_\\-]+")) {
            p.sendMessage("§c" + CMD + "edit <map> §7(a lowercase folder name starting with zm_)");
            return;
        }
        if (busy(p) || plugin.matchFor(p.getWorld()) != null) {
            p.sendMessage("§cLeave your game first.");
            return;
        }
        if (editing() != null && !editing().getName().equals(name)) {
            p.sendMessage("§cSave " + editing().getName() + " first.");
            return;
        }
        if (Bukkit.getWorld(name) == null && !plugin.hasWorldFolder(name)
                && !new File(maps.folder(name)).isDirectory()) {
            p.sendMessage("§cNo world folder called " + name + ".");
            return;
        }
        World w = Bukkit.createWorld(new WorldCreator(name));
        if (w == null) {
            p.sendMessage("§cCouldn't load it. Check the console.");
            return;
        }
        w.setAutoSave(true);
        maps.data.set("editing", name);
        if (!maps.names().contains(name)) maps.data.set(ZombieMaps.key(name, "spawns"), new ArrayList<String>());
        maps.save();
        refreshMenu();
        plugin.parties().unready(p);
        plugin.resetPlayer(p, GameMode.CREATIVE);
        List<String> spawns = maps.list(name, "spawns");
        p.teleport(spawns.isEmpty() ? w.getSpawnLocation() : ZombieMaps.read(w, spawns.get(0)));
        syncPerms(p);
        p.sendMessage("§aEditing " + name + ". §7See §f" + CMD + "help§7, then §f" + CMD + "save§7.");
    }
}
