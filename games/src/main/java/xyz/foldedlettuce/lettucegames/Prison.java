package xyz.foldedlettuce.lettucegames;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.world.WorldUnloadEvent;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Cops and Robbers map features, the stuff old prison maps did with datapacks or command blocks:
 * teleport pads (some for staff only), security clearance spots, alarm plates and a secret passage
 * that opens once every secret button has been pressed. Set up with /lg cr pad, clearance, alarm, secret or import.
 * Cops always count as staff. A robber becomes staff by standing on a clearance spot, until they're caught.
 */
public class Prison implements Listener {
    private final LettuceGames plugin;

    /** per game world */
    private static class State {
        final Set<UUID> clearance = new HashSet<>();
        final Set<String> pressed = new HashSet<>();
        boolean opened;
        final Map<UUID, Long> padCooldown = new HashMap<>();
        final Map<String, Long> alarmCooldown = new HashMap<>();
    }

    private final Map<UUID, State> states = new HashMap<>();

    public Prison(LettuceGames plugin) {
        this.plugin = plugin;
    }

    private State state(World w) {
        return states.computeIfAbsent(w.getUID(), k -> new State());
    }

    private Match match(World w) {
        Match m = plugin.matchFor(w);
        return m != null && m.mode == Mode.COPSANDROBBERS ? m : null;
    }

    /** Cops, or a robber who picked up clearance this game. */
    public boolean staff(Match m, UUID id) {
        return m.isCop(id) || state(m.world).clearance.contains(id);
    }

    /** A caught robber loses any clearance they had. */
    public void caught(Match m, UUID id) {
        if (m.world != null) state(m.world).clearance.remove(id);
    }

    @EventHandler
    public void onUnload(WorldUnloadEvent e) {
        states.remove(e.getWorld().getUID());
    }

    private static boolean on(Location spot, Location at) {
        return Math.abs(at.getY() - spot.getY()) < 1.0
                && Math.hypot(at.getX() - spot.getX(), at.getZ() - spot.getZ()) <= 0.9;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        Location to = e.getTo();
        Location from = e.getFrom();
        if (to == null || (from.getBlockX() == to.getBlockX() && from.getBlockY() == to.getBlockY() && from.getBlockZ() == to.getBlockZ())) return;
        Player p = e.getPlayer();
        Match m = match(p.getWorld());
        if (m == null || m.loading || m.ended || m.elapsed < SurvivalGames.COUNTDOWN) return;
        UUID id = p.getUniqueId();
        if (!m.alive.contains(id) || m.respawning.contains(id)) return;
        SurvivalGames sg = plugin.sg();
        State st = state(m.world);
        long now = System.currentTimeMillis();

        for (Location c : sg.clearanceSpots(m.arena, m.world)) {
            if (on(c, to) && !m.isCop(id) && st.clearance.add(id)) {
                p.sendActionBar("§aSecurity clearance raised!");
                p.playSound(p.getLocation(), "minecraft:block.note_block.chime", 1f, 1.5f);
            }
        }

        if (!staff(m, id)) {
            for (Location a : sg.alarmSpots(m.arena, m.world)) {
                String k = a.getBlockX() + "," + a.getBlockY() + "," + a.getBlockZ();
                if (!on(a, to) || st.alarmCooldown.getOrDefault(k, 0L) > now) continue;
                st.alarmCooldown.put(k, now + 15000);
                for (Player v : m.viewers()) {
                    v.sendActionBar("§c§lAlarm triggered!");
                    if (m.isCop(v.getUniqueId())) {
                        v.sendMessage(m.tag() + "§cAlarm! §7Someone without clearance is at §f" + a.getBlockX() + ", " + a.getBlockY() + ", " + a.getBlockZ());
                        v.playSound(v.getLocation(), "minecraft:block.bell.use", 1f, 1f);
                    }
                }
            }
        }

        if (st.padCooldown.getOrDefault(id, 0L) > now) return;
        for (SurvivalGames.Pad pad : sg.pads(m.arena, m.world)) {
            if (!on(pad.from(), to)) continue;
            if ((pad.copsOnly() || goldPad(pad.from())) && !m.isCop(id)) {
                p.sendActionBar("§cGuards only.");
                st.padCooldown.put(id, now + 1500);
                return;
            }
            if (pad.staffOnly() && !staff(m, id)) {
                p.sendActionBar("§cStaff only. §7Find some clearance.");
                st.padCooldown.put(id, now + 1500);
                return;
            }
            st.padCooldown.put(id, now + 1500);
            Location dest = pad.to().clone();
            if (!pad.keepFacing()) {
                dest.setYaw(to.getYaw());
                dest.setPitch(to.getPitch());
            } else {
                dest.setPitch(to.getPitch());
            }
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (p.isOnline() && p.getWorld().equals(dest.getWorld())) p.teleport(dest);
            });
            return;
        }
    }

    /** The warden's office gold block goes to the outside tower: clearance doesn't open gold block pads. */
    private static boolean goldPad(Location from) {
        Block feet = from.getBlock();
        return feet.getType() == Material.GOLD_BLOCK || feet.getRelative(0, -1, 0).getType() == Material.GOLD_BLOCK;
    }

    /** Bow Damage on One shot: an arrow from someone on the other team kills. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onArrow(org.bukkit.event.entity.EntityDamageByEntityEvent e) {
        if (!(e.getEntity() instanceof Player victim)
                || !(e.getDamager() instanceof org.bukkit.entity.AbstractArrow a)
                || !(a.getShooter() instanceof Player shooter) || shooter.equals(victim)) return;
        Match m = match(victim.getWorld());
        if (m == null || m.s.get(Setting.CR_BOW) != 1) return;
        if (m.isCop(shooter.getUniqueId()) == m.isCop(victim.getUniqueId())) return;
        e.setDamage(1000);
        a.remove();
    }

    /** Pressing every secret button opens the passage. The button still clicks like normal. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onButton(PlayerInteractEvent e) {
        Block b = e.getClickedBlock();
        if (b == null || e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Match m = match(b.getWorld());
        if (m == null || m.loading || m.ended || !m.alive.contains(e.getPlayer().getUniqueId())) return;
        List<Block> buttons = plugin.sg().secretButtons(m.arena, m.world);
        if (!buttons.contains(b)) return;
        State st = state(m.world);
        if (st.opened || !st.pressed.add(b.getX() + "," + b.getY() + "," + b.getZ())) return;
        if (st.pressed.size() < buttons.size()) {
            m.broadcast(m.tag() + "§7A lock turns somewhere in the prison... §8(" + st.pressed.size() + "/" + buttons.size() + ")");
            return;
        }
        st.opened = true;
        for (Block open : plugin.sg().secretOpen(m.arena, m.world)) open.setType(Material.AIR, true);
        m.broadcast(m.tag() + "§6§lThe secret passage has been opened!");
        for (Player v : m.viewers()) v.playSound(v.getLocation(), "minecraft:block.iron_door.open", 1f, 0.6f);
    }
}
