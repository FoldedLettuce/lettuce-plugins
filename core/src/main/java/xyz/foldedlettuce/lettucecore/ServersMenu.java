package xyz.foldedlettuce.lettucecore;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.List;
import java.io.File;
import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.GameMode;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.persistence.PersistentDataType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;

/** /servers: pick another server on the network. */
final class ServersMenu implements Listener, TabExecutor {
    private record Entry(int slot, String server, int port, Material icon, Material offlineIcon, String name,
                         List<String> lore, boolean hideWhenHere) {}

    private final JavaPlugin plugin;
    private final NamespacedKey itemKey;
    private final YamlConfiguration config;
    private final List<Entry> entries = new ArrayList<>();
    private final Map<String, ServerPing.Result> up = new ConcurrentHashMap<>();

    ServersMenu(JavaPlugin plugin) {
        this.plugin = plugin;
        this.itemKey = new NamespacedKey(plugin, "server_selector");
        File file = new File(plugin.getDataFolder(), "servers.yml");
        if (!file.exists()) plugin.saveResource("servers.yml", false);
        this.config = YamlConfiguration.loadConfiguration(file);
        var section = config.getConfigurationSection("servers");
        if (section == null) return;
        for (String key : section.getKeys(false)) {
            var c = section.getConfigurationSection(key);
            if (c == null) continue;
            entries.add(new Entry(c.getInt("slot"), key, c.getInt("port"),
                    material(c.getString("icon"), Material.GRASS_BLOCK),
                    material(c.getString("offline-icon"), Material.GRAY_DYE),
                    c.getString("name", key), c.getStringList("lore"), c.getBoolean("hide-when-here")));
        }
    }

    /** Keeps the online counts fresh. */
    void start() {
        plugin.getServer().getScheduler().runTaskTimerAsynchronously(plugin, () -> {
            String host = config.getString("host", "127.0.0.1");
            for (Entry e : entries) {
                ServerPing.Result r = ServerPing.ping(host, e.port());
                if (r == null) up.remove(e.server());
                else up.put(e.server(), r);
            }
        }, 20L, 100L);
        // redraw open menus so counts move while you're looking
        plugin.getServer().getScheduler().runTaskTimer(plugin, () -> {
            for (Player p : plugin.getServer().getOnlinePlayers()) {
                if (p.getOpenInventory().getTopInventory().getHolder() instanceof Holder holder) fill(holder);
            }
        }, 40L, 40L);
    }

    private static Material material(String name, Material fallback) {
        Material m = name == null ? null : Material.matchMaterial(name);
        return m != null && m.isItem() ? m : fallback;
    }

    private static Component text(String legacy) {
        return LegacyComponentSerializer.legacyAmpersand().deserialize(legacy).decoration(TextDecoration.ITALIC, false);
    }

    private static ItemStack item(Material material, String name, List<String> lore) {
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        meta.displayName(text(name));
        meta.lore(lore.stream().map(ServersMenu::text).toList());
        stack.setItemMeta(meta);
        return stack;
    }

    private boolean here(Entry e) {
        return e.port() == plugin.getServer().getPort();
    }

    /** Servers they weren't given don't exist to them. Anyone with no access set up yet sees all, as before. */
    private boolean allowed(Player p, Entry e) {
        return p == null || p.hasPermission("lettuce.server." + e.server().toLowerCase())
                || entries.stream().noneMatch(x -> p.hasPermission("lettuce.server." + x.server().toLowerCase()));
    }

    /**
     * Slot to server. Each row from the config is centred on whatever this player can see, in slot order, so a
     * hidden server doesn't leave the menu lopsided.
     */
    private Map<Integer, Entry> layout(Player viewer, int size) {
        Map<Integer, List<Entry>> rows = new java.util.TreeMap<>();
        entries.stream().sorted(java.util.Comparator.comparingInt(Entry::slot))
                .filter(e -> e.slot() >= 0 && e.slot() < size && !(e.hideWhenHere() && here(e)) && allowed(viewer, e))
                .forEach(e -> rows.computeIfAbsent(e.slot() / 9, k -> new ArrayList<>()).add(e));
        Map<Integer, Entry> out = new java.util.HashMap<>();
        rows.forEach((row, list) -> {
            int n = list.size(), gap = n <= 5 ? 2 : 1, start = (9 - (n - 1) * gap - 1) / 2;
            for (int i = 0; i < n; i++) out.put(row * 9 + start + i * gap, list.get(i));
        });
        return out;
    }

    private static final class Holder implements InventoryHolder {
        final Map<Integer, Entry> shown = new java.util.HashMap<>();
        Inventory inventory;
        Player viewer;

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private void open(Player p) {
        Holder holder = new Holder();
        int rows = Math.max(1, Math.min(6, config.getInt("rows", 3)));
        holder.inventory = plugin.getServer().createInventory(holder, rows * 9,
                text(config.getString("title", "Servers")));
        holder.viewer = p;
        fill(holder);
        p.openInventory(holder.inventory);
    }

