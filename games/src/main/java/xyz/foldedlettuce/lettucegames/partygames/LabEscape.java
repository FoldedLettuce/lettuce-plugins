package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockBreakEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Dig down your own shaft to the cake. Every layer needs the right tool. */
class LabEscape extends MiniGame {
    private static final int LAYERS = 16, SPACING = 5;
    private static final Material[] LAYER = {Material.DIRT, Material.STONE, Material.OAK_PLANKS};
    private final Material[] layers = new Material[LAYERS];
    private final Map<UUID, Integer> shaft = new HashMap<>();

    LabEscape(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.LAB_ESCAPE; }

    @Override protected GameMode mode() { return GameMode.SURVIVAL; }

    @Override
    protected void build() {
        for (int i = 0; i < LAYERS; i++) layers[i] = LAYER[rnd.nextInt(LAYER.length)];
        int n = players.size();
        for (int s = 0; s < n; s++) {
            int cx = (int) Math.round(rowX(s, n, SPACING));
            // glass walls so you can watch the others
            fill(cx - 1, -LAYERS - 3, -1, cx + 2, 2, 2, Material.GLASS);
            fill(cx, 2, 0, cx + 1, 2, 1, Material.AIR);
            for (int i = 0; i < LAYERS; i++) fill(cx, -1 - i, 0, cx + 1, -1 - i, 1, layers[i]);
            fill(cx, -LAYERS - 1, 0, cx + 1, -LAYERS - 1, 1, Material.AIR);
            fill(cx, -LAYERS - 2, 0, cx + 1, -LAYERS - 2, 1, Material.WHITE_CONCRETE);
            set(cx, -LAYERS - 1, 0, Material.CAKE);
            fill(cx, 0, 0, cx + 1, 1, 1, Material.AIR);
            fill(cx - 1, 0, -1, cx + 2, 2, 2, Material.BARRIER);
            fill(cx, 0, 0, cx + 1, 1, 1, Material.AIR);
        }
    }

    private int shaftX(UUID id) {
        return (int) Math.round(rowX(shaft.getOrDefault(id, 0), players.size(), SPACING));
    }

    @Override
    protected Location spawn(int i, int n) {
        shaft.put(players.get(i), i);
        Location l = new Location(w, ox + Math.round(rowX(i, n, SPACING)) + 1, oy, oz + 1, 0f, 80f);
        return l;
    }

    @Override
    protected Location viewpoint() {
        return new Location(w, ox + 0.5, oy - 6, oz - 12.5, 0f, 10f);
    }

    @Override
    protected void begin(Player p) {
        p.getInventory().setItem(0, item(Material.STONE_SHOVEL, "§fShovel", "§7For dirt"));
        p.getInventory().setItem(1, item(Material.STONE_PICKAXE, "§fPickaxe", "§7For stone"));
        p.getInventory().setItem(2, item(Material.STONE_AXE, "§fAxe", "§7For wood"));
    }

    @Override
    protected String yourLine(UUID id) {
        return "§fDepth: §a" + fmt(score.getOrDefault(id, 0.0)) + "/" + LAYERS;
    }

    @Override
    protected void onInteract(org.bukkit.event.player.PlayerInteractEvent e) {
        // no dirt paths or stripped logs, the tools are just for digging
        if (e.getAction() == org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK) e.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
    }

    @Override
    protected void onBreak(BlockBreakEvent e) {
        Block b = e.getBlock();
        UUID id = e.getPlayer().getUniqueId();
        int cx = ox + shaftX(id);
        boolean mine = (b.getX() == cx || b.getX() == cx + 1) && (b.getZ() == oz || b.getZ() == oz + 1)
                && b.getY() <= oy - 1 && b.getY() >= oy - LAYERS;
        if (!mine) return;
        e.setCancelled(false);
        e.setDropItems(false);
    }

    @Override
    protected void tick() {
        for (Player p : live()) {
            double depth = Math.max(0, Math.floor(oy - p.getLocation().getY()));
            score.put(p.getUniqueId(), Math.min(LAYERS, depth));
            if (p.getLocation().getY() <= oy - LAYERS - 0.5) finish(p);
        }
    }
}
