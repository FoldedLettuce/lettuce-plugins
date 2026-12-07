package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.event.Event;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.ShapelessRecipe;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Two floors of shelves. Break shelf blocks for materials, smelt at the furnace (instant), craft at the workbench and
 * take it to your Foreman. Three orders, the same for everyone. First to finish wins.
 */
class Workshop extends MiniGame {
    private static final int ORDERS = 3, SPACING = 13;
    private static final String[] NAMES = {"Bob", "Gus", "Hank", "Ollie", "Mabel", "Otto", "Rosa", "Fitz"};
    private static final Material[] POOL = {Material.TORCH, Material.STONE_PICKAXE, Material.STONE_SWORD, Material.IRON_SWORD,
            Material.IRON_PICKAXE, Material.BUCKET, Material.LADDER, Material.SHEARS, Material.CHEST, Material.FURNACE,
            Material.OAK_DOOR, Material.PAINTING, Material.WHITE_BED, Material.MINECART, Material.RAIL, Material.GLASS_PANE,
            Material.GLASS_BOTTLE, Material.GOLDEN_SWORD, Material.GOLDEN_PICKAXE, Material.DIAMOND_PICKAXE,
            Material.DIAMOND_SWORD, Material.BOWL, Material.OAK_FENCE};
    /** shelf block to what breaking it gives: ground floor first, then upstairs */
    private static final Material[] LOWER = {Material.OAK_LOG, Material.STONE, Material.COAL_ORE, Material.SAND};
    private static final Material[] UPPER = {Material.IRON_ORE, Material.GOLD_ORE, Material.DIAMOND_ORE, Material.WHITE_WOOL};
    private static final Map<Material, Material> GIVES = Map.of(Material.OAK_LOG, Material.OAK_LOG,
            Material.STONE, Material.COBBLESTONE, Material.COAL_ORE, Material.COAL, Material.SAND, Material.SAND,
            Material.IRON_ORE, Material.RAW_IRON, Material.GOLD_ORE, Material.RAW_GOLD,
            Material.DIAMOND_ORE, Material.DIAMOND, Material.WHITE_WOOL, Material.WHITE_WOOL);
    private static final Map<Material, Material> SMELT = Map.of(Material.RAW_IRON, Material.IRON_INGOT,
            Material.RAW_GOLD, Material.GOLD_INGOT, Material.SAND, Material.GLASS, Material.COBBLESTONE, Material.STONE,
            Material.OAK_LOG, Material.CHARCOAL);

    private final List<Material> orders = new ArrayList<>();
    private final Map<UUID, Integer> done = new HashMap<>();
    private final Map<UUID, Integer> station = new HashMap<>();
    private final Map<UUID, UUID> foremen = new HashMap<>();
    private final Map<UUID, List<ItemDisplay>> recipes = new HashMap<>();

    Workshop(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.WORKSHOP; }

    @Override protected GameMode mode() { return GameMode.SURVIVAL; }

    @Override protected boolean allowInventory() { return true; }

    @Override protected boolean usesBlocks() { return true; }

    private int center(int i) {
        return (int) Math.round(rowX(i, players.size(), SPACING));
    }

    @Override
    protected void build() {
        List<Material> pool = new ArrayList<>(List.of(POOL));
        java.util.Collections.shuffle(pool, rnd);
        orders.addAll(pool.subList(0, ORDERS));
        Stairs stair = (Stairs) Material.SPRUCE_STAIRS.createBlockData();
        stair.setFacing(BlockFace.NORTH);
        for (int i = 0; i < players.size(); i++) {
            int cx = center(i);
            fill(cx - 6, -1, -6, cx + 6, -1, 6, Material.SPRUCE_PLANKS);
            fill(cx - 6, 0, -6, cx - 6, 7, 6, Material.STRIPPED_SPRUCE_LOG);
            fill(cx + 6, 0, -6, cx + 6, 7, 6, Material.STRIPPED_SPRUCE_LOG);
            fill(cx - 5, 0, 6, cx + 5, 7, 6, Material.DARK_OAK_PLANKS);
            fill(cx - 5, 0, -6, cx + 5, 7, -6, Material.OAK_PLANKS);
            // balcony and the stairs up to it
            fill(cx - 5, 3, -5, cx + 5, 3, -3, Material.OAK_PLANKS);
            for (int s = 0; s < 4; s++) {
                set(cx + 5, s, 1 - s, stair);
                set(cx + 4, s, 1 - s, stair);
                if (s > 0) fill(cx + 4, 0, 1 - s, cx + 5, s - 1, 1 - s, Material.OAK_PLANKS);
            }
            fill(cx - 5, 4, -3, cx + 3, 4, -3, Material.SPRUCE_FENCE);
            // shelves, two of each material, set into the back wall
            for (int s = 0; s < 4; s++) {
                int x = cx - 4 + s * 2 + (s >= 2 ? 1 : 0);
                fill(x, 0, -6, x, 1, -6, LOWER[s]);
                fill(x, 4, -6, x, 5, -6, UPPER[s]);
            }
            for (int x : new int[]{-5, -3, -1, 0, 2, 5}) {
                fill(cx + x, 0, -6, cx + x, 1, -6, Material.BOOKSHELF);
                fill(cx + x, 4, -6, cx + x, 5, -6, Material.BOOKSHELF);
            }
            set(cx - 5, 0, 0, Material.FURNACE);
            set(cx - 5, 0, 2, Material.CRAFTING_TABLE);
            set(cx - 5, 0, -1, Material.PISTON);
            set(cx - 5, 0, 3, Material.PISTON);
            set(cx - 5, 6, 5, Material.SEA_LANTERN);
            set(cx + 5, 6, 5, Material.SEA_LANTERN);
            set(cx, 6, -5, Material.SEA_LANTERN);
        }
    }

