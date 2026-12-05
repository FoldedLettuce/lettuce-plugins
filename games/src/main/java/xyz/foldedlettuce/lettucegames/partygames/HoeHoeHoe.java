package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Claim the field in your color. Walk on grass, or click it with the hoe, to claim it as long as it touches your
 * color. Other players' color can be taken the same way. Most blocks wins.
 */
class HoeHoeHoe extends MiniGame {
    private static final int R = 12;
    private final Map<Long, UUID> owner = new HashMap<>();

    HoeHoeHoe(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.HOE_HOE_HOE; }

    @Override
    protected void build() {
        fill(-R, -1, -R, R, -1, R, Material.GRASS_BLOCK);
        walls(-R - 1, -R - 1, R + 1, R + 1, -1, 0, Material.OAK_LOG);
        walls(-R - 1, -R - 1, R + 1, R + 1, 1, 3, Material.BARRIER);
    }

    @Override
    protected Location spawn(int i, int n) {
        Location l = ring(i, n, 8, 0);
        claim(players.get(i), l.getBlockX() - ox, l.getBlockZ() - oz, true);
        return l;
    }

    @Override
    protected void begin(Player p) {
        p.getInventory().setItem(0, item(Material.GOLDEN_HOE, "§6Hoe", "§7Right-click grass next to your color"));
    }

    @Override
    protected String yourLine(UUID id) {
        return "§fBlocks: §a" + fmt(score.getOrDefault(id, 0.0));
    }

    private boolean touches(UUID id, int x, int z) {
        return id.equals(owner.get(key(x + 1, 0, z))) || id.equals(owner.get(key(x - 1, 0, z)))
                || id.equals(owner.get(key(x, 0, z + 1))) || id.equals(owner.get(key(x, 0, z - 1)));
    }

    private boolean claim(UUID id, int x, int z, boolean force) {
        if (Math.abs(x) > R || Math.abs(z) > R) return false;
        long k = key(x, 0, z);
        UUID before = owner.get(k);
        if (id.equals(before) || !force && !touches(id, x, z)) return false;
        owner.put(k, id);
        if (before != null) add(before, -1);
        add(id, 1);
        set(x, -1, z, wool(id));
        return true;
    }

    @Override
    protected void tick() {
        if (ticks % 2 != 0) return;
        for (Player p : live()) {
            Location l = p.getLocation();
            if (claim(p.getUniqueId(), l.getBlockX() - ox, l.getBlockZ() - oz, false) && ticks % 6 == 0) {
                sound(p, "item.hoe.till", 0.4f, 1.2f);
            }
        }
    }

    @Override
    protected void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK && e.getAction() != Action.LEFT_CLICK_BLOCK) return;
        Block b = e.getClickedBlock();
        if (b == null || b.getY() != oy - 1) return;
        if (claim(e.getPlayer().getUniqueId(), b.getX() - ox, b.getZ() - oz, false)) {
            sound(e.getPlayer(), "item.hoe.till", 0.8f, 1f);
        }
    }
}
