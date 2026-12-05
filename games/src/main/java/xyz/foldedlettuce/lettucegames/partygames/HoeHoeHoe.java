package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Right-click ground next to your color to claim it. Claimed land can't be taken. Most blocks wins. */
class HoeHoeHoe extends MiniGame {
    private static final int R = 15;
    private final Map<Long, UUID> owner = new HashMap<>();

    HoeHoeHoe(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.HOE_HOE_HOE; }

    @Override
    protected void build() {
        disc(-1, R, 0, Material.GRASS_BLOCK);
        disc(-2, R + 1.5, 0, Material.DIRT);
        for (int i = 0; i < 14; i++) {
            int cx = rnd.nextInt(2 * R - 5) - R + 3, cz = rnd.nextInt(2 * R - 5) - R + 3;
            for (int x = -2; x <= 2; x++)
                for (int z = -2; z <= 2; z++)
                    if (x * x + z * z <= 4 && Math.hypot(cx + x, cz + z) <= R) set(cx + x, -1, cz + z, Material.MYCELIUM);
        }
        circleWall(R + 1, -1, 0, Material.STONE_BRICKS);
        circleWall(R + 1, 1, 1, Material.SANDSTONE_WALL);
        circleWall(R + 1, 2, 4, Material.BARRIER);
    }

    @Override
    protected Location spawn(int i, int n) {
        Location l = ring(i, n, 10, 0);
        claim(players.get(i), l.getBlockX() - ox, l.getBlockZ() - oz, true);
        return l;
    }

    @Override
    protected void begin(Player p) {
        p.getInventory().setItem(0, item(Material.GOLDEN_HOE, "§6Hoe", "§7Right-click ground next to your color"));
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
        long k = key(x, 0, z);
        if (owner.containsKey(k) || !force && !touches(id, x, z)) return false;
        owner.put(k, id);
        add(id, 1);
        set(x, -1, z, wool(id));
        return true;
    }

    @Override
    protected void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getHand() != EquipmentSlot.HAND) return;
        // the click claims, it never tills
        e.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
        Block b = e.getClickedBlock();
        if (b == null || b.getY() != oy - 1 || Math.hypot(b.getX() - ox, b.getZ() - oz) > R + 0.1) return;
        Player p = e.getPlayer();
        if (claim(p.getUniqueId(), b.getX() - ox, b.getZ() - oz, false)) {
            sound(p, "item.hoe.till", 0.8f, 1f);
        } else if (!owner.containsKey(key(b.getX() - ox, 0, b.getZ() - oz))) {
            p.sendActionBar("§cYou can only hoe next to " + game.chat(p.getUniqueId()) + color(p.getUniqueId()).name().replace('_', ' ') + "§c wool!");
        }
    }
}
