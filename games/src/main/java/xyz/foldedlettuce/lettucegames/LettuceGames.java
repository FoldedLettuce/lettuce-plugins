package xyz.foldedlettuce.lettucegames;

import java.util.Map;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import xyz.foldedlettuce.lettucegames.baseball.BaseballManager;
import xyz.foldedlettuce.lettucegames.football.FootballManager;
import xyz.foldedlettuce.lettucegames.partygames.PartyGamesManager;
import xyz.foldedlettuce.lettucegames.zombies.ZombieManager;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

public class LettuceGames extends JavaPlugin {
    private ItemPool pool;
    private PartyManager parties;
    private Menus menus;
    private AdminMenu adminMenu;
    private Presets presets;
    private final List<Match> matches = new ArrayList<>();
    private MapPool maps;
    private Stats stats;
    private WorldWatch worldWatch;
    /** set while the plugin itself drops items, so the World Loot filter lets them through */
    public boolean allowItemSpawn = false;

    @Override
    public void onEnable() {
        Mode.loadHidden(getConfig().getStringList("disabled-modes"));
        saveDefaultConfig();
        Match.clearNoPushTeam();
        // registered first so it sees every world unload, including ones during startup
        worldWatch = new WorldWatch(this);
        worldWatch.start();
        Bukkit.getPluginManager().registerEvents(new WorldGuardCleanup(this), this);
        dragons = new VictoryDragon(this);
        Bukkit.getPluginManager().registerEvents(dragons, this);
        maps = new MapPool(this);
        sg = new SurvivalGames(this);
        Bukkit.getPluginManager().registerEvents(sg, this);
        prison = new Prison(this);
        Bukkit.getPluginManager().registerEvents(prison, this);
        Bukkit.getPluginManager().registerEvents(new HideAndSeekListener(this), this);
        cleanupOldWorlds(maps.savedNames());
        zombies = new ZombieManager(this);
        Bukkit.getPluginManager().registerEvents(zombies, this);
        teamPicker = new TeamPicker(this);
        football = new FootballManager(this);
        Bukkit.getPluginManager().registerEvents(football, this);
        PluginCommand fb = getCommand("football");
        if (fb != null) {
            fb.setExecutor(football);
            fb.setTabCompleter(football);
        }
        baseball = new BaseballManager(this);
        Bukkit.getPluginManager().registerEvents(baseball, this);
        partyGames = new PartyGamesManager(this);
        Bukkit.getPluginManager().registerEvents(partyGames, this);
        modePacks = new ModePacks(this);
        Bukkit.getPluginManager().registerEvents(modePacks, this);
        modePacks.start();
        // after the server's up: load saved maps one at a time, then top up
        Bukkit.getScheduler().runTaskLater(this, maps::loadSaved, 40L);
        Msg.setup(getConfig().getBoolean("parties-enabled", false));

        pool = new ItemPool(this);
        pool.build();
        parties = new PartyManager(this);
        getServer().getScheduler().runTaskTimer(this, parties::watchParkour, 20L, 5L);
        menus = new Menus(this);
        presets = new Presets(this);
        stats = new Stats(this);

        Bukkit.getPluginManager().registerEvents(menus, this);
        adminMenu = new AdminMenu(this);
        Bukkit.getPluginManager().registerEvents(adminMenu, this);
        PluginCommand gadmin = getCommand("gadmin");
        if (gadmin != null) gadmin.setExecutor(adminMenu);
        Bukkit.getPluginManager().registerEvents(new GameListener(this), this);
        Bukkit.getPluginManager().registerEvents(new DeathSwapListener(this), this);
        Bukkit.getPluginManager().registerEvents(new HuntListener(this), this);
        Bukkit.getPluginManager().registerEvents(new TwistListener(this), this);
        Bukkit.getPluginManager().registerEvents(new BingoListener(this), this);
        new OldCombat(this).start();
        new DutyReport(this).start();
        Bukkit.getPluginManager().registerEvents(new AdvancementChat(this), this);
        AfkWatch afk = new AfkWatch(this);
        Bukkit.getPluginManager().registerEvents(afk, this);
        afk.start();
        PlayerVotes votes = new PlayerVotes(this);
        Bukkit.getPluginManager().registerEvents(votes, this);
        for (String c : new String[]{"voteafk", "votelock"}) {
            PluginCommand pc = getCommand(c);
            if (pc != null) pc.setExecutor(votes);
        }

        bind("party", parties);
        for (String c : new String[]{"stats", "leaderboard"}) {
            PluginCommand pc = getCommand(c);
            if (pc != null) pc.setExecutor(stats);
        }
        bind("pc", parties);
        for (String c : new String[]{"stats", "voteafk", "votelock"}) {
            PluginCommand pc = getCommand(c);
            if (pc != null) pc.setTabCompleter((snd, cmd, alias, args) -> args.length != 1 ? List.of()
                    : Bukkit.getOnlinePlayers().stream().map(Player::getName)
                    .filter(n -> n.toLowerCase(Locale.ROOT).startsWith(args[0].toLowerCase(Locale.ROOT))).toList());
        }
        // these take no arguments, so don't suggest player names
        for (String c : new String[]{"leaderboard", "gadmin"}) {
            PluginCommand pc = getCommand(c);
            if (pc != null) pc.setTabCompleter((s, cmd, alias, args) -> List.of());
        }
        for (String c : new String[]{"track", "spec", "leave", "specmode", "blacklist", "pick", "bingocard", "skip", "lettucegames"}) bind(c, null);

        // keep the waiting area sunny and daytime
        Bukkit.getScheduler().runTaskTimer(this, () -> {
            World w = lobby().getWorld();
            if (w != null && getConfig().getBoolean("lobby-always-day", true)) {
                w.setTime(6000);
                w.setStorm(false);
            }
        }, 20L, 20L * 30);

        for (Player p : Bukkit.getOnlinePlayers()) sendToLobby(p);
        getLogger().info("LettuceGames ready.");
    }

