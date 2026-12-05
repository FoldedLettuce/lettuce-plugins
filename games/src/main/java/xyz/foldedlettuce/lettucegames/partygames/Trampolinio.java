package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/** Bounce around grabbing coins: green 1, gold 3, red 10. Redstone pads launch you high. First to 40. */
class Trampolinio extends MiniGame {
    private static final int R = 11, TARGET = 40;

    private static final class Coin {
        final ItemDisplay display;
        final int points;

        Coin(ItemDisplay display, int points) {
            this.display = display;
            this.points = points;
        }
    }

    private final List<Coin> coins = new ArrayList<>();
    /** last tick each player was bounced, so one landing is one bounce */
    private final java.util.Map<java.util.UUID, Integer> bounced = new java.util.HashMap<>();

    Trampolinio(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.TRAMPOLINIO; }

    @Override
    protected void build() {
        fill(-R, -1, -R, R, -1, R, Material.SLIME_BLOCK);
        fill(-R, -2, -R, R, -2, R, Material.STONE);
        walls(-R - 1, -R - 1, R + 1, R + 1, -1, 2, Material.LIME_STAINED_GLASS);
        walls(-R - 1, -R - 1, R + 1, R + 1, 3, 30, Material.BARRIER);
        int[][] pads = {{-6, -6}, {6, 6}, {-6, 6}, {6, -6}};
        for (int[] p : pads) set(p[0], -1, p[1], Material.REDSTONE_BLOCK);
    }

    @Override
    protected Location spawn(int i, int n) {
        return ring(i, n, 3, 0);
    }

    @Override
    protected String yourLine(java.util.UUID id) {
        return "§fPoints: §a" + fmt(score.getOrDefault(id, 0.0)) + "/" + TARGET;
    }

    @Override
    protected void begin(Player p) {
        if (coins.isEmpty()) {
            for (int i = 0; i < 9; i++) coin(1);
            for (int i = 0; i < 5; i++) coin(3);
            for (int i = 0; i < 2; i++) coin(10);
        }
    }

    private void coin(int points) {
        double y = switch (points) {
            case 1 -> 2 + rnd.nextInt(4);
            case 3 -> 7 + rnd.nextInt(5);
            default -> 14 + rnd.nextInt(5);
        };
        Material m = points == 1 ? Material.EMERALD_BLOCK : points == 3 ? Material.GOLD_BLOCK : Material.REDSTONE_BLOCK;
        Location l = at(rnd.nextInt(2 * R - 1) - R + 1, y, rnd.nextInt(2 * R - 1) - R + 1);
        ItemDisplay d = spawn(l, ItemDisplay.class, e -> {
            e.setItemStack(new ItemStack(m));
            e.setBillboard(Display.Billboard.VERTICAL);
        });
        coins.add(new Coin(d, points));
    }

    @Override
    protected void tick() {
        for (Player p : live()) {
            Location l = p.getLocation();
            Material under = l.clone().subtract(0, 0.3, 0).getBlock().getType();
            boolean low = l.getY() - oy < 0.35;
            if (low && ticks - bounced.getOrDefault(p.getUniqueId(), -99) > 6) {
                // keep their sideways movement, the server's idea of it is rough so only from the look direction
                Vector side = l.getDirection().setY(0).multiply(0.15);
                if (under == Material.REDSTONE_BLOCK) {
                    p.setVelocity(side.setY(2.1));
                    bounced.put(p.getUniqueId(), ticks);
                    sound(p, "entity.firework_rocket.launch", 0.8f, 1f);
                } else if (under == Material.SLIME_BLOCK) {
                    p.setVelocity(side.setY(1.15));
                    bounced.put(p.getUniqueId(), ticks);
                }
            }
            Location chest = l.clone().add(0, 0.9, 0);
            Iterator<Coin> it = coins.iterator();
            List<Integer> respawn = new ArrayList<>();
            while (it.hasNext()) {
                Coin c = it.next();
                if (c.display.getLocation().distanceSquared(chest) > 2.2) continue;
                it.remove();
                particle(Particle.TOTEM_OF_UNDYING, c.display.getLocation(), 10, 0.3);
                c.display.remove();
                add(p.getUniqueId(), c.points);
                sound(p, "entity.experience_orb.pickup", 1f, c.points == 10 ? 0.6f : c.points == 3 ? 1f : 1.5f);
                respawn.add(c.points);
            }
            respawn.forEach(this::coin);
            if (score.getOrDefault(p.getUniqueId(), 0.0) >= TARGET) end();
        }
        if (ticks % 2 == 0) {
            for (Coin c : coins) {
                Location l = c.display.getLocation();
                l.setYaw(l.getYaw() + 12f);
                c.display.setRotation(l.getYaw(), 0f);
            }
        }
    }
}
