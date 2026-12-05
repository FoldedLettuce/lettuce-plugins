package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.block.Block;
import org.bukkit.entity.Egg;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.inventory.ItemStack;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Eggs paint 3x3 patches of a big canvas. Most canvas wins, ties go to fewer eggs thrown. */
class CannonPainting extends MiniGame {
    private static final int HALF = 15, TOP = 14, CANVAS_Z = 20;
    /** canvas cell (x, y) to owner */
    private final Map<Long, UUID> owner = new HashMap<>();

    CannonPainting(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.CANNON_PAINTING; }

    @Override
    protected void build() {
        int half = Math.max(6, players.size() * 2);
        fill(-half, -1, -2, half, -1, 2, Material.SMOOTH_STONE);
        walls(-half - 1, -3, half + 1, 3, 0, 2, Material.BARRIER);
        fill(-HALF, 0, CANVAS_Z, HALF, TOP, CANVAS_Z, Material.WHITE_WOOL);
        walls(-HALF - 1, CANVAS_Z, HALF + 1, CANVAS_Z, -1, TOP + 1, Material.DARK_OAK_LOG);
        fill(-HALF - 1, -1, CANVAS_Z, HALF + 1, -1, CANVAS_Z, Material.DARK_OAK_LOG);
        fill(-HALF - 1, TOP + 1, CANVAS_Z, HALF + 1, TOP + 1, CANVAS_Z, Material.DARK_OAK_LOG);
    }

    @Override
    protected Location spawn(int i, int n) {
        Location l = at(rowX(i, n, 2), 0, 0);
        l.setYaw(0f);
        l.setPitch(-10f);
        return l;
    }

    @Override
    protected Location viewpoint() {
        return new Location(w, ox + 0.5, oy + 7, oz - 4.5, 0f, 10f);
    }

    @Override
    protected void begin(Player p) {
        p.getInventory().setItem(0, new ItemStack(Material.EGG, 16));
    }

    @Override
    protected String yourLine(UUID id) {
        return "§fPainted: §a" + fmt(score.getOrDefault(id, 0.0));
    }

    @Override
    protected void onLaunch(ProjectileLaunchEvent e, Player shooter) {
        if (shooter == null || !(e.getEntity() instanceof Egg)) return;
        addTie(shooter.getUniqueId(), -1);
        shooter.setCooldown(Material.EGG, 6);
        // never run out
        ItemStack it = shooter.getInventory().getItem(0);
        if (it == null || it.getType() != Material.EGG) shooter.getInventory().setItem(0, new ItemStack(Material.EGG, 16));
        else it.setAmount(16);
    }

    @Override
    protected void onProjectileHit(ProjectileHitEvent e) {
        if (!(e.getEntity() instanceof Egg egg)) return;
        e.setCancelled(true);
        egg.remove();
        Player p = owner(egg.getShooter());
        Block b = e.getHitBlock();
        if (p == null || !playing(p) || b == null || b.getZ() != oz + CANVAS_Z) return;
        int cx = b.getX() - ox, cy = b.getY() - oy;
        Material paint = wool(p.getUniqueId());
        for (int x = cx - 1; x <= cx + 1; x++) {
            for (int y = cy - 1; y <= cy + 1; y++) {
                if (x < -HALF || x > HALF || y < 0 || y > TOP) continue;
                UUID before = owner.put(key(x, y, 0), p.getUniqueId());
                if (p.getUniqueId().equals(before)) continue;
                if (before != null) add(before, -1);
                add(p.getUniqueId(), 1);
                set(x, y, CANVAS_Z, paint);
            }
        }
        Location hit = b.getLocation().add(0.5, 0.5, 0);
        particle(Particle.ITEM_SNOWBALL, hit, 6, 0.4);
        sound(hit, "block.wool.place", 0.6f, 1.3f);
    }
}