    @Override
    public void onDisable() {
        if (dragons != null) dragons.stopAll();
        if (stats != null) stats.save();
        Match.clearNoPushTeam();
        if (zombies != null) zombies.shutdown();
        if (football != null) football.shutdown();
        if (baseball != null) baseball.shutdown();
        if (partyGames != null) partyGames.shutdown();
        for (Match m : new ArrayList<>(matches)) {
            for (Player p : m.viewers()) p.teleport(lobby());
            for (World w : new World[]{m.nether, m.world}) {
                if (w == null) continue;
                File f = w.getWorldFolder();
                Bukkit.unloadWorld(w, false);
                deleteFolder(f);
            }
        }
        matches.clear();
    }

    private void bind(String name, Object handler) {
        PluginCommand c = getCommand(name);
        if (c == null) return;
        if (handler instanceof PartyManager pm) {
            c.setExecutor(pm);
            c.setTabCompleter(pm);
        } else {
            c.setExecutor(this);
        }
    }

    public ItemPool pool() { return pool; }
    public PartyManager parties() { return parties; }
    public Menus menus() { return menus; }
    public AdminMenu adminMenu() { return adminMenu; }
    public List<Match> matches() { return matches; }
    public Presets presets() { return presets; }
    public MapPool maps() { return maps; }
    private SurvivalGames sg;
    public SurvivalGames sg() { return sg; }
    private Prison prison;
    public Prison prison() { return prison; }
    public Stats stats() { return stats; }
    private ZombieManager zombies;
    public ZombieManager zombies() { return zombies; }
    private ModePacks modePacks;
    private TeamPicker teamPicker;
    public TeamPicker teamPicker() { return teamPicker; }
    private FootballManager football;
    public FootballManager football() { return football; }
    private BaseballManager baseball;
    public BaseballManager baseball() { return baseball; }
    private PartyGamesManager partyGames;
    public PartyGamesManager partyGames() { return partyGames; }

    /** Where 26.x keeps extra worlds: <level>/dimensions/minecraft. */
    private File dimensionsFolder() {
        return new File(Bukkit.getServer().getLevelDirectory().toFile(), "dimensions/minecraft");
    }

    /** A world that can be opened by name, whether it's a fresh upload or already in the dimensions folder. */
    public boolean hasWorldFolder(String name) {
        return new File(Bukkit.getWorldContainer(), name).isDirectory() || new File(dimensionsFolder(), name).isDirectory();
    }

    /** Names of worlds on disk starting with a prefix, for map setup tab completion. */
    public List<String> worldFolders(String prefix) {
        List<String> out = new ArrayList<>();
        File[] uploads = Bukkit.getWorldContainer().listFiles(f -> new File(f, "level.dat").isFile());
        File[] dims = dimensionsFolder().listFiles(File::isDirectory);
        for (File[] group : new File[][]{uploads, dims}) {
            if (group == null) continue;
            for (File f : group) if (f.getName().startsWith(prefix) && !out.contains(f.getName())) out.add(f.getName());
        }
        return out;
    }

    public String worldPrefix() {
        return getConfig().getString("world-prefix", "lg_");
    }

    // ------------------------------------------------------------------ matches

    public Match matchFor(World w) {
        if (w == null) return null;
        for (Match m : matches) if (m.owns(w)) return m;
        return null;
    }

    public int activeMatches() {
        return matches.size();
    }

    public boolean canStartMatch() {
        return matches.size() + zombies.activeGames() + football.activeGames() + baseball.activeGames()
                + partyGames.activeGames() < getConfig().getInt("max-games", 4);
    }

    public void startMatch(Party party) {
        if (party.inGame() || party.members.isEmpty()) return;
        if (party.mode == Mode.ZOMBIES) {
            zombies.start(party);
            return;
        }
        if (party.mode == Mode.FOOTBALL) {
            football.start(party);
            return;
        }
        if (party.mode == Mode.BASEBALL) {
            baseball.start(party);
            return;
        }
        if (party.mode == Mode.PARTYGAMES) {
            partyGames.start(party);
            return;
        }
        Match m = new Match(this, party);
        party.match = m;
        matches.add(m);
        boolean ok;
        try {
            ok = m.start();
        } catch (Throwable t) {
            getLogger().severe("Game failed to start: " + t);
            t.printStackTrace();
            ok = false;
        }
        if (!ok) {
            party.match = null;
            matches.remove(m);
            if (m.world != null) {
                for (Player p : new ArrayList<>(m.world.getPlayers())) sendToLobby(p);
                File f = m.world.getWorldFolder();
                Bukkit.unloadWorld(m.world, false);
                Bukkit.getScheduler().runTaskAsynchronously(this, () -> deleteFolder(f));
            }
            party.ready.clear();
            for (Player p : party.online()) sendToLobby(p);
        }
    }

    private VictoryDragon dragons;

    public VictoryDragon dragons() {
        return dragons;
    }

    public void unregisterMatch(Match m) {
        matches.remove(m);
    }

