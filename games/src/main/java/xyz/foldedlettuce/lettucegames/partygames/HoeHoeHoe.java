package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Claim the field with your hoe. The first click claims any free block, after that only blocks straight next to your
 * own wool. Claimed land can't be taken. Most blocks wins.
 */
class HoeHoeHoe extends MiniGame {
    private static final int GROUND = 111;
    private static final double MID_X = 1171.5, MID_Z = -1867.5;
    private final Map<Block, UUID> owner = new HashMap<>();
    private final Set<Block> field = new HashSet<>();

    HoeHoeHoe(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.HOE_HOE_HOE; }

    @Override protected String barLabel() { return "Hoe Time Left"; }

    @Override
    protected void build() {
        for (int x = 1154; x <= 1188; x++)
            for (int z = -1885; z <= -1851; z++) {
                Block b = block(x, GROUND, z);
                if (b.getType() == Material.GRASS_BLOCK || b.getType() == Material.MYCELIUM) field.add(b);
            }
    }

    @Override
    protected Location spawn(int i, int n) {
        double a = 2 * Math.PI * i / Math.max(1, n);
        Location l = spot(MID_X + Math.cos(a) * 10, GROUND + 1, MID_Z + Math.sin(a) * 10, 0f, 0f);
        face(l, MID_X, MID_Z);
        return l;
    }

    @Override
    protected Location viewpoint() {
        return spot(1171, 113.25, -1868, 0f, 20f);
    }

    private String colorName(UUID id) {
        StringBuilder s = new StringBuilder();
        for (String word : color(id).name().split("_")) {
            if (!s.isEmpty()) s.append(' ');
            s.append(word.charAt(0)).append(word.substring(1).toLowerCase(java.util.Locale.ROOT));
        }
        return s.toString();
    }

    @Override
    protected void begin(Player p) {
        UUID id = p.getUniqueId();
        p.getInventory().setItem(0, item(Material.DIAMOND_HOE, game.chat(id) + "\u00a7l" + colorName(id) + " Wool",
                "\u00a77Right click a grass block to hoe!", "\u00a77Do you even minecraft?"));
        p.getInventory().setHeldItemSlot(0);
    }

    @Override
    protected String yourLine(UUID id) {
        return "\u00a7fBlocks: \u00a7a" + fmt(score.getOrDefault(id, 0.0));
    }

    @Override
    protected void tick() {
        for (Player p : live()) {
            UUID id = p.getUniqueId();
            if (ticks % 20 == 1) {
                p.sendActionBar(game.chat(id) + "\u00a7lYOU ARE " + colorName(id).toUpperCase(java.util.Locale.ROOT) + "!");
            }
            // over the wall and off the map
            if (p.getLocation().getY() < GROUND - 3) {
                p.setFallDistance(0f);
                p.teleport(spawn(players.indexOf(id), players.size()));
            }
        }
    }

    private boolean touches(UUID id, Block b) {
        return id.equals(owner.get(b.getRelative(1, 0, 0))) || id.equals(owner.get(b.getRelative(-1, 0, 0)))
                || id.equals(owner.get(b.getRelative(0, 0, 1))) || id.equals(owner.get(b.getRelative(0, 0, -1)));
    }

    @Override
    protected void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getHand() != EquipmentSlot.HAND) return;
        // the click claims, it never tills
        e.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
        Block b = e.getClickedBlock();
        if (b == null || !field.contains(b) || owner.containsKey(b)) return;
        Player p = e.getPlayer();
        UUID id = p.getUniqueId();
        if (owner.containsValue(id) && !touches(id, b)) {
            p.sendMessage("\u00a7cYou can only hoe next to " + game.chat(id) + "\u00a7l"
                    + colorName(id).toUpperCase(java.util.Locale.ROOT) + "\u00a7c wool!");
            return;
        }
        owner.put(b, id);
        add(id, 1);
        b.setType(wool(id), false);
        sound(b.getLocation(), "block.lava.pop", 2f, 0f);
        sound(p, "item.hoe.till", 1f, 1f);
        // nothing left to claim
        if (owner.size() == field.size()) end();
    }
}
