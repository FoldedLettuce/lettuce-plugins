package xyz.foldedlettuce.lettucegames;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Owner-only controls, gated on lettucegames.superadmin (not given to ops). */
public class AdminMenu implements Listener, CommandExecutor {

    private static class Holder implements InventoryHolder {
        Inventory inv;
        final Map<Integer, UUID> heads = new HashMap<>();

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    private final LettuceGames plugin;

    public AdminMenu(LettuceGames plugin) {
        this.plugin = plugin;
        loadLocks();
    }

    private File locksFile() {
        return new File(plugin.getDataFolder(), "locks.yml");
    }

    private void loadLocks() {
        Party.ADMIN_LOCKED.clear();
        for (String s : YamlConfiguration.loadConfiguration(locksFile()).getStringList("settings-locked")) {
            try {
                Party.ADMIN_LOCKED.add(UUID.fromString(s));
            } catch (IllegalArgumentException e) {
                plugin.getLogger().warning("Bad UUID in locks.yml: " + s);
            }
        }
    }

    private void saveLocks() {
        YamlConfiguration y = new YamlConfiguration();
        y.set("settings-locked", Party.ADMIN_LOCKED.stream().map(UUID::toString).toList());
        try {
            y.save(locksFile());
        } catch (IOException e) {
            plugin.getLogger().warning("Couldn't save locks.yml: " + e.getMessage());
        }
    }