    /** The chat prefix for whatever this player is in, or the plain Games one outside a game. */
    public String tag(Player p) {
        Match m = matchFor(p.getWorld());
        if (m != null) return m.tag();
        if (zombies.isGameWorld(p.getWorld()) || zombies.inEditMap(p)) return Mode.ZOMBIES.tag();
        if (football.isGameWorld(p.getWorld()) || football.inEditMap(p)) return Mode.FOOTBALL.tag();
        if (baseball.isGameWorld(p.getWorld()) || baseball.inEditMap(p)) return Mode.BASEBALL.tag();
        if (partyGames.isGameWorld(p.getWorld())) return Mode.PARTYGAMES.tag();
        return Msg.SYS;
    }

    public void spectate(Player p) {
        Match here = matchFor(p.getWorld());
        if (here != null) {
            if (here.alive.contains(p.getUniqueId())) {
                Msg.send(p, here.tag(), "§cYou're still in the game!");
                return;
            }
            menus.open(p, Menus.Type.SPECTATE, here.party, null);
            return;
        }
        Party party = parties.get(p);
        if (party == null || party.match == null || party.match.ended) {
            Msg.send(p, Msg.SYS, parties.enabled() ? "§cYour party doesn't have a game running."
                    : "§cThere's no game running that you can spectate.");
            return;
        }
        party.match.addSpectator(p);
    }

    public void leaveGame(Player p) {
        boolean zombieEditor = zombies.inEditMap(p) && !zombies.busy(p);
        if (zombies.leave(p)) {
            Msg.send(p, Mode.ZOMBIES.tag(), zombieEditor ? "You left the map editor." : "You left Zombies.");
            return;
        }
        boolean fieldEditor = football.inEditMap(p) && !football.busy(p);
        if (football.leave(p)) {
            Msg.send(p, Mode.FOOTBALL.tag(), fieldEditor ? "You left the field editor." : "You left Football.");
            return;
        }
        boolean ballEditor = baseball.inEditMap(p) && !baseball.busy(p);
        if (baseball.leave(p)) {
            Msg.send(p, Mode.BASEBALL.tag(), ballEditor ? "You left the field editor." : "You left Baseball.");
            return;
        }
        if (partyGames.leave(p)) {
            Msg.send(p, Mode.PARTYGAMES.tag(), "You left Party Games.");
            return;
        }
        Match m = matchFor(p.getWorld());
        if (m == null && sg.inEditMap(p)) {
            sendToLobby(p);
            Msg.send(p, Msg.SYS, "You left the map editor.");
            return;
        }
        if (m == null) {
            Msg.send(p, Msg.SYS, "§cYou're not in a game. §7Use §e/lobby §7to go to the network lobby.");
            return;
        }
        m.removePlayer(p, false);
        sendToLobby(p);
        Msg.send(p, m.tag(), "You left the game.");
    }

    // ------------------------------------------------------------------ players

    public Location lobby() {
        String w = getConfig().getString("lobby.world", "");
        World world = w.isEmpty() ? null : Bukkit.getWorld(w);
        if (world == null) {
            World main = Bukkit.getWorlds().get(0);
            return main.getSpawnLocation().add(0.5, 0, 0.5);
        }
        return new Location(world, getConfig().getDouble("lobby.x"), getConfig().getDouble("lobby.y"),
                getConfig().getDouble("lobby.z"), (float) getConfig().getDouble("lobby.yaw"), (float) getConfig().getDouble("lobby.pitch"));
    }

    /** Player size (Tiny Survivors). Safe on servers without the scale attribute. */
    public static void setScale(Player p, double scale) {
        try {
            org.bukkit.attribute.AttributeInstance a = p.getAttribute(org.bukkit.attribute.Attribute.SCALE);
            if (a != null && a.getBaseValue() != scale) a.setBaseValue(scale);
        } catch (Throwable ignored) {
        }
    }

    /** Locator bar range (0 hides everyone from your XP bar). Default puts it back to vanilla. */
    public static void setLocatorRange(Player p, Double range) {
        try {
            org.bukkit.attribute.AttributeInstance a = p.getAttribute(org.bukkit.attribute.Attribute.WAYPOINT_RECEIVE_RANGE);
            if (a != null) a.setBaseValue(range == null ? a.getDefaultValue() : range);
        } catch (Throwable ignored) {
        }
    }

    public void resetPlayer(Player p, GameMode mode) {
        setScale(p, 1.0);
        setLocatorRange(p, null);
        p.setFreezeTicks(0);
        p.setWalkSpeed(0.2f);
        p.closeInventory();
        p.getInventory().clear();
        for (PotionEffect e : new ArrayList<>(p.getActivePotionEffects())) p.removePotionEffect(e.getType());
        p.setGameMode(mode);
        p.setHealth(20.0);
        p.setFoodLevel(20);
        p.setSaturation(5f);
        p.setExp(0f);
        p.setLevel(0);
        p.setFireTicks(0);
        p.setFallDistance(0f);
        p.setRemainingAir(300);
        if (mode != GameMode.CREATIVE && mode != GameMode.SPECTATOR) {
            p.setFlying(false);
            p.setAllowFlight(false);
        }
    }

    public void sendToLobby(Player p) {
        dragons.stop(p);
        resetPlayer(p, GameMode.ADVENTURE);
        p.setInvisible(false);
        p.setCollidable(true);
        p.setCanPickupItems(true);
        for (Player o : Bukkit.getOnlinePlayers()) o.showPlayer(this, p);
        p.teleport(lobby());
        stats.lobbyBoard(p);
        lobbyItems(p);
    }

