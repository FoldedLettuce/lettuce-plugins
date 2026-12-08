package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Rotation;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.event.Event;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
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
 * Everyone has a workshop. Punch blocks off the shelves, smelt in the furnaces (instant), craft what the recipe on the
 * wall shows and hand it to the Foreman. Five random easy orders, the shelves restocked and shuffled for each one.
 */
class Workshop extends MiniGame {
    /** something a foreman can ask for, with its 3x3 recipe as rows top to bottom */
    private record Order(Material item, String name, String... grid) {}

    /** easy recipes only, all made from what's on the shelves */
    private static final List<Order> POOL = List.of(
            new Order(Material.SHEARS, "Shears", " I ", "I  ", "   "),
            new Order(Material.ENCHANTING_TABLE, "a Enchantment Table", " B ", "DOD", "OOO"),
            new Order(Material.STONE_PICKAXE, "a Stone Pickaxe", "CCC", " S ", " S "),
            new Order(Material.FISHING_ROD, "a Fishing Rod", "  S", " SG", "S G"),
            new Order(Material.GOLDEN_SWORD, "a Gold Sword", " A ", " A ", " S "),
            new Order(Material.STONE_SWORD, "a Stone Sword", " C ", " C ", " S "),
            new Order(Material.STONE_AXE, "a Stone Axe", "CC ", "CS ", " S "),
            new Order(Material.IRON_SWORD, "a Iron Sword", " I ", " I ", " S "),
            new Order(Material.IRON_PICKAXE, "a Iron Pickaxe", "III", " S ", " S "),
            new Order(Material.GOLDEN_PICKAXE, "a Gold Pickaxe", "AAA", " S ", " S "),
            new Order(Material.DIAMOND_SWORD, "a Diamond Sword", " D ", " D ", " S "),
            new Order(Material.BUCKET, "a Bucket", "I I", " I ", "   "),
            new Order(Material.COMPASS, "a Compass", " I ", "IRI", " I "),
            new Order(Material.CLOCK, "a Clock", " A ", "ARA", " A "));
    private static final int ORDERS = 5;
    private static final Map<Character, Material> LETTERS = Map.of('I', Material.IRON_INGOT, 'B', Material.BOOK,
            'D', Material.DIAMOND, 'O', Material.OBSIDIAN, 'C', Material.COBBLESTONE, 'S', Material.STICK,
            'G', Material.STRING, 'A', Material.GOLD_INGOT, 'R', Material.REDSTONE);
    private static final Material[] SHELF = {Material.IRON_ORE, Material.GOLD_ORE, Material.DIAMOND_ORE, Material.REDSTONE_ORE,
            Material.OBSIDIAN, Material.BOOKSHELF, Material.STONE, Material.SPRUCE_LOG, Material.COBWEB, Material.MELON};
    private static final Map<Material, Material> GIVES = Map.of(Material.IRON_ORE, Material.IRON_ORE,
            Material.GOLD_ORE, Material.GOLD_ORE, Material.DIAMOND_ORE, Material.DIAMOND, Material.REDSTONE_ORE, Material.REDSTONE,
            Material.OBSIDIAN, Material.OBSIDIAN, Material.BOOKSHELF, Material.BOOK, Material.STONE, Material.COBBLESTONE,
            Material.SPRUCE_LOG, Material.OAK_LOG, Material.COBWEB, Material.STRING, Material.MELON, Material.MELON_SLICE);
    private static final Map<Material, Material> SMELT = Map.of(Material.IRON_ORE, Material.IRON_INGOT,
            Material.GOLD_ORE, Material.GOLD_INGOT);
    private static final int FINISHERS = 3;

    /** A workshop, by where its foreman stands. The row facing the other way is the same room turned round. */
    private static final class Station {
        final int x, z, turn;
        final List<ItemFrame> frames = new ArrayList<>();
        final List<Block> shelves = new ArrayList<>();
        Villager foreman;
        int done;

