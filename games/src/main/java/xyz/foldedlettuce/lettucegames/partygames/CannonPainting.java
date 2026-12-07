package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Egg;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.inventory.ItemStack;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** A stack of eggs that never runs out, every hit paints 3x3 over whatever's there. Most canvas wins, ties go to fewer eggs thrown. */
class CannonPainting extends MiniGame {
    private static final int WALL = 195;
    private final Map<Block, UUID> owner = new HashMap<>();

    CannonPainting(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.CANNON_PAINTING; }

    @Override protected void build() {}

    @Override
    protected Location spawn(int i, int n) {
        // evenly along the whole stand
        double z = n < 2 ? 1442 : 1428.5 + 27.0 * i / (n - 1);
        return spot(220.5, 20, z, 90f, -5f);
    }

    @Override
    protected Location viewpoint() {
        return spot(224.5, 30, 1444.5, 90f, 15f);
    }

    @Override
    protected void begin(Player p) {
        p.getInventory().setItem(0, new ItemStack(Material.EGG, 64));
        p.getInventory().setItem(8, new ItemStack(wool(p.getUniqueId())));
    }

    @Override
    protected void tick() {
        for (Player p : live()) {
            ItemStack eggs = p.getInventory().getItem(0);
            if (eggs == null || eggs.getType() != Material.EGG || eggs.getAmount() < 64) {
                p.getInventory().setItem(0, new ItemStack(Material.EGG, 64));
            }
            Location l = p.getLocation();
            if (l.getX() < 214 || l.getY() < 17) p.teleport(spot(221, 20, 1444, 90f, 0f));
        }
    }

    @Override
    protected void onLaunch(ProjectileLaunchEvent e, Player shooter) {
        if (shooter != null && e.getEntity() instanceof Egg) addTie(shooter.getUniqueId(), -1);
    }

    @Override
    protected void onProjectileHit(ProjectileHitEvent e) {
        if (!(e.getEntity() instanceof Egg egg)) return;
        e.setCancelled(true);
        egg.remove();
        Player p = owner(egg.getShooter());
        Block b = e.getHitBlock();
        if (p == null || !playing(p) || b == null || b.getX() != WALL) return;
        Material paint = wool(p.getUniqueId());
        for (int y = b.getY() - 1; y <= b.getY() + 1; y++) {
            for (int z = b.getZ() - 1; z <= b.getZ() + 1; z++) {
                if (y < 17 || y > 36 || z < 1429 || z > 1459) continue;
                Block cell = block(WALL, y, z);
                UUID before = owner.put(cell, p.getUniqueId());
                if (p.getUniqueId().equals(before)) continue;
                if (before != null) add(before, -1);
                add(p.getUniqueId(), 1);
                cell.setType(paint, false);
            }
        }
    }
}
