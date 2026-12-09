package xyz.foldedlettuce.lettucegames.baseball;

import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.Particle;
import org.bukkit.WorldCreator;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Zombie;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerAnimationType;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;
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

/** Everything Baseball, in its own package with a few hooks into the rest of the plugin. */
public class BaseballManager implements Listener {
    private static final String CMD = "/lg baseball ";
    private static final String TAG = BaseballGame.TAG;

    private final LettuceGames plugin;
    private final BaseballMaps maps;
    private final List<BaseballGame> games = new ArrayList<>();
    private final Map<UUID, PermissionAttachment> editPerms = new HashMap<>();
    /** non-admins an admin has let in to help, until they're uninvited, disconnect or the field is saved */
    private final Set<UUID> invited = new HashSet<>();
    /** sample scoreboards from /lg baseball board test */
    private final List<ScoreBoard> samples = new ArrayList<>();

    public BaseballManager(LettuceGames plugin) {
        this.plugin = plugin;
        this.maps = new BaseballMaps(plugin);
        refreshMenu();
        // catches going on or off /duty while standing in the map
        Bukkit.getScheduler().runTaskTimer(plugin, () -> Bukkit.getOnlinePlayers().forEach(this::syncPerms), 40L, 40L);
    }

    private void refreshMenu() {
        List<String> labels = new ArrayList<>(List.of("Random"));
        labels.addAll(maps.names());
        Setting.BB_MAP.options(labels.toArray(new String[0]));
    }

    private BaseballGame gameIn(World w) {
        for (BaseballGame g : games) if (w != null && w.equals(g.world)) return g;
        return null;
    }

    private BaseballGame gameOf(Player p) {
        for (BaseballGame g : games) if (g.has(p.getUniqueId())) return g;
        return null;
    }

    public boolean isGameWorld(World w) {
        return gameIn(w) != null;
    }

    public boolean busy(Player p) {
        return gameOf(p) != null;
    }

    public boolean playing(Player p) {
        BaseballGame g = gameOf(p);
        return g != null && !g.ended();
    }

    /** One line per running game, for /lg list. */
    public List<String> summaries() {
        return games.stream().map(g -> "§cBaseball §7" + g.map + " " + (g.world == null ? "§estarting" : g.status())).toList();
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

    // ------------------------------------------------------------------ games

    private boolean taken(Player p) {
        return busy(p) || inEditMap(p) || plugin.sg().inEditMap(p) || plugin.zombies().inEditMap(p)
                || plugin.zombies().busy(p) || plugin.football().inEditMap(p) || plugin.football().busy(p)
                || plugin.partyGames().busy(p) || plugin.matchFor(p.getWorld()) != null;
    }

    public void start(Party party) {
        List<Player> joining = new ArrayList<>();
        for (Player p : party.online()) {
            if (Party.sittingOut(p.getUniqueId()) || (party.everyone && !party.ready.contains(p.getUniqueId()))) continue;
            if (taken(p)) continue;
            joining.add(p);
        }
        party.ready.clear();
        party.online().forEach(plugin::lobbyItems);
        // admins can test with fewer: a machine pitches to a side with nobody on it
        if (joining.isEmpty() || joining.size() < 3 && joining.stream().noneMatch(plugin::canTest)) {
            party.broadcast("§cBaseball needs at least 3 players.");
            return;
        }
        String map = maps.pick(party.settings.label(Setting.BB_MAP));
        if (map == null) {
            party.broadcast("§cNo baseball field is ready (" + CMD + "list).");
            return;
        }
        double[] speeds = {0.85, 1.0, 1.15}, zones = {0.75, 1.0, 1.3}, powers = {0.8, 1.0, 1.2};
        BaseballGame.Options opt = new BaseballGame.Options(party.settings.get(Setting.BB_INNINGS), party.settings.get(Setting.BB_INFIELD),
                party.settings.get(Setting.BB_OUTFIELD), speeds[party.settings.get(Setting.BB_PITCHSPEED)],
                zones[party.settings.get(Setting.BB_ZONE)], powers[party.settings.get(Setting.BB_POWER)],
                party.settings.get(Setting.BB_CLOCK), party.settings.get(Setting.BB_FORCE) == 1);
        BaseballGame game = new BaseballGame(plugin, this, map, opt);
        List<UUID> ids = new ArrayList<>();
        for (Player p : joining) ids.add(p.getUniqueId());
        // with an odd number, one player plays for both teams
        List<UUID> split = new ArrayList<>(ids);
        if (ids.size() % 2 == 1 && ids.size() >= 3) {
            UUID extra = plugin.teamPicker().role("baseball-shared", ids, 1, Set.of()).get(0);
            game.shared = extra;
            split.remove(extra);
        }
        if (split.size() == 1) {
            game.players.put(split.get(0), Team.RED);
        } else if (split.size() > 1) {
            // mixes people up from recent games so it isn't the same split every time
            Map<UUID, Integer> sides = plugin.teamPicker().split("baseball", split, new HashMap<>());
            for (UUID id : split) game.players.put(id, Team.values()[sides.get(id)]);
        }
        games.add(game);
        load(game, map);
    }

    private void load(BaseballGame game, String map) {
        for (Player p : game.online()) p.sendMessage(TAG + "Loading §f" + map.replace("bb_", "") + "§7...");
        Path from = new File(maps.folder(map)).toPath().toAbsolutePath();
        String name = plugin.worldPrefix() + "bb_" + Long.toString(System.currentTimeMillis() % 1_000_000_000L, 36);
        Path to = from.resolveSibling(name);
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            boolean ok = copy(from, to);
            Bukkit.getScheduler().runTask(plugin, () -> launch(game, map, name, to, ok));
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
            plugin.getLogger().warning("Couldn't copy the baseball field: " + e);
            return false;
        }
    }

