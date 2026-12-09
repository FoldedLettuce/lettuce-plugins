package xyz.foldedlettuce.lettucegames;

import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Themed resource packs for every mode but Football, which has its own (drawn by resourcepack/modes.py). They only
 * override vanilla textures and sounds, and are required in their game (mode-packs.required) so nobody plays with missing textures.
 * A pack is offered a few seconds after someone lands in a game, so the teleport doesn't close the prompt, and stays on
 * until a different mode needs another one.
 */
public class ModePacks implements Listener {
    private static final String HOME = "https://raw.githubusercontent.com/FoldedLettuce/lettuce-plugins/main/resourcepack/dist/modes/";

    private record Pack(String file, byte[] hash) { }

    private final LettuceGames plugin;
    private final Map<Mode, Pack> packs = new LinkedHashMap<>();
    /** the pack each player was last sent */
    private final Map<UUID, Mode> sent = new HashMap<>();
    private final Map<UUID, Integer> settled = new HashMap<>();
    private final Set<UUID> declined = new HashSet<>();
    /** admins looking at a pack outside its game */
    private final Set<UUID> previewing = new HashSet<>();

    ModePacks(LettuceGames plugin) {
        this.plugin = plugin;
        try (InputStream index = plugin.getResource("pack/modes/index.txt")) {
            if (index == null) return;
            for (String line : new String(index.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
                String[] part = line.trim().split(" ");
                if (part.length != 2) continue;
                for (Mode m : Mode.values()) {
                    if (!m.key.equals(part[0])) continue;
                    try (InputStream zip = plugin.getResource("pack/modes/" + part[1])) {
                        if (zip != null) packs.put(m, new Pack(part[1], MessageDigest.getInstance("SHA-1").digest(zip.readAllBytes())));
                    }
                }
            }
        } catch (IOException | NoSuchAlgorithmException e) {
            plugin.getLogger().warning("Mode resource packs unavailable: " + e);
        }
    }

    void start() {
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 20L);
    }

    private static UUID id(Mode m) {
        return UUID.nameUUIDFromBytes(("lettuce-mode-" + m.key).getBytes(StandardCharsets.UTF_8));
    }

    private Mode modeAt(World w) {
        Match m = plugin.matchFor(w);
        if (m != null) return m.mode;
        if (plugin.zombies().isGameWorld(w)) return Mode.ZOMBIES;
        if (plugin.partyGames().isGameWorld(w)) return Mode.PARTYGAMES;
        if (plugin.baseball().isGameWorld(w)) return Mode.BASEBALL;
        return null;
    }

    private void tick() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            UUID u = p.getUniqueId();
            // football brings its own pack, so ours comes off to keep its look clean
            if (plugin.football().isGameWorld(p.getWorld())) {
                remove(p);
                continue;
            }
            Mode here = modeAt(p.getWorld());
            if (here == null) {
                settled.remove(u);
                if (!previewing.contains(u) && !plugin.getConfig().getBoolean("mode-packs.keep-after-game", true)) remove(p);
                continue;
            }
            previewing.remove(u);
            if (!plugin.getConfig().getBoolean("mode-packs.enabled", true) || !packs.containsKey(here)) {
                remove(p);
                continue;
            }
            if (sent.get(u) == here || declined.contains(u)) continue;
            if (settled.merge(u, 1, Integer::sum) < plugin.getConfig().getInt("mode-packs.delay-seconds", 3)) continue;
            send(p, here, plugin.getConfig().getBoolean("mode-packs.required", true));
        }
    }

    /** required = the client is disconnected if it declines or can't load the pack */
    private void send(Player p, Mode m, boolean required) {
        Pack pack = packs.get(m);
        remove(p);
        String url = plugin.getConfig().getString("mode-packs.url", "");
        if (url.isEmpty()) url = HOME + "{file}";
        p.addResourcePack(id(m), url.replace("{file}", pack.file()), pack.hash(), "§a§l" + m.display + " §flook and sounds", false);
        sent.put(p.getUniqueId(), m);
        settled.remove(p.getUniqueId());
    }

    private void remove(Player p) {
        Mode old = sent.remove(p.getUniqueId());
        if (old != null) p.removeResourcePack(id(old));
    }

    @EventHandler
    public void onStatus(PlayerResourcePackStatusEvent e) {
        Mode m = sent.get(e.getPlayer().getUniqueId());
        if (m == null || !id(m).equals(e.getID())) return;
        switch (e.getStatus()) {
            case DECLINED -> declined.add(e.getPlayer().getUniqueId());
            case FAILED_DOWNLOAD, FAILED_RELOAD, INVALID_URL ->
                    plugin.getLogger().info(m.display + " pack for " + e.getPlayer().getName() + ": " + e.getStatus());
            default -> {
            }
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID u = e.getPlayer().getUniqueId();
        sent.remove(u);
        settled.remove(u);
        declined.remove(u);
        previewing.remove(u);
    }

    /** /lg pack <mode|off> */
    void command(Player p, String[] args) {
        if (args.length < 2) {
            p.sendMessage("§c/lg pack <" + String.join("|", options()) + ">");
            return;
        }
        if (args[1].equalsIgnoreCase("off")) {
            previewing.remove(p.getUniqueId());
            remove(p);
            p.sendMessage("§aMode pack removed.");
            return;
        }
        for (Mode m : packs.keySet()) {
            if (!m.key.equalsIgnoreCase(args[1])) continue;
            declined.remove(p.getUniqueId());
            previewing.add(p.getUniqueId());
            send(p, m, false);
            p.sendMessage("§aSent the " + m.display + " pack.");
            return;
        }
        p.sendMessage("§cNo pack for " + args[1] + ".");
    }

    List<String> options() {
        List<String> out = new ArrayList<>(packs.keySet().stream().map(m -> m.key).toList());
        out.add("off");
        return out;
    }
}