    /** Lobby hotbar items are recognized by type, nothing else lives in a lobby inventory. */
    public static String lobbyTag(ItemStack it) {
        if (it == null) return null;
        return switch (it.getType()) {
            case NETHER_STAR -> "party";
            case LIME_DYE, GRAY_DYE -> "ready";
            case COMPARATOR -> "settings";
            case ENDER_EYE -> "spectate";
            case RED_BED, WHITE_BED -> "sitout";
            case GOLD_INGOT -> "leaderboard";
            case COMMAND_BLOCK -> "admin";
            case COMPASS -> "servers";
            default -> null;
        };
    }

    public void lobbyItems(Player p) {
        // the parkour items are in the hotbar, it gets redrawn when the run ends
        if (p.hasMetadata("lettuce-parkour")) return;
        if (matchFor(p.getWorld()) != null || sg.inEditMap(p) || zombies.busy(p) && zombies.isGameWorld(p.getWorld())
                || zombies.inEditMap(p) || football.inEditMap(p) || baseball.inEditMap(p)
                || football.busy(p) && football.isGameWorld(p.getWorld())
                || baseball.busy(p) && baseball.isGameWorld(p.getWorld())
                || partyGames.isGameWorld(p.getWorld())) return;
        // creative means building or editing: never wipe what they're holding when someone readies up
        if (p.getGameMode() == GameMode.CREATIVE) return;
        PlayerInventory inv = p.getInventory();
        // only touch slots that need it so the hotbar doesn't flicker
        int lbSlot = parties.enabled() ? 1 : 0;
        for (int i = 0; i < inv.getSize(); i++) {
            if (i == 0 || i == 2 || i == 4 || i == 5 || i == 7 || i == 8 || i == lbSlot) continue;
            ItemStack it = inv.getItem(i);
            if (it != null && it.getType() != Material.AIR) inv.setItem(i, null);
        }
        Party party = parties.get(p);
        if (parties.enabled()) {
            inv.setItem(0, Menus.item(Material.NETHER_STAR, "§d§lParty §7(Right-click)",
                    party == null ? "§7Create a party and invite friends." : "§7Members, invites, ready up.",
                    "", "§e/p invite <name> §7works too"));
        } else {
            inv.setItem(0, null);
        }
        boolean ready = party != null && party.ready.contains(p.getUniqueId());
        boolean out = Party.sittingOut(p.getUniqueId());
        if (party != null && party.inGame()) {
            inv.setItem(4, Menus.item(Material.ENDER_EYE, "§b§lSpectate §7(Right-click)",
                    parties.enabled() ? "§7Your party's game is running." : "§7A game is running."));
        } else if (out) {
            inv.setItem(4, Menus.item(Material.GRAY_DYE, "§8§lSitting Out",
                    "§7You'll spectate the next game.", "§7Stop sitting out to ready up."));
        } else {
            inv.setItem(4, Menus.item(ready ? Material.LIME_DYE : Material.GRAY_DYE,
                    ready ? "§a§lReady! §7(Right-click to unready)" : "§c§lNot Ready §7(Right-click to ready up)",
                    "§7The game starts when everyone", parties.enabled() ? "§7in your party is ready." : "§7is ready.",
                    "§7Needs at least §f" + minPlayers() + " §7players."));
        }
        // the menu itself is LettuceCore's /servers
        inv.setItem(2, getServer().getPluginManager().isPluginEnabled("LettuceCore")
                ? Menus.item(Material.COMPASS, "§a§lServers §7(Right-click)", "§7Hop to another server.", "§e/servers §7works too")
                : null);
        inv.setItem(5, Menus.item(out ? Material.RED_BED : Material.WHITE_BED,
                out ? "§e§lSitting Out §7(Right-click to rejoin)" : "§f§lSit Out §7(Right-click)",
                "§7Spectate games instead of playing.", "§7Stays on until you turn it off."));
        inv.setItem(7, AdminMenu.isAdmin(p) ? Menus.item(Material.COMMAND_BLOCK, "§c§lAdmin §7(Right-click)",
                "§7Game and player controls.", "§e/gadmin §7works anywhere") : null);
        inv.setItem(lbSlot, Menus.item(Material.GOLD_INGOT, "§6§lLeaderboards §7(Right-click)",
                "§7Top players by wins, kills and more.", "§e/stats §7for your own."));
        if (menus.modern()) {
            inv.setItem(8, Menus.item(Material.COMPARATOR, "§a§lGame Hub §7(Right-click)",
                    "§7Pick a game, tweak it, ready up.",
                    parties.enabled() ? "§7The party leader makes the changes." : "§7Anyone can change them."));
        } else {
            inv.setItem(8, Menus.item(Material.COMPARATOR, "§6§lGame Settings §7(Right-click)",
                    "§7Map, settings, twists, teams, presets.",
                    parties.enabled() ? "§7The party leader makes the changes." : "§7Anyone can change them."));
        }
    }

    /** Admins can start any game short handed, even alone, to test it. */
    public boolean canTest(Player p) {
        return p.hasPermission("lettucegames.admin") || AdminMenu.isAdmin(p);
    }

    /** An admin is among those about to play, so the player minimum doesn't apply. */
    public boolean testStart(Party party) {
        return party.online().stream().anyMatch(p -> canTest(p) && !Party.sittingOut(p.getUniqueId())
                && (!party.everyone || party.ready.contains(p.getUniqueId())));
    }

    public int minPlayers() {
        return Math.max(1, getConfig().getInt("min-players", 2));
    }