        Station(int x, int z, int turn) {
            this.x = x;
            this.z = z;
            this.turn = turn;
        }
    }

    private final Map<UUID, Station> stations = new HashMap<>();
    /** this round's orders, the same for everyone */
    private final List<Order> orders = new ArrayList<>();

    Workshop(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.WORKSHOP; }

    @Override protected GameMode mode() { return GameMode.SURVIVAL; }

    @Override protected boolean allowInventory() { return true; }

    @Override protected boolean usesBlocks() { return true; }

    @Override protected String barLabel() { return "Crafting Time"; }

    @Override
    protected void build() {
        List<Order> pool = new ArrayList<>(POOL);
        Collections.shuffle(pool, rnd);
        orders.addAll(pool.subList(0, ORDERS));
    }

    private Block at(Station s, int dx, int y, int dz) {
        return w.getBlockAt(s.x + s.turn * dx, y, s.z + s.turn * dz);
    }

    @Override
    protected Location spawn(int i, int n) {
        // alternate between the two rows, with an empty room between neighbours when there's space
        int k = i / 2 * (n <= 8 ? 2 : 1) % 8;
        Station s = i % 2 == 0 ? new Station(-1853 + 21 * k, 762, 1) : new Station(-1845 + 21 * k, 716, -1);
        stations.put(players.get(i), s);
        return spot(s.x + 0.5, 39, s.z + 0.5 - s.turn * 2.5, s.turn > 0 ? 0f : 180f, 0f);
    }

    @Override
    protected Location viewpoint() {
        return spot(-1780, 55, 739.5, 90f, 30f);
    }

    @Override
    protected void ready(Player p, int i) {
        Station s = stations.get(p.getUniqueId());
        if (s == null) return;
        s.foreman = spawn(spot(s.x + 0.5, 39, s.z + 0.5, s.turn > 0 ? 180f : 0f, 0f), Villager.class, m -> {
            m.setAI(false);
            m.setInvulnerable(true);
            m.setRemoveWhenFarAway(false);
            m.setCustomName("§6Foreman Pablo");
            m.setCustomNameVisible(true);
        });
        for (int dy = 40; dy <= 48; dy += 2) {
            if (dy == 44) continue;
            // both side walls
            for (int dz = -15; dz <= -3; dz++) {
                if (dz > -11 && dz < -7) continue;
                s.shelves.add(at(s, -4, dy, dz));
                s.shelves.add(at(s, 12, dy, dz));
            }
        }
        for (int dy = 46; dy <= 48; dy += 2)
            for (int dx = -2; dx <= 10; dx++) if (dx <= 2 || dx >= 6) s.shelves.add(at(s, dx, dy, -1));
    }

    @Override
    protected void begin(Player p) {
        Station s = stations.get(p.getUniqueId());
        if (s == null) return;
        ItemStack[] armor = {new ItemStack(Material.CHAINMAIL_BOOTS), new ItemStack(Material.CHAINMAIL_LEGGINGS),
                new ItemStack(Material.CHAINMAIL_CHESTPLATE), new ItemStack(Material.CHAINMAIL_HELMET)};
        p.getInventory().setArmorContents(armor);
        order(p, s);
    }

    private void order(Player p, Station s) {
        List<Material> stock = new ArrayList<>();
        for (int i = 0; i < s.shelves.size(); i++) stock.add(SHELF[i % SHELF.length]);
        Collections.shuffle(stock, rnd);
        for (int i = 0; i < s.shelves.size(); i++) s.shelves.get(i).setType(stock.get(i), false);
        p.sendMessage("§6Foreman Pablo: §eOk, so I need you to craft me " + orders.get(s.done).name() + "!");
        sound(p, "entity.villager.ambient", 1f, 1f);
        s.frames.forEach(ItemFrame::remove);
        s.frames.clear();
        // looking at the wall, higher dx is on your left
        for (int i = 0; i < 9; i++) {
            char c = orders.get(s.done).grid()[i / 3].charAt(i % 3);
            if (c != ' ') frame(s, 5 - i % 3, 42 - i / 3, LETTERS.get(c));
        }
        frame(s, 4, 39, orders.get(s.done).item());
    }

