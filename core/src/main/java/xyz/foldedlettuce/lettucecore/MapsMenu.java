package xyz.foldedlettuce.lettucecore;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

/** /maps: a compass menu of Multiverse worlds. Only active on servers that have Multiverse-Core. */
final class MapsMenu implements Listener, TabExecutor {
    private static final String ADMIN = "lettucecore.maps.admin";
    private static final String PLOTS_SPAWN = ""; // slot marker, no world has an empty name
    private static final List<String> SUBS = List.of("help", "name", "icon", "hide", "show");

    private final JavaPlugin plugin;
    private final NamespacedKey itemKey;

    private static final String GUIDE = "?"; // slot marker, not a valid world name
    private static final String SERVERS = "!"; // slot marker for the server selector, far right of the bottom row

    private final BuildGuide guide;

    MapsMenu(JavaPlugin plugin, BuildGuide guide) {
        this.plugin = plugin;
        this.guide = guide;
        this.itemKey = new NamespacedKey(plugin, "maps_compass");
    }

    static boolean available(JavaPlugin plugin) {
        return plugin.getServer().getPluginManager().getPlugin("Multiverse-Core") != null;
    }

    /** One menu. Slot number to world name, where null means My Plot and empty means the plot world spawn. */
    private static final class Holder implements InventoryHolder {
        final Map<Integer, String> slots = new HashMap<>();
        Inventory inventory;

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private boolean hasPlots() {
        return plugin.getServer().getPluginManager().getPlugin("PlotSquared") != null;
    }

    private Set<String> plotWorlds() {
        File file = new File(plugin.getDataFolder().getParentFile(), "PlotSquared/config/worlds.yml");
        var section = YamlConfiguration.loadConfiguration(file).getConfigurationSection("worlds");
        return section == null ? Set.of() : section.getKeys(false);
    }

    /** The first loaded PlotSquared world, or the main world if there isn't one. */
    private World plotWorld() {
        for (String name : plotWorlds()) {
            World w = plugin.getServer().getWorld(name);
            if (w != null) return w;
        }
        return plugin.getServer().getWorlds().get(0);
    }