    public void deleteFolder(File f) {
        if (f == null || !f.exists()) return;
        // safety: only ever delete our own game worlds
        if (!f.getName().startsWith(worldPrefix())) return;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteRecursive(k);
        if (!f.delete()) getLogger().warning("Couldn't fully delete " + f.getPath());
    }

    private void deleteRecursive(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteRecursive(k);
        f.delete();
    }

    /** Deletes leftover game worlds. 26.x keeps extra worlds inside world/dimensions, so look there too. */
    private void cleanupOldWorlds(java.util.Set<String> keep) {
        List<File> roots = new ArrayList<>();
        roots.add(Bukkit.getWorldContainer());
        try {
            File level = Bukkit.getServer().getLevelDirectory().toFile();
            roots.add(level);
            File dims = new File(level, "dimensions");
            File[] namespaces = dims.listFiles();
            if (namespaces != null) for (File ns : namespaces) if (ns.isDirectory()) roots.add(ns);
        } catch (Throwable ignored) {
        }
        for (File root : roots) {
            File[] dirs = root.listFiles();
            if (dirs == null) continue;
            for (File d : dirs) {
                if (d.isDirectory() && d.getName().startsWith(worldPrefix()) && !keep.contains(d.getName())
                        && !keep.contains(d.getName().replace("_nether", ""))) {
                    getLogger().info("Deleting leftover game world " + d.getPath());
                    deleteFolder(d);
                }
            }
        }
    }

