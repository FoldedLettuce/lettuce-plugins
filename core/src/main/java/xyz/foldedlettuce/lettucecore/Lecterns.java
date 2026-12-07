package xyz.foldedlettuce.lettucecore;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import org.bukkit.Chunk;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Lectern;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerTakeLecternBookEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.LecternInventory;
import org.bukkit.inventory.meta.BookMeta;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Lecterns in the Lobby and the Games waiting area: everyone can read them, only builders can take the book, and every
 * book is copied to lecterns.yml so it can be put back.
 */
final class Lecterns implements Listener, TabExecutor {
    private static final String ADMIN = "lettucecore.lecterns.admin";
    private static final List<String> SUBS = List.of("help", "list", "restore", "give", "forget");
    private static final List<Integer> PORTS = List.of(25570, 25574); // Lobby, Games
    private static final int OLD_KEPT = 5;

    private final JavaPlugin plugin;
    private final File file;
    private final YamlConfiguration saved;

    Lecterns(JavaPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "lecterns.yml");
        this.saved = YamlConfiguration.loadConfiguration(file);
    }

    boolean active() {
        return PORTS.contains(plugin.getServer().getPort());
    }

    void start() {
        if (!active()) return;
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        // catches books placed or edited since the last pass
        plugin.getServer().getScheduler().runTaskTimer(plugin, this::backupAll, 100L, 600L);
    }

    /** The Games waiting area (LettuceGames' lobby.world) or else the main world. Match worlds are left alone. */
    private World world() {
        Plugin games = plugin.getServer().getPluginManager().getPlugin("LettuceGames");
        String name = games == null ? "" : games.getConfig().getString("lobby.world", "");
        World w = name.isEmpty() ? null : plugin.getServer().getWorld(name);
        return w != null ? w : plugin.getServer().getWorlds().get(0);
    }

    private boolean covers(Block block) {
        return block.getType() == Material.LECTERN && block.getWorld().equals(world());
    }

    private static boolean builder(Player p) {
        return p.getGameMode() == GameMode.CREATIVE || p.hasPermission(ADMIN);
    }

    private void backupAll() {
        boolean changed = false;
        for (Chunk chunk : world().getLoadedChunks()) {
            for (var state : chunk.getTileEntities(b -> b.getType() == Material.LECTERN, false)) {
                changed |= backup(state.getBlock());
            }
        }
        if (changed) save();
    }

    /** An empty lectern never overwrites a backup. A replaced book is kept as an older version. */
    private boolean backup(Block block) {
        if (!(block.getState() instanceof Lectern lectern)) return false;
        ItemStack book = lectern.getSnapshotInventory().getItem(0);
        if (book == null || book.getType().isAir()) return false;
        String key = block.getX() + "," + block.getY() + "," + block.getZ();
        ItemStack before = saved.getItemStack(key + ".book");
        if (book.equals(before)) return false;
        if (before != null) {
            List<Object> old = new ArrayList<>(saved.getList(key + ".old", List.of()));
            old.add(0, before);
            saved.set(key + ".old", old.subList(0, Math.min(OLD_KEPT, old.size())));
        }
        saved.set(key + ".book", book);
        saved.set(key + ".block", block.getBlockData().getAsString());
        return true;
    }

    private void save() {
        try {
            saved.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("Couldn't save lecterns.yml: " + e.getMessage());
        }
    }

    // after the waiting area protection and WorldGuard, which both deny the click
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onRead(PlayerInteractEvent event) {
        Block block = event.getClickedBlock();
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || block == null || !covers(block)) return;
        if (event.getPlayer().getGameMode() == GameMode.SPECTATOR) return;
        if (!(block.getState() instanceof Lectern lectern) || lectern.getSnapshotInventory().isEmpty()) return;
        if (backup(block)) save();
        event.setUseInteractedBlock(Event.Result.ALLOW);
        event.setUseItemInHand(Event.Result.DENY);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onOpen(InventoryOpenEvent event) {
        if (event.getInventory() instanceof LecternInventory inv && inv.getHolder() != null
                && covers(inv.getHolder().getBlock())) event.setCancelled(false);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onTake(PlayerTakeLecternBookEvent event) {
        Block block = event.getLectern().getBlock();
        if (!covers(block)) return;
        if (backup(block)) save();
        if (!builder(event.getPlayer())) {
            event.setCancelled(true);
            event.getPlayer().sendMessage("§cThat book stays on the lectern.");
        }
    }

    private static String title(ItemStack book) {
        if (book != null && book.getItemMeta() instanceof BookMeta meta && meta.hasTitle()) return meta.getTitle();
        return "Untitled book";
    }

    private List<String> keys() {
        return new ArrayList<>(new TreeSet<>(saved.getKeys(false)));
    }

    private static int[] xyz(String key) {
        String[] part = key.split(",");
        return new int[]{Integer.parseInt(part[0]), Integer.parseInt(part[1]), Integer.parseInt(part[2])};
    }

    /** Puts the book back if the lectern is empty or gone. Never replaces another book or block. */
    private boolean restore(String key) {
        int[] at = xyz(key);
        Block block = world().getBlockAt(at[0], at[1], at[2]);
        ItemStack book = saved.getItemStack(key + ".book");
        if (book == null) return false;
        if (block.getType().isAir()) {
            block.setBlockData(plugin.getServer().createBlockData(saved.getString(key + ".block", "minecraft:lectern")));
        }
        if (!(block.getState(false) instanceof Lectern lectern) || !lectern.getInventory().isEmpty()) return false;
        // the has_book property follows the inventory
        lectern.getInventory().setItem(0, book.clone());
        return true;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!sender.hasPermission(ADMIN)) {
            sender.sendMessage("§cNo permission.");
            return true;
        }
        if (!active()) {
            sender.sendMessage("§cLectern backups only run in the Lobby and Games.");
            return true;
        }
        String sub = args.length == 0 ? "help" : args[0].toLowerCase();
        if (sub.equals("list")) {
            backupAll();
            List<String> keys = keys();
            if (keys.isEmpty()) sender.sendMessage("§7No books backed up yet. Visit a lectern, then try again.");
            for (int i = 0; i < keys.size(); i++) {
                sender.sendMessage("§f" + (i + 1) + ". " + title(saved.getItemStack(keys.get(i) + ".book"))
                        + " §7at " + keys.get(i) + " (" + saved.getList(keys.get(i) + ".old", List.of()).size() + " older)");
            }
            return true;
        }
        if (sub.equals("restore") && args.length == 2 && args[1].equalsIgnoreCase("all")) {
            long done = keys().stream().filter(this::restore).count();
            sender.sendMessage("§aPut back " + done + " book(s).");
            return true;
        }
        if ((sub.equals("restore") || sub.equals("give") || sub.equals("forget")) && args.length >= 2) {
            List<String> keys = keys();
            int n = number(args[1]);
            if (n < 1 || n > keys.size()) {
                sender.sendMessage("§cNo lectern number " + args[1] + ". See /lecterns list");
                return true;
            }
            String key = keys.get(n - 1);
            if (sub.equals("restore")) {
                sender.sendMessage(restore(key) ? "§aBook put back." : "§eThat spot already has a book or another block.");
            } else if (sub.equals("forget")) {
                saved.set(key, null);
                save();
                sender.sendMessage("§aBackup removed. A book still on that lectern gets backed up again.");
            } else if (sender instanceof Player p) {
                int version = args.length > 2 ? number(args[2]) : 0;
                List<?> old = saved.getList(key + ".old", List.of());
                Object book = version == 0 ? saved.getItemStack(key + ".book")
                        : version >= 1 && version <= old.size() ? old.get(version - 1) : null;
                if (book instanceof ItemStack stack) {
                    p.getInventory().addItem(stack.clone());
                    p.sendMessage("§aGave you a copy of " + title(stack));
                } else p.sendMessage("§cNo version " + args[2] + " of that book.");
            } else sender.sendMessage("Only players can be given a book.");
            return true;
        }
        sender.sendMessage("§f/lecterns list §7- backed up books");
        sender.sendMessage("§f/lecterns restore <number|all> §7- put back missing books");
        sender.sendMessage("§f/lecterns give <number> [older version] §7- get a copy");
        sender.sendMessage("§f/lecterns forget <number> §7- drop a backup");
        return true;
    }

    private static int number(String text) {
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        if (!sender.hasPermission(ADMIN) || !active()) return List.of();
        List<String> options = new ArrayList<>();
        String sub = args[0].toLowerCase();
        if (args.length == 1) options.addAll(SUBS);
        else if (args.length == 2 && (sub.equals("restore") || sub.equals("give") || sub.equals("forget"))) {
            for (int i = 1; i <= keys().size(); i++) options.add(String.valueOf(i));
            if (sub.equals("restore")) options.add("all");
        } else if (args.length == 3 && sub.equals("give")) {
            int n = number(args[1]);
            if (n >= 1 && n <= keys().size()) {
                for (int i = 1; i <= saved.getList(keys().get(n - 1) + ".old", List.of()).size(); i++) options.add(String.valueOf(i));
            }
        }
        String typed = args[args.length - 1].toLowerCase();
        return options.stream().filter(o -> o.startsWith(typed)).toList();
    }
}
