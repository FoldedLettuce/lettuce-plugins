package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockFormEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockPhysicsEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.bukkit.event.block.LeavesDecayEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityCombustEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDismountEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.entity.ItemSpawnEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerEggThrowEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemDamageEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.generator.ChunkGenerator;
import xyz.foldedlettuce.lettucegames.LettuceGames;
import xyz.foldedlettuce.lettucegames.Party;
import xyz.foldedlettuce.lettucegames.Setting;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Party Games: Hypixel's 26 minigames, played as a run of rounds in a fresh void world. Most arenas are built in
 * code, some are pasted from saved maps ({@link ArenaMaps}). Lives in its own package with a few hooks into the rest of the plugin.
 */
public class PartyGamesManager implements Listener {
    private static final String CMD = "/lg partygames ";

    private final LettuceGames plugin;
    private final List<PartyGame> games = new ArrayList<>();

    public PartyGamesManager(LettuceGames plugin) {
        this.plugin = plugin;
    }

    // ------------------------------------------------------------------ lookups

    private PartyGame gameIn(World w) {
        for (PartyGame g : games) if (w != null && w.equals(g.world)) return g;
        return null;
    }

    private PartyGame gameOf(Player p) {
        for (PartyGame g : games) if (g.has(p.getUniqueId())) return g;
        return null;
    }

    public boolean isGameWorld(World w) {
        return gameIn(w) != null;
    }

    public boolean busy(Player p) {
        return gameOf(p) != null;
    }

    public boolean playing(Player p) {
        PartyGame g = gameOf(p);
        return g != null && !g.ended();
    }

    public int activeGames() {
        return games.size();
    }

    public List<String> summaries() {
        return games.stream().map(PartyGame::status).toList();
    }

    /** Percent of each minigame's normal length (Game Length setting). */
    int timeScale = 100;

    int timeScale() {
        return timeScale;
    }

    /** The minigame running in this world, only while it's being played. */
    private MiniGame live(World w) {
        PartyGame g = gameIn(w);
        return g == null || g.phase != PartyGame.Phase.PLAY || g.current == null || g.current.over ? null : g.current;
    }

    private MiniGame round(World w) {
        PartyGame g = gameIn(w);
        return g == null || g.current == null || g.phase == PartyGame.Phase.FINAL || g.phase == PartyGame.Phase.OVER ? null : g.current;
    }

    // ------------------------------------------------------------------ games

    public void start(Party party) {
        start(party, null);
    }

    /** @param only minigames to play (admin testing), or null for a random lineup from the settings */
    private void start(Party party, List<Kind> only) {
        List<Player> joining = new ArrayList<>();
        for (Player p : party.online()) {
            if (Party.sittingOut(p.getUniqueId()) || (party.everyone && !party.ready.contains(p.getUniqueId()) && only == null)) continue;
            if (busy(p) || plugin.inGameWorld(p) || plugin.sg().inEditMap(p) || plugin.zombies().inEditMap(p)
                    || plugin.zombies().busy(p) || plugin.football().busy(p) || plugin.football().inEditMap(p)
                    || plugin.baseball().busy(p) || plugin.baseball().inEditMap(p)) continue;
            joining.add(p);
        }
        party.ready.clear();
        party.online().forEach(plugin::lobbyItems);
        boolean test = joining.size() == 1;
        if (joining.isEmpty() || test && !plugin.canTest(joining.get(0))) {
            party.broadcast("§cParty Games needs at least 2 players.");
            return;
        }
        timeScale = switch (party.settings.get(Setting.PG_LENGTH)) {
            case 0 -> 70;
            case 2 -> 140;
            default -> 100;
        };
        List<Kind> lineup = only != null ? only : lineup(party.settings.get(Setting.PG_GAMES), joining.size());
        PartyGame game = new PartyGame(plugin, this, joining, lineup, test);
        games.add(game);
        String name = plugin.worldPrefix() + "pg_" + game.id;
        WorldCreator wc = new WorldCreator(name);
        wc.environment(World.Environment.NORMAL);
        wc.generator(new ChunkGenerator() {
        });
        wc.generateStructures(false);
        World w = Bukkit.createWorld(wc);
        if (w == null) {
            games.remove(game);
            for (Player p : joining) {
                p.sendMessage(PartyGame.TAG + "§cCouldn't start the game.");
                plugin.lobbyItems(p);
            }
            return;
        }
        w.setAutoSave(false);
        w.setTime(6000);
        w.setStorm(false);
        w.setSpawnLocation(new Location(w, 0.5, 101, 0.5));
        w.getBlockAt(0, 100, 0).setType(org.bukkit.Material.BARRIER, false);
        game.world = w;
        try {
            game.begin();
        } catch (RuntimeException e) {
            plugin.getLogger().severe("Party Games failed to start: " + e);
            e.printStackTrace();
            game.stop();
            close(game);
        }
    }