    // ------------------------------------------------------------------ commands

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        String name = cmd.getName().toLowerCase(Locale.ROOT);
        if (name.equals("lettucegames")) return admin(sender, args);
        if (!(sender instanceof Player p)) {
            sender.sendMessage("Players only.");
            return true;
        }
        // Zombies, Football and Party Games run outside Match, so say so instead of "you're not in a game"
        if (Set.of("spec", "bingocard", "skip", "pick", "specmode", "track").contains(name)
                && (zombies.isGameWorld(p.getWorld()) || football.isGameWorld(p.getWorld())
                || baseball.isGameWorld(p.getWorld()) || partyGames.isGameWorld(p.getWorld()))) {
            String game = zombies.isGameWorld(p.getWorld()) ? Mode.ZOMBIES.display
                    : partyGames.isGameWorld(p.getWorld()) ? Mode.PARTYGAMES.display
                    : baseball.isGameWorld(p.getWorld()) ? Mode.BASEBALL.display : Mode.FOOTBALL.display;
            Msg.send(p, tag(p), "§c/" + label + " doesn't work in " + game + ".");
            return true;
        }
        switch (name) {
            case "spec" -> {
                Match m = matchFor(p.getWorld());
                Player t = args.length == 0 ? null : Bukkit.getPlayerExact(args[0]);
                if (args.length == 0 || m == null || !m.spectators.contains(p.getUniqueId())) spectate(p);
                else if (t != null && m.alive.contains(t.getUniqueId())) p.teleport(t.getLocation());
                else Msg.send(p, m.tag(), "§c" + args[0] + " isn't alive in this game.");
            }
            case "bingocard" -> menus.openBingo(p);
            case "skip" -> {
                Match sm = matchFor(p.getWorld());
                if (sm == null) Msg.send(p, tag(p), "§cYou're not in a game.");
                else sm.voteSkip(p);
            }
            case "leave" -> leaveGame(p);
            case "pick" -> {
                Match m = matchFor(p.getWorld());
                if (m == null || !m.choosing || !m.alive.contains(p.getUniqueId())) {
                    Msg.send(p, tag(p), "§cThere's nothing to pick right now.");
                    return true;
                }
                menus.openBlockPick(p, m.party);
            }
            case "specmode" -> {
                Match m = matchFor(p.getWorld());
                if (m == null || !m.spectators.contains(p.getUniqueId())) {
                    Msg.send(p, tag(p), "§cYou're not spectating.");
                    return true;
                }
                m.toggleSpecMode(p);
            }
            case "track" -> {
                Match m = matchFor(p.getWorld());
                if (m == null || !m.alive.contains(p.getUniqueId())) {
                    Msg.send(p, tag(p), "§cYou're not in a game.");
                    return true;
                }
                if (args.length == 0) {
                    menus.open(p, Menus.Type.TRACKER, m.party, null);
                    return true;
                }
                if (args[0].equalsIgnoreCase("nearest")) {
                    m.trackLock.remove(p.getUniqueId());
                    Msg.send(p, tag(p), "Tracking the nearest enemy.");
                    return true;
                }
                Player t = Bukkit.getPlayerExact(args[0]);
                if (t == null || !m.alive.contains(t.getUniqueId()) || m.sameTeam(t.getUniqueId(), p.getUniqueId()) || t.equals(p)) {
                    Msg.send(p, tag(p), "§cYou can't track " + args[0] + ".");
                    return true;
                }
                m.trackLock.put(p.getUniqueId(), t.getUniqueId());
                Msg.send(p, tag(p), "Now tracking §e" + t.getName() + "§7.");
            }
            case "blacklist" -> {
                Party party = parties.get(p);
                if (party == null) party = parties.create(p);
                if (party.mode != Mode.RIC && !party.mode.isHunt()) {
                    Msg.send(p, party.mode.tag(), "§cThere's no item blacklist in " + party.mode.display + ".");
                    return true;
                }
                menus.open(p, Menus.Type.BLACKLIST, party, args.length == 0 ? null : String.join(" ", args));
            }
            default -> {
            }
        }
        return true;
    }

    /** /lg dropface: fixes which way players look when they respawn at a dropper entrance. */
    private void dropFace(CommandSender s, String[] args) {
        String action = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
        List<Map<?, ?>> faces = new ArrayList<>(getConfig().getMapList(DropFacing.KEY));
        if (action.equals("list")) {
            if (faces.isEmpty()) s.sendMessage("§7No dropper facings saved.");
            for (Map<?, ?> f : faces) s.sendMessage("§7" + DropFacing.describe(f));
            return;
        }
        if (!action.equals("set") && !action.equals("remove")) {
            s.sendMessage("§c/lg dropface <set|remove|list>");
            return;
        }
        if (!(s instanceof Player p)) { s.sendMessage("Players only."); return; }
        Location l = p.getLocation();
        if (!l.getWorld().equals(lobby().getWorld())) { s.sendMessage("§cDo that in the waiting area."); return; }
        boolean replaced = faces.removeIf(f -> DropFacing.near(f, l.getX(), l.getY(), l.getZ()));
        if (action.equals("set")) {
            faces.add(DropFacing.entry(l.getX(), l.getY(), l.getZ(), l.getYaw(), l.getPitch()));
            s.sendMessage("§aSaved. Respawns near this dropper now face the way you're looking.");
        } else {
            s.sendMessage(replaced ? "§aRemoved the facing for this dropper." : "§cNo saved facing near you.");
        }
        getConfig().set(DropFacing.KEY, faces);
        saveConfig();
    }

    /** Tab completion for every command this class handles. */
    @Override
    public List<String> onTabComplete(CommandSender s, org.bukkit.command.Command cmd, String alias, String[] args) {
        if (!cmd.getName().equals("lettucegames")) {
            List<String> out = new ArrayList<>();
            if (args.length == 1 && cmd.getName().equals("track")) {
                out.add("nearest");
                Bukkit.getOnlinePlayers().forEach(p -> out.add(p.getName()));
            } else if (args.length == 1 && cmd.getName().equals("spec")) {
                Bukkit.getOnlinePlayers().forEach(p -> out.add(p.getName()));
            } else if (args.length == 1 && cmd.getName().equals("blacklist")) {
                for (org.bukkit.Material m : org.bukkit.Material.values()) {
                    if (m.isItem()) out.add(m.name().toLowerCase(Locale.ROOT));
                }
            }
            String start = args[args.length - 1].toLowerCase(Locale.ROOT);
            out.removeIf(o -> !o.toLowerCase(Locale.ROOT).startsWith(start));
            return out;
        }
        if (!mayUseAdmin(s, args)) return List.of();
        List<String> options = new ArrayList<>();
        String sub = args[0].toLowerCase(Locale.ROOT);
        if (args.length == 1) {
            options.addAll(List.of("setlobby", "list", "end", "sitout", "reload", "pool", "maps", "sg", "cr", "oitc", "hs", "zombies", "football", "baseball", "partygames", "memory", "hologram", "dropface", "pack", "help"));
        } else if (sub.equals("sg") || sub.equals("cr") || sub.equals("oitc") || sub.equals("hs")) {
            options.addAll(sg.complete(args));
        } else if (sub.equals("zombies")) {
            options.addAll(zombies.complete(args));
        } else if (sub.equals("football")) {
            options.addAll(football.complete(args));
        } else if (sub.equals("baseball")) {
            options.addAll(baseball.complete(args));
        } else if (sub.equals("partygames")) {
            options.addAll(partyGames.complete(args));
        } else if (args.length == 2) {
            switch (sub) {
                case "sitout" -> Bukkit.getOnlinePlayers().forEach(p -> options.add(p.getName()));
                case "end" -> {
                    options.addAll(List.of("all", "football", "baseball", "zombies", "partygames"));
                    matches.forEach(m -> {
                        options.add(m.id);
                        options.add(m.party.leaderName());
                    });
                }
                case "pack" -> options.addAll(modePacks.options());
                case "memory" -> options.add("gc");
                case "dropface" -> options.addAll(List.of("set", "remove", "list"));
                case "hologram", "holo" -> {
                    for (Stats.Board b : Stats.Board.values()) options.add(b.name().toLowerCase(Locale.ROOT));
                    options.add("remove");
                }
                default -> {
                }
            }
        }
        String typed = args[args.length - 1].toLowerCase(Locale.ROOT);
        options.removeIf(o -> !o.toLowerCase(Locale.ROOT).startsWith(typed));
        if (limited(s)) {
            if (args.length == 1) options.removeIf(o -> !FAIR.contains(o) && !List.of("sg", "cr", "oitc", "hs", "zombies", "football", "baseball", "partygames").contains(o));
            else if (args.length == 2) options.removeIf(o -> !fair(new String[]{args[0], o}) && !editorMayRun(s, new String[]{args[0], o}));
            else if (!fair(args) && !editorMayRun(s, args)) options.clear();
        }
        return options;
    }

    /** Playing or spectating in any game. */
    public boolean inGameWorld(Player p) {
        return matchFor(p.getWorld()) != null || zombies.isGameWorld(p.getWorld()) || football.isGameWorld(p.getWorld())
                || baseball.isGameWorld(p.getWorld()) || partyGames.isGameWorld(p.getWorld());
    }

    /** /lg commands that only look at things or stop them, so they can't give anyone an edge. */
    private static final Set<String> FAIR = Set.of("help", "list", "end", "sitout", "maps", "pool", "memory", "pack");
    private static final Set<String> FAIR_MAPS = Set.of("help", "list", "check");

    private static boolean fair(String[] args) {
        String sub = args.length == 0 ? "help" : args[0].toLowerCase(Locale.ROOT);
        if (FAIR.contains(sub)) return true;
        String next = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "help";
        return switch (sub) {
            case "sg", "cr", "oitc", "hs" -> FAIR_MAPS.contains(next);
            case "zombies", "football", "baseball" -> FAIR_MAPS.contains(next) || next.equals("end");
            case "partygames" -> Set.of("help", "list", "end").contains(next);
            default -> false;
        };
    }

    /** Only the fair commands for the superadmin while off duty. On duty, everything works, in games too. */
    private boolean limited(CommandSender s) {
        return !s.hasPermission("lettucegames.admin");
    }

    private boolean mayUseAdmin(CommandSender s, String[] args) {
        return s.hasPermission("lettucegames.admin") || s instanceof Player p && AdminMenu.isAdmin(p) || editorMayRun(s, args);
    }

    /** Map commands an invited helper can't run: they decide what's open, who's in, or what ends. */
    private static final Set<String> EDITOR_BLOCKED = Set.of("edit", "join", "remove", "invite", "uninvite", "end", "skip");

    /**
     * Someone standing in the map that's open for editing (an admin, or a helper who was invited) can run that map's
     * setup commands (/lg sg, cr, oitc, hs, zombies, football or baseball) and nothing else under /lg.
     */
    private boolean editorMayRun(CommandSender s, String[] args) {
        if (!(s instanceof Player p)) return false;
        String sub = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        boolean editing = switch (sub) {
            case "sg", "cr", "oitc", "hs" -> sg.isEditor(p);
            case "zombies" -> zombies.isEditor(p);
            case "football" -> football.isEditor(p);
            case "baseball" -> baseball.isEditor(p);
            default -> false;
        };
        return editing && !EDITOR_BLOCKED.contains(args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "help");
    }

    private static String boardNames() {
        return java.util.Arrays.stream(Stats.Board.values()).map(b -> b.name().toLowerCase(Locale.ROOT))
                .collect(java.util.stream.Collectors.joining("|"));
    }

    private boolean admin(CommandSender s, String[] args) {
        if (!mayUseAdmin(s, args)) {
            s.sendMessage("§cNo permission.");
            return true;
        }
        if (limited(s) && !fair(args) && !editorMayRun(s, args)) {
            s.sendMessage("§cThat one needs /duty. §7/lg help");
            return true;
        }
        String sub = args.length == 0 ? "help" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "setlobby" -> {
                if (!(s instanceof Player p)) { s.sendMessage("Players only."); return true; }
                Location l = p.getLocation();
                getConfig().set("lobby.world", l.getWorld().getName());
                getConfig().set("lobby.x", l.getX());
                getConfig().set("lobby.y", l.getY());
                getConfig().set("lobby.z", l.getZ());
                getConfig().set("lobby.yaw", (double) l.getYaw());
                getConfig().set("lobby.pitch", (double) l.getPitch());
                saveConfig();
                s.sendMessage("§aWaiting area spawn set.");
            }
            case "pack" -> {
                if (s instanceof Player p) modePacks.command(p, args);
                else s.sendMessage("Players only.");
            }
            case "dropface" -> dropFace(s, args);
            case "hologram", "holo" -> {
                if (!(s instanceof Player p)) { s.sendMessage("Players only."); return true; }
                if (args.length < 2) {
                    s.sendMessage("§c/lg hologram <" + boardNames() + "|remove>");
                    return true;
                }
                if (args[1].equalsIgnoreCase("remove")) {
                    s.sendMessage("§aRemoved " + stats.removeHologramsNear(p.getLocation()) + " leaderboard(s) near you.");
                    return true;
                }
                try {
                    stats.addHologram(p.getLocation(), Stats.Board.valueOf(args[1].toUpperCase(Locale.ROOT)));
                    s.sendMessage("§aLeaderboard placed. It updates every minute.");
                } catch (IllegalArgumentException ex) {
                    s.sendMessage("§cUnknown leaderboard " + args[1]);
                }
            }
            case "sitout" -> {
                if (args.length < 2) { s.sendMessage("§c/lg sitout <player> §7(run again to put them back in)"); return true; }
                Player t = Bukkit.getPlayerExact(args[1]);
                if (t == null) { s.sendMessage("§c" + args[1] + " isn't online here."); return true; }
                boolean forced = !Party.FORCED.contains(t.getUniqueId());
                if (forced && s instanceof Player p && !p.equals(t) && inGameWorld(p) && p.getWorld().equals(t.getWorld())) {
                    s.sendMessage("§cYou can't sit out someone in your own game. §7/lg end stops it for everyone.");
                    return true;
                }
                Match m = matchFor(t.getWorld());
                if (forced && m != null) m.benchPlayer(t, "was sat out by an admin");
                if (forced && zombies.busy(t)) zombies.leave(t);
                if (forced && football.busy(t)) football.leave(t);
                if (forced && baseball.busy(t)) baseball.leave(t);
                if (forced && partyGames.busy(t)) partyGames.leave(t);
                parties.toggleForcedSitOut(t);
                s.sendMessage(forced ? "§e" + t.getName() + " is now sitting out until you run this again."
                        : "§a" + t.getName() + " is back in.");
            }
            case "sg", "cr", "oitc", "hs" -> sg.command(s, args);
            case "zombies" -> zombies.command(s, args);
            case "football" -> football.command(s, args);
            case "baseball" -> baseball.command(s, args);
            case "partygames" -> partyGames.command(s, args);
            case "memory" -> worldWatch.report(s, args.length > 1 && args[1].equalsIgnoreCase("gc"));
            case "maps" -> s.sendMessage("§7Ready maps: §f" + maps.readyCount() + "/" + maps.target()
                    + (maps.isGenerating() ? " §e(making one now)" : ""));
            case "list" -> {
                if (matches.isEmpty() && zombies.activeGames() + football.activeGames() + baseball.activeGames()
                        + partyGames.activeGames() == 0) {
                    s.sendMessage("§7No games running.");
                }
                football.summaries().forEach(s::sendMessage);
                baseball.summaries().forEach(s::sendMessage);
                partyGames.summaries().forEach(l -> s.sendMessage("§dParty Games " + l + " §7(/lg end partygames)"));
                if (zombies.activeGames() > 0) s.sendMessage("§2Zombies games: §f" + zombies.activeGames() + " §7(/lg end zombies)");
                for (Match m : matches) {
                    s.sendMessage("§e" + m.id + " §7leader §f" + m.party.leaderName() + " §7alive §f" + m.alive.size()
                            + " §7time §f" + Msg.time(m.elapsed) + " §7world §f" + m.worldName());
                }
            }
            case "end" -> {
                if (args.length < 2) { s.sendMessage("§c/lg end <all|football|baseball|zombies|partygames|game id|leader name>"); return true; }
                String which = args[1].toLowerCase(Locale.ROOT);
                boolean all = which.equals("all");
                if (all || which.equals("football")) football.command(s, new String[]{"football", "end"});
                if (all || which.equals("baseball")) baseball.command(s, new String[]{"baseball", "end"});
                if (all || which.equals("zombies")) zombies.command(s, new String[]{"zombies", "end"});
                if (all || which.equals("partygames")) partyGames.command(s, new String[]{"partygames", "end"});
                if (all) {
                    int n = 0;
                    for (Match m : new ArrayList<>(matches)) {
                        if (m.ended) continue;
                        m.end(null, "Ended by an admin.");
                        n++;
                    }
                    s.sendMessage("§aEnded " + n + " other game(s).");
                }
                if (all || which.equals("football") || which.equals("baseball") || which.equals("zombies")
                        || which.equals("partygames")) return true;
                for (Match m : new ArrayList<>(matches)) {
                    if (m.id.equalsIgnoreCase(args[1]) || m.party.leaderName().equalsIgnoreCase(args[1])) {
                        m.end(null, "Ended by an admin.");
                        s.sendMessage("§aEnded game " + m.id + ".");
                        return true;
                    }
                }
                s.sendMessage("§cNo game found.");
            }
            case "reload" -> {
                reloadConfig();
                Mode.loadHidden(getConfig().getStringList("disabled-modes"));
                pool.build();
                s.sendMessage("§aConfig reloaded and item pool rebuilt.");
            }
            case "pool" -> {
                StringBuilder sb = new StringBuilder("§7Pool:");
                for (ItemPool.Group g : pool.groups.values()) {
                    sb.append(" §f").append(g.name).append(" §7").append(g.items.size()).append(" (w").append(g.weight).append(")");
                }
                sb.append(" §feggs §7").append(pool.eggs.size()).append(" §fpotions §7").append(pool.potions.size());
                s.sendMessage(sb.toString());
            }
            default -> {
                s.sendMessage("§a§lLettuceGames admin");
                s.sendMessage("§f/lg list §7- running games");
                s.sendMessage("§f/lg end <all|football|baseball|zombies|partygames|id|leader> §7- force end games");
                s.sendMessage("§f/lg sitout <player> §7- make someone sit out (again to undo)");
                s.sendMessage("§f/lg pool §7- item pool sizes");
                s.sendMessage("§f/lg maps §7- how many maps are ready");
                s.sendMessage("§f/lg pack <mode|off> §7- try a mode's resource pack on yourself");
                s.sendMessage("§f/lg memory [gc] §7- unloaded worlds still in memory (gc = clean up first, brief freeze)");
                if (limited(s)) {
                    s.sendMessage("§f/lg <sg|cr|oitc|hs|zombies|football|baseball> <list|check> §7- map status");
                    s.sendMessage("§f/lg partygames list §7- the Party Games minigames");
                    s.sendMessage("§7Setup commands need /duty.");
                    return true;
                }
                s.sendMessage("§f/lg setlobby §7- set the waiting area spawn to where you stand");
                s.sendMessage("§f/lg dropface <set|remove|list> §7- which way players look when they respawn at a dropper");
                s.sendMessage("§f/lg reload §7- reload config.yml");
                s.sendMessage("§f/lg sg §7- set up the Survival Games arena");
                s.sendMessage("§f/lg cr §7- set up a Cops and Robbers prison (walls, pads, clearance, alarms, secrets, import)");
                s.sendMessage("§f/lg oitc §7- set up a One in the Chamber arena");
                s.sendMessage("§f/lg hs §7- set up a Hide and Seek map (hider spawns, seeker spots, blocks)");
                s.sendMessage("§f/lg zombies §7- set up Zombies maps");
                s.sendMessage("§f/lg football §7- set up football fields");
                s.sendMessage("§f/lg baseball §7- set up baseball fields (spots, spawns, wall, strike zone, scoreboard, preset)");
                s.sendMessage("§f/lg partygames §7- Party Games: list, play (test minigames), skip, end");
                s.sendMessage("§f/lg hologram <" + boardNames() + "> §7- floating leaderboard where you stand (wins, win %, best_streak, kills and best_kills change to fit the picked game)");
                s.sendMessage("§f/lg hologram remove §7- remove ones near you");
            }
        }
        return true;
    }

    public UUID id(Player p) {
        return p.getUniqueId();
    }
}
