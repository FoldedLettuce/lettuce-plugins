package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.inventory.ItemStack;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Dig down your own one-wide shaft to the cake room. Dirt, stone and planks in the same order for everyone. Any tool
 * works, the right one is much faster. When the free-fall clock runs out the shafts empty.
 */
class LabEscape extends MiniGame {
    private static final int TOP = 160, BOTTOM = 91, START = TOP + 1, FLOOR = 81;
    /** seconds left after the shafts empty */
    private static final int FALL = 15;
    private static final Material[] LAYER = {Material.DIRT, Material.STONE, Material.OAK_PLANKS};
    /** the 16 shafts (4 by 4, 8 apart), handed out spread apart: column, row */
    private static final int[][] SHAFTS = {{0, 0}, {3, 3}, {0, 3}, {3, 0}, {1, 1}, {2, 2}, {1, 2}, {2, 1},
            {1, 0}, {2, 3}, {0, 2}, {3, 1}, {2, 0}, {1, 3}, {0, 1}, {3, 2}};
    private final Map<UUID, Integer> shaft = new HashMap<>();
    private boolean dropped;

    LabEscape(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.LAB_ESCAPE; }

    @Override protected GameMode mode() { return GameMode.SURVIVAL; }

    @Override protected boolean usesBlocks() { return true; }

    @Override protected String barLabel() { return dropped ? "Time Left" : "Free-Fall In"; }

    @Override protected int barValue(int left) { return dropped ? left : Math.max(0, left - FALL); }

    private static int shaftX(int s) {
        return 1429 + 8 * SHAFTS[s % SHAFTS.length][0];
    }

    private static int shaftZ(int s) {
        return -101 - 8 * SHAFTS[s % SHAFTS.length][1];
    }

    @Override
    protected void build() {
        for (int y = BOTTOM; y <= TOP; y++) {
            Material m = LAYER[rnd.nextInt(LAYER.length)];
            for (int s = 0; s < SHAFTS.length; s++) set(shaftX(s), y, shaftZ(s), m);
        }
    }

    @Override
    protected Location spawn(int i, int n) {
        shaft.put(players.get(i), i);
        return spot(shaftX(i) + 0.5, START, shaftZ(i) + 0.5, 225f, 0f);
    }

    @Override
    protected Location viewpoint() {
        return spot(1438, 162.25, -113, 0f, 20f);
    }

    @Override
    protected void begin(Player p) {
        p.getInventory().setItem(0, new ItemStack(Material.IRON_SHOVEL));
        p.getInventory().setItem(1, new ItemStack(Material.IRON_PICKAXE));
        p.getInventory().setItem(2, new ItemStack(Material.IRON_AXE));
    }

    @Override
    protected String yourLine(UUID id) {
        return "\u00a7fDepth: \u00a7a" + fmt(score.getOrDefault(id, 0.0));
    }

    @Override
    protected void onInteract(org.bukkit.event.player.PlayerInteractEvent e) {
        // no dirt paths or stripped planks, only digging
        if (e.getAction() == org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK) {
            e.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
            e.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);
        }
    }

    @Override
    protected void onBreak(BlockBreakEvent e) {
        Block b = e.getBlock();
        Integer s = shaft.get(e.getPlayer().getUniqueId());
        if (s == null || b.getX() != shaftX(s) || b.getZ() != shaftZ(s) || b.getY() > TOP || b.getY() < BOTTOM) return;
        e.setCancelled(false);
        e.setDropItems(false);
    }

    @Override
    protected void tick() {
        if (!dropped && ticks >= Math.max(1, seconds() * game.manager.timeScale() / 100 - FALL) * 20) {
            dropped = true;
            for (int s = 0; s < SHAFTS.length; s++)
                for (int y = BOTTOM; y <= TOP; y++) set(shaftX(s), y, shaftZ(s), Material.AIR);
            for (Player p : live()) p.sendTitle("", "\u00a7e\u00a7lFREE FALL!", 0, 25, 5);
        }
        for (Player p : live()) {
            double y = p.getLocation().getY();
            score.put(p.getUniqueId(), Math.max(0, Math.min(START - FLOOR, Math.floor(START - y))));
            if (y <= FLOOR + 0.5) finishWith(p, game.name(p.getUniqueId()) + "\u00a7e has reached the cake!");
        }
    }
}
