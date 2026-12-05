package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockBreakEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Dig straight down your own one-wide tube to the cake. Every layer needs the right tool. */
class LabEscape extends MiniGame {
    private static final int LAYERS = 18, SPACING = 4;
    private static final Material[] LAYER = {Material.DIRT, Material.STONE, Material.OAK_PLANKS};
    private final Material[] layers = new Material[LAYERS];
    private final Map<UUID, Integer> shaft = new HashMap<>();

    LabEscape(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.LAB_ESCAPE; }

    @Override protected GameMode mode() { return GameMode.SURVIVAL; }

    @Override protected boolean usesBlocks() { return true; }

    private int tube(int i) {
        return i * SPACING - (players.size() - 1) * SPACING / 2;
    }

    @Override
    protected void build() {
        for (int i = 0; i < LAYERS; i++) layers[i] = LAYER[rnd.nextInt(LAYER.length)];
        for (int s = 0; s < players.size(); s++) {
            int cx = tube(s);
            // glass tube so you can watch the others, framed like a lab
            walls(cx - 1, -1, cx + 1, 1, -LAYERS - 2, 2, Material.GLASS);
            walls(cx - 1, -1, cx + 1, 1, 3, 3, Material.IRON_BLOCK);
            for (int i = 0; i < LAYERS; i++) set(cx, -1 - i, 0, layers[i]);
            set(cx, -LAYERS - 1, 0, Material.CAKE);
            fill(cx - 1, -LAYERS - 2, -1, cx + 1, -LAYERS - 2, 1, Material.WHITE_CONCRETE);
            set(cx, -LAYERS - 2, 0, Material.SEA_LANTERN);
        }
    }

    @Override
    protected Location spawn(int i, int n) {
        shaft.put(players.get(i), i);
        return new Location(w, ox + tube(i) + 0.5, oy, oz + 0.5, 0f, 90f);
    }

    @Override
    protected Location viewpoint() {
        return new Location(w, ox + 0.5, oy - 6, oz - 12.5, 0f, 10f);
    }

    @Override
    protected void begin(Player p) {
        p.getInventory().setItem(0, tool(Material.STONE_SHOVEL, "§fShovel", "§7For dirt"));
        p.getInventory().setItem(1, tool(Material.STONE_PICKAXE, "§fPickaxe", "§7For stone"));
        p.getInventory().setItem(2, tool(Material.STONE_AXE, "§fAxe", "§7For wood"));
    }

    private static org.bukkit.inventory.ItemStack tool(Material m, String name, String lore) {
        org.bukkit.inventory.ItemStack it = item(m, name, lore);
        it.addUnsafeEnchantment(Enchantment.EFFICIENCY, 1);
        return it;
    }

    @Override
    protected String yourLine(UUID id) {
        return "§fDepth: §a" + fmt(score.getOrDefault(id, 0.0)) + "/" + LAYERS;
    }

    @Override
    protected void onInteract(org.bukkit.event.player.PlayerInteractEvent e) {
        // no dirt paths, stripped logs or cake nibbling, only digging
        if (e.getAction() == org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK) {
            e.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
            e.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);
        }
    }

    @Override
    protected void onBreak(BlockBreakEvent e) {
        Block b = e.getBlock();
        UUID id = e.getPlayer().getUniqueId();
        boolean mine = b.getX() == ox + tube(shaft.getOrDefault(id, 0)) && b.getZ() == oz
                && b.getY() <= oy - 1 && b.getY() >= oy - LAYERS;
        if (!mine) return;
        Material need = b.getType() == Material.DIRT ? Material.STONE_SHOVEL
                : b.getType() == Material.STONE ? Material.STONE_PICKAXE : Material.STONE_AXE;
        if (e.getPlayer().getInventory().getItemInMainHand().getType() != need) {
            e.getPlayer().sendActionBar("§cWrong tool!");
            return;
        }
        e.setCancelled(false);
        e.setDropItems(false);
    }

    @Override
    protected void tick() {
        // 15 seconds from the end the tubes empty and everyone drops
        if (ticks == Math.max(1, seconds() * game.manager.timeScale() / 100 - 15) * 20) {
            for (int s = 0; s < shaft.size(); s++) fill(tube(s), -LAYERS, 0, tube(s), -1, 0, Material.AIR);
            for (Player p : live()) p.sendTitle("", "§e§lFREE FALL!", 0, 25, 5);
        }
        for (Player p : live()) {
            double depth = Math.max(0, Math.floor(oy - p.getLocation().getY()));
            score.put(p.getUniqueId(), Math.min(LAYERS, depth));
            if (p.getLocation().getY() <= oy - LAYERS - 0.4) finish(p);
        }
    }
}
