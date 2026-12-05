package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.block.Block;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.Minecart;
import org.bukkit.entity.minecart.RideableMinecart;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.inventory.ItemStack;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Everyone rides a cart down their own track. Shooting a wool target in your color speeds you up,
 * shooting someone else's color speeds them up.
 */
class MinecartRacing extends MiniGame {
    private static final int LENGTH = 150, LANE = 3;
    private static final double BASE = 0.12, BOOST = 0.14, MAX = 0.75;
    private final Map<UUID, Minecart> carts = new HashMap<>();
    private final Map<UUID, Double> speed = new HashMap<>();
    private int sideA, sideB;

    MinecartRacing(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.MINECART_RACING; }

    @Override protected boolean freezeIntro() { return false; }

    private int laneZ(int i) {
        return (int) Math.round(rowX(i, players.size(), LANE));
    }

    @Override
    protected void build() {
        int n = players.size();
        sideA = laneZ(0) - 4;
        sideB = laneZ(n - 1) + 4;
        fill(-3, -1, sideA, LENGTH + 4, -1, sideB, Material.GRAVEL);
        for (int i = 0; i < n; i++) {
            int z = laneZ(i);
            fill(-2, -1, z, LENGTH + 3, -1, z, Material.STONE_BRICKS);
            fill(-2, 0, z, LENGTH + 3, 0, z, Material.RAIL);
        }
        fill(LENGTH, -1, sideA, LENGTH, -1, sideB, Material.GOLD_BLOCK);
        // posts for the targets on both sides
        for (int x = 4; x < LENGTH; x += 5) {
            for (int side : new int[]{sideA, sideB}) {
                fill(x, 0, side, x, 2, side, Material.OAK_FENCE);
                target(x, side);
            }
        }
    }

    private void target(int x, int side) {
        UUID id = players.get(rnd.nextInt(players.size()));
        set(x, 3 + rnd.nextInt(2), side, wool(id));
    }

    @Override
    protected Location spawn(int i, int n) {
        Location l = at(0, 0, rowX(i, n, LANE));
        l.setYaw(-90f);
        return l;
    }

    @Override
    protected Location viewpoint() {
        return new Location(w, ox - 8.5, oy + 10, oz + 0.5, -90f, 20f);
    }

    @Override
    protected void ready(Player p, int i) {
        Location l = at(0, 0, laneZ(i));
        Minecart m = spawn(l, RideableMinecart.class, c -> {
            c.setInvulnerable(true);
            c.setSlowWhenEmpty(false);
            c.setMaxSpeed(0.0);
        });
        m.addPassenger(p);
        carts.put(p.getUniqueId(), m);
        speed.put(p.getUniqueId(), BASE);
    }

    @Override
    protected void begin(Player p) {
        ItemStack bow = item(Material.BOW, "§fTarget Bow");
        bow.addUnsafeEnchantment(Enchantment.INFINITY, 1);
        p.getInventory().setItem(0, bow);
        p.getInventory().setItem(9, new ItemStack(Material.ARROW));
    }

    @Override
    protected String yourLine(UUID id) {
        Minecart m = carts.get(id);
        int pct = m == null ? 0 : (int) Math.max(0, Math.min(100, 100 * (m.getLocation().getX() - ox) / LENGTH));
        return "§fTrack: §a" + pct + "% §8• §fSpeed §e" + fmt(Math.round(speed.getOrDefault(id, BASE) * 20));
    }

    @Override
    protected void tick() {
        for (Player p : live()) {
            Minecart m = carts.get(p.getUniqueId());
            if (m == null || !m.isValid()) continue;
            double s = speed.getOrDefault(p.getUniqueId(), BASE);
            // boosts wear off
            speed.put(p.getUniqueId(), Math.max(BASE, s * 0.992));
            Location to = m.getLocation().add(s, 0, 0);
            to.setYaw(m.getLocation().getYaw());
            drive(m, to);
            if (s > BASE * 2 && ticks % 3 == 0) particle(Particle.CRIT, to, 2, 0.2);
            score.put(p.getUniqueId(), to.getX() - ox);
            if (to.getX() >= ox + LENGTH) finish(p);
        }
    }

    @Override
    protected void onLaunch(ProjectileLaunchEvent e, Player shooter) {
        if (e.getEntity() instanceof AbstractArrow a) a.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
    }

    @Override
    protected void onProjectileHit(ProjectileHitEvent e) {
        if (!(e.getEntity() instanceof Arrow arrow)) return;
        e.setCancelled(true);
        arrow.remove();
        Player shooter = owner(arrow.getShooter());
        Block b = e.getHitBlock();
        if (shooter == null || b == null || !b.getType().name().endsWith("_WOOL")) return;
        int x = b.getX() - ox, side = b.getZ() - oz;
        UUID boosted = null;
        for (UUID id : players) if (wool(id) == b.getType()) boosted = id;
        b.setType(Material.AIR, false);
        target(x, side);
        particle(Particle.HAPPY_VILLAGER, b.getLocation().add(0.5, 0.5, 0.5), 8, 0.3);
        if (boosted == null || !playing(boosted)) return;
        speed.merge(boosted, BOOST, (a, c) -> Math.min(MAX, a + c));
        Player bp = org.bukkit.Bukkit.getPlayer(boosted);
        if (bp != null) sound(bp, "entity.firework_rocket.launch", 0.8f, 1.3f);
        if (boosted.equals(shooter.getUniqueId())) shooter.sendActionBar("§a§lBoost!");
        else shooter.sendActionBar("§cThat boosted " + game.name(boosted) + "§c!");
    }
}