    private void fill(Holder holder) {
        Inventory inv = holder.inventory;
        ItemStack filler = item(Material.GRAY_STAINED_GLASS_PANE, " ", List.of());
        for (int i = 0; i < inv.getSize(); i++) inv.setItem(i, filler);
        holder.shown.clear();
        holder.shown.putAll(layout(holder.viewer, inv.getSize()));
        for (var spot : holder.shown.entrySet()) {
            Entry e = spot.getValue();
            ServerPing.Result r = up.get(e.server());
            List<String> lore = new ArrayList<>(e.lore());
            lore.add("");
            if (r != null) lore.add("&7Online: &f" + r.online() + "&7/&f" + r.max());
            else lore.add("&cAsleep or offline");
            lore.add("");
            lore.add(here(e) ? "&aYou're here" : r != null ? "&eClick to join!" : "&eClick to try waking it");
            inv.setItem(spot.getKey(), item(r != null ? e.icon() : e.offlineIcon(), e.name(), lore));
        }
    }

    // ---------- the Lobby compass ----------

    private boolean isSelector(ItemStack stack) {
        return stack != null && stack.hasItemMeta()
                && stack.getItemMeta().getPersistentDataContainer().has(itemKey, PersistentDataType.BYTE);
    }

    private boolean givesCompass(Player p) {
        // ServerSelectorX hands out its own, so wait until it's removed
        return !plugin.getServer().getPluginManager().isPluginEnabled("ServerSelectorX")
                && config.getIntegerList("compass.ports").contains(plugin.getServer().getPort())
                && config.getStringList("compass.worlds").contains(p.getWorld().getName());
    }

    private void giveCompass(Player p) {
        if (!givesCompass(p)) return;
        for (ItemStack stack : p.getInventory().getContents()) {
            if (isSelector(stack)) return;
        }
        ItemStack compass = item(Material.COMPASS, config.getString("compass.name", "Server Selector"),
                List.of(config.getString("compass.lore", "")));
        ItemMeta meta = compass.getItemMeta();
        meta.getPersistentDataContainer().set(itemKey, PersistentDataType.BYTE, (byte) 1);
        compass.setItemMeta(meta);
        int slot = Math.max(0, Math.min(8, config.getInt("compass.slot", 4)));
        if (p.getInventory().getItem(slot) == null) p.getInventory().setItem(slot, compass);
        else p.getInventory().addItem(compass);
    }

    private void giveSoon(Player p) {
        // after anything else that resets inventories on the same event
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline()) giveCompass(p);
        }, 5L);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        if (config.getBoolean("spawn-on-join", true)
                && config.getIntegerList("compass.ports").contains(plugin.getServer().getPort())) {
            // for everyone: with every permission (on /duty) other plugins' spawn-on-join can treat you as exempt
            plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                if (p.isOnline()) p.teleportAsync(plugin.getServer().getWorlds().get(0).getSpawnLocation().add(0.5, 0, 0.5));
            }, 2L);
        }
        giveSoon(p);
    }

    @EventHandler
    public void onWorld(PlayerChangedWorldEvent event) {
        giveSoon(event.getPlayer());
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent event) {
        giveSoon(event.getPlayer());
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent event) {
        event.getDrops().removeIf(this::isSelector);
    }

    @EventHandler
    public void onUse(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_AIR && event.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        if (!isSelector(event.getItem())) return;
        event.setCancelled(true);
        open(event.getPlayer());
    }

    @EventHandler
    public void onDrop(PlayerDropItemEvent event) {
        if (isSelector(event.getItemDrop().getItemStack())) event.setCancelled(true);
    }

    @EventHandler
    public void onSwap(PlayerSwapHandItemsEvent event) {
        if (isSelector(event.getMainHandItem()) || isSelector(event.getOffHandItem())) event.setCancelled(true);
    }

    /** The compass stays put, except for builders in creative. */
    @EventHandler
    public void onMove(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player p) || p.getGameMode() == GameMode.CREATIVE) return;
        ItemStack swapped = event.getHotbarButton() >= 0 ? p.getInventory().getItem(event.getHotbarButton()) : null;
        if (isSelector(event.getCurrentItem()) || isSelector(swapped)) event.setCancelled(true);
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!(event.getInventory().getHolder() instanceof Holder holder)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player p)) return;
        Entry e = holder.shown.get(event.getRawSlot());
        if (e == null || here(e) || !allowed(p, e)) return;
        // run next tick, closing an inventory inside its own click event isn't safe
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            p.closeInventory();
            connect(p, e);
        });
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (event.getInventory().getHolder() instanceof Holder) event.setCancelled(true);
    }

    /** The proxy does the move, so whitelists and waking a sleeping server work as usual. */
    private void connect(Player p, Entry e) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeUTF("Connect");
            out.writeUTF(e.server());
            p.sendMessage(text("&7Connecting you to " + e.name() + "&7."));
            p.sendPluginMessage(plugin, "BungeeCord", bytes.toByteArray());
        } catch (IOException ex) {
            p.sendMessage(text("&cCouldn't connect you to " + e.name() + "&c."));
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (sender instanceof Player p) open(p);
        else sender.sendMessage("Only players can use this.");
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        return List.of();
    }
}
