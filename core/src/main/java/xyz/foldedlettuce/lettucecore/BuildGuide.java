package xyz.foldedlettuce.lettucecore;

import java.util.Arrays;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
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
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;

/** /guide: how to get started on the plot server, as buttons instead of commands to remember. */
final class BuildGuide implements Listener, TabExecutor {
    /** A command ending in a space needs more typing, so it goes into the chat box instead of running. */
    private record Button(int slot, Material icon, String name, String command, String hint) {}

    private static final List<Button> BUTTONS = List.of(
            new Button(10, Material.GRASS_BLOCK, "1. Claim a plot", "plot auto", "Gives you the next free plot"),
            new Button(11, Material.RED_BED, "2. Go to your plot", "plot home", "Back to your plot any time"),
            new Button(12, Material.PLAYER_HEAD, "Let a friend build", "plot trust ", "They can build even when you're away"),
            new Button(13, Material.BARRIER, "Remove a friend", "plot remove ", "Takes their access away"),
            new Button(14, Material.SPYGLASS, "Visit a friend", "plot visit ", "Go see someone's plot"),
            new Button(15, Material.OAK_PLANKS, "Change your floor", "plot set floor ", "Type a block name after it"),
            new Button(16, Material.STONE_BRICK_WALL, "Change your wall", "plot set wall ", "Type a block name after it"),
            new Button(21, Material.OAK_SIGN, "Plot info", "plot info", "Who owns the plot you're on"),
            new Button(23, Material.BOOK, "All plot commands", "plot help", "The full list"));

    private final JavaPlugin plugin;

    BuildGuide(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    boolean available() {
        return plugin.getServer().getPluginManager().getPlugin("PlotSquared") != null;
    }

    private static final class Holder implements InventoryHolder {
        Inventory inventory;

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private static Component line(String text, NamedTextColor color) {
        return Component.text(text, color).decoration(TextDecoration.ITALIC, false);
    }

    void open(Player p) {
        Holder holder = new Holder();
        holder.inventory = plugin.getServer().createInventory(holder, 27, Component.text("How to Build"));
        for (Button b : BUTTONS) {
            ItemStack stack = new ItemStack(b.icon());
            ItemMeta meta = stack.getItemMeta();
            meta.displayName(line(b.name(), NamedTextColor.GREEN));
            meta.lore(List.of(line(b.hint(), NamedTextColor.GRAY), line("/" + b.command().trim(), NamedTextColor.DARK_GRAY)));
            stack.setItemMeta(meta);
            holder.inventory.setItem(b.slot(), stack);
        }
        p.openInventory(holder.inventory);
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!(event.getInventory().getHolder() instanceof Holder)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player p)) return;
        Button button = BUTTONS.stream().filter(b -> b.slot() == event.getRawSlot()).findFirst().orElse(null);
        if (button == null) return;
        // run next tick, closing an inventory inside its own click event isn't safe
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            p.closeInventory();
            if (!button.command().endsWith(" ")) p.performCommand(button.command());
            else p.sendMessage(line("» Click here, then finish typing: /" + button.command(), NamedTextColor.YELLOW)
                    .clickEvent(ClickEvent.suggestCommand("/" + button.command())));
        });
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (event.getInventory().getHolder() instanceof Holder) event.setCancelled(true);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline()) p.sendMessage(line("New to building here? Click this or type /guide", NamedTextColor.GREEN)
                    .clickEvent(ClickEvent.runCommand("/guide")));
        }, 40L);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!available()) sender.sendMessage("§cThe building guide is only on Creative.");
        else if (sender instanceof Player p) open(p);
        else sender.sendMessage("Only players can use this.");
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        return List.of();
    }
}
