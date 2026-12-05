package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The foreman wants five things crafted. Click the shelf blocks behind you for materials (logs, cobblestone, coal,
 * iron), craft at your table. Everyone gets the same orders. First to finish all five wins.
 */
class Workshop extends MiniGame {
    private static final int ORDERS = 5, SPACING = 7;
    /** order pool: everything here can be made from logs, cobblestone, coal and iron */
    private static final Material[] POOL = {Material.CRAFTING_TABLE, Material.CHEST, Material.FURNACE, Material.TORCH,
            Material.WOODEN_PICKAXE, Material.STONE_PICKAXE, Material.STONE_SWORD, Material.STONE_AXE, Material.IRON_SWORD,
            Material.IRON_PICKAXE, Material.BUCKET, Material.LADDER, Material.OAK_FENCE, Material.BOWL, Material.SHEARS,
            Material.OAK_DOOR, Material.CAMPFIRE, Material.LEVER, Material.COBBLESTONE_STAIRS, Material.IRON_BARS,
            Material.STONE_SHOVEL, Material.OAK_SIGN, Material.MINECART, Material.IRON_DOOR};
    /** shelf block to what clicking it gives */
    private static final Map<Material, Material> SHELF = Map.of(Material.OAK_LOG, Material.OAK_LOG,
            Material.COBBLESTONE, Material.COBBLESTONE, Material.COAL_BLOCK, Material.COAL, Material.IRON_BLOCK, Material.IRON_INGOT);
    private final List<Material> orders = new ArrayList<>();
    private final Map<UUID, Integer> done = new HashMap<>();
    private final Map<UUID, Integer> station = new HashMap<>();
    private final Map<UUID, Integer> lastGrab = new HashMap<>();

    Workshop(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.WORKSHOP; }

    @Override protected GameMode mode() { return GameMode.SURVIVAL; }

    @Override protected boolean allowInventory() { return true; }

    @Override
    protected void build() {
        List<Material> pool = new ArrayList<>(List.of(POOL));
        java.util.Collections.shuffle(pool, rnd);
        orders.addAll(pool.subList(0, ORDERS));
        int n = players.size();
        for (int i = 0; i < n; i++) {
            int cx = (int) Math.round(rowX(i, n, SPACING));
            fill(cx - 3, -1, -3, cx + 3, -1, 3, Material.SPRUCE_PLANKS);
            walls(cx - 3, -3, cx + 3, 3, 0, 3, Material.BARRIER);
            fill(cx - 2, 0, 3, cx + 2, 3, 3, Material.BOOKSHELF);
            set(cx, 0, 2, Material.CRAFTING_TABLE);
            Material[] shelf = {Material.OAK_LOG, Material.COBBLESTONE, Material.COAL_BLOCK, Material.IRON_BLOCK};
            for (int s = 0; s < shelf.length; s++) set(cx - 2 + s + (s >= 2 ? 1 : 0), 1, -3, shelf[s]);
            fill(cx - 3, 0, -3, cx + 3, 0, -3, Material.SPRUCE_PLANKS);
            fill(cx - 3, 2, -3, cx + 3, 3, -3, Material.SPRUCE_PLANKS);
            set(cx, 1, -3, Material.SPRUCE_PLANKS);
            set(cx - 3, 1, -3, Material.SPRUCE_PLANKS);
            set(cx + 3, 1, -3, Material.SPRUCE_PLANKS);
        }
    }

    @Override
    protected Location spawn(int i, int n) {
        station.put(players.get(i), i);
        Location l = at(rowX(i, n, SPACING), 0, 0);
        l.setYaw(0f);
        return l;
    }

    @Override
    protected Location viewpoint() {
        return new Location(w, ox + 0.5, oy + 8, oz - 10.5, 0f, 30f);
    }

    @Override
    protected void begin(Player p) {
        tell(p);
    }

    private void tell(Player p) {
        int d = done.getOrDefault(p.getUniqueId(), 0);
        if (d >= ORDERS) return;
        String what = xyz.foldedlettuce.lettucegames.Msg.pretty(orders.get(d));
        p.sendTitle("", "§eOrder " + (d + 1) + "/" + ORDERS + ": §f" + what, 0, 40, 10);
        p.sendMessage(PartyGame.TAG + "§eOrder " + (d + 1) + ": §f" + what);
    }

    @Override
    protected String yourLine(UUID id) {
        int d = done.getOrDefault(id, 0);
        return d >= ORDERS ? "§aAll done!" : "§fMake: §e" + xyz.foldedlettuce.lettucegames.Msg.pretty(orders.get(d));
    }

    @Override
    protected void onInteract(PlayerInteractEvent e) {
        Block b = e.getClickedBlock();
        if (b == null) return;
        Player p = e.getPlayer();
        if (b.getType() == Material.CRAFTING_TABLE && e.getAction() == Action.RIGHT_CLICK_BLOCK) {
            e.setUseInteractedBlock(Event.Result.ALLOW);
            return;
        }
        Material gives = SHELF.get(b.getType());
        if (gives == null || b.getZ() != oz - 3 || e.getAction() == Action.PHYSICAL) return;
        e.setUseItemInHand(Event.Result.DENY);
        if (ticks - lastGrab.getOrDefault(p.getUniqueId(), -99) < 3) return;
        lastGrab.put(p.getUniqueId(), ticks);
        p.getInventory().addItem(new ItemStack(gives));
        sound(p, "entity.item.pickup", 0.6f, 1.2f);
    }

    @Override
    protected void onCraft(CraftItemEvent e, Player p) {
        int d = done.getOrDefault(p.getUniqueId(), 0);
        if (d >= ORDERS || e.getRecipe().getResult().getType() != orders.get(d)) return;
        d++;
        done.put(p.getUniqueId(), d);
        score.put(p.getUniqueId(), (double) d);
        particle(Particle.HAPPY_VILLAGER, p.getLocation().add(0, 1, 0), 15, 0.5);
        sound(p, "entity.villager.yes", 1f, 1f);
        if (d >= ORDERS) {
            e.setCancelled(true);
            finish(p);
            return;
        }
        tell(p);
    }
}