    private void launch(BaseballGame game, String map, String name, Path folder, boolean copied) {
        if (!games.contains(game) || game.ended()) {
            plugin.deleteFolder(folder.toFile());
            return;
        }
        List<Player> waiting = new ArrayList<>();
        for (Player p : game.online()) if (plugin.matchFor(p.getWorld()) == null) waiting.add(p);
        game.players.keySet().removeIf(id -> waiting.stream().noneMatch(p -> p.getUniqueId().equals(id)));
        if (game.shared != null && waiting.stream().noneMatch(p -> p.getUniqueId().equals(game.shared))) game.shared = null;
        Diamond diamond = maps.diamond(map);
        BaseballMaps.BoardSpot spot = maps.board(map);
        World w = copied && !waiting.isEmpty() && diamond != null && spot != null ? Bukkit.createWorld(new WorldCreator(name)) : null;
        if (w == null) {
            games.remove(game);
            plugin.deleteFolder(folder.toFile());
            waiting.forEach(p -> {
                p.sendMessage(TAG + "§cCouldn't start the game.");
                plugin.lobbyItems(p);
            });
            return;
        }
        w.setAutoSave(false);
        // Peaceful would despawn the base-runner zombies the instant they spawn (they have no AI goals, so Normal is harmless)
        w.setDifficulty(org.bukkit.Difficulty.NORMAL);
        w.setTime(6000);
        w.setStorm(false);
        hold(w, spot);
        game.world = w;
        try {
            game.begin(diamond, spot, maps.scales(map), waiting);
        } catch (RuntimeException e) {
            plugin.getLogger().severe("Baseball failed to start, check baseball.yml: " + e);
            e.printStackTrace();
            game.stop();
            close(game);
        }
    }

    /** Keeps the chunks around the scoreboard loaded so its displays stay there for everyone. */
    private void hold(World w, BaseballMaps.BoardSpot b) {
        int cx = (int) Math.floor(b.x()) >> 4, cz = (int) Math.floor(b.z()) >> 4;
        for (int x = cx - 2; x <= cx + 2; x++) for (int z = cz - 2; z <= cz + 2; z++) w.addPluginChunkTicket(x, z, plugin);
    }

