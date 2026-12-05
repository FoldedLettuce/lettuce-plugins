package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.block.Block;
import org.bukkit.block.data.Bisected;
import org.bukkit.entity.Cow;
import org.bukkit.entity.Player;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.player.PlayerInteractEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Ride a cow round a big field of double tall grass and punch it down. Each plant is a point. */
class LawnMoower extends MiniGame {
    private static final int R = 20;
    private static final double SPEED = 0.2, FAST = 0.36;
    private final Map<UUID, Cow> cows = new HashMap<>();
    private int grass;

    LawnMoower(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.LAWN_MOOWER; }

    @Override protected boolean freezeIntro() { return false; }

    @Override protected GameMode mode() { return GameMode.SURVIVAL; }

    @Override protected boolean usesBlocks() { return true; }

    @Override
    protected void build() {
        disc(-1, R, 0, Material.GRASS_BLOCK);
        disc(-2, R, 0, Material.DIRT);
        circleWall(R + 1, -1, 0, Material.GRASS_BLOCK);
        circleWall(R + 1, 1, 1, Material.OAK_FENCE);
        circleWall(R + 1, 2, 4, Material.BARRIER);
        Bisected low = (Bisected) Material.TALL_GRASS.createBlockData();
        low.setHalf(Bisected.Half.BOTTOM);
        Bisected high = (Bisected) Material.TALL_GRASS.createBlockData();
        high.setHalf(Bisected.Half.TOP);
        for (int x = -R; x <= R; x++) {
            for (int z = -R; z <= R; z++) {
                if (Math.hypot(x, z) > R - 0.5 || rnd.nextInt(100) >= 85) continue;
                set(x, 0, z, low);
                set(x, 1, z, high);
                grass++;
            }
        }
    }

    @Override
    protected Location spawn(int i, int n) {
        return ring(i, n, 12, 0);
    }

    @Override
    protected void ready(Player p, int i) {
        cows.put(p.getUniqueId(), mount(p, Cow.class));
    }

    @Override
    protected String yourLine(UUID id) {
        return "§fMowed: §a" + fmt(score.getOrDefault(id, 0.0)) + " §8• §7" + grass + " left";
    }

    @Override
    protected void tick() {
        for (Player p : live()) {
            Cow c = cows.get(p.getUniqueId());
            if (c == null || !c.isValid()) continue;
            Location to = steer(c, p, p.getCurrentInput().isForward() ? FAST : SPEED, true);
            to.setY(oy);
            double dx = to.getX() - ox - 0.5, dz = to.getZ() - oz - 0.5, d = Math.hypot(dx, dz);
            if (d > R - 0.5) {
                to.setX(ox + 0.5 + dx / d * (R - 0.5));
                to.setZ(oz + 0.5 + dz / d * (R - 0.5));
            }
            drive(c, to);
        }
        if (grass <= 0) end();
    }

    private void mow(Player p, Block b) {
        if (b == null || b.getType() != Material.TALL_GRASS || !playing(p)) return;
        int y = ((Bisected) b.getBlockData()).getHalf() == Bisected.Half.TOP ? b.getY() - 1 : b.getY();
        w.getBlockAt(b.getX(), y, b.getZ()).setType(Material.AIR, false);
        w.getBlockAt(b.getX(), y + 1, b.getZ()).setType(Material.AIR, false);
        grass--;
        add(p.getUniqueId(), 1);
        particle(Particle.HAPPY_VILLAGER, new Location(w, b.getX() + 0.5, y + 0.8, b.getZ() + 0.5), 3, 0.3);
        sound(p, "block.grass.break", 0.7f, 1.1f);
    }

    @Override
    protected void onBreak(BlockBreakEvent e) {
        mow(e.getPlayer(), e.getBlock());
    }

    @Override
    protected void onInteract(PlayerInteractEvent e) {
        if (e.getAction() == Action.LEFT_CLICK_BLOCK) mow(e.getPlayer(), e.getClickedBlock());
    }
}