    private void frame(Station s, int dx, int y, Material m) {
        Block b = at(s, dx, y, -2);
        try {
            s.frames.add(spawn(b.getLocation(), ItemFrame.class, f -> {
                f.setFacingDirection(s.turn > 0 ? BlockFace.NORTH : BlockFace.SOUTH, true);
                f.setItem(new ItemStack(m), false);
                f.setRotation(Rotation.NONE);
                f.setFixed(true);
            }));
        } catch (IllegalArgumentException e) {
            // nothing to hang it on in an edited map
        }
    }

    @Override
    protected String yourLine(UUID id) {
        Station s = stations.get(id);
        return s == null ? null : "§fOrders: §a" + s.done + "/" + ORDERS;
    }

    /** Shelf blocks come off in one punch, whatever they are. */
    @Override
    protected void onInteract(PlayerInteractEvent e) {
        Block b = e.getClickedBlock();
        if (b == null) return;
        Player p = e.getPlayer();
        Station s = stations.get(p.getUniqueId());
        if (s == null) return;
        if (e.getAction() == Action.LEFT_CLICK_BLOCK) {
            Material gives = GIVES.get(b.getType());
            if (gives == null || !s.shelves.contains(b)) return;
            b.setType(Material.AIR, false);
            p.getInventory().addItem(new ItemStack(gives));
            sound(p, "entity.item.pickup", 0.8f, 1.2f);
            return;
        }
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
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
        if (out == null) return;
        int n = held.getAmount();
        p.getInventory().setItemInMainHand(new ItemStack(out, n));
        particle(Particle.FLAME, b.getLocation().add(0.5, 1.1, 0.5), 8, 0.2);
        sound(p, "block.furnace.fire_crackle", 1f, 1f);
    }

    @Override
    protected void onInteractEntity(PlayerInteractEntityEvent e) {
        Player p = e.getPlayer();
        Station s = stations.get(p.getUniqueId());
        if (s == null || s.foreman == null || e.getHand() != EquipmentSlot.HAND
                || !e.getRightClicked().getUniqueId().equals(s.foreman.getUniqueId())) return;
        ItemStack held = p.getInventory().getItemInMainHand();
        if (held.getType() != orders.get(s.done).item()) {
            sound(p, "entity.villager.no", 1f, 1f);
            return;
        }
        // a clean start for the next order (armor stays on)
        p.getInventory().setStorageContents(new ItemStack[p.getInventory().getStorageContents().length]);
        p.getInventory().setItemInOffHand(null);
        p.setItemOnCursor(null);
        s.done++;
        score.put(p.getUniqueId(), (double) s.done);
        particle(Particle.HAPPY_VILLAGER, s.foreman.getLocation().add(0, 1.5, 0), 15, 0.5);
        sound(p, "entity.villager.yes", 1f, 1f);
        p.sendMessage("§6Foreman Pablo: §ePerfect! That's just what I needed!");
        if (s.done >= ORDERS) {
            finishWith(p, game.name(p.getUniqueId()) + "§e §ehas completed the items needed to craft!");
            return;
        }
        int next = s.done;
        org.bukkit.Bukkit.getScheduler().runTaskLater(game.plugin, () -> {
            if (playing(p) && s.done == next) order(p, s);
        }, 20L);
    }

    @Override
    protected void checkEnd() {
        if (!over && (live().isEmpty() || finished.size() >= Math.min(FINISHERS, players.size()))) end();
    }

    @Override
    protected void onCraft(CraftItemEvent e, Player p) {
        // sticks and planks are fine in the pocket grid, the real things too
        e.setCancelled(false);
    }
}