    void close(BaseballGame game) {
        games.remove(game);
        World w = game.world;
        if (w == null) return;
        for (Player p : new ArrayList<>(w.getPlayers())) {
            game.release(p);
            plugin.sendToLobby(p);
        }
        game.stop();
        game.players.clear();
        File folder = w.getWorldFolder();
        if (Bukkit.unloadWorld(w, false)) {
            Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> plugin.deleteFolder(folder));
        } else {
            plugin.getLogger().warning("Couldn't unload " + w.getName());
        }
    }

    public void shutdown() {
        samples.forEach(ScoreBoard::remove);
        samples.clear();
        for (BaseballGame g : new ArrayList<>(games)) {
            g.stop();
            if (g.world == null) continue;
            for (Player p : new ArrayList<>(g.world.getPlayers())) {
                g.release(p);
                p.getInventory().clear();
                p.teleport(plugin.lobby());
            }
            File folder = g.world.getWorldFolder();
            Bukkit.unloadWorld(g.world, false);
            plugin.deleteFolder(folder);
        }
        games.clear();
    }

    /** /leave, AFK and admin sit-outs. True if they were in a game or the field editor. */
    public boolean leave(Player p) {
        BaseballGame g = gameOf(p);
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
        BaseballGame g = gameOf(p);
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
        BaseballGame g = gameOf(p);
        if (g != null) g.remove(p);
        invited.remove(p.getUniqueId());
        PermissionAttachment a = editPerms.remove(p.getUniqueId());
        if (a != null) p.removeAttachment(a);
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onInteract(PlayerInteractEvent e) {
        Player p = e.getPlayer();
        BaseballGame g = gameIn(p.getWorld());
        if (g == null || e.getAction() == Action.PHYSICAL) return;
        if (g.isBatter(p)) {
            // the batter has to be able to draw the bow, so only block what the click would do to the world
            e.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);
        } else {
            e.setCancelled(true);
        }
        if (e.getHand() != EquipmentSlot.HAND) return;
        if (e.getAction() == Action.RIGHT_CLICK_AIR || e.getAction() == Action.RIGHT_CLICK_BLOCK) g.rightClick(p);
    }

    @EventHandler
    public void onInteractEntity(PlayerInteractEntityEvent e) {
        if (!isGameWorld(e.getPlayer().getWorld())) return;
        e.setCancelled(true);
        if (e.getHand() == EquipmentSlot.HAND) gameIn(e.getPlayer().getWorld()).rightClick(e.getPlayer());
    }

    /** Left clicks arrive as arm swings. The timing matters, so it's handled right away. */
    @EventHandler
    public void onSwing(PlayerAnimationEvent e) {
        Player p = e.getPlayer();
        BaseballGame g = gameIn(p.getWorld());
        if (g == null || e.getAnimationType() != PlayerAnimationType.ARM_SWING) return;
        g.leftClick(p);
    }

    /** The batter's arrows are what hits the ball, so each one is tracked. */
    @EventHandler
    public void onShoot(EntityShootBowEvent e) {
        if (!(e.getEntity() instanceof Player p) || !(e.getProjectile() instanceof AbstractArrow arrow)) return;
        BaseballGame g = gameIn(p.getWorld());
        if (g != null) g.arrowShot(p, arrow);
    }

    @EventHandler
    public void onArrowHit(ProjectileHitEvent e) {
        BaseballGame g = gameIn(e.getEntity().getWorld());
        if (g == null || !(e.getEntity() instanceof AbstractArrow arrow)) return;
        // arrows fly through people, they only matter against the ball
        if (e.getHitEntity() != null) {
            e.setCancelled(true);
            return;
        }
        g.arrowLanded(arrow);
    }

    /** Punching is how fielders tag runners. Nobody gets hurt in baseball. */
    @EventHandler(priority = EventPriority.LOW)
    public void onPunch(EntityDamageByEntityEvent e) {
        BaseballGame g = gameIn(e.getEntity().getWorld());
        if (g == null) return;
        e.setCancelled(true);
        if (e.getDamager() instanceof Player p) g.tag(p, e.getEntity());
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onDamage(EntityDamageEvent e) {
        if (!isGameWorld(e.getEntity().getWorld())) return;
        if (e.getEntity() instanceof Zombie) {
            e.setCancelled(true);
            return;
        }
        if (!(e.getEntity() instanceof Player p)) return;
        e.setCancelled(true);
        if (e.getCause() == EntityDamageEvent.DamageCause.VOID) p.teleport(p.getWorld().getSpawnLocation());
    }

    @EventHandler
    public void onDrop(PlayerDropItemEvent e) {
        if (isGameWorld(e.getPlayer().getWorld())) e.setCancelled(true);
    }

    @EventHandler
    public void onSwap(PlayerSwapHandItemsEvent e) {
        if (isGameWorld(e.getPlayer().getWorld())) e.setCancelled(true);
    }

    @EventHandler
    public void onInventory(InventoryClickEvent e) {
        if (isGameWorld(e.getWhoClicked().getWorld())) e.setCancelled(true);
    }

    @EventHandler
    public void onFood(FoodLevelChangeEvent e) {
        if (isGameWorld(e.getEntity().getWorld())) e.setCancelled(true);
    }

    @EventHandler
    public void onSpawn(CreatureSpawnEvent e) {
        if (e.getSpawnReason() != CreatureSpawnEvent.SpawnReason.CUSTOM && isGameWorld(e.getLocation().getWorld())) {
            e.setCancelled(true);
        }
    }

    // ------------------------------------------------------------------ /lg baseball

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
        s.sendMessage("§c§lBaseball field setup");
        s.sendMessage(c + "edit <map> §7- open a field (world folder name starting with bb_)");
        s.sendMessage(c + "preset stadium §7- fill in every spot for the Optimistic Gamer stadium (the download's world folder)");
        s.sendMessage(c + "set <home|first|second|third|mound|bench> [x y z] §7- stand on the spot, or give coordinates (bench is optional)");
        s.sendMessage(c + "set board [x y z yaw] §7- stand where the middle of the scoreboard goes, facing the way it should face");
        s.sendMessage(c + "spawn <batter|bench|catcher|first-base|second-base|shortstop|third-base|left-field|center-field|right-field> [x y z] §7- where that player spawns (defaults are worked out from the bases)");
        s.sendMessage(c + "spawn clear <name> §7- go back to the default for a spawn");
        s.sendMessage(c + "spawn list §7- the spawns that are set");
        s.sendMessage(c + "wall radius <blocks> §7- outfield wall as an arc this far from home plate");
        s.sendMessage(c + "wall add [x z] §7- add a fence point (foul pole to foul pole, in order). Overrides the arc where it covers");
        s.sendMessage(c + "wall undo §7- remove the last fence point");
        s.sendMessage(c + "wall clear §7- remove all fence points");
        s.sendMessage(c + "wall height <blocks> §7- a ball above this over the wall is a home run, under it bounces back");
        s.sendMessage(c + "wall info §7- what the wall is set to");
        s.sendMessage(c + "zone <width> <low> <high> §7- strike zone size, height above home plate (default from config)");
        s.sendMessage(c + "zone reset §7- back to the config size");
        s.sendMessage(c + "show [seconds] §7- draw the foul lines, wall and strike zone with particles (only you see them)");
        s.sendMessage(c + "board size <width> <height> §7- size of the scoreboard wall in blocks");
        s.sendMessage(c + "board scale <score> <info> §7- text size of the score and the batter/pitcher line");
        s.sendMessage(c + "board test §7- show sample text on the scoreboard for a minute (run again to refresh)");
        s.sendMessage(c + "invite <player> §7- bring someone in to help edit (WorldEdit, game modes, these commands)");
        s.sendMessage(c + "uninvite <player> §7- remove a helper");
        s.sendMessage(c + "check [map] §7- what's still missing");
        s.sendMessage(c + "list §7- fields and whether they're ready");
        s.sendMessage(c + "save §7- save and close the field");
        s.sendMessage(c + "remove <map> §7- take a field off the list");
        s.sendMessage(c + "end §7- end every baseball game");
    }

    /** Tab completion, args as typed after /lg. */
    public List<String> complete(String[] args) {
        List<String> out = new ArrayList<>();
        String sub = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
        String what = args.length > 2 ? args[2].toLowerCase(Locale.ROOT) : "";
        if (args.length == 2) {
            out.addAll(List.of("edit", "preset", "set", "spawn", "wall", "zone", "show", "board", "invite", "uninvite", "check", "list", "save", "remove", "end", "help"));
        } else if (args.length == 3) {
            if (sub.equals("set")) {
                out.addAll(BaseballMaps.POINTS);
                out.add(BaseballMaps.BENCH);
                out.add("board");
            }
            if (sub.equals("board")) out.addAll(List.of("size", "scale", "test"));
            if (sub.equals("spawn")) {
                out.addAll(BaseballMaps.SPAWNS);
                out.addAll(List.of("clear", "list"));
            }
            if (sub.equals("wall")) out.addAll(List.of("radius", "add", "undo", "clear", "height", "info"));
            if (sub.equals("zone")) out.addAll(List.of("1.4", "reset"));
            if (sub.equals("show")) out.addAll(List.of("20", "60", "120"));
            if (sub.equals("preset")) out.add("stadium");
            if (sub.equals("invite")) Bukkit.getOnlinePlayers().forEach(o -> {
                if (!isEditor(o)) out.add(o.getName());
            });
            if (sub.equals("uninvite")) Bukkit.getOnlinePlayers().forEach(o -> {
                if (invited.contains(o.getUniqueId())) out.add(o.getName());
            });
            if (sub.equals("check") || sub.equals("remove") || sub.equals("edit")) out.addAll(maps.names());
            if (sub.equals("edit")) {
                for (String n : plugin.worldFolders("bb_")) if (!out.contains(n)) out.add(n);
            }
        } else if (sub.equals("set") && args.length >= 4 && args.length <= 7 && (what.equals("board") || BaseballMaps.POINTS.contains(what) || what.equals(BaseballMaps.BENCH))) {
            // coordinates are typed by hand, nothing to suggest
            return List.of();
        } else if (sub.equals("spawn") && args.length == 4 && what.equals("clear")) {
            out.addAll(BaseballMaps.SPAWNS);
        } else if (sub.equals("spawn") && args.length >= 4 && args.length <= 6 && BaseballMaps.SPAWNS.contains(what)) {
            // coordinates are typed by hand, nothing to suggest
            return List.of();
        } else if (sub.equals("wall") && what.equals("add") && (args.length == 4 || args.length == 5)) {
            return List.of();
        } else if (sub.equals("wall") && what.equals("radius") && args.length == 4) {
            out.addAll(List.of("120", "150", "175", "200"));
        } else if (sub.equals("wall") && what.equals("height") && args.length == 4) {
            out.addAll(List.of("3", "4", "6"));
        } else if (sub.equals("zone") && args.length == 3 + 1 && !what.equals("reset")) {
            out.addAll(List.of("0.45", "0.6"));
        } else if (sub.equals("zone") && args.length == 5 && !what.equals("reset")) {
            out.addAll(List.of("1.75", "1.9"));
        } else if (sub.equals("board") && args.length == 4 && what.equals("size")) {
            out.addAll(List.of("44", "40", "30"));
        } else if (sub.equals("board") && args.length == 5 && what.equals("size")) {
            out.addAll(List.of("27", "24", "20"));
        } else if (sub.equals("board") && what.equals("scale") && (args.length == 4 || args.length == 5)) {
            out.addAll(args.length == 4 ? List.of("6", "8", "10", "12") : List.of("2", "3.5", "5"));
        }
        String typed = args[args.length - 1].toLowerCase(Locale.ROOT);
        out.removeIf(o -> !o.toLowerCase(Locale.ROOT).startsWith(typed));
        return out;
    }

    private void describe(CommandSender s, String n) {
        List<String> missing = maps.problems(n);
        s.sendMessage("§f" + n + (missing.isEmpty() ? " §aready" : " §enot ready: " + String.join(", ", missing)));
    }

    public void command(CommandSender s, String[] args) {
        String sub = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "help";
        String arg = args.length > 2 ? args[2] : "";
        switch (sub) {
            case "list" -> {
                if (maps.names().isEmpty()) s.sendMessage("§eNo fields yet. " + CMD + "edit <bb_folder>");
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
                for (BaseballGame g : new ArrayList<>(games)) g.end("Ended by an admin.");
                return;
            }
            case "invite", "uninvite" -> {
                invite(s, arg, sub.equals("invite"));
                return;
            }
            case "edit", "set", "save", "preset", "board", "spawn", "wall", "zone", "show" -> {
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
        if (sub.equals("edit")) {
            edit(p, arg);
            return;
        }
        World w = editing();
        if (w == null || !p.getWorld().equals(w)) {
            p.sendMessage("§cStand in the open field first (" + CMD + "edit <map>).");
            return;
        }
        String map = w.getName();
        switch (sub) {
            case "save" -> save(p, w, map);
            case "preset" -> {
                if (!arg.equalsIgnoreCase("stadium")) {
                    p.sendMessage("§c" + CMD + "preset stadium");
                    return;
                }
                maps.applyStadiumPreset(map);
                Location spawn = maps.diamond(map).batter(w);
                w.setSpawnLocation(spawn);
                maps.save();
                p.sendMessage("§aFilled in the bases, the mound and the scoreboard. §7Try §f" + CMD + "board test§7.");
                describe(p, map);
            }
            case "set" -> set(p, w, map, args);
            case "board" -> board(p, w, map, args);
            case "spawn" -> spawn(p, map, args);
            case "wall" -> wall(p, map, args);
            case "zone" -> zone(p, map, args);
            case "show" -> show(p, map, args);
            default -> help(p);
        }
    }

    private void save(Player p, World w, String map) {
        w.save();
        maps.data.set(BaseballMaps.key(map, "folder"), w.getWorldFolder().getAbsolutePath());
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
    }

    private static Double number(String s) {
        try {
            return Double.parseDouble(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private void set(Player p, World w, String map, String[] args) {
        String what = args.length > 2 ? args[2].toLowerCase(Locale.ROOT) : "";
        if (what.equals("board")) {
            Location l = p.getLocation();
            double x = l.getX(), y = l.getY(), z = l.getZ(), yaw = l.getYaw();
            if (args.length >= 7) {
                Double[] n = {number(args[3]), number(args[4]), number(args[5]), number(args[6])};
                if (n[0] == null || n[1] == null || n[2] == null || n[3] == null) {
                    p.sendMessage("§c" + CMD + "set board [x y z yaw]");
                    return;
                }
                x = n[0];
                y = n[1];
                z = n[2];
                yaw = n[3];
            } else if (args.length != 3) {
                p.sendMessage("§c" + CMD + "set board [x y z yaw]");
                return;
            }
            BaseballMaps.BoardSpot old = maps.board(map);
            maps.setBoard(map, new BaseballMaps.BoardSpot(x, y, z, (float) yaw, old == null ? 40 : old.width(), old == null ? 24 : old.height()));
            maps.save();
            p.sendMessage("§aSet the scoreboard. §7Size §f" + (old == null ? "40x24" : old.width() + "x" + old.height()) + "§7, change it with §f" + CMD + "board size <w> <h>§7.");
            describe(p, map);
            return;
        }
        if (!BaseballMaps.POINTS.contains(what) && !what.equals(BaseballMaps.BENCH)) {
            help(p);
            return;
        }
        Location l = p.getLocation();
        double x = Math.floor(l.getX()) + 0.5, y = l.getY(), z = Math.floor(l.getZ()) + 0.5;
        if (args.length >= 6) {
            Double nx = number(args[3]), ny = number(args[4]), nz = number(args[5]);
            if (nx == null || ny == null || nz == null) {
                p.sendMessage("§c" + CMD + "set " + what + " [x y z]");
                return;
            }
            x = nx;
            y = ny;
            z = nz;
        } else if (args.length != 3) {
            p.sendMessage("§c" + CMD + "set " + what + " [x y z]");
            return;
        }
        maps.setPoint(map, what, x, y, z);
        if (what.equals("home")) w.setSpawnLocation((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
        maps.save();
        p.sendMessage("§aSet " + what + ".");
        describe(p, map);
    }

    private void board(Player p, World w, String map, String[] args) {
        String what = args.length > 2 ? args[2].toLowerCase(Locale.ROOT) : "";
        BaseballMaps.BoardSpot b = maps.board(map);
        if (b == null) {
            p.sendMessage("§cSet the scoreboard first (" + CMD + "set board).");
            return;
        }
        switch (what) {
            case "size" -> {
                Double width = args.length > 4 ? number(args[3]) : null, height = args.length > 4 ? number(args[4]) : null;
                if (width == null || height == null || width < 4 || height < 4) {
                    p.sendMessage("§c" + CMD + "board size <width> <height>");
                    return;
                }
                maps.setBoard(map, new BaseballMaps.BoardSpot(b.x(), b.y(), b.z(), b.yaw(), width, height));
                maps.save();
                p.sendMessage("§aScoreboard is " + width + "x" + height + " blocks. §7The displays sit relative to it, so run §f" + CMD + "board test§7.");
            }
            case "scale" -> {
                Double score = args.length > 4 ? number(args[3]) : null, info = args.length > 4 ? number(args[4]) : null;
                if (score == null || info == null || score <= 0 || info <= 0) {
                    p.sendMessage("§c" + CMD + "board scale <score> <info>");
                    return;
                }
                maps.setScales(map, score, info);
                maps.save();
                p.sendMessage("§aText sizes set. §7Run §f" + CMD + "board test§7 to see them.");
            }
            case "test" -> {
                samples.forEach(ScoreBoard::remove);
                samples.clear();
                hold(w, b);
                float[] sc = maps.scales(map);
                ScoreBoard test = new ScoreBoard(w, b, sc[0], sc[1]);
                test.update(Team.RED.color + "§lRED §f§l3 §8§l- §f§l1 " + Team.BLUE.color + "§lBLUE\n§e§lTOP 4 §8§l| §c§lOUTS §f§l2\n§a§lBALLS §f§l2 §8§l| §e§lSTRIKES §f§l1",
                        "§7At bat §fFoldedLettuce   §7Pitching §fMachine\n§7On base §e1B §8" + "2B §e3B");
                samples.add(test);
                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    test.remove();
                    samples.remove(test);
                }, 1200L);
                p.sendMessage("§aSample scoreboard up for a minute. §7If it's invisible from far away, raise entity-tracking-range.display in spigot.yml.");
            }
            default -> help(p);
        }
    }

    private void spawn(Player p, String map, String[] args) {
        String what = args.length > 2 ? args[2].toLowerCase(Locale.ROOT) : "";
        if (what.equals("list")) {
            StringBuilder sb = new StringBuilder();
            for (String n : BaseballMaps.SPAWNS) {
                Vector v = maps.spawn(map, n);
                if (v != null) sb.append("§f").append(n).append(" §8(").append((int) v.getX()).append(' ').append((int) v.getY()).append(' ').append((int) v.getZ()).append(")§7, ");
            }
            p.sendMessage(sb.length() == 0 ? "§7No spawns set, they're all worked out from the bases." : "§7Set: " + sb.substring(0, sb.length() - 2));
            return;
        }
        if (what.equals("clear")) {
            String n = args.length > 3 ? args[3].toLowerCase(Locale.ROOT) : "";
            if (!BaseballMaps.SPAWNS.contains(n)) {
                p.sendMessage("§c" + CMD + "spawn clear <name>");
                return;
            }
            maps.clearSpawn(map, n);
            maps.save();
            p.sendMessage("§aCleared " + n + ", it's back to the default.");
            return;
        }
        if (!BaseballMaps.SPAWNS.contains(what)) {
            help(p);
            return;
        }
        Location l = p.getLocation();
        double x = Math.floor(l.getX()) + 0.5, y = l.getY(), z = Math.floor(l.getZ()) + 0.5;
        if (args.length >= 6) {
            Double nx = number(args[3]), ny = number(args[4]), nz = number(args[5]);
            if (nx == null || ny == null || nz == null) {
                p.sendMessage("§c" + CMD + "spawn " + what + " [x y z]");
                return;
            }
            x = nx;
            y = ny;
            z = nz;
        } else if (args.length != 3) {
            p.sendMessage("§c" + CMD + "spawn " + what + " [x y z]");
            return;
        }
        maps.setSpawn(map, what, x, y, z);
        maps.save();
        p.sendMessage("§aSet the " + what + " spawn.");
    }

    private void wall(Player p, String map, String[] args) {
        String what = args.length > 2 ? args[2].toLowerCase(Locale.ROOT) : "";
        switch (what) {
            case "radius" -> {
                Double r = args.length > 3 ? number(args[3]) : null;
                if (r == null || r < 20) {
                    p.sendMessage("§c" + CMD + "wall radius <blocks> §7(at least 20)");
                    return;
                }
                maps.setWallRadius(map, r);
                maps.save();
                p.sendMessage("§aThe wall is an arc " + r + " blocks from home plate. §7Check it with §f" + CMD + "show§7.");
            }
            case "height" -> {
                Double h = args.length > 3 ? number(args[3]) : null;
                if (h == null || h < 1) {
                    p.sendMessage("§c" + CMD + "wall height <blocks> §7(at least 1)");
                    return;
                }
                maps.setWallHeight(map, h);
                maps.save();
                p.sendMessage("§aBalls higher than " + h + " blocks over home plate's level clear the wall.");
            }
            case "add" -> {
                double x = p.getLocation().getX(), z = p.getLocation().getZ();
                if (args.length >= 5) {
                    Double nx = number(args[3]), nz = number(args[4]);
                    if (nx == null || nz == null) {
                        p.sendMessage("§c" + CMD + "wall add [x z]");
                        return;
                    }
                    x = nx;
                    z = nz;
                } else if (args.length != 3) {
                    p.sendMessage("§c" + CMD + "wall add [x z]");
                    return;
                }
                List<Vector> pts = maps.wallPoints(map);
                pts.add(new Vector(x, 0, z));
                maps.setWallPoints(map, pts);
                maps.save();
                p.sendMessage("§aFence point " + pts.size() + " added. §7It takes at least 2 in order from one foul pole to the other.");
            }
            case "undo" -> {
                List<Vector> pts = maps.wallPoints(map);
                if (pts.isEmpty()) {
                    p.sendMessage("§eNo fence points.");
                    return;
                }
                pts.remove(pts.size() - 1);
                maps.setWallPoints(map, pts);
                maps.save();
                p.sendMessage("§aRemoved the last one, " + pts.size() + " left.");
            }
            case "clear" -> {
                maps.setWallPoints(map, List.of());
                maps.save();
                p.sendMessage("§aFence points cleared, the arc is used again.");
            }
            case "info" -> {
                Diamond d = maps.diamond(map);
                if (d == null) {
                    p.sendMessage("§cSet the bases and the mound first.");
                    return;
                }
                int n = maps.wallPoints(map).size();
                p.sendMessage("§7Wall: §f" + (n >= 2 ? n + " fence points, the arc fills any gaps" : "arc") + " §8• §7arc radius §f"
                        + Math.round(d.wallAt(d.forward.getX(), d.forward.getZ())[0]) + " §8• §7home run height §f" + d.wallHeight);
            }
            default -> help(p);
        }
    }

    private void zone(Player p, String map, String[] args) {
        if (args.length > 2 && args[2].equalsIgnoreCase("reset")) {
            maps.clearZone(map);
            maps.save();
            p.sendMessage("§aThe strike zone is back to the config size.");
            return;
        }
        Double w = args.length > 4 ? number(args[2]) : null, lo = args.length > 4 ? number(args[3]) : null, hi = args.length > 4 ? number(args[4]) : null;
        if (w == null || lo == null || hi == null || w < 0.3 || lo < 0 || hi <= lo + 0.2) {
            p.sendMessage("§c" + CMD + "zone <width> <low> <high> §7(blocks above home plate, like 1.4 0.45 1.75)");
            return;
        }
        maps.setZone(map, w, lo, hi);
        maps.save();
        p.sendMessage("§aStrike zone: " + w + " wide, from " + lo + " to " + hi + " blocks up. §7See it with §f" + CMD + "show§7.");
    }

    /** Draws the foul lines (white), the wall (orange) and the strike zone (aqua) for whoever asked. */
    private void show(Player p, String map, String[] args) {
        Diamond d = maps.diamond(map);
        if (d == null) {
            p.sendMessage("§cSet home, the bases and the mound first.");
            return;
        }
        Double secs = args.length > 2 ? number(args[2]) : Double.valueOf(20);
        if (secs == null || secs < 1) {
            p.sendMessage("§c" + CMD + "show [seconds]");
            return;
        }
        final int ticks = (int) (Math.min(secs, 120) * 20);
        World w = p.getWorld();
        List<Location> lines = new ArrayList<>(), wall = new ArrayList<>(), zone = new ArrayList<>();
        double y = d.home.getY() + 0.2;
        for (Vector base : new Vector[]{d.first, d.third}) {
            double dx = base.getX() - d.home.getX(), dz = base.getZ() - d.home.getZ();
            double len = d.wallAt(dx, dz)[0], n = Math.hypot(dx, dz);
            for (double t = 0; t <= len; t += 2) lines.add(new Location(w, d.home.getX() + dx / n * t, y, d.home.getZ() + dz / n * t));
        }
        double a1 = Math.atan2(d.first.getZ() - d.home.getZ(), d.first.getX() - d.home.getX());
        double a3 = Math.atan2(d.third.getZ() - d.home.getZ(), d.third.getX() - d.home.getX());
        double sweep = a3 - a1;
        while (sweep > Math.PI) sweep -= 2 * Math.PI;
        while (sweep < -Math.PI) sweep += 2 * Math.PI;
        for (int i = 0; i <= 90; i++) {
            double a = a1 + sweep * i / 90.0, ux = Math.cos(a), uz = Math.sin(a);
            double r = d.wallAt(ux, uz)[0];
            for (double h : new double[]{0.2, d.wallHeight})
                wall.add(new Location(w, d.home.getX() + ux * r, d.home.getY() + h, d.home.getZ() + uz * r));
        }
        double hw = d.zoneWidth / 2;
        for (int i = 0; i <= 8; i++) {
            double lat = -hw + d.zoneWidth * i / 8.0;
            for (double h : new double[]{d.zoneLow, d.zoneHigh})
                zone.add(new Location(w, d.home.getX() + d.right.getX() * lat, d.home.getY() + h, d.home.getZ() + d.right.getZ() * lat));
        }
        for (int i = 0; i <= 6; i++) {
            double h = d.zoneLow + (d.zoneHigh - d.zoneLow) * i / 6.0;
            for (double lat : new double[]{-hw, hw})
                zone.add(new Location(w, d.home.getX() + d.right.getX() * lat, d.home.getY() + h, d.home.getZ() + d.right.getZ() * lat));
        }
        Particle.DustOptions white = new Particle.DustOptions(Color.WHITE, 1.6f), orange = new Particle.DustOptions(Color.ORANGE, 1.6f),
                aqua = new Particle.DustOptions(Color.AQUA, 1.0f);
        new BukkitRunnable() {
            int left = ticks;

            @Override
            public void run() {
                if (left <= 0 || !p.isOnline() || !p.getWorld().equals(w)) {
                    cancel();
                    return;
                }
                left -= 10;
                for (Location l : lines) p.spawnParticle(Particle.DUST, l, 1, 0, 0, 0, 0, white);
                for (Location l : wall) p.spawnParticle(Particle.DUST, l, 1, 0, 0, 0, 0, orange);
                for (Location l : zone) p.spawnParticle(Particle.DUST, l, 1, 0, 0, 0, 0, aqua);
            }
        }.runTaskTimer(plugin, 0L, 10L);
        p.sendMessage("§aShowing the §ffoul lines§a, §6wall§a and §bstrike zone§a for " + Math.min(secs, 120) + "s. §7Run §f" + CMD + "show§7 again if you change something.");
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
                t.sendMessage("§eYou're no longer editing the field.");
            }
            syncPerms(t);
            s.sendMessage("§eRemoved " + t.getName() + " from the edit.");
            return;
        }
        if (w == null) {
            s.sendMessage("§cOpen a field first. §7" + CMD + "edit <map>");
            return;
        }
        if (isEditor(t)) {
            s.sendMessage("§e" + t.getName() + " is already editing.");
            return;
        }
        if (taken(t)) {
            s.sendMessage("§c" + t.getName() + " is in a game or editing another map. They need to /leave first.");
            return;
        }
        invited.add(t.getUniqueId());
        plugin.parties().unready(t);
        plugin.resetPlayer(t, GameMode.CREATIVE);
        t.teleport(w.getSpawnLocation());
        syncPerms(t);
        t.sendMessage("§a" + s.getName() + " invited you to edit " + w.getName() + ". §f/leave §ato head back.");
        s.sendMessage("§aBrought " + t.getName() + " in to edit " + w.getName() + ".");
    }

    private void edit(Player p, String name) {
        if (!name.startsWith("bb_") || !name.matches("[a-z0-9_\\-]+")) {
            p.sendMessage("§c" + CMD + "edit <map> §7(a lowercase folder name starting with bb_)");
            return;
        }
        if (taken(p) && !inEditMap(p)) {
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
        if (!maps.names().contains(name)) maps.data.set(BaseballMaps.key(name, "folder"), "");
        maps.save();
        refreshMenu();
        plugin.parties().unready(p);
        plugin.resetPlayer(p, GameMode.CREATIVE);
        p.teleport(w.getSpawnLocation());
        syncPerms(p);
        p.sendMessage("§aEditing " + name + ". §7See §f" + CMD + "help§7, then §f" + CMD + "save§7.");
    }
}
