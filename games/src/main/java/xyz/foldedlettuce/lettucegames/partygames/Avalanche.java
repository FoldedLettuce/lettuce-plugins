package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.data.type.Slab;
import org.bukkit.entity.Player;
import org.bukkit.entity.Snowball;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Snowballs pour down in waves, hide under a slab. From wave 10 players can shove each other out. */
class Avalanche extends MiniGame {
    private static final int R = 9, WAVES = 14, POUR = 40;
    /** seconds of warning and safe slabs per wave */
    private static final int[] WARN = {8, 7, 6, 5, 4, 3, 3, 3, 3, 3, 3, 3, 3, 3};
    private static final int[] SAFE = {4, 4, 4, 4, 4, 4, 3, 2, 1, 1, 1, 1, 1, 1};
    private final List<int[]> roofs = new ArrayList<>();
    private int wave;
    /** ticks until the snow starts, or until the next wave when negative */
    private int countdown = -40;
    private int pouring;

    Avalanche(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.AVALANCHE; }

    @Override
    protected void build() {
        fill(-R, -1, -R, R, -1, R, Material.PACKED_ICE);
        fill(-R - 3, -2, -R - 3, R + 3, -2, R + 3, Material.SNOW_BLOCK);
        walls(-R - 1, -R - 1, R + 1, R + 1, -1, -1, Material.SNOW_BLOCK);
        walls(-R - 1, -R - 1, R + 1, R + 1, 0, 0, Material.SPRUCE_FENCE);
        walls(-R - 1, -R - 1, R + 1, R + 1, 1, 3, Material.BARRIER);
        Material[] rock = {Material.STONE, Material.ANDESITE, Material.SNOW_BLOCK, Material.SNOW_BLOCK};
        for (int d = 2; d <= 3; d++) {
            for (int i = -R - d; i <= R + d; i++) {
                for (int[] at : new int[][]{{i, -R - d}, {i, R + d}, {-R - d, i}, {R + d, i}}) {
                    int h = d * 2 + rnd.nextInt(4);
                    for (int y = -1; y < h; y++) set(at[0], y, at[1], rock[rnd.nextInt(rock.length)]);
                }
            }
        }
    }

    @Override
    protected Location spawn(int i, int n) {
        return ring(i, n, 5, 0);
    }

    @Override
    protected String yourLine(UUID id) {
        return "§fWave: §b" + Math.max(1, wave) + "/" + WAVES;
    }

    private boolean sheltered(Player p) {
        Location l = p.getLocation();
        for (int[] r : roofs) if (l.getBlockX() == ox + r[0] && l.getBlockZ() == oz + r[1] && l.getY() < oy + 1.2) return true;
        return false;
    }

    @Override
    protected void tick() {
        if (pouring > 0) {
            pouring--;
            for (int i = 0; i < 16; i++) {
                Location l = new Location(w, ox + 0.5 + rnd.nextDouble() * 2 * R - R, oy + 11 + rnd.nextDouble() * 3, oz + 0.5 + rnd.nextDouble() * 2 * R - R);
                spawn(l, Snowball.class, s -> s.setVelocity(new Vector(0, -0.8, 0)));
            }
            if (pouring == 0) bury();
            return;
        }
        if (countdown < 0) {
            if (++countdown == 0) startWave();
            return;
        }
        countdown--;
        if (countdown % 20 == 0 && countdown > 0) {
            for (Player p : all()) p.sendActionBar("§bSnow in §f" + (countdown / 20) + "s §7- get under a slab!");
        }
        if (countdown <= 0) {
            countdown = 0;
            pouring = POUR;
            for (Player p : all()) sound(p, "block.powder_snow.fall", 1f, 0.6f);
        }
    }

    private void startWave() {
        wave++;
        clearRoofs();
        Slab slab = (Slab) Material.SPRUCE_SLAB.createBlockData();
        slab.setType(Slab.Type.TOP);
        int spots = SAFE[wave - 1];
        for (int tries = 0; roofs.size() < spots && tries < 200; tries++) {
            int x = rnd.nextInt(2 * R - 1) - R + 1, z = rnd.nextInt(2 * R - 1) - R + 1;
            if (roofs.stream().anyMatch(r -> Math.abs(r[0] - x) < 3 && Math.abs(r[1] - z) < 3)) continue;
            roofs.add(new int[]{x, z});
            set(x, 2, z, slab);
        }
        countdown = 20 * WARN[wave - 1];
        for (Player p : all()) {
            p.sendTitle("", "§bWave " + wave + " §8• §f" + roofs.size() + " safe spot" + (roofs.size() == 1 ? "" : "s"), 0, 30, 5);
            sound(p, "block.note_block.bell", 1f, 1.4f);
        }
        if (wave == 10) game.broadcast("§cYou can hit each other now!");
    }

    /** The end of a wave: anyone still out in the open is gone. */
    private void bury() {
        for (Player p : live()) if (!sheltered(p)) eliminate(p, "got buried in snow");
        if (wave >= WAVES) {
            end();
            return;
        }
        countdown = -40;
        clearRoofs();
    }

    @Override
    protected void onProjectileHit(ProjectileHitEvent e) {
        if (e.getHitEntity() instanceof Player p && playing(p) && !sheltered(p)) {
            e.setCancelled(true);
            e.getEntity().remove();
            eliminate(p, "got hit by a snowball");
        }
    }

    @Override
    protected void onDamage(EntityDamageEvent e) {
        if (wave < 10 || !(e.getEntity() instanceof Player victim) || !(e instanceof EntityDamageByEntityEvent be)
                || !(be.getDamager() instanceof Player from) || !playing(victim) || !playing(from)) return;
        Vector d = victim.getLocation().toVector().subtract(from.getLocation().toVector()).setY(0);
        if (d.lengthSquared() < 1.0E-4) return;
        victim.setVelocity(d.normalize().multiply(0.6).setY(0.3));
        addTie(from.getUniqueId(), 1);
    }

    private void clearRoofs() {
        for (int[] r : roofs) set(r[0], 2, r[1], Material.AIR);
        roofs.clear();
    }
}
