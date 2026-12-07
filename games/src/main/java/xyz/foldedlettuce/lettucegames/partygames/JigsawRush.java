package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Copy the big 9x9 canvas (a 3x3 picture) into the 3x3 board in your station's wall. Right-clicking a board block
 * swaps it for the one you're holding. Once three have finished, everyone else gets 10 seconds.
 */
class JigsawRush extends MiniGame {
    private static final Material[] PALETTE = {Material.DIRT, Material.STONE, Material.COBBLESTONE, Material.OAK_LOG,
            Material.OAK_PLANKS, Material.BRICKS, Material.GOLD_BLOCK, Material.NETHERRACK, Material.END_STONE};
    private final Material[] picture = new Material[9];
    private final Map<UUID, Integer> station = new HashMap<>();
    private boolean hurried;

    JigsawRush(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.JIGSAW_RUSH; }

    @Override
    protected void build() {
        List<Material> pal = new ArrayList<>(List.of(PALETTE));
        Collections.shuffle(pal, rnd);
        for (int i = 0; i < 9; i++) picture[i] = pal.get(i);
        for (int c = 0; c < copies(players.size()); c++) {
            int dz = c * ArenaMaps.COPY_GAP;
            // the canvas is read looking west, so the left column is the highest z
            for (int r = 0; r < 3; r++)
                for (int col = 0; col < 3; col++)
                    fill(226, 12 - 3 * r, 1818 - 3 * col + dz, 226, 14 - 3 * r, 1820 - 3 * col + dz, picture[r * 3 + col]);
        }
        for (int i = 0; i < players.size(); i++) {
            boolean north = i % 8 < 4;
            hologram(spot(232.5 + 6 * (i % 4), 3.7, (north ? 1807.1 : 1825.0) + dz(i), 0f, 0f),
                    "§eCopy the pattern from the\n§elarge canvas with the blocks\n§eprovided.");
        }
    }

    private int dz(int i) {
        return i / 8 * ArenaMaps.COPY_GAP;
    }

    @Override
    protected Location spawn(int i, int n) {
        station.put(players.get(i), i);
        boolean north = i % 8 < 4;
        return spot(232.5 + 6 * (i % 4), 2, (north ? 1810.5 : 1822.5) + dz(i), north ? 180f : 0f, 0f);
    }

    @Override
    protected Location viewpoint() {
        return spot(247.5, 12, 1816.5, 90f, 10f);
    }

    @Override
    protected void begin(Player p) {
        p.getInventory().clear();
        for (int i = 0; i < PALETTE.length; i++) p.getInventory().setItem(i, new ItemStack(PALETTE[i]));
    }

    /** The board block for picture cell (row, column), counted the way the player sees it. */
    private Block cell(int i, int r, int c) {
        boolean north = i % 8 < 4;
        int cx = 232 + 6 * (i % 4);
        return block(north ? cx - 1 + c : cx + 1 - c, 5 - r, (north ? 1805 : 1827) + dz(i));
    }

    @Override
    protected void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getHand() != EquipmentSlot.HAND) return;
        Player p = e.getPlayer();
        Block clicked = e.getClickedBlock();
        Integer i = station.get(p.getUniqueId());
        if (clicked == null || i == null) return;
        Material held = p.getInventory().getItemInMainHand().getType();
        if (!held.isBlock() || held == Material.AIR) return;
        for (int r = 0; r < 3; r++) {
            for (int c = 0; c < 3; c++) {
                if (!cell(i, r, c).equals(clicked) || clicked.getType() == held) continue;
                clicked.setType(held, false);
                sound(p, "block.stone.place", 1f, 0.8f);
                if (held == picture[r * 3 + c]) sound(p, "entity.experience_orb.pickup", 1f, 1f);
                count(p, i);
                return;
            }
        }
    }

    private void count(Player p, int i) {
        int right = 0;
        for (int r = 0; r < 3; r++) for (int c = 0; c < 3; c++) if (cell(i, r, c).getType() == picture[r * 3 + c]) right++;
        score.put(p.getUniqueId(), (double) right);
        if (right == 9) finish(p);
    }

    @Override
    protected void checkEnd() {
        if (over) return;
        if (live().isEmpty()) {
            end();
        } else if (!hurried && finished.size() >= Math.min(3, players.size())) {
            hurried = true;
            game.say("§eThe game has ended, you have 10 seconds to finish!");
            game.shorten(10);
        }
    }
}
