package xyz.foldedlettuce.lettucegames.football;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.Equippable;
import net.kyori.adventure.key.Key;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;
import org.bukkit.inventory.ItemStack;
import xyz.foldedlettuce.lettucegames.LettuceGames;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * The football resource pack (drawn by resourcepack/build.py). Players download it from GitHub or the configured
 * address. The jar carries the same zip so the hash always matches this build.
 */
class FootballPack {
    private static final UUID ID = UUID.nameUUIDFromBytes("lettuce-football".getBytes(StandardCharsets.UTF_8));
    private static final String HOME = "https://raw.githubusercontent.com/FoldedLettuce/lettuce-plugins/main/resourcepack/dist/";

    private final LettuceGames plugin;
    private final Set<UUID> loaded = new HashSet<>();
    /** who has loaded, declined or failed since they were last offered it */
    private final Set<UUID> answered = new HashSet<>();
    private String file;
    private byte[] hash;

    FootballPack(LettuceGames plugin) {
        this.plugin = plugin;
        try (InputStream name = plugin.getResource("pack/current.txt")) {
            if (name == null) return;
            file = new String(name.readAllBytes(), StandardCharsets.UTF_8).trim();
            try (InputStream zip = plugin.getResource("pack/" + file)) {
                if (zip != null) hash = MessageDigest.getInstance("SHA-1").digest(zip.readAllBytes());
            }
        } catch (IOException | NoSuchAlgorithmException e) {
            plugin.getLogger().warning("Football resource pack unavailable: " + e);
        }
    }

    /** Sent to everyone joining a game. Required unless football.resource-pack.required is turned off. */
    void offer(Player p) {
        offer(p, plugin.getConfig().getBoolean("football.resource-pack.required", true));
    }

    /** required = the client is disconnected if it declines or can't load the pack */
    void offer(Player p, boolean required) {
        if (hash == null || !plugin.getConfig().getBoolean("football.resource-pack.enabled", true)) return;
        if (loaded.contains(p.getUniqueId())) return;
        String url = plugin.getConfig().getString("football.resource-pack.url", "");
        if (url.isEmpty()) url = HOME + file;
        answered.remove(p.getUniqueId());
        // {file} lets a self-hosted address follow new versions
        p.addResourcePack(ID, url.replace("{file}", file), hash, "§a§lFootball §funiforms, ball and sounds", required);
    }

    /** They left the server. The pack otherwise stays on, so later games don't ask again. */
    void forget(Player p) {
        loaded.remove(p.getUniqueId());
        answered.remove(p.getUniqueId());
    }

    void status(PlayerResourcePackStatusEvent e) {
        if (!ID.equals(e.getID())) return;
        Player p = e.getPlayer();
        switch (e.getStatus()) {
            case SUCCESSFULLY_LOADED -> {
                loaded.add(p.getUniqueId());
                answered.add(p.getUniqueId());
            }
            case DECLINED, FAILED_DOWNLOAD, FAILED_RELOAD, INVALID_URL -> {
                loaded.remove(p.getUniqueId());
                answered.add(p.getUniqueId());
                p.sendMessage(FootballGame.TAG + "§eThe football pack didn't load, so this game uses the plain look.");
                plugin.getLogger().info("Football pack for " + p.getName() + ": " + e.getStatus());
            }
            default -> {
            }
        }
    }

    /** Who is still looking at the prompt or downloading. Nobody, if the pack isn't being offered. */
    List<Player> waitingOn(Collection<Player> players) {
        if (hash == null || !plugin.getConfig().getBoolean("football.resource-pack.enabled", true)) return List.of();
        return players.stream().filter(p -> !answered.contains(p.getUniqueId())).toList();
    }

    /** Custom looks are only used when everyone can see them, otherwise they'd show as missing textures. */
    boolean ready(Collection<Player> players) {
        return !players.isEmpty() && players.stream().allMatch(p -> loaded.contains(p.getUniqueId()));
    }

    static ItemStack model(ItemStack it, String name) {
        it.setData(DataComponentTypes.ITEM_MODEL, Key.key("lettuce", name));
        return it;
    }

    static ItemStack uniform(ItemStack it, Team t) {
        Equippable worn = it.getData(DataComponentTypes.EQUIPPABLE);
        if (worn != null) it.setData(DataComponentTypes.EQUIPPABLE, worn.toBuilder().assetId(Key.key("lettuce", t.key)).build());
        return it;
    }
}
