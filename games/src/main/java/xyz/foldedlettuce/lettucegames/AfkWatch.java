package xyz.foldedlettuce.lettucegames;

import io.papermc.paper.event.player.AsyncChatEvent;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerInputEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Sits out players who stop doing anything. Being pushed around (water, knockback, minecarts) doesn't count as
 * activity, only the player's own looking, key presses, clicks, chat and commands do.
 */
public class AfkWatch implements Listener {
    private static final int WARN_SECONDS = 30;
    /** Longer than the one second between re-sends, so the title never blinks out. */
    private static final int STAY_TICKS = 40;

    private final LettuceGames plugin;
    private final Map<UUID, Long> lastActive = new ConcurrentHashMap<>();
    /** Players currently looking at the countdown warning. */
    private final Set<UUID> warned = ConcurrentHashMap.newKeySet();

    public AfkWatch(LettuceGames plugin) {
        this.plugin = plugin;
    }

    public void start() {
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 20L);
    }

    private void tick() {
        long now = System.currentTimeMillis();
        boolean enabled = plugin.getConfig().getBoolean("afk.enabled", true);
        for (Player p : Bukkit.getOnlinePlayers()) {
            UUID id = p.getUniqueId();
            if (!enabled) {
                plugin.parties().returnFromAfk(p);
                lastActive.put(id, now);
                continue;
            }
            if (Party.sittingOut(id)) {
                warned.remove(id);
                // re-sent every second so it stays up until they move
                if (Party.AFK.contains(id)) showAfk(p);
                continue;
            }
            Match m = plugin.matchFor(p.getWorld());
            boolean zombie = plugin.zombies().playing(p);
            boolean footballer = plugin.football().playing(p);
            boolean partier = plugin.partyGames().playing(p);
            boolean batter = plugin.baseball().playing(p);
            boolean playing = zombie || footballer || partier || batter || m != null && m.alive.contains(id);
            // can't hold it against them while they're held still, loading or dead
            if (p.isDead() || (m != null && playing && (m.loading || m.ended || m.isFrozen(id) || m.idleOk(id)))) {
                lastActive.put(id, now);
                continue;
            }
            int limit = plugin.getConfig().getInt(playing ? "afk.game-seconds" : "afk.lobby-seconds", 180);
            if (limit <= 0) continue;
            long idle = (now - lastActive.computeIfAbsent(id, k -> now)) / 1000L;
            if (idle >= limit) {
                if (zombie) plugin.zombies().leave(p);
                else if (footballer) plugin.football().leave(p);
                else if (partier) plugin.partyGames().leave(p);
                else if (batter) plugin.baseball().leave(p);
                else if (playing) m.benchPlayer(p, "went AFK");
                plugin.parties().markAfk(p);
                warned.remove(id);
                showAfk(p);
            } else if (limit > WARN_SECONDS && idle >= limit - WARN_SECONDS) {
                warned.add(id);
                p.sendTitle("§c§lAFK?", "§cMove or you'll be sat out in " + (limit - idle) + "s", 0, STAY_TICKS, 0);
            } else {
                warned.remove(id);
            }
        }
    }

    private void showAfk(Player p) {
        p.sendTitle("§e§lAFK", "§7You're sitting out until you move.", 0, STAY_TICKS, 0);
    }

    private void touch(Player p) {
        lastActive.put(p.getUniqueId(), System.currentTimeMillis());
    }

    /** Looking around or pressing movement keys also brings an AFK player back. */
    private void moved(Player p) {
        touch(p);
        UUID id = p.getUniqueId();
        if (warned.remove(id) | Party.AFK.contains(id)) p.resetTitle();
        plugin.parties().returnFromAfk(p);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onLook(PlayerMoveEvent e) {
        Location from = e.getFrom(), to = e.getTo();
        if (from.getYaw() != to.getYaw() || from.getPitch() != to.getPitch()) moved(e.getPlayer());
    }

    @EventHandler
    public void onInput(PlayerInputEvent e) {
        moved(e.getPlayer());
    }

    // clicks, chat and commands only reset the timer, so clicking the Sit Out bed doesn't flip it twice

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInteract(PlayerInteractEvent e) {
        touch(e.getPlayer());
    }

    @EventHandler
    public void onSwing(PlayerAnimationEvent e) {
        touch(e.getPlayer());
    }

    @EventHandler
    public void onInventory(InventoryClickEvent e) {
        if (e.getWhoClicked() instanceof Player p) touch(p);
    }

    @EventHandler
    public void onCommand(PlayerCommandPreprocessEvent e) {
        touch(e.getPlayer());
    }

    /** Fires off the main thread, so this only stamps the (concurrent) map. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onChat(AsyncChatEvent e) {
        touch(e.getPlayer());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        touch(e.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        lastActive.remove(id);
        warned.remove(id);
        // an automatic sit out doesn't follow them to their next login
        if (Party.AFK.remove(id)) Party.SIT_OUT.remove(id);
    }
}
