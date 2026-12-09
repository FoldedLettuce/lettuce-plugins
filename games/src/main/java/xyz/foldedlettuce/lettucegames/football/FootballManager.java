package xyz.foldedlettuce.lettucegames.football;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.entity.Snowball;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerAnimationType;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.BoundingBox;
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
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

/** Everything Football, in its own package with a few hooks into the rest of the plugin. */
public class FootballManager implements Listener, TabExecutor {
    private static final String CMD = "/lg football ";

    private final LettuceGames plugin;
    private final FootballMaps maps;
    final NamespacedKey actionKey;
    final FootballPack pack;
    private final List<FootballGame> games = new ArrayList<>();
    private final Map<UUID, PermissionAttachment> editPerms = new HashMap<>();
    private final Map<UUID, Team> picks = new HashMap<>();
    private final Map<UUID, Long> clicked = new HashMap<>();

    public FootballManager(LettuceGames plugin) {
        this.plugin = plugin;
        this.maps = new FootballMaps(plugin);
        this.pack = new FootballPack(plugin);
        this.actionKey = new NamespacedKey(plugin, "fb_action");
        refreshMenu();
        // catches going on or off /duty while standing in the map
        Bukkit.getScheduler().runTaskTimer(plugin, () -> Bukkit.getOnlinePlayers().forEach(this::syncPerms), 40L, 40L);
    }

    private void refreshMenu() {
        List<String> labels = new ArrayList<>(List.of("Random"));
        labels.addAll(maps.names());
        Setting.FB_MAP.options(labels.toArray(new String[0]));
    }

    private FootballGame gameIn(World w) {
        for (FootballGame g : games) if (w != null && w.equals(g.world)) return g;
        return null;
    }

    private FootballGame gameOf(Player p) {
        for (FootballGame g : games) if (g.players.containsKey(p.getUniqueId())) return g;
        return null;
    }

    public boolean isGameWorld(World w) {
        return gameIn(w) != null;
    }

    public boolean busy(Player p) {
        return gameOf(p) != null;
    }

    public boolean playing(Player p) {
        FootballGame g = gameOf(p);
        return g != null && !g.ended();
    }

    /** One line per running game, for /lg list. */
    public List<String> summaries() {
        return games.stream().map(g -> "§aFootball §7" + g.map + " " + (g.world == null ? "§estarting" : g.status())).toList();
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

    /** non-admins an admin has let in to help, until they're uninvited, disconnect or the field is saved */
    private final Set<UUID> invited = new java.util.HashSet<>();

    // ------------------------------------------------------------------ games

    public void start(Party party) {
        List<Player> joining = new ArrayList<>();
        for (Player p : party.online()) {
            if (Party.sittingOut(p.getUniqueId()) || (party.everyone && !party.ready.contains(p.getUniqueId()))) continue;
            if (busy(p) || inEditMap(p) || plugin.sg().inEditMap(p) || plugin.zombies().inEditMap(p)
                    || plugin.zombies().busy(p) || plugin.matchFor(p.getWorld()) != null) continue;
            if (plugin.partyGames().busy(p) || plugin.baseball().busy(p) || plugin.baseball().inEditMap(p)) continue;
            joining.add(p);
        }
        party.ready.clear();
        party.online().forEach(plugin::lobbyItems);
        // two players, or an admin on their own, get offensive practice. three or more is a real game
        boolean practice = joining.size() <= 2;
        if (joining.isEmpty() || joining.size() == 1 && !plugin.canTest(joining.get(0))) {
            party.broadcast("§cFootball needs at least 2 players.");
            return;
        }
        String map = maps.pick(party.settings.label(Setting.FB_MAP));
        if (map == null) {
            party.broadcast("§cNo football field is ready (" + CMD + "list).");
            return;
        }
        FootballGame game = new FootballGame(plugin, this, map, party.settings.get(Setting.FB_HALF) * 60,
                party.settings.get(Setting.FB_SPEED) == 1, party.settings.get(Setting.FB_CLOCK),
                party.settings.get(Setting.FB_PI) == 1, party.settings.get(Setting.FB_SACK));
        game.practice = practice;
        game.batDown = party.settings.get(Setting.FB_SWAT) == 1;
        game.starters = joining.size();
        matchup(game, joining);
        if (practice) joining.forEach(p -> game.players.put(p.getUniqueId(), game.sideA));
        else split(game, joining);
        games.add(game);
        joining.forEach(pack::offer);
        long wait = Math.max(0, plugin.getConfig().getInt("football.resource-pack.wait-seconds", 60));
        awaitPack(game, map, System.currentTimeMillis() + wait * 1000);
    }

    /**
     * Just the show: loads a field, lifts everyone on the server who isn't in a game or editing a map into the sky
     * box, plays a halftime show and sends them back when it's over. Nothing counts toward stats.
     */
    private void preview(Player starter, String act) {
        List<Player> watching = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            boolean taken = busy(p) || inEditMap(p) || plugin.sg().inEditMap(p) || plugin.zombies().inEditMap(p)
                    || plugin.zombies().busy(p) || plugin.matchFor(p.getWorld()) != null;
            if (!taken) watching.add(p);
        }
        if (!watching.contains(starter)) {
            starter.sendMessage("§cLeave what you're in first.");
            return;
        }
        String map = maps.pick("");
        if (map == null) {
            starter.sendMessage("§cNo football field is ready (" + CMD + "list).");
            return;
        }
        FootballGame game = new FootballGame(plugin, this, map, 300, false, 0, false, 5);
        game.practice = true;
        game.starters = watching.size();
        game.preview = act;
        for (Player p : watching) {
            game.players.put(p.getUniqueId(), game.sideA);
            p.sendMessage(FootballGame.TAG + (p.equals(starter) ? "Loading" : starter.getName() + " is starting a show. Loading")
                    + " a field for the §f" + act + " §7halftime show...");
            // everyone on the server gets pulled into a show, so don't kick anyone who skips the pack
            pack.offer(p, false);
        }
        games.add(game);
        long wait = Math.max(0, plugin.getConfig().getInt("football.resource-pack.wait-seconds", 60));
        awaitPack(game, map, System.currentTimeMillis() + wait * 1000);
    }

