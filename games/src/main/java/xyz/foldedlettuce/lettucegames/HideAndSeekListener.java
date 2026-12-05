package xyz.foldedlettuce.lettucegames;

import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockPhysicsEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerAnimationType;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.ItemStack;

/** Events for Hide and Seek games: seeker swings, the hider items and the block picker, and no stray damage. */
public class HideAndSeekListener implements Listener {
    private final LettuceGames plugin;

    public HideAndSeekListener(LettuceGames plugin) {
        this.plugin = plugin;
    }

    /** The running Hide and Seek game in this world, or null. */
    private HideAndSeek game(World w) {
        Match m = plugin.matchFor(w);
        return m == null || m.ended || m.loading || m.hs == null ? null : m.hs;
    }

    private Match match(World w) {
        Match m = plugin.matchFor(w);
        return m == null || m.mode != Mode.HIDEANDSEEK ? null : m;
    }

    /** Hiders are hidden from seekers, so every hit goes through the game's own aim check on the swing. */
    @EventHandler(ignoreCancelled = true)
    public void onSwing(PlayerAnimationEvent e) {
        if (e.getAnimationType() != PlayerAnimationType.ARM_SWING) return;
        HideAndSeek hs = game(e.getPlayer().getWorld());
        if (hs != null) hs.swing(e.getPlayer());
    }

    /** Only the game hurts anyone: no fall damage, no punching seekers. The void sends you back to your spot. */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        Match m = match(p.getWorld());
        if (m == null || HideAndSeek.hitting) return;
        e.setCancelled(true);
        if (e.getCause() == EntityDamageEvent.DamageCause.VOID && m.alive.contains(p.getUniqueId()) && m.hs != null) {
            p.setFallDistance(0f);
            p.teleport(m.hs.spot(p.getUniqueId()));
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onHunger(FoodLevelChangeEvent e) {
        if (e.getEntity() instanceof Player p && match(p.getWorld()) != null) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onUse(PlayerInteractEvent e) {
        Action a = e.getAction();
        if (a != Action.RIGHT_CLICK_AIR && a != Action.RIGHT_CLICK_BLOCK) return;
        Player p = e.getPlayer();
        HideAndSeek hs = game(p.getWorld());
        if (hs == null || !hs.isHider(p.getUniqueId())) return;
        ItemStack it = e.getItem();
        if (HideAndSeek.isItem(it, HideAndSeek.PICKER)) {
            e.setCancelled(true);
            hs.openPicker(p);
        } else if (HideAndSeek.isItem(it, HideAndSeek.TAUNT)) {
            e.setCancelled(true);
            hs.taunt(p);
        } else if (HideAndSeek.isItem(it, HideAndSeek.ROTATE)) {
            e.setCancelled(true);
            hs.rotate(p);
        }
    }

    /** Hiders can't open doors or chests while they're a block: it would give them away. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onInteractBlock(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        HideAndSeek hs = game(e.getPlayer().getWorld());
        if (hs != null && hs.isSolid(e.getPlayer().getUniqueId())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onInteractEntity(PlayerInteractEntityEvent e) {
        HideAndSeek hs = game(e.getPlayer().getWorld());
        if (hs != null && hs.isHider(e.getPlayer().getUniqueId())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player p)) return;
        if (e.getView().getTopInventory().getHolder() instanceof HideAndSeek.Picker picker) {
            e.setCancelled(true);
            HideAndSeek hs = game(p.getWorld());
            if (hs != null && e.getClickedInventory() == picker.getInventory()) hs.clicked(p, picker, e.getSlot());
            return;
        }
        Match m = match(p.getWorld());
        if (m != null && m.alive.contains(p.getUniqueId())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrag(InventoryDragEvent e) {
        if (e.getWhoClicked() instanceof Player p && match(p.getWorld()) != null && m(p)) e.setCancelled(true);
    }

    private boolean m(Player p) {
        Match m = match(p.getWorld());
        return m != null && m.alive.contains(p.getUniqueId());
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent e) {
        if (m(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onSwap(PlayerSwapHandItemsEvent e) {
        if (!m(e.getPlayer())) return;
        e.setCancelled(true);
        HideAndSeek hs = game(e.getPlayer().getWorld());
        if (hs != null) hs.rotate(e.getPlayer());
    }

    /** A solid hider's block stays put: no falling, popping off or reshaping when something next to it changes. */
    @EventHandler(ignoreCancelled = true)
    public void onPhysics(BlockPhysicsEvent e) {
        HideAndSeek hs = game(e.getBlock().getWorld());
        if (hs != null && hs.isDisguiseBlock(e.getBlock())) e.setCancelled(true);
    }
}