    /** A random run of minigames, no repeats until every one has had a turn. */
    private List<Kind> lineup(int count, int players) {
        List<Kind> pool = new ArrayList<>();
        for (Kind k : Kind.values()) {
            if ((players >= k.minPlayers || players == 1) && hasMap(k)) pool.add(k);
        }
        List<Kind> out = new ArrayList<>();
        List<Kind> bag = new ArrayList<>();
        while (out.size() < count) {
            if (bag.isEmpty()) {
                bag.addAll(pool);
                Collections.shuffle(bag);
            }
            out.add(bag.remove(0));
        }
        return out;
    }

    /** Whether a minigame can be played: built in code, or its saved map is installed. */
    private boolean hasMap(Kind k) {
        return !k.usesMap() || ArenaMaps.exists(plugin, k.id());
    }

    void close(PartyGame game) {
        game.stop();
        games.remove(game);
        World w = game.world;
        if (w == null) return;
        for (Player p : new ArrayList<>(w.getPlayers())) {
            p.leaveVehicle();
            plugin.sendToLobby(p);
        }
        game.stars.clear();
        File folder = w.getWorldFolder();
        if (Bukkit.unloadWorld(w, false)) {
            Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> plugin.deleteFolder(folder));
        } else {
            plugin.getLogger().warning("Couldn't unload " + w.getName());
        }
    }

    public void shutdown() {
        for (PartyGame g : new ArrayList<>(games)) {
            g.stop();
            if (g.world == null) continue;
            for (Player p : new ArrayList<>(g.world.getPlayers())) {
                p.leaveVehicle();
                p.getInventory().clear();
                p.setGameMode(GameMode.ADVENTURE);
                p.teleport(plugin.lobby());
            }
            File folder = g.world.getWorldFolder();
            Bukkit.unloadWorld(g.world, false);
            plugin.deleteFolder(folder);
        }
        games.clear();
    }

    /** /leave, AFK and admin sit-outs. True if they were in a game. */
    public boolean leave(Player p) {
        PartyGame g = gameOf(p);
        if (g == null && !isGameWorld(p.getWorld())) return false;
        if (g != null) g.remove(p);
        plugin.sendToLobby(p);
        return true;
    }

    // ------------------------------------------------------------------ events: players

    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent e) {
        Player p = e.getPlayer();
        PartyGame g = gameOf(p);
        if (g != null && g.world != null && e.getFrom().equals(g.world)) g.remove(p);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onQuit(PlayerQuitEvent e) {
        PartyGame g = gameOf(e.getPlayer());
        if (g != null) g.remove(e.getPlayer());
    }

    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        Player p = e.getPlayer();
        PartyGame g = gameIn(p.getWorld());
        if (g == null || g.current == null || !g.has(p.getUniqueId())) return;
        Location from = e.getFrom(), to = e.getTo();
        if (g.phase == PartyGame.Phase.INTRO && g.current.freezeIntro() && p.getGameMode() != GameMode.SPECTATOR
                && (from.getX() != to.getX() || from.getZ() != to.getZ())) {
            Location stay = from.clone();
            stay.setYaw(to.getYaw());
            stay.setPitch(to.getPitch());
            e.setTo(stay);
            return;
        }
        if (g.phase != PartyGame.Phase.PLAY || g.current.over || p.getGameMode() == GameMode.SPECTATOR) return;
        Location held = g.current.onMove(p, from, to);
        if (held != null) e.setTo(held);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDamage(EntityDamageEvent e) {
        PartyGame g = gameIn(e.getEntity().getWorld());
        if (g == null) return;
        e.setCancelled(true);
        MiniGame m = live(e.getEntity().getWorld());
        if (m != null) m.onDamage(e);
        else if (e.getEntity() instanceof Player p && e.getCause() == EntityDamageEvent.DamageCause.VOID) {
            p.setFallDistance(0f);
            p.teleport(g.finalSpot != null ? g.finalSpot : g.current != null ? g.current.viewpoint() : g.world.getSpawnLocation());
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInteract(PlayerInteractEvent e) {
        if (!isGameWorld(e.getPlayer().getWorld())) return;
        // blocks (doors, buttons, beds) never react, but the items a round hands out (bows, rods, eggs) work
        e.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);
        MiniGame m = live(e.getPlayer().getWorld());
        if (m == null || !m.playing(e.getPlayer()) || e.getAction() == org.bukkit.event.block.Action.PHYSICAL) {
            e.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
            return;
        }
        e.setUseItemInHand(org.bukkit.event.Event.Result.DEFAULT);
        if (m.usesBlocks()) e.setUseInteractedBlock(org.bukkit.event.Event.Result.DEFAULT);
        m.onInteract(e);
    }

    @EventHandler
    public void onFlight(org.bukkit.event.player.PlayerToggleFlightEvent e) {
        Player p = e.getPlayer();
        MiniGame m = live(p.getWorld());
        if (m == null || !m.playing(p) || p.getGameMode() == GameMode.SPECTATOR || !e.isFlying()) return;
        e.setCancelled(true);
        m.onFlight(p);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInteractEntity(PlayerInteractEntityEvent e) {
        if (!isGameWorld(e.getPlayer().getWorld())) return;
        e.setCancelled(true);
        MiniGame m = live(e.getPlayer().getWorld());
        if (m != null && m.playing(e.getPlayer())) m.onInteractEntity(e);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onBreak(BlockBreakEvent e) {
        if (!isGameWorld(e.getBlock().getWorld())) return;
        e.setCancelled(true);
        e.setDropItems(false);
        MiniGame m = live(e.getBlock().getWorld());
        if (m != null && m.playing(e.getPlayer())) m.onBreak(e);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlace(BlockPlaceEvent e) {
        if (!isGameWorld(e.getBlock().getWorld())) return;
        e.setCancelled(true);
        MiniGame m = live(e.getBlock().getWorld());
        if (m != null && m.playing(e.getPlayer())) m.onPlace(e);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onLaunch(ProjectileLaunchEvent e) {
        MiniGame m = live(e.getEntity().getWorld());
        if (m == null) return;
        Player shooter = e.getEntity().getShooter() instanceof Player p ? p : null;
        if (shooter != null && !m.playing(shooter)) {
            e.setCancelled(true);
            return;
        }
        m.onLaunch(e, shooter);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onProjectileHit(ProjectileHitEvent e) {
        MiniGame m = round(e.getEntity().getWorld());
        if (m == null) return;
        if (m.over) {
            e.setCancelled(true);
            e.getEntity().remove();
            return;
        }
        m.onProjectileHit(e);
    }

    @EventHandler
    public void onFish(PlayerFishEvent e) {
        MiniGame m = live(e.getPlayer().getWorld());
        if (m != null && m.playing(e.getPlayer())) m.onFish(e);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onChangeBlock(EntityChangeBlockEvent e) {
        if (!isGameWorld(e.getBlock().getWorld())) return;
        e.setCancelled(true);
        MiniGame m = live(e.getBlock().getWorld());
        if (m != null) m.onChangeBlock(e);
        else if (!(e.getEntity() instanceof Player)) e.getEntity().remove();
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onCraft(CraftItemEvent e) {
        if (!(e.getWhoClicked() instanceof Player p) || !isGameWorld(p.getWorld())) return;
        MiniGame m = live(p.getWorld());
        if (m == null || !m.allowInventory() || !m.playing(p)) {
            e.setCancelled(true);
            return;
        }
        m.onCraft(e, p);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventory(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player p) || !isGameWorld(p.getWorld())) return;
        MiniGame m = live(p.getWorld());
        e.setCancelled(m == null || !m.allowInventory() || !m.playing(p));
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDrag(InventoryDragEvent e) {
        if (!(e.getWhoClicked() instanceof Player p) || !isGameWorld(p.getWorld())) return;
        MiniGame m = live(p.getWorld());
        e.setCancelled(m == null || !m.allowInventory() || !m.playing(p));
    }

    @EventHandler
    public void onDismount(EntityDismountEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        PartyGame g = gameIn(p.getWorld());
        // only hold them on while the round runs, ending a round ejects everyone
        if (g != null && g.current != null && !g.current.over
                && (g.phase == PartyGame.Phase.PLAY || g.phase == PartyGame.Phase.INTRO)
                && g.current.playing(p)) e.setCancelled(true);
    }

    @EventHandler
    public void onTeleport(PlayerTeleportEvent e) {
        // knocked-out players spectate, but the spectator menu mustn't take them out of the game world
        if (!isGameWorld(e.getFrom().getWorld()) || e.getCause() != PlayerTeleportEvent.TeleportCause.SPECTATE) return;
        if (e.getTo() == null || !e.getFrom().getWorld().equals(e.getTo().getWorld())) e.setCancelled(true);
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
    public void onRegen(org.bukkit.event.entity.EntityRegainHealthEvent e) {
        // hits stick until the game says otherwise
        if (e.getEntity() instanceof Player p && isGameWorld(p.getWorld())) e.setCancelled(true);
    }

    @EventHandler
    public void onFood(FoodLevelChangeEvent e) {
        if (isGameWorld(e.getEntity().getWorld())) e.setCancelled(true);
    }

    @EventHandler
    public void onToolDamage(PlayerItemDamageEvent e) {
        if (isGameWorld(e.getPlayer().getWorld())) e.setCancelled(true);
    }

    @EventHandler
    public void onEgg(PlayerEggThrowEvent e) {
        if (isGameWorld(e.getPlayer().getWorld())) e.setHatching(false);
    }

    // ------------------------------------------------------------------ events: the world itself

    @EventHandler
    public void onSpawn(CreatureSpawnEvent e) {
        if (e.getSpawnReason() != CreatureSpawnEvent.SpawnReason.CUSTOM && isGameWorld(e.getLocation().getWorld())) {
            e.setCancelled(true);
        }
    }

    @EventHandler
    public void onItem(ItemSpawnEvent e) {
        if (isGameWorld(e.getLocation().getWorld())) e.setCancelled(true);
    }

    @EventHandler
    public void onCombust(EntityCombustEvent e) {
        if (isGameWorld(e.getEntity().getWorld())) e.setCancelled(true);
    }

    @EventHandler
    public void onExplode(EntityExplodeEvent e) {
        if (isGameWorld(e.getEntity().getWorld())) e.blockList().clear();
    }

    @EventHandler
    public void onTarget(EntityTargetEvent e) {
        Entity t = e.getTarget();
        if (t instanceof Player p && isGameWorld(p.getWorld()) && p.isInvisible()) e.setCancelled(true);
    }

    @EventHandler
    public void onFlow(BlockFromToEvent e) {
        if (isGameWorld(e.getBlock().getWorld())) e.setCancelled(true);
    }

    @EventHandler
    public void onFade(BlockFadeEvent e) {
        if (isGameWorld(e.getBlock().getWorld())) e.setCancelled(true);
    }

    @EventHandler
    public void onForm(BlockFormEvent e) {
        if (isGameWorld(e.getBlock().getWorld())) e.setCancelled(true);
    }

    @EventHandler
    public void onSpread(BlockSpreadEvent e) {
        if (isGameWorld(e.getBlock().getWorld())) e.setCancelled(true);
    }

    @EventHandler
    public void onDecay(LeavesDecayEvent e) {
        if (isGameWorld(e.getBlock().getWorld())) e.setCancelled(true);
    }

    @EventHandler
    public void onPhysics(BlockPhysicsEvent e) {
        // keeps slabs, rails, grass and wool hanging in the air where they were built
        if (isGameWorld(e.getBlock().getWorld())) e.setCancelled(true);
    }

    // ------------------------------------------------------------------ /lg partygames

    private static void help(CommandSender s) {
        String c = "§f" + CMD;
        s.sendMessage("§d§lParty Games");
        s.sendMessage("§7Some minigames need a saved map in plugins/LettuceGames/partymaps/, the rest build themselves.");
        s.sendMessage(c + "maps §7- which saved maps are installed");
        s.sendMessage(c + "list §7- every minigame");
        s.sendMessage(c + "play <minigame...|all> §7- start a game right now with just those minigames, with everyone in the waiting area (testing)");
        s.sendMessage(c + "skip §7- end the minigame you're in now and move on");
        s.sendMessage(c + "end §7- end every Party Games game");
    }

    /** Tab completion, args as typed after /lg. */
    public List<String> complete(String[] args) {
        List<String> out = new ArrayList<>();
        String sub = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
        if (args.length == 2) out.addAll(List.of("list", "maps", "play", "skip", "end", "help"));
        else if (sub.equals("play")) {
            if (args.length == 3) out.add("all");
            for (Kind k : Kind.values()) out.add(k.id());
        }
        String typed = args[args.length - 1].toLowerCase(Locale.ROOT);
        out.removeIf(o -> !o.startsWith(typed));
        return out;
    }

    public void command(CommandSender s, String[] args) {
        String sub = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "help";
        switch (sub) {
            case "list" -> {
                s.sendMessage("§d§lParty Games minigames §7(" + Kind.values().length + ")");
                for (Kind k : Kind.values()) {
                    s.sendMessage("§f" + k.display + " §8(" + k.id() + ") §7" + k.howTo[0]
                            + (k.minPlayers > 1 ? " §8[" + k.minPlayers + "+ players]" : ""));
                }
            }
            case "maps" -> {
                s.sendMessage("§d§lParty Games maps §7(plugins/LettuceGames/partymaps/)");
                for (Kind k : Kind.values()) {
                    if (k.usesMap()) s.sendMessage((hasMap(k) ? "§a✔ " : "§c✘ ") + "§f" + k.id() + ".lgmap §7" + k.display);
                }
                s.sendMessage((ArenaMaps.exists(plugin, "results") ? "§a✔ " : "§c✘ ") + "§fresults.lgmap §7End leaderboard area");
            }
            case "end" -> {
                s.sendMessage("§aEnding " + games.size() + " Party Games game(s).");
                for (PartyGame g : new ArrayList<>(games)) {
                    g.broadcast("§cEnded by an admin.");
                    close(g);
                }
            }
            case "skip" -> {
                PartyGame g = s instanceof Player p ? gameOf(p) : null;
                if (g == null || g.current == null || g.phase != PartyGame.Phase.PLAY) {
                    s.sendMessage("§cYou're not in a Party Games minigame that's being played.");
                    return;
                }
                g.broadcast("§eAn admin skipped " + g.current.kind().display + ".");
                g.current.end();
            }
            case "play" -> {
                if (!(s instanceof Player p)) {
                    s.sendMessage("Run this in game.");
                    return;
                }
                List<Kind> only = new ArrayList<>();
                for (String a : Arrays.copyOfRange(args, 2, args.length)) {
                    if (a.equalsIgnoreCase("all")) {
                        only.addAll(Arrays.asList(Kind.values()));
                        continue;
                    }
                    Kind k = Kind.find(a);
                    if (k == null) {
                        s.sendMessage("§cNo minigame called " + a + ". §7" + CMD + "list");
                        return;
                    }
                    only.add(k);
                }
                // "all" just leaves out what isn't installed, asking for one by name says why
                for (Kind k : new ArrayList<>(only)) {
                    if (hasMap(k)) continue;
                    only.remove(k);
                    s.sendMessage("§c" + k.display + " needs its map. §7" + CMD + "maps");
                }
                if (only.isEmpty()) {
                    s.sendMessage("§c" + CMD + "play <minigame...|all>");
                    return;
                }
                Party party = plugin.parties().get(p);
                if (party == null) party = plugin.parties().create(p);
                if (party.inGame() || busy(p)) {
                    s.sendMessage("§cA game is already running.");
                    return;
                }
                start(party, only);
            }
            default -> help(s);
        }
    }

    /** For anything that only needs to know if an entity is a live round's projectile shooter. */
    static Player shooter(Entity e) {
        return e instanceof Projectile pr && pr.getShooter() instanceof Player p ? p : null;
    }

    /** Players in a Party Games world who aren't in it any more go back to the waiting area. */
    public void sweep() {
        for (PartyGame g : games) {
            if (g.world == null) continue;
            for (Player p : new ArrayList<>(g.world.getPlayers())) {
                UUID id = p.getUniqueId();
                if (!g.has(id)) plugin.sendToLobby(p);
            }
        }
    }
}
