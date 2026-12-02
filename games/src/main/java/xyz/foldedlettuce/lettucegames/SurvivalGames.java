package xyz.foldedlettuce.lettucegames;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Switch;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Hanging;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.bukkit.event.block.LeavesDecayEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.hanging.HangingBreakEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;
import java.util.stream.Stream;

/** The Survival Games arena: setup commands, per-game copies, chest loot and map protection. */
public class SurvivalGames implements Listener {
    /** seconds everyone is held on their spot at the start */
    public static final int COUNTDOWN = 10;

    private final LettuceGames plugin;
    private final File file;
    private YamlConfiguration data;

    public SurvivalGames(LettuceGames plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "survivalgames.yml");
        this.data = YamlConfiguration.loadConfiguration(file);
    }

    // ------------------------------------------------------------------ arena

    /** What's still missing before a game can start, or null if it's ready. */
    public String problem() {
        if (editing() != null) return "the arena is open for editing (/lg sg save).";
        String folder = data.getString("folder", "");
        if (folder.isEmpty() || !new File(folder).isDirectory()) return "no arena saved (/lg sg edit, then /lg sg save).";
        if (data.getStringList("spawns").size() < 2) return "it needs at least 2 spawn spots (/lg sg spawn).";
        if (!data.contains("middle")) return "no middle set (/lg sg middle).";
        return null;
    }

    public int radius() {
        return Math.max(50, data.getInt("size", 600) / 2);
    }

    private static Location read(World w, String s) {
        String[] a = s.split(",");
        return new Location(w, Double.parseDouble(a[0]), Double.parseDouble(a[1]), Double.parseDouble(a[2]));
    }

    private static String write(Location l) {
        return (l.getBlockX() + 0.5) + "," + l.getY() + "," + (l.getBlockZ() + 0.5);
    }

    public Location middle(World w) {
        return read(w, data.getString("middle", "0.5,70,0.5"));
    }

    public List<Location> spawns(World w) {
        List<Location> out = new ArrayList<>();
        for (String s : data.getStringList("spawns")) out.add(read(w, s));
        return out;
    }

    /** Copies the saved arena next to itself under the game's world name, off the main thread. */
    public void copyArena(String name, Consumer<Boolean> done) {
        Path from = new File(data.getString("folder", "")).toPath().toAbsolutePath();
        Path to = from.resolveSibling(name);
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            boolean ok = true;
            try (Stream<Path> walk = Files.walk(from)) {
                for (Path p : (Iterable<Path>) walk::iterator) {
                    Path rel = from.relativize(p);
                    String r = rel.toString().replace('\\', '/');
                    // identity files must not be copied or the server thinks it's the same world twice
                    if (r.equals("uid.dat") || r.equals("session.lock") || r.equals("data/paper/metadata.dat")) continue;
                    Path target = to.resolve(rel);
                    if (Files.isDirectory(p)) Files.createDirectories(target);
                    else Files.copy(p, target, StandardCopyOption.REPLACE_EXISTING);
                }
            } catch (IOException e) {
                plugin.getLogger().warning("Couldn't copy the Survival Games arena: " + e);
                ok = false;
            }
            boolean result = ok;
            Bukkit.getScheduler().runTask(plugin, () -> done.accept(result));
        });
    }

    /** Throws away a copy that never got loaded. */
    public void discard(String name) {
        File from = new File(data.getString("folder", "")).getAbsoluteFile();
        plugin.deleteFolder(new File(from.getParentFile(), name));
    }

    // ------------------------------------------------------------------ lift

    private Block lever(World w) {
        String s = data.getString("lever", "");
        if (s.isEmpty()) return null;
        Location l = read(w, s);
        return w.getBlockAt(l.getBlockX(), l.getBlockY(), l.getBlockZ());
    }

    /** Flips the map's own lift lever, same as a host pushing it. */
    public void fireLift(World w) {
        Block b = lever(w);
        if (b == null) return;
        if (!(b.getBlockData() instanceof Switch sw)) {
            plugin.getLogger().warning("Survival Games: no lever where /lg sg lever was set.");
            return;
        }
        sw.setPowered(!sw.isPowered());
        b.setBlockData(sw, true);
        // the wiring hangs off the block the lever sits on, so that block's neighbors need an update too
        BlockFace toSupport = switch (sw.getAttachedFace()) {
            case FLOOR -> BlockFace.DOWN;
            case CEILING -> BlockFace.UP;
            case WALL -> sw.getFacing().getOppositeFace();
        };
        Block support = b.getRelative(toSupport);
        if (support.getState() instanceof org.bukkit.block.TileState) return;
        BlockData original = support.getBlockData();
        support.setType(Material.AIR, false);
        support.setBlockData(original, true);
    }

    /** A pad spot, moved up out of any floor the lift has since raised into it. */
    public static Location clearOf(Location pad) {
        Location l = pad.clone();
        for (int i = 0; i < 8; i++) {
            if (l.getBlock().isPassable() && l.clone().add(0, 1, 0).getBlock().isPassable()) return l;
            l.add(0, 1, 0);
        }
        return pad;
    }

    // ------------------------------------------------------------------ setup commands

    private World editing() {
        String n = data.getString("editing", "");
        return n.isEmpty() ? null : Bukkit.getWorld(n);
    }

    private void persist() {
        try {
            data.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("Couldn't save survivalgames.yml: " + e.getMessage());
        }
    }

    public void command(CommandSender s, String[] args) {
        String sub = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
        if (sub.equals("info")) {
            String problem = problem();
            s.sendMessage("§7Spawns: §f" + data.getStringList("spawns").size() + " §7size: §f" + radius() * 2
                    + " §7lift: §f" + (data.contains("lever") ? "set" : "not set"));
            s.sendMessage(problem == null ? "§aReady to play." : "§eNot ready: " + problem);
            return;
        }
        if (!(s instanceof Player p)) {
            s.sendMessage("Run this in game (or use /lg sg info).");
            return;
        }
        if (sub.equals("edit")) {
            String name = args.length > 2 ? args[2] : "sg_original";
            if (name.startsWith(plugin.worldPrefix()) || !name.matches("[a-z0-9_\\-]+")) {
                p.sendMessage("§cUse a lowercase folder name that doesn't start with " + plugin.worldPrefix());
                return;
            }
            String saved = data.getString("folder", "");
            boolean known = Bukkit.getWorld(name) != null || new File(Bukkit.getWorldContainer(), name).isDirectory()
                    || (new File(saved).getName().equals(name) && new File(saved).isDirectory());
            if (!known) {
                p.sendMessage("§cNo folder called " + name + " in the server's main directory.");
                return;
            }
            World w = Bukkit.createWorld(new WorldCreator(name));
            if (w == null) {
                p.sendMessage("§cCouldn't load it. Check the console.");
                return;
            }
            w.setAutoSave(true);
            data.set("editing", name);
            persist();
            p.teleport(data.contains("middle") ? middle(w) : w.getSpawnLocation());
            p.setGameMode(GameMode.CREATIVE);
            p.sendMessage("§aEditing the arena. Stand in the middle: §f/lg sg middle§a. Stand on each spot: §f/lg sg spawn§a. Then §f/lg sg save§a.");
            return;
        }
        World w = editing();
        if (w == null || !p.getWorld().equals(w)) {
            p.sendMessage("§e/lg sg edit [folder] §7- open the arena");
            p.sendMessage("§e/lg sg middle | spawn | lever | undo | clear | size <blocks> | save");
            p.sendMessage("§e/lg sg info §7- is it ready?");
            return;
        }
        List<String> spawns = new ArrayList<>(data.getStringList("spawns"));
        switch (sub) {
            case "middle" -> {
                data.set("middle", write(p.getLocation()));
                w.setSpawnLocation(p.getLocation());
                p.sendMessage("§aMiddle set.");
            }
            case "spawn" -> {
                spawns.add(write(p.getLocation()));
                data.set("spawns", spawns);
                p.sendMessage("§aSpot #" + spawns.size() + " added.");
            }
            case "lever" -> {
                Block b = p.getTargetBlockExact(6);
                if (b == null || b.getType() != Material.LEVER) {
                    p.sendMessage("§cLook right at the lift lever and run it again.");
                    return;
                }
                data.set("lever", b.getX() + "," + b.getY() + "," + b.getZ());
                p.sendMessage("§aLift lever set. Leave it in the lowered position when you save.");
            }
            case "undo" -> {
                if (!spawns.isEmpty()) spawns.remove(spawns.size() - 1);
                data.set("spawns", spawns);
                p.sendMessage("§e" + spawns.size() + " spots left.");
            }
            case "clear" -> {
                data.set("spawns", new ArrayList<String>());
                p.sendMessage("§eAll spots cleared.");
            }
            case "size" -> {
                try {
                    data.set("size", Math.max(100, Integer.parseInt(args[2])));
                    p.sendMessage("§aBorder size is " + radius() * 2 + " blocks across.");
                } catch (RuntimeException e) {
                    p.sendMessage("§c/lg sg size <blocks across>");
                }
            }
            case "save" -> {
                w.save();
                data.set("folder", w.getWorldFolder().getAbsolutePath());
                data.set("editing", null);
                for (Player other : new ArrayList<>(w.getPlayers())) plugin.sendToLobby(other);
                boolean unloaded = Bukkit.unloadWorld(w, true);
                if (!unloaded) data.set("editing", w.getName());
                p.sendMessage(unloaded ? "§aArena saved." : "§cCouldn't unload the arena, try save again.");
            }
            default -> p.sendMessage("§e/lg sg middle | spawn | lever | undo | clear | size <blocks> | save");
        }
        persist();
    }

    // ------------------------------------------------------------------ loot

    private record Loot(Material type, int min, int max, int weight) {}

    private static Loot loot(Material m, int min, int max, int weight) {
        return new Loot(m, min, max, weight);
    }

    private static final List<Loot> OUTER = List.of(
            loot(Material.APPLE, 1, 3, 10), loot(Material.BREAD, 1, 2, 8), loot(Material.CARROT, 1, 3, 6),
            loot(Material.MELON_SLICE, 2, 4, 6), loot(Material.COOKIE, 2, 4, 4), loot(Material.PORKCHOP, 1, 2, 5),
            loot(Material.WHEAT, 1, 3, 4), loot(Material.WOODEN_SWORD, 1, 1, 5), loot(Material.WOODEN_AXE, 1, 1, 6),
            loot(Material.STONE_AXE, 1, 1, 3), loot(Material.LEATHER_HELMET, 1, 1, 4), loot(Material.LEATHER_CHESTPLATE, 1, 1, 3),
            loot(Material.LEATHER_LEGGINGS, 1, 1, 3), loot(Material.LEATHER_BOOTS, 1, 1, 4), loot(Material.GOLDEN_HELMET, 1, 1, 2),
            loot(Material.GOLDEN_BOOTS, 1, 1, 2), loot(Material.STICK, 1, 2, 5), loot(Material.FLINT, 1, 2, 3),
            loot(Material.FEATHER, 1, 2, 3), loot(Material.FISHING_ROD, 1, 1, 3), loot(Material.GOLD_INGOT, 1, 2, 2),
            loot(Material.BOW, 1, 1, 2), loot(Material.ARROW, 2, 4, 3));

    private static final List<Loot> MIDDLE = List.of(
            loot(Material.COOKED_PORKCHOP, 1, 2, 6), loot(Material.BREAD, 1, 3, 6), loot(Material.STONE_SWORD, 1, 1, 5),
            loot(Material.STONE_AXE, 1, 1, 5), loot(Material.CHAINMAIL_HELMET, 1, 1, 4), loot(Material.CHAINMAIL_CHESTPLATE, 1, 1, 2),
            loot(Material.CHAINMAIL_LEGGINGS, 1, 1, 3), loot(Material.CHAINMAIL_BOOTS, 1, 1, 4), loot(Material.GOLDEN_CHESTPLATE, 1, 1, 3),
            loot(Material.IRON_HELMET, 1, 1, 2), loot(Material.IRON_BOOTS, 1, 1, 2), loot(Material.IRON_INGOT, 1, 1, 4),
            loot(Material.STICK, 1, 2, 4), loot(Material.BOW, 1, 1, 4), loot(Material.ARROW, 3, 6, 3),
            loot(Material.FLINT_AND_STEEL, 1, 1, 2), loot(Material.GOLDEN_APPLE, 1, 1, 1));

    private void fill(Inventory inv, boolean middle) {
        inv.clear();
        ThreadLocalRandom r = ThreadLocalRandom.current();
        List<Loot> table = middle ? MIDDLE : OUTER;
        int total = 0;
        for (Loot l : table) total += l.weight();
        int count = middle ? r.nextInt(3, 6) : r.nextInt(2, 5);
        for (int i = 0; i < count; i++) {
            int pick = r.nextInt(total);
            for (Loot l : table) {
                pick -= l.weight();
                if (pick >= 0) continue;
                ItemStack it = new ItemStack(l.type(), r.nextInt(l.min(), l.max() + 1));
                // flint and steel only gets a few uses
                if (l.type() == Material.FLINT_AND_STEEL
                        && it.getItemMeta() instanceof org.bukkit.inventory.meta.Damageable d) {
                    d.setDamage(l.type().getMaxDurability() - 4);
                    it.setItemMeta(d);
                }
                place(inv, it);
                // a bow always brings some arrows
                if (l.type() == Material.BOW) place(inv, new ItemStack(Material.ARROW, r.nextInt(3, 6)));
                break;
            }
        }
    }

    private static void place(Inventory inv, ItemStack it) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        for (int tries = 0; tries < 20; tries++) {
            int slot = r.nextInt(inv.getSize());
            if (inv.getItem(slot) == null) {
                inv.setItem(slot, it);
                return;
            }
        }
        inv.addItem(it);
    }

    // ------------------------------------------------------------------ events

    private Match match(World w) {
        Match m = plugin.matchFor(w);
        return m != null && m.mode == Mode.SURVIVALGAMES ? m : null;
    }

    @EventHandler(ignoreCancelled = true)
    public void onOpen(InventoryOpenEvent e) {
        if (!(e.getPlayer() instanceof Player p)) return;
        Match m = match(p.getWorld());
        if (m == null || !m.alive.contains(p.getUniqueId())) return;
        Location l = e.getInventory().getLocation();
        if (l == null || l.getWorld() == null) return;
        Material t = l.getBlock().getType();
        if (t != Material.CHEST && t != Material.TRAPPED_CHEST) return;
        if (!m.filledChests.add(Match.blockKey(l.getBlock()))) return;
        Location c = m.middle();
        double reach = plugin.getConfig().getDouble("survivalgames.middle-radius", 20);
        fill(e.getInventory(), Math.hypot(l.getX() - c.getX(), l.getZ() - c.getZ()) <= reach);
    }

    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        Player p = e.getPlayer();
        Match m = match(p.getWorld());
        if (m == null || m.loading || m.elapsed >= COUNTDOWN || !m.alive.contains(p.getUniqueId())) return;
        Location from = e.getFrom(), to = e.getTo();
        if (from.getX() == to.getX() && from.getZ() == to.getZ()) return;
        Location back = from.clone();
        back.setYaw(to.getYaw());
        back.setPitch(to.getPitch());
        e.setTo(back);
    }

    /** no hitting or shooting during the countdown */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        Match m = match(e.getEntity().getWorld());
        if (m == null) return;
        if (e.getEntity() instanceof Hanging || m.elapsed < COUNTDOWN) e.setCancelled(true);
    }

    /** The only things that can be broken: plants, leaves, mushrooms, webs, cake and fire. */
    private static boolean breakable(Material t) {
        String n = t.name();
        return n.endsWith("_LEAVES") || n.endsWith("_MUSHROOM") || n.equals("SHORT_GRASS") || n.equals("TALL_GRASS")
                || n.equals("FERN") || n.equals("LARGE_FERN") || n.equals("DEAD_BUSH") || n.equals("POPPY")
                || n.equals("DANDELION") || n.equals("COBWEB") || n.equals("CAKE") || n.equals("FIRE");
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Match m = match(e.getBlock().getWorld());
        if (m == null) return;
        if (m.elapsed < COUNTDOWN || !breakable(e.getBlock().getType())) {
            e.setCancelled(true);
            return;
        }
        if (!e.getBlock().getType().name().endsWith("_MUSHROOM")) e.setDropItems(false);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (match(e.getBlock().getWorld()) == null) return;
        Material t = e.getBlockPlaced().getType();
        if (t != Material.CAKE && t != Material.FIRE) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent e) {
        if (match(e.getPlayer().getWorld()) != null) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent e) {
        if (match(e.getPlayer().getWorld()) != null) e.setCancelled(true);
    }

    /** only the game pulls the lift lever */
    @EventHandler(priority = EventPriority.LOW)
    public void onLever(PlayerInteractEvent e) {
        Block b = e.getClickedBlock();
        if (b == null || e.getAction() != Action.RIGHT_CLICK_BLOCK || match(b.getWorld()) == null) return;
        if (b.equals(lever(b.getWorld()))) e.setCancelled(true);
    }

    @EventHandler
    public void onTrample(PlayerInteractEvent e) {
        Block b = e.getClickedBlock();
        if (b == null || match(b.getWorld()) == null) return;
        if (e.getAction() == Action.PHYSICAL && b.getType() == Material.FARMLAND) e.setCancelled(true);
        if (e.getAction() == Action.RIGHT_CLICK_BLOCK && b.getType().name().startsWith("POTTED_")) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onFrame(PlayerInteractEntityEvent e) {
        if (e.getRightClicked() instanceof Hanging && match(e.getPlayer().getWorld()) != null) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onHanging(HangingBreakEvent e) {
        if (match(e.getEntity().getWorld()) != null) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) {
        if (match(e.getEntity().getWorld()) != null) e.blockList().clear();
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockExplode(org.bukkit.event.block.BlockExplodeEvent e) {
        if (match(e.getBlock().getWorld()) != null) e.blockList().clear();
    }

    @EventHandler(ignoreCancelled = true)
    public void onBurn(BlockBurnEvent e) {
        if (match(e.getBlock().getWorld()) != null) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onSpread(BlockSpreadEvent e) {
        if (match(e.getBlock().getWorld()) != null) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onDecay(LeavesDecayEvent e) {
        if (match(e.getBlock().getWorld()) != null) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onEntityChange(EntityChangeBlockEvent e) {
        if (!(e.getEntity() instanceof org.bukkit.entity.FallingBlock) && match(e.getBlock().getWorld()) != null) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onSpawn(CreatureSpawnEvent e) {
        if (match(e.getLocation().getWorld()) == null) return;
        String why = e.getSpawnReason().name();
        if (why.equals("NATURAL") || why.equals("CHUNK_GEN")) e.setCancelled(true);
    }
}
