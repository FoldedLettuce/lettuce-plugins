package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.block.Block;
import org.bukkit.block.data.Rail;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.Minecart;
import org.bukkit.entity.Player;
import org.bukkit.entity.minecart.RideableMinecart;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Carts side by side down a wooden tunnel, always rolling. The roof and upper walls are covered in clumps of random
 * wool: shoot your own color to speed your cart up.
 */
class MinecartRacing extends MiniGame {
    private static final int LENGTH = 150, LANE = 3, ROOF = 7;
    private static final double BASE = 0.2, BOOST = 0.09, MAX = 0.75;
    private final Map<UUID, Minecart> carts = new HashMap<>();
    private final Map<UUID, Double> speed = new HashMap<>();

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
        int a = Math.min(-5, laneZ(0) - 4), b = Math.max(5, laneZ(n - 1) + 4);
        int x1 = -12, x2 = LENGTH + 6;
        fill(x1, -1, a, x2, -1, b, Material.SPRUCE_PLANKS);
        fill(x1, ROOF, a, x2, ROOF, b, Material.SPRUCE_PLANKS);
        fill(x1, 0, a, x2, ROOF - 1, a, Material.OAK_PLANKS);
        fill(x1, 0, b, x2, ROOF - 1, b, Material.OAK_PLANKS);
        fill(x1, 0, a, x1, ROOF - 1, b, Material.OAK_PLANKS);
        fill(x2, 0, a, x2, ROOF - 1, b, Material.OAK_PLANKS);
        for (int x = x1 + 3; x < x2; x += 6) {
            fill(x, 0, a, x, ROOF - 1, a, Material.STRIPPED_SPRUCE_LOG);
            fill(x, 0, b, x, ROOF - 1, b, Material.STRIPPED_SPRUCE_LOG);
            set(x, 2, a, Material.SEA_LANTERN);
            set(x, 2, b, Material.SEA_LANTERN);
            for (int z = a + 2; z < b; z += 4) set(x, ROOF, z, Material.SEA_LANTERN);
        }
        for (int i = 0; i < n; i++) {
            int z = laneZ(i);
            fill(-2, -1, z, LENGTH + 3, -1, z, wool(players.get(i)));
            // physics are off while building, so rails need their direction set or they point across the tunnel
            // and pull the cart back to the middle of its block every tick
            Rail rail = (Rail) Material.RAIL.createBlockData();
            rail.setShape(Rail.Shape.EAST_WEST);
            for (int x = -2; x <= LENGTH + 3; x++) set(x, 0, z, rail);
        }
        fill(LENGTH, -1, a + 1, LENGTH, -1, b - 1, Material.GOLD_BLOCK);
        // every racer's color, topped up with decoys so there's always a mix
        List<Material> colors = new ArrayList<>();
        for (UUID id : players) colors.add(wool(id));
        for (Material m : new Material[]{Material.WHITE_WOOL, Material.BROWN_WOOL, Material.LIGHT_GRAY_WOOL, Material.BLACK_WOOL}) {
            if (colors.size() < 4 && !colors.contains(m)) colors.add(m);
        }
        int perStep = Math.max(2, (b - a) / 4);
        for (int x = 5; x < LENGTH; x += 4) {
            for (int k = 0; k < perStep; k++) {
                int z = a + 1 + rnd.nextInt(b - a - 2);
                for (int dx = 0; dx < 2; dx++)
                    for (int dz = 0; dz < 2; dz++)
                        if (rnd.nextInt(5) > 0) set(x + dx, ROOF - 1, z + dz, colors.get(rnd.nextInt(colors.size())));
            }
            for (int side : new int[]{a + 1, b - 1}) {
                if (rnd.nextBoolean()) continue;
                for (int dx = 0; dx < 2; dx++)
                    for (int y = 3; y < 5; y++) set(x + dx, y, side, colors.get(rnd.nextInt(colors.size())));
            }
        }
    }

    @Override
    protected Location spawn(int i, int n) {
        Location l = at(0, 0, laneZ(i));
        l.setYaw(-90f);
        return l;
    }

    @Override
    protected Location viewpoint() {
        return new Location(w, ox - 9.5, oy + 3, oz + 0.5, -90f, 0f);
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
        ItemStack bow = item(Material.BOW, "§fWool Bow", "§7Shoot your own color to speed up");
        bow.addUnsafeEnchantment(Enchantment.INFINITY, 1);
        p.getInventory().setItem(0, bow);
        p.getInventory().setItem(9, new ItemStack(Material.ARROW));
        p.sendMessage(PartyGame.TAG + "Your color is " + game.chat(p.getUniqueId()) + color(p.getUniqueId()).name().replace('_', ' '));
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
            // boosts wear off, the cart never stops
            speed.put(p.getUniqueId(), Math.max(BASE, s * 0.994));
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
        if (shooter == null || !playing(shooter) || b == null || b.getY() == oy - 1 || b.getType() != wool(shooter.getUniqueId())) return;
        b.setType(Material.AIR, false);
        particle(Particle.HAPPY_VILLAGER, b.getLocation().add(0.5, 0.5, 0.5), 8, 0.3);
        speed.merge(shooter.getUniqueId(), BOOST, (x, y) -> Math.min(MAX, x + y));
        sound(shooter, "entity.firework_rocket.launch", 0.8f, 1.3f);
        shooter.sendActionBar("§a§lBoost!");
    }
}