    public static boolean isAdmin(Player p) {
        return p != null && p.hasPermission("lettucegames.superadmin");
    }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] args) {
        if (s instanceof Player p && isAdmin(p)) open(p);
        else s.sendMessage("§cNo permission.");
        return true;
    }

    public void open(Player p) {
        if (!isAdmin(p)) return;
        Holder h = new Holder();
        h.inv = Bukkit.createInventory(h, 54, "§8Admin");
        render(h);
        p.openInventory(h.inv);
    }

    private void render(Holder h) {
        h.inv.clear();
        h.heads.clear();
        h.inv.setItem(0, Menus.item(Material.LIME_CONCRETE, "§a§lStart Game Now", "§7Readies everyone not sitting out", "§7and starts in 3 seconds."));
        h.inv.setItem(1, Menus.item(Material.YELLOW_CONCRETE, "§e§lStop Countdown", "§7Also unreadies everyone."));
        h.inv.setItem(2, Menus.item(Material.RED_CONCRETE, "§c§lEnd All Games", "§7Shift-click to confirm."));
        h.inv.setItem(4, Menus.item(Material.IRON_BARS, "§c§lLock Settings For Everyone", "§7Everyone here but admins.", "§7Permanent until you unlock them.", "§7Shift-click to confirm."));
        h.inv.setItem(5, Menus.item(Material.TRIPWIRE_HOOK, "§a§lUnlock Settings For Everyone"));
        boolean parties = plugin.parties().enabled();
        h.inv.setItem(6, Menus.item(parties ? Material.LIME_DYE : Material.GRAY_DYE,
                parties ? "§a§lParties: On" : "§c§lParties: Off",
                parties ? "§7Players make their own parties." : "§7Everyone plays together.",
                "§7Only while no games are running.", "§eClick to switch"));
        boolean modern = plugin.menus().modern();
        h.inv.setItem(3, Menus.item(modern ? Material.LIME_DYE : Material.GRAY_DYE,
                "§b§lMenu Style: " + (modern ? "§aNew" : "§eClassic"),
                modern ? "§7Game hub with a game picker grid." : "§7The original settings menu with tabs.",
                "§7Switches the menus for everyone here.", "§eClick to switch to " + (modern ? "Classic" : "New")));
        h.inv.setItem(7, Menus.item(Material.COMPARATOR, "§6§lGame Settings", "§7You can always change them."));
        h.inv.setItem(8, Menus.item(Material.GRASS_BLOCK, "§b§lToggle Build Mode", "§7Creative in the waiting area."));
        int slot = 18;
        for (Player t : Bukkit.getOnlinePlayers()) {
            if (slot >= 54) break;
            UUID id = t.getUniqueId();
            String lockState = Party.ADMIN_LOCKED.contains(id) ? "§clocked by admin"
                    : Party.VOTE_LOCKED.contains(id) ? "§evote locked until they leave" : "§aallowed";
            Match m = plugin.matchFor(t.getWorld());
            ItemStack head = Menus.item(Material.PLAYER_HEAD, "§f§l" + t.getName(),
                    "§7Settings: " + (isAdmin(t) ? "§6admin" : lockState),
                    "§7Sitting out: " + (Party.FORCED.contains(id) ? "§cforced by admin" : Party.sittingOut(id) ? "§eyes" : "§ano"),
                    "§7Where: §f" + (m == null ? "waiting area" : m.alive.contains(id) ? "playing" : "spectating"),
                    "",
                    "§eLeft-click §7perm lock/unlock settings",
                    "§eRight-click §7force sit out (again to undo)",
                    "§eShift-left §7teleport to them",
                    "§eShift-right §7send to waiting area");
            if (head.getItemMeta() instanceof SkullMeta sm) {
                sm.setOwningPlayer(t);
                head.setItemMeta(sm);
            }
            h.heads.put(slot, id);
            h.inv.setItem(slot++, head);
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getInventory().getHolder() instanceof Holder) e.setCancelled(true);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder() instanceof Holder h)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p) || !isAdmin(p)) return;
        int raw = e.getRawSlot();
        UUID target = h.heads.get(raw);
        if (target != null) {
            Player t = Bukkit.getPlayer(target);
            if (t != null) playerAction(p, t, e.isShiftClick(), e.isRightClick());
        } else if (raw == 6) {
            boolean busy = plugin.matches().stream().anyMatch(m -> !m.ended) || Bukkit.getOnlinePlayers().stream()
                    .anyMatch(t -> plugin.football().busy(t) || plugin.baseball().busy(t) || plugin.zombies().busy(t) || plugin.partyGames().busy(t));
            if (busy) say(p, "§cEnd the running games first.");
            else plugin.parties().setEnabled(!plugin.parties().enabled());
        } else {
            Party party = plugin.parties().get(p);
            if (party == null) party = plugin.parties().create(p);
            switch (raw) {
                case 0 -> {
                    if (party.inGame()) say(p, "§cA game is already running.");
                    else if (!plugin.parties().adminStart(party)) say(p, "§cEveryone's sitting out.");
                }
                case 1 -> plugin.parties().adminCancel(party);
                case 2 -> {
                    if (!e.isShiftClick()) return;
                    int n = 0;
                    for (Match m : new ArrayList<>(plugin.matches())) {
                        if (m.ended) continue;
                        m.end(null, "Ended by an admin.");
                        n++;
                    }
                    say(p, "§eEnded " + n + " game(s).");
                    plugin.football().command(p, new String[]{"football", "end"});
                    plugin.baseball().command(p, new String[]{"baseball", "end"});
                    plugin.zombies().command(p, new String[]{"zombies", "end"});
                    plugin.partyGames().command(p, new String[]{"partygames", "end"});
                }
                case 4, 5 -> {
                    boolean lock = raw == 4;
                    if (lock && !e.isShiftClick()) return;
                    for (Player t : Bukkit.getOnlinePlayers()) if (!isAdmin(t)) setLocked(t, lock);
                    say(p, lock ? "§eSettings locked for everyone here." : "§aSettings unlocked for everyone.");
                }
                case 3 -> {
                    boolean on = !plugin.menus().modern();
                    plugin.menus().setModern(on);
                    for (Player t : Bukkit.getOnlinePlayers()) {
                        // anything open is the old layout, close it so nobody clicks a stale menu
                        if (t.getOpenInventory().getTopInventory().getHolder() instanceof Menus.Menu) t.closeInventory();
                        plugin.lobbyItems(t);
                        if (!plugin.inGameWorld(t)) {
                            say(t, on ? "§aNew menus are on! §7Use the §6Game Hub §7in your hotbar. §8(admins can switch back)"
                                    : "§eBack to the classic menus.");
                        }
                    }
                }
                case 7 -> {
                    p.closeInventory();
                    plugin.menus().openMain(p);
                    return;
                }
                case 8 -> {
                    if (plugin.inGameWorld(p)) say(p, "§cOnly in the waiting area.");
                    else if (p.getGameMode() == GameMode.CREATIVE) {
                        p.setGameMode(GameMode.ADVENTURE);
                        p.getInventory().clear();
                        plugin.lobbyItems(p);
                        say(p, "§7Build mode off.");
                    } else {
                        p.setGameMode(GameMode.CREATIVE);
                        say(p, "§aBuild mode on.");
                    }
                }
                default -> {
                    return;
                }
            }
        }
        render(h);
    }

    private void playerAction(Player p, Player t, boolean shift, boolean right) {
        // while you're in a game: no teleporting to people, and no removing anyone from your own game
        if (plugin.inGameWorld(p) && (shift || right)) {
            boolean teleport = shift && !right;
            if (teleport || !p.equals(t) && p.getWorld().equals(t.getWorld())) {
                say(p, teleport ? "§cNo teleporting while you're in a game." : "§cNot on someone in your own game.");
                return;
            }
        }
        if (shift && !right) {
            p.teleport(t.getLocation());
            return;
        }
        Match m = plugin.matchFor(t.getWorld());
        if (shift) {
            if (m != null) plugin.leaveGame(t);
            else plugin.sendToLobby(t);
            say(p, "§eSent " + t.getName() + " to the waiting area.");
        } else if (right) {
            if (!Party.FORCED.contains(t.getUniqueId()) && m != null) m.benchPlayer(t, "was sat out by an admin");
            plugin.parties().toggleForcedSitOut(t);
        } else if (isAdmin(t)) {
            say(p, "§cAdmins can't be locked.");
        } else {
            boolean lock = !Party.ADMIN_LOCKED.contains(t.getUniqueId());
            setLocked(t, lock);
            say(p, "§e" + t.getName() + (lock ? " can't change settings now." : " can change settings again."));
        }
    }

    private void setLocked(Player t, boolean lock) {
        UUID id = t.getUniqueId();
        boolean changed = lock ? Party.ADMIN_LOCKED.add(id) : Party.ADMIN_LOCKED.remove(id);
        if (!lock) changed |= Party.VOTE_LOCKED.remove(id);
        if (!changed) return;
        saveLocks();
        say(t, lock ? "§cAn admin turned off game settings changes for you." : "§aYou can change game settings again.");
        t.closeInventory();
    }

    private void say(Player p, String text) {
        Msg.send(p, Msg.SYS, text);
    }
}