    /** Teleporting closes the pack prompt, so nobody moves until everyone has answered or time runs out. */
    private void awaitPack(FootballGame game, String map, long deadline) {
        if (!games.contains(game) || game.ended()) return;
        List<Player> waiting = pack.waitingOn(game.online());
        long left = (deadline - System.currentTimeMillis() + 999) / 1000;
        if (!waiting.isEmpty() && left > 0) {
            String who = String.join(", ", waiting.stream().map(Player::getName).toList());
            game.online().forEach(p -> p.sendActionBar("§eWaiting on the football pack: §f" + who + " §7(" + left + "s)"));
            Bukkit.getScheduler().runTaskLater(plugin, () -> awaitPack(game, map, deadline), 10L);
            return;
        }
        load(game, map);
    }

    private void load(FootballGame game, String map) {
        for (Player p : game.online()) p.sendMessage(FootballGame.TAG + "Loading §f" + map + "§7...");
        Path from = new File(maps.folder(map)).toPath().toAbsolutePath();
        String name = plugin.worldPrefix() + "fb_" + Long.toString(System.currentTimeMillis() % 1_000_000_000L, 36);
        Path to = from.resolveSibling(name);
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            boolean ok = copy(from, to);
            Bukkit.getScheduler().runTask(plugin, () -> launch(game, name, to, ok));
        });
    }

    /** The two teams of the last game, so the next one is a different matchup when it can be. */
    private final Set<Team> lastMatchup = java.util.EnumSet.noneOf(Team.class);

    /**
     * Picks which two of the teams play. The most picked teams win (ties are random). With fewer than two picked teams
     * the rest are filled in at random, avoiding the same matchup as last game when there's another option.
     */
    private void matchup(FootballGame game, List<Player> joining) {
        Map<Team, Integer> votes = new java.util.EnumMap<>(Team.class);
        for (Player p : joining) {
            Team t = picks.get(p.getUniqueId());
            if (t != null) votes.merge(t, 1, Integer::sum);
        }
        List<Team> chosen = new ArrayList<>(votes.keySet());
        java.util.Collections.shuffle(chosen);
        chosen.sort((x, y) -> votes.get(y) - votes.get(x));
        if (chosen.size() > 2) chosen = new ArrayList<>(chosen.subList(0, 2));
        if (chosen.size() < 2) {
            List<List<Team>> pairs = new ArrayList<>();
            for (Team x : Team.values()) {
                for (Team y : Team.values()) {
                    if (x.ordinal() < y.ordinal() && (chosen.isEmpty() || chosen.contains(x) || chosen.contains(y))) pairs.add(List.of(x, y));
                }
            }
            if (pairs.size() > 1) pairs.removeIf(pair -> lastMatchup.containsAll(pair));
            chosen = new ArrayList<>(pairs.get((int) (Math.random() * pairs.size())));
            java.util.Collections.shuffle(chosen);
        }
        // a team the players asked for is first, so practice (everyone on side A) uses it
        game.sideA = chosen.get(0);
        game.sideB = chosen.get(1);
        lastMatchup.clear();
        lastMatchup.addAll(chosen);
    }

    /**
     * Honors /football team picks while keeping the sides within one player of each other. Otherwise mixes people up
     * from recent games so it isn't the same split every time.
     */
    private void split(FootballGame game, List<Player> joining) {
        List<UUID> ids = new ArrayList<>();
        for (Player p : joining) ids.add(p.getUniqueId());
        // an odd number: someone without a team pick plays offense for both sides, whoever's done it least lately
        UUID extra = null;
        if (ids.size() >= 3 && ids.size() % 2 == 1) {
            List<UUID> free = new ArrayList<>(ids);
            free.removeIf(picks::containsKey);
            if (free.isEmpty()) free = ids;
            extra = plugin.teamPicker().role("football-alltime", free, 1, Set.of()).get(0);
            ids.remove(extra);
        }
        Map<UUID, Integer> fixed = new HashMap<>();
        // a pick only holds if that team is one of the two playing
        for (UUID id : ids) {
            Team want = picks.get(id);
            if (want == game.sideA) fixed.put(id, 0);
            else if (want == game.sideB) fixed.put(id, 1);
        }
        Map<UUID, Integer> sides = plugin.teamPicker().split("football", ids, fixed);
        for (UUID id : ids) game.players.put(id, sides.get(id) == 0 ? game.sideA : game.sideB);
        if (extra != null) {
            game.players.put(extra, game.sideB);
            game.allTime = extra;
        }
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
            plugin.getLogger().warning("Couldn't copy the football field: " + e);
            return false;
        }
    }

    private void launch(FootballGame game, String name, Path folder, boolean copied) {
        if (!games.contains(game) || game.ended()) {
            plugin.deleteFolder(folder.toFile());
            return;
        }
        List<Player> waiting = new ArrayList<>();
        for (Player p : game.online()) if (plugin.matchFor(p.getWorld()) == null) waiting.add(p);
        game.players.keySet().removeIf(id -> waiting.stream().noneMatch(p -> p.getUniqueId().equals(id)));
        if (game.allTime != null && !game.players.containsKey(game.allTime)) game.allTime = null;
        boolean bothTeams = true;
        if (game.practice) bothTeams = game.players.size() == game.starters;
        else for (Team t : new Team[]{game.sideA, game.sideB}) {
            bothTeams &= game.players.entrySet().stream()
                    .anyMatch(e -> e.getValue() == t && !e.getKey().equals(game.allTime));
        }
        World w = copied && bothTeams ? Bukkit.createWorld(new WorldCreator(name)) : null;
        if (w == null) {
            games.remove(game);
            plugin.deleteFolder(folder.toFile());
            waiting.forEach(p -> {
                p.sendMessage(FootballGame.TAG + "§cCouldn't start the game.");
                plugin.lobbyItems(p);
            });
            return;
        }
        w.setAutoSave(false);
        w.setTime(6000);
        w.setStorm(false);
        game.world = w;
        try {
            game.begin(maps.field(game.map), waiting);
        } catch (RuntimeException e) {
            plugin.getLogger().severe("Football failed to start, check football.yml: " + e);
            e.printStackTrace();
            game.stop();
            close(game);
        }
    }

    void close(FootballGame game) {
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
        for (FootballGame g : new ArrayList<>(games)) {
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
        FootballGame g = gameOf(p);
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
        FootballGame g = gameOf(p);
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
        FootballGame g = gameOf(p);
        if (g != null) g.remove(p);
        otherSwing.remove(p.getUniqueId());
        pack.forget(p);
        picks.remove(p.getUniqueId());
        clicked.remove(p.getUniqueId());
        invited.remove(p.getUniqueId());
        PermissionAttachment a = editPerms.remove(p.getUniqueId());
        if (a != null) p.removeAttachment(a);
    }

    private void click(Player p, ItemStack it) {
        FootballGame g = gameIn(p.getWorld());
        if (g == null || it == null || !it.hasItemMeta()) return;
        String action = it.getItemMeta().getPersistentDataContainer().get(actionKey, PersistentDataType.STRING);
        if (action == null) return;
        long now = System.currentTimeMillis();
        if (now - clicked.getOrDefault(p.getUniqueId(), 0L) < 250) return;
        clicked.put(p.getUniqueId(), now);
        g.use(p, action);
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onInteract(PlayerInteractEvent e) {
        if (!isGameWorld(e.getPlayer().getWorld()) || e.getAction() == Action.PHYSICAL) return;
        e.setCancelled(true);
        if (e.getHand() != EquipmentSlot.HAND) return;
        if (e.getAction() == Action.RIGHT_CLICK_AIR || e.getAction() == Action.RIGHT_CLICK_BLOCK) {
            otherSwing.put(e.getPlayer().getUniqueId(), System.currentTimeMillis());
            click(e.getPlayer(), e.getItem());
        }
    }

    @EventHandler
    public void onInteractEntity(PlayerInteractEntityEvent e) {
        Player p = e.getPlayer();
        if (!isGameWorld(p.getWorld())) return;
        e.setCancelled(true);
        if (e.getHand() == EquipmentSlot.HAND) {
            otherSwing.put(p.getUniqueId(), System.currentTimeMillis());
            click(p, p.getInventory().getItemInMainHand());
        }
    }

    @EventHandler
    public void onSneak(PlayerToggleSneakEvent e) {
        FootballGame g = gameIn(e.getPlayer().getWorld());
        if (g != null && e.isSneaking()) g.sneak(e.getPlayer());
    }

    /** Left clicks arrive as arm swings, which dropping and right-clicking also cause, so look a tick later. */
    @EventHandler
    public void onSwing(PlayerAnimationEvent e) {
        Player p = e.getPlayer();
        FootballGame g = gameIn(p.getWorld());
        if (g == null || e.getAnimationType() != PlayerAnimationType.ARM_SWING) return;
        if (g.phase == FootballGame.Phase.LIVE) {
            // catching can't wait a tick
            if (!recent(otherSwing, p)) g.swing(p);
            return;
        }
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (p.isOnline() && gameOf(p) == g && !recent(otherSwing, p)) g.swing(p);
        });
    }

    private final Map<UUID, Long> otherSwing = new HashMap<>();

    private static boolean recent(Map<UUID, Long> when, Player p) {
        return System.currentTimeMillis() - when.getOrDefault(p.getUniqueId(), 0L) < 200;
    }

    @EventHandler
    public void onPack(PlayerResourcePackStatusEvent e) {
        pack.status(e);
    }

    @EventHandler
    public void onMove(PlayerMoveEvent e) {
        FootballGame g = gameIn(e.getPlayer().getWorld());
        if (g == null) return;
        Location from = e.getFrom(), to = e.getTo();
        if (!g.frozen()) {
            Location held = g.hold(e.getPlayer(), from, to);
            if (held != null) e.setTo(held);
            return;
        }
        if (from.getX() != to.getX() || from.getZ() != to.getZ()) {
            Location stay = from.clone();
            stay.setYaw(to.getYaw());
            stay.setPitch(to.getPitch());
            e.setTo(stay);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onDamage(EntityDamageEvent e) {
        FootballGame g = gameIn(e.getEntity().getWorld());
        if (g == null || !(e.getEntity() instanceof Player p)) return;
        e.setCancelled(true);
        if (e instanceof EntityDamageByEntityEvent be && be.getDamager() instanceof Player from) g.contact(from, p);
        else if (e.getCause() == EntityDamageEvent.DamageCause.VOID) p.teleport(g.world.getSpawnLocation());
    }

    @EventHandler
    public void onBallHit(ProjectileHitEvent e) {
        FootballGame g = gameIn(e.getEntity().getWorld());
        if (g == null || !(e.getEntity() instanceof Snowball s)) return;
        e.setCancelled(true);
        g.ballHit(s, e.getHitEntity() instanceof Player p ? p : null, s.getLocation());
    }

    @EventHandler
    public void onDrop(PlayerDropItemEvent e) {
        FootballGame g = gameIn(e.getPlayer().getWorld());
        if (g == null) return;
        e.setCancelled(true);
        otherSwing.put(e.getPlayer().getUniqueId(), System.currentTimeMillis());
        Bukkit.getScheduler().runTask(plugin, () -> g.stepDown(e.getPlayer()));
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

    // ------------------------------------------------------------------ /football

    private static void playerHelp(CommandSender s) {
        s.sendMessage("§a§lFootball");
        s.sendMessage("§f/football team <" + teamWords() + "> §7- pick your team for the next game (the two most picked teams play)");
        s.sendMessage("§f/football score §7- score, clock and down");
        s.sendMessage("§f/football help §7- this");
        s.sendMessage("§7Offense: right-click the gold helmet to be quarterback, §fleft-click the ball §7to snap, drop key to step down.");
        s.sendMessage("§7Right-click the snowball to pass or kick. Left-click a flying ball to catch it.");
        s.sendMessage("§7The blue line is the line of scrimmage, yellow is the first down.");
        s.sendMessage("§7Nobody can cross the line before the snap. Sack protection ends if the quarterback crosses it.");
        s.sendMessage("§7Being quarterback puts you in the middle of the field. Until the snap you can move freely but can't leave the hash marks, since the ball is only snapped between them. Receivers can still go anywhere.");
        s.sendMessage("§7Without the ball, hit an opponent who doesn't have it to block: a small push, no damage.");
        s.sendMessage("§7With 3 players it's passing only: the quarterback can't run or hand off.");
        s.sendMessage("§7Regular play: punch a teammate behind the line to hand off (once per play).");
        s.sendMessage("§7Defense: hit the ball carrier to down them. Get a pass or kick to take it the other way.");
        s.sendMessage("§7With the ball during a play, §fsneak §7to take a knee.");
        s.sendMessage("§7Touchdown 6, then kick the extra point for 1 (run it in for 2). Field goal 3, safety 2.");
        s.sendMessage("§7With an odd number of players, one is all-time offense for both teams.");
        s.sendMessage("§7With 2 players (or an admin alone) it's offensive practice: no defense or clocks.");
        s.sendMessage("§7Right-click the clock to call timeout while the game clock is running between plays.");
    }

    // ------------------------------------------------------------------ team picks (also used by the game menu)

    private static String teamWords() {
        List<String> words = new ArrayList<>();
        for (Team t : Team.values()) words.add(t.key);
        words.add("random");
        return String.join("|", words);
    }

    /** Team keys in menu order. */
    public List<String> teamKeys() {
        List<String> out = new ArrayList<>();
        for (Team t : Team.values()) out.add(t.key);
        return out;
    }

    /** Colored team name for a key, like "§aWhizzers§7". */
    public String teamName(String key) {
        for (Team t : Team.values()) if (t.key.equals(key)) return t.tag();
        return key;
    }

    /** Bold upper-case title for menus, like "§a§lWHIZZERS". */
    public String teamTitle(String key) {
        for (Team t : Team.values()) if (t.key.equals(key)) return t.title();
        return key;
    }

    /** The key of the team this player picked, or null for random. */
    public String pickKey(UUID id) {
        Team t = picks.get(id);
        return t == null ? null : t.key;
    }

    /** Colored name of the team this player picked, or null for random. */
    public String pickName(UUID id) {
        Team t = picks.get(id);
        return t == null ? null : t.color + t.display;
    }

    /** Sets a pick by key, null (or an unknown key) for random. */
    public void setPick(UUID id, String key) {
        for (Team t : Team.values()) {
            if (t.key.equals(key)) {
                picks.put(id, t);
                return;
            }
        }
        picks.remove(id);
    }

    @Override
    public boolean onCommand(CommandSender s, Command command, String label, String[] args) {
        String sub = args.length > 0 ? args[0].toLowerCase(Locale.ROOT) : "help";
        if (!(s instanceof Player p)) {
            s.sendMessage("Players only.");
            return true;
        }
        if (sub.equals("score")) {
            FootballGame g = gameOf(p);
            p.sendMessage(FootballGame.TAG + (g == null || g.world == null ? "§cYou're not in a football game." : g.status()));
        } else if (sub.equals("team")) {
            String want = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
            if (want.equals("random")) {
                picks.remove(p.getUniqueId());
                p.sendMessage(FootballGame.TAG + "You'll be put on a random team.");
                return true;
            }
            for (Team t : Team.values()) {
                if (!t.key.equals(want)) continue;
                picks.put(p.getUniqueId(), t);
                p.sendMessage(FootballGame.TAG + "You picked the " + t.tag() + " for the next game.");
                return true;
            }
            p.sendMessage("§c/football team <" + teamWords() + ">");
        } else {
            playerHelp(p);
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) out.addAll(List.of("team", "score", "help"));
        else if (args.length == 2 && args[0].equalsIgnoreCase("team")) {
            for (Team t : Team.values()) out.add(t.key);
            out.add("random");
        }
        String typed = args[args.length - 1].toLowerCase(Locale.ROOT);
        out.removeIf(o -> !o.startsWith(typed));
        return out;
    }

    // ------------------------------------------------------------------ /lg football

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
        s.sendMessage("§a§lFootball field setup");
        s.sendMessage(c + "edit <map> §7- open a field (folder name starting with fb_)");
        s.sendMessage(c + "invite <player> §7- bring someone in to help edit (WorldEdit, game modes, these commands)");
        s.sendMessage(c + "uninvite <player> §7- remove a helper");
        s.sendMessage(c + "set field §7- WorldEdit selection: goal line to goal line, sideline to sideline");
        s.sendMessage(c + "set endzone <1|2> §7- WorldEdit selection of that end zone");
        s.sendMessage(c + "set goal <1|2> §7- WorldEdit selection of the opening between that end's uprights");
        s.sendMessage(c + "set hashes §7- WorldEdit selection from one row of hash marks to the other (the ball can only be snapped in here, the quarterback stays between them until the snap)");
        s.sendMessage(c + "set ten <1|2> §7- stand on the middle of that side's 10 yard line");
        s.sendMessage(c + "set fifty §7- stand on the middle of the 50");
        s.sendMessage(c + "check [map] §7- what's still missing");
        s.sendMessage(c + "list §7- fields and whether they're ready");
        s.sendMessage(c + "save §7- save and close the field");
        s.sendMessage(c + "remove <map> §7- take a field off the list");
        s.sendMessage(c + "end §7- end every football game");
        s.sendMessage(c + "halftime [" + String.join("|", HalftimeShow.ACTS) + "] §7- watch a halftime show (in your game, or if you're not in one it takes everyone on the server who isn't in a game; next in rotation if left out)");
    }

    /** Tab completion, args as typed after /lg. */
    public List<String> complete(String[] args) {
        List<String> out = new ArrayList<>();
        String sub = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
        if (args.length == 2) {
            out.addAll(List.of("edit", "invite", "uninvite", "set", "check", "list", "save", "remove", "end", "halftime", "help"));
        } else if (args.length == 3) {
            if (sub.equals("set")) out.addAll(List.of("field", "endzone", "goal", "hashes", "ten", "fifty"));
            if (sub.equals("halftime")) out.addAll(HalftimeShow.ACTS);
            if (sub.equals("invite")) Bukkit.getOnlinePlayers().forEach(o -> {
                if (!isEditor(o)) out.add(o.getName());
            });
            if (sub.equals("uninvite")) Bukkit.getOnlinePlayers().forEach(o -> {
                if (invited.contains(o.getUniqueId())) out.add(o.getName());
            });
            if (sub.equals("check") || sub.equals("remove") || sub.equals("edit")) out.addAll(maps.names());
            if (sub.equals("edit")) {
                for (String n : plugin.worldFolders("fb_")) if (!out.contains(n)) out.add(n);
            }
        } else if (args.length == 4 && sub.equals("set") && List.of("endzone", "goal", "ten").contains(args[2].toLowerCase(Locale.ROOT))) {
            out.addAll(List.of("1", "2"));
        }
        String typed = args[args.length - 1].toLowerCase(Locale.ROOT);
        out.removeIf(o -> !o.toLowerCase(Locale.ROOT).startsWith(typed));
        return out;
    }

    /**
     * The next halftime act in the rotation (football.halftime-shows in config.yml), remembered in football.yml so it
     * carries on across restarts.
     */
    String nextHalftime() {
        List<String> order = new ArrayList<>();
        for (String k : plugin.getConfig().getStringList("football.halftime-shows")) {
            if (HalftimeShow.ACTS.contains(k.toLowerCase(Locale.ROOT))) order.add(k.toLowerCase(Locale.ROOT));
        }
        if (order.isEmpty()) order.addAll(HalftimeShow.ACTS);
        int i = Math.floorMod(maps.data.getInt("halftime-next", 0), order.size());
        maps.data.set("halftime-next", i + 1);
        maps.save();
        return order.get(i);
    }

    private void describe(CommandSender s, String n) {
        List<String> missing = maps.problems(n);
        s.sendMessage("§f" + n + (missing.isEmpty() ? " §aready" : " §enot ready: " + String.join(", ", missing)));
        if (missing.stream().allMatch(m -> m.equals("open for editing")) && !maps.data.contains(FootballMaps.key(n, FootballMaps.HASHES))) {
            s.sendMessage("§7  no hash marks set, the middle of the field is used. §f" + CMD + "set hashes");
        }
    }

    public void command(CommandSender s, String[] args) {
        String sub = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "help";
        String arg = args.length > 2 ? args[2] : "";
        switch (sub) {
            case "list" -> {
                if (maps.names().isEmpty()) s.sendMessage("§eNo fields yet. " + CMD + "edit <fb_folder>");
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
                for (FootballGame g : new ArrayList<>(games)) g.end("Ended by an admin.");
                return;
            }
            case "halftime" -> {
                if (!(s instanceof Player p)) {
                    s.sendMessage("Run this in game.");
                    return;
                }
                String act = arg.toLowerCase(Locale.ROOT);
                if (!act.isEmpty() && !HalftimeShow.ACTS.contains(act)) {
                    p.sendMessage("§c" + CMD + "halftime [" + String.join("|", HalftimeShow.ACTS) + "]");
                    return;
                }
                FootballGame g = gameOf(p);
                if (g == null) {
                    preview(p, act.isEmpty() ? nextHalftime() : act);
                    return;
                }
                String why = g.halftimeNow(act.isEmpty() ? nextHalftime() : act);
                p.sendMessage(why == null ? "§aHalftime show starting." : "§c" + why);
                return;
            }
            case "invite", "uninvite" -> {
                invite(s, arg, sub.equals("invite"));
                return;
            }
            case "edit", "set", "save" -> {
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
        if (sub.equals("save")) {
            w.save();
            maps.data.set(FootballMaps.key(map, "folder"), w.getWorldFolder().getAbsolutePath());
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
        String what = arg.toLowerCase(Locale.ROOT);
        String number = args.length > 3 ? args[3] : "";
        boolean numbered = number.equals("1") || number.equals("2");
        String key = what.equals("field") || what.equals("fifty") || what.equals(FootballMaps.HASHES) ? what
                : numbered && (what.equals("endzone") || what.equals("goal") || what.equals("ten")) ? what + number : null;
        if (key == null) {
            help(p);
            return;
        }
        if (FootballMaps.POINTS.contains(key)) {
            Location l = p.getLocation();
            maps.data.set(FootballMaps.key(map, key), l.getX() + "," + l.getY() + "," + l.getZ());
            if (key.equals("fifty")) w.setSpawnLocation(l);
        } else {
            BoundingBox b = Selection.of(p);
            if (b == null) {
                p.sendMessage("§cMake a WorldEdit selection first (//wand, left and right click two corners).");
                return;
            }
            maps.data.set(FootballMaps.key(map, key), b.getMinX() + "," + b.getMinY() + "," + b.getMinZ() + ","
                    + b.getMaxX() + "," + b.getMaxY() + "," + b.getMaxZ());
        }
        maps.save();
        p.sendMessage("§aSet " + key + ".");
        describe(p, map);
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
        if (busy(t) || plugin.zombies().busy(t) || plugin.matchFor(t.getWorld()) != null) {
            s.sendMessage("§c" + t.getName() + " is in a game. They need to /leave first.");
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
        if (!name.startsWith("fb_") || !name.matches("[a-z0-9_\\-]+")) {
            p.sendMessage("§c" + CMD + "edit <map> §7(a lowercase folder name starting with fb_)");
            return;
        }
        if (busy(p) || plugin.zombies().busy(p) || plugin.matchFor(p.getWorld()) != null) {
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
        if (!maps.names().contains(name)) maps.data.set(FootballMaps.key(name, "folder"), "");
        maps.save();
        refreshMenu();
        plugin.parties().unready(p);
        plugin.resetPlayer(p, GameMode.CREATIVE);
        p.teleport(w.getSpawnLocation());
        syncPerms(p);
        p.sendMessage("§aEditing " + name + ". §7See §f" + CMD + "help§7, then §f" + CMD + "save§7.");
    }
}