    /** Every loaded world except the main world's three dimensions and plot worlds. */
    private List<World> mapWorlds() {
        String main = plugin.getServer().getWorlds().get(0).getName();
        Set<String> skip = new HashSet<>(plotWorlds());
        skip.add(main);
        skip.add(main + "_nether");
        skip.add(main + "_the_end");
        List<World> out = new ArrayList<>();
        for (World w : plugin.getServer().getWorlds()) {
            if (!skip.contains(w.getName())) out.add(w);
        }
        out.sort((a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        return out;
    }

    private String path(String world, String field) {
        return "maps." + world + "." + field;
    }

    private String displayName(String world) {
        String set = plugin.getConfig().getString(path(world, "name"));
        if (set != null) return set;
        StringBuilder out = new StringBuilder();
        for (String word : world.split("[_\\- ]+")) {
            if (word.isEmpty()) continue;
            if (out.length() > 0) out.append(' ');
            out.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
        }
        return out.toString();
    }

    private static ItemStack item(Material material, String name, String hint) {
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        meta.displayName(Component.text(name, NamedTextColor.GREEN).decoration(TextDecoration.ITALIC, false));
        meta.lore(List.of(Component.text(hint, NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false)));
        stack.setItemMeta(meta);
        return stack;
    }

    private void open(Player p) {
        Holder holder = new Holder();
        List<String> entries = new ArrayList<>();
        if (hasPlots()) entries.add(GUIDE);
        entries.add(PLOTS_SPAWN);
        if (hasPlots()) entries.add(null);
        for (World w : mapWorlds()) {
            if (plugin.getConfig().getBoolean(path(w.getName(), "hidden"))) continue;
            if (p.hasPermission("multiverse.access." + w.getName())) entries.add(w.getName());
        }
        // the last slot (far right, bottom row) is always the server selector, so leave it free
        int size = Math.min(54, ((entries.size() + 1 + 8) / 9) * 9);
        holder.inventory = plugin.getServer().createInventory(holder, size, Component.text("Maps"));
        holder.slots.put(size - 1, SERVERS);
        holder.inventory.setItem(size - 1, item(Material.COMPASS, "Switch Server", "Go to the Lobby, Games, Skyblock and more"));
        for (int i = 0; i < Math.min(size - 1, entries.size()); i++) {
            String world = entries.get(i);
            holder.slots.put(i, world);
            if (GUIDE.equals(world)) {
                holder.inventory.setItem(i, item(Material.WRITABLE_BOOK, "How to Build", "New here? Start with this"));
                continue;
            }
            if (PLOTS_SPAWN.equals(world)) {
                holder.inventory.setItem(i, item(Material.BRICKS, "Creative Plots", "Click to go to the plot world"));
                continue;
            }
            if (world == null) {
                holder.inventory.setItem(i, item(Material.GRASS_BLOCK, "My Plot", "Click to go to your plot"));
                continue;
            }
            Material icon = Material.matchMaterial(plugin.getConfig().getString(path(world, "icon"), "FILLED_MAP"));
            if (icon == null || !icon.isItem() || icon.isAir()) icon = Material.FILLED_MAP;
            holder.inventory.setItem(i, item(icon, displayName(world), "Click to explore"));
        }
        p.openInventory(holder.inventory);
    }

    private boolean isCompass(ItemStack stack) {
        return stack != null && stack.hasItemMeta()
                && stack.getItemMeta().getPersistentDataContainer().has(itemKey, PersistentDataType.BYTE);
    }

    private void giveCompass(Player p) {
        for (ItemStack stack : p.getInventory().getContents()) {
            if (isCompass(stack)) return;
        }
        // recovery compass, because WorldEdit/FAWE use the normal compass as a teleport tool
        ItemStack compass = item(Material.RECOVERY_COMPASS, "Maps", "Right click for maps and how to build");
        ItemMeta meta = compass.getItemMeta();
        meta.getPersistentDataContainer().set(itemKey, PersistentDataType.BYTE, (byte) 1);
        compass.setItemMeta(meta);
        if (p.getInventory().getItem(8) == null) p.getInventory().setItem(8, compass);
        else p.getInventory().addItem(compass);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        giveCompass(event.getPlayer());
    }

    @EventHandler
    public void onUse(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_AIR && event.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        if (!isCompass(event.getItem())) return;
        event.setCancelled(true);
        open(event.getPlayer());
    }

    @EventHandler
    public void onDrop(PlayerDropItemEvent event) {
        if (isCompass(event.getItemDrop().getItemStack())) event.setCancelled(true);
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!(event.getInventory().getHolder() instanceof Holder holder)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player p)) return;
        int slot = event.getRawSlot();
        if (!holder.slots.containsKey(slot)) return;
        String world = holder.slots.get(slot);
        // run next tick, closing an inventory inside its own click event isn't safe
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            p.closeInventory();
            if (SERVERS.equals(world)) p.performCommand("servers");
            else if (GUIDE.equals(world)) guide.open(p);
            else if (PLOTS_SPAWN.equals(world)) p.teleportAsync(plotWorld().getSpawnLocation());
            else p.performCommand(world == null ? "plot home" : "mv tp " + world);
        });
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (event.getInventory().getHolder() instanceof Holder) event.setCancelled(true);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!available(plugin)) {
            sender.sendMessage("§cThere are no extra maps on this server.");
            return true;
        }
        if (args.length == 0) {
            if (sender instanceof Player p) {
                giveCompass(p);
                open(p);
            } else sender.sendMessage("Only players can open the menu. Try /maps help");
            return true;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        if (sub.equals("help") || !sender.hasPermission(ADMIN)) {
            sender.sendMessage("§f/maps §7- open the map menu");
            if (sender.hasPermission(ADMIN)) {
                sender.sendMessage("§f/maps name <world> <name...> §7- set a map's menu name");
                sender.sendMessage("§f/maps icon <world> <item> §7- set a map's menu icon");
                sender.sendMessage("§f/maps hide <world> §7- remove a map from the menu");
                sender.sendMessage("§f/maps show <world> §7- put it back");
            }
            return true;
        }
        if (!SUBS.contains(sub) || args.length < 2) {
            sender.sendMessage("§cTry /maps help");
            return true;
        }
        String world = args[1];
        if (mapWorlds().stream().noneMatch(w -> w.getName().equals(world))) {
            sender.sendMessage("§cNo loaded map called " + world);
            return true;
        }
        switch (sub) {
            case "hide" -> plugin.getConfig().set(path(world, "hidden"), true);
            case "show" -> plugin.getConfig().set(path(world, "hidden"), null);
            case "name" -> {
                if (args.length < 3) {
                    sender.sendMessage("§c/maps name <world> <name...>");
                    return true;
                }
                plugin.getConfig().set(path(world, "name"), String.join(" ", List.of(args).subList(2, args.length)));
            }
            case "icon" -> {
                Material icon = args.length < 3 ? null : Material.matchMaterial(args[2]);
                if (icon == null || !icon.isItem() || icon.isAir()) {
                    sender.sendMessage("§c/maps icon <world> <item>");
                    return true;
                }
                plugin.getConfig().set(path(world, "icon"), icon.name());
            }
            default -> {
                return true;
            }
        }
        plugin.saveConfig();
        sender.sendMessage("§aSaved " + world);
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        if (!available(plugin) || !sender.hasPermission(ADMIN)) return List.of();
        if (args.length == 1) return matching(SUBS, args[0]);
        String sub = args[0].toLowerCase(Locale.ROOT);
        if (sub.equals("help") || !SUBS.contains(sub)) return List.of();
        if (args.length == 2) return matching(mapWorlds().stream().map(World::getName).toList(), args[1]);
        if (args.length == 3 && sub.equals("icon")) {
            List<String> items = new ArrayList<>();
            for (Material m : Material.values()) {
                if (!m.name().startsWith("LEGACY_") && m.isItem() && !m.isAir()) items.add(m.name().toLowerCase(Locale.ROOT));
            }
            return matching(items, args[2]);
        }
        return List.of();
    }

    private static List<String> matching(List<String> options, String typed) {
        String start = typed.toLowerCase(Locale.ROOT);
        return options.stream().filter(o -> o.toLowerCase(Locale.ROOT).startsWith(start)).toList();
    }
}