    @Override
    protected Location spawn(int i, int n) {
        station.put(players.get(i), i);
        Location l = at(rowX(i, n, SPACING), 0, 0);
        l.setX(ox + center(i) + 0.5);
        l.setYaw(0f);
        return l;
    }

    @Override
    protected Location viewpoint() {
        return new Location(w, ox + 0.5, oy + 16, oz - 0.5, 0f, 75f);
    }

    @Override
    protected void ready(Player p, int i) {
        Location l = at(center(station.getOrDefault(p.getUniqueId(), i)), 0, 4);
        l.setYaw(180f);
        Villager v = spawn(l, Villager.class, m -> {
            m.setAI(false);
            m.setInvulnerable(true);
            m.setRemoveWhenFarAway(false);
            m.setCustomName("§e§lForeman " + NAMES[i % NAMES.length]);
            m.setCustomNameVisible(true);
        });
        foremen.put(p.getUniqueId(), v.getUniqueId());
    }

    @Override
    protected void begin(Player p) {
        p.getInventory().setItem(0, item(Material.IRON_PICKAXE, "§fWorkshop Pickaxe"));
        p.getInventory().setItem(1, item(Material.IRON_AXE, "§fWorkshop Axe"));
        p.getInventory().setItem(2, item(Material.IRON_SHOVEL, "§fWorkshop Shovel"));
        tell(p);
    }

    private String foreman(UUID id) {
        return NAMES[station.getOrDefault(id, 0) % NAMES.length];
    }

    private void tell(Player p) {
        UUID id = p.getUniqueId();
        int d = done.getOrDefault(id, 0);
        if (d >= ORDERS) return;
        Material want = orders.get(d);
        String what = xyz.foldedlettuce.lettucegames.Msg.pretty(want);
        p.sendTitle("", "§eOrder " + (d + 1) + "/" + ORDERS + ": §f" + what, 0, 40, 10);
        p.sendMessage(PartyGame.TAG + "§eForeman " + foreman(id) + "§f: Ok, so I need you to craft me " + what + "!");
        showRecipe(id, want);
    }

    /** The ingredients laid out as a 3x3 on the wall behind the foreman, with the result beside it. */
    private void showRecipe(UUID id, Material want) {
        recipes.computeIfAbsent(id, k -> new ArrayList<>()).forEach(ItemDisplay::remove);
        List<ItemDisplay> shown = recipes.get(id);
        shown.clear();
        Material[] grid = new Material[9];
        for (Recipe r : Bukkit.getRecipesFor(new ItemStack(want))) {
            if (r instanceof ShapedRecipe s) {
                String[] rows = s.getShape();
                for (int y = 0; y < rows.length; y++)
                    for (int x = 0; x < rows[y].length(); x++) grid[y * 3 + x] = pick(s.getChoiceMap().get(rows[y].charAt(x)));
            } else if (r instanceof ShapelessRecipe s) {
                int k = 0;
                for (RecipeChoice c : s.getChoiceList()) if (k < 9) grid[k++] = pick(c);
            } else {
                continue;
            }
            break;
        }
        int cx = center(station.getOrDefault(id, 0));
        // facing +z, higher x is on your left
        for (int i = 0; i < 9; i++) if (grid[i] != null) shown.add(icon(cx + 4.0 - i % 3 * 0.8, 3.8 - i / 3 * 0.8, grid[i]));
        shown.add(icon(cx - 3.0, 3.0, want));
    }

