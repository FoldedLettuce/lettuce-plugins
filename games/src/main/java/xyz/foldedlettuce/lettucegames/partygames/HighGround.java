package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * A point a second on the red platform, with a knockback fish to clear it. Ties are settled by hits on other players.
 */
class HighGround extends MiniGame {
    private static final double[][] SPOTS = {{379.5, 722.5}, {393.5, 740.5}, {379.5, 742.5}, {393.5, 723.5},
            {384.5, 745.5}, {388.5, 721.5}, {373.5, 732.5}, {398.5, 732.5}};
    private final Map<UUID, Integer> spawnOf = new HashMap<>();

    HighGround(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.HIGH_GROUND; }

    @Override
    protected void build() {}

    @Override
    protected Location spawn(int i, int n) {
        spawnOf.put(players.get(i), i);
        return start(i);
    }

    private Location start(int i) {
        double[] s = SPOTS[i % SPOTS.length];
        Location l = spot(s[0], ground(s[0], 40, s[1]), s[1], 0f, 0f);
        face(l, 386.5, 732.5);
        return l;
    }

    @Override
    protected Location viewpoint() {
        return spot(386.5, 52, 732.5, 0f, 90f);
    }

    @Override
    protected String barLabel() {
        return "Fish Slap for";
    }

    @Override
    protected void begin(Player p) {
        ItemStack fish = item(Material.COD, "§6The Fish of Knockback");
        fish.addUnsafeEnchantment(Enchantment.KNOCKBACK, 2);
        p.getInventory().setItem(0, fish);
    }

    @Override
    protected void tick() {
        for (Player p : live()) {
            if (p.getLocation().getY() < 25) {
                p.setFallDistance(0f);
                p.setVelocity(new Vector());
                p.teleport(start(spawnOf.getOrDefault(p.getUniqueId(), 0)));
                continue;
            }
            if (ticks % 20 != 0) continue;
            if (p.getLocation().clone().subtract(0, 0.2, 0).getBlock().getType() == Material.RED_WOOL) add(p.getUniqueId(), 1);
            p.sendActionBar("§e§lYour score is §c" + fmt(score.getOrDefault(p.getUniqueId(), 0.0)) + "§e!");
        }
    }

    @Override
    protected void onDamage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player victim) || !(e instanceof EntityDamageByEntityEvent be)
                || !(be.getDamager() instanceof Player from) || !playing(victim) || !playing(from)) return;
        e.setCancelled(false);
        e.setDamage(0);
        addTie(from.getUniqueId(), 1);
    }
}
