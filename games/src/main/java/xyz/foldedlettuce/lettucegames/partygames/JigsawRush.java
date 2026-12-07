package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Copy the 3x3 picture on the right onto the board on the left. Everyone gets the same three puzzles. Left-click a placed block to get it back.
 */
class JigsawRush extends MiniGame {
    private static final int PUZZLES = 2, SPACING = 11, BOARD_Z = 3;
    private static final Material[] PALETTE = {Material.RED_WOOL, Material.BLUE_WOOL, Material.LIME_WOOL,
            Material.YELLOW_WOOL, Material.ORANGE_WOOL, Material.PURPLE_WOOL, Material.CYAN_WOOL, Material.PINK_WOOL};
    private final List<Material[]> puzzles = new ArrayList<>();
    private final Map<UUID, Integer> station = new HashMap<>();
    private final Map<UUID, Integer> solved = new HashMap<>();

    JigsawRush(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.JIGSAW_RUSH; }

    @Override protected GameMode mode() { return GameMode.SURVIVAL; }

    @Override protected boolean usesBlocks() { return true; }

    @Override
    protected void build() {
        for (int p = 0; p < PUZZLES; p++) {
            Material[] pic = new Material[9];
            int colors = 3 + p;
            List<Material> pal = new ArrayList<>(List.of(PALETTE));
            java.util.Collections.shuffle(pal, rnd);
            for (int i = 0; i < 9; i++) pic[i] = pal.get(rnd.nextInt(colors));
            puzzles.add(pic);
        }
        int n = players.size();
        for (int i = 0; i < n; i++) {
            int cx = (int) Math.round(rowX(i, n, SPACING));
            fill(cx - 5, -1, -3, cx + 5, -1, BOARD_Z, Material.SMOOTH_STONE);
            walls(cx - 5, -3, cx + 5, BOARD_Z, 0, 3, Material.BARRIER);
            // a stone hall wall, with your board and the picture side by side in matching wood frames
            fill(cx - 5, -1, BOARD_Z + 1, cx + 5, 6, BOARD_Z + 1, Material.STONE_BRICKS);
            fill(cx - 5, 0, BOARD_Z, cx + 5, 5, BOARD_Z, Material.STONE_BRICKS);
            // looking toward +z, higher x is on your left
            fill(cx, 0, BOARD_Z, cx + 4, 4, BOARD_Z, Material.SPRUCE_PLANKS);
            fill(cx + 1, 1, BOARD_Z, cx + 3, 3, BOARD_Z, Material.AIR);
            fill(cx + 1, 1, BOARD_Z + 1, cx + 3, 3, BOARD_Z + 1, Material.WHITE_CONCRETE);
            fill(cx - 4, 0, BOARD_Z, cx, 4, BOARD_Z, Material.DARK_OAK_PLANKS);
            showPicture(cx, 0);
        }
    }

    private void showPicture(int cx, int which) {
        Material[] pic = puzzles.get(which);
        for (int r = 0; r < 3; r++) for (int c = 0; c < 3; c++) set(cx - 1 - c, 3 - r, BOARD_Z, pic[r * 3 + c]);
    }

    private int stationX(UUID id) {
        return (int) Math.round(rowX(station.getOrDefault(id, 0), players.size(), SPACING));
    }

    @Override
    protected Location spawn(int i, int n) {
        station.put(players.get(i), i);
        Location l = at(Math.round(rowX(i, n, SPACING)), 0, -1);
        l.setYaw(0f);
        l.setPitch(-5f);
        return l;
    }

    @Override
    protected Location viewpoint() {
        return new Location(w, ox + 0.5, oy + 6, oz - 10.5, 0f, 10f);
    }

    @Override
    protected void begin(Player p) {
        hand(p);
    }

    /** The blocks for the current puzzle. */
    private void hand(Player p) {
        p.getInventory().clear();
        Material[] pic = puzzles.get(solved.getOrDefault(p.getUniqueId(), 0));
        Map<Material, Integer> need = new HashMap<>();
        for (Material m : pic) need.merge(m, 1, Integer::sum);
        need.forEach((m, c) -> p.getInventory().addItem(new ItemStack(m, c)));
    }

    @Override
    protected String yourLine(UUID id) {
        return "§fPuzzle: §e" + Math.min(PUZZLES, solved.getOrDefault(id, 0) + 1) + "/" + PUZZLES;
    }

    private boolean inBoard(UUID id, Block b) {
        int cx = ox + stationX(id);
        return b.getZ() == oz + BOARD_Z && b.getX() >= cx + 1 && b.getX() <= cx + 3 && b.getY() >= oy + 1 && b.getY() <= oy + 3;
    }

    @Override
    protected void onPlace(BlockPlaceEvent e) {
        Player p = e.getPlayer();
        if (!inBoard(p.getUniqueId(), e.getBlockPlaced())) return;
        e.setCancelled(false);
        Bukkit.getScheduler().runTask(game.plugin, () -> check(p));
    }

    @Override
    protected void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != Action.LEFT_CLICK_BLOCK) return;
        Block b = e.getClickedBlock();
        Player p = e.getPlayer();
        if (b == null || !inBoard(p.getUniqueId(), b) || b.getType() == Material.AIR) return;
        p.getInventory().addItem(new ItemStack(b.getType()));
        b.setType(Material.AIR, false);
        sound(p, "block.wool.break", 0.8f, 1.2f);
    }

    private void check(Player p) {
        if (!playing(p)) return;
        UUID id = p.getUniqueId();
        int which = solved.getOrDefault(id, 0);
        Material[] pic = puzzles.get(which);
        int cx = stationX(id);
        int right = 0;
        for (int r = 0; r < 3; r++) for (int c = 0; c < 3; c++) if (block(cx + 3 - c, 3 - r, BOARD_Z).getType() == pic[r * 3 + c]) right++;
        score.put(id, which * 10.0 + right);
        if (right < 9) return;
        which++;
        solved.put(id, which);
        particle(Particle.HAPPY_VILLAGER, at(cx + 2, 2, BOARD_Z - 1), 20, 0.8);
        if (which >= PUZZLES) {
            finish(p);
            return;
        }
        sound(p, "entity.player.levelup", 1f, 1.5f);
        p.sendTitle("", "§aPuzzle " + which + " done!", 0, 20, 5);
        fill(cx + 1, 1, BOARD_Z, cx + 3, 3, BOARD_Z, Material.AIR);
        showPicture(cx, which);
        hand(p);
    }
}