    private ItemDisplay icon(double x, double y, Material m) {
        return spawn(new Location(w, ox + x + 0.5, oy + y, oz + 5.9, 180f, 0f), ItemDisplay.class, e -> {
            e.setItemStack(new ItemStack(m));
            e.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.GUI);
            e.setTransformation(new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(0.7f, 0.7f, 0.05f), new Quaternionf()));
            e.setBrightness(new org.bukkit.entity.Display.Brightness(15, 15));
        });
    }

    /** One material out of a recipe slot, oak and cobblestone where there's a choice. */
    private static Material pick(RecipeChoice c) {
        if (!(c instanceof RecipeChoice.MaterialChoice m)) return null;
        for (Material want : new Material[]{Material.OAK_PLANKS, Material.COBBLESTONE, Material.COAL, Material.WHITE_WOOL}) {
            if (m.getChoices().contains(want)) return want;
        }
        return m.getChoices().get(0);
    }

    @Override
    protected String yourLine(UUID id) {
        int d = done.getOrDefault(id, 0);
        return d >= ORDERS ? "§aAll done!" : "§fMake: §e" + xyz.foldedlettuce.lettucegames.Msg.pretty(orders.get(d)) + " §8(" + (d + 1) + "/" + ORDERS + ")";
    }

    /** Shelves never run out: the break stays cancelled and you get the material. */
    @Override
    protected void onBreak(BlockBreakEvent e) {
        Block b = e.getBlock();
        Material gives = GIVES.get(b.getType());
        if (gives == null || b.getZ() != oz - 6) return;
        Player p = e.getPlayer();
        p.getInventory().addItem(new ItemStack(gives));
        sound(p, "entity.item.pickup", 0.8f, 1.2f);
    }

    @Override
    protected void onInteract(PlayerInteractEvent e) {
        Block b = e.getClickedBlock();
        if (b == null || e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Player p = e.getPlayer();
        if (b.getType() == Material.CRAFTING_TABLE) {
            e.setUseInteractedBlock(Event.Result.ALLOW);
            return;
        }
        e.setUseInteractedBlock(Event.Result.DENY);
        if (b.getType() != Material.FURNACE) return;
        e.setUseItemInHand(Event.Result.DENY);
        if (e.getHand() != EquipmentSlot.HAND) return;
        ItemStack held = p.getInventory().getItemInMainHand();
        Material out = SMELT.get(held.getType());
        if (out == null) {
            p.sendActionBar("§7Hold raw iron, raw gold, sand, cobblestone or a log and right-click to smelt");
            return;
        }
        held.setAmount(held.getAmount() - 1);
        p.getInventory().addItem(new ItemStack(out));
        particle(Particle.FLAME, b.getLocation().add(0.5, 1.1, 0.5), 8, 0.2);
        sound(p, "block.furnace.fire_crackle", 1f, 1f);
    }

    @Override
    protected void onInteractEntity(PlayerInteractEntityEvent e) {
        Player p = e.getPlayer();
        UUID id = p.getUniqueId();
        if (e.getHand() != EquipmentSlot.HAND || !e.getRightClicked().getUniqueId().equals(foremen.get(id))) return;
        int d = done.getOrDefault(id, 0);
        if (d >= ORDERS) return;
        ItemStack held = p.getInventory().getItemInMainHand();
        if (held.getType() != orders.get(d)) {
            p.sendMessage(PartyGame.TAG + "§eForeman " + foreman(id) + "§f: That's not it. I need " + xyz.foldedlettuce.lettucegames.Msg.pretty(orders.get(d)) + ".");
            sound(p, "entity.villager.no", 1f, 1f);
            return;
        }
        held.setAmount(held.getAmount() - 1);
        d++;
        done.put(id, d);
        score.put(id, (double) d);
        particle(Particle.HAPPY_VILLAGER, e.getRightClicked().getLocation().add(0, 1.5, 0), 15, 0.5);
        sound(p, "entity.villager.yes", 1f, 1f);
        p.sendMessage(PartyGame.TAG + "§eForeman " + foreman(id) + "§f: Perfect! That's just what I needed!");
        if (d >= ORDERS) {
            finish(p);
            return;
        }
        tell(p);
    }

    @Override
    protected void onCraft(CraftItemEvent e, Player p) {
        if (e.getInventory().getType() != InventoryType.CRAFTING) return;
        e.setCancelled(true);
        p.sendMessage(PartyGame.TAG + "§cCraft at the workbench.");
    }
}
