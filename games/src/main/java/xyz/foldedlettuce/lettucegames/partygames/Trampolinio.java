package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Bounce round a glass bowl grabbing coin blocks: green 1, yellow 3, red 10. One BOOST block floats about: hit it
 * from below for a huge launch, from above for a smaller one, then it moves. First to 40.
 */
class Trampolinio extends MiniGame {
    private static final int R = 13, TARGET = 40;

    private static final class Floating {
        final ItemDisplay block;
        final TextDisplay label;
        /** 0 is the boost block */
        final int points;

        Floating(ItemDisplay block, TextDisplay label, int points) {
            this.block = block;
            this.label = label;
            this.points = points;
        }

        void remove() {
            block.remove();
            label.remove();
        }
    }

    private final List<Floating> coins = new ArrayList<>();
    private Floating booster;
    /** last tick each player was bounced, so one landing is one bounce */
    private final Map<UUID, Integer> bounced = new HashMap<>();
    private final Map<UUID, Double> lastY = new HashMap<>();

    Trampolinio(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.TRAMPOLINIO; }

    @Override
    protected void build() {
        disc(-1, R, 0, Material.BLACK_CONCRETE);
        for (int ring = R - 2; ring > 1; ring -= 4) disc(-1, ring, ring - 2, Material.GRAY_CONCRETE);
        disc(-2, R + 1.5, 0, Material.STONE);
        circleWall(R + 1, -1, 0, Material.BLUE_CONCRETE);
        circleWall(R + 1, 1, 5, Material.LIGHT_BLUE_STAINED_GLASS);
        circleWall(R + 1, 6, 6, Material.BLUE_CONCRETE);
        circleWall(R + 1, 7, 32, Material.BARRIER);
    }

    @Override
    protected Location spawn(int i, int n) {
        return ring(i, n, 4, 0);
    }

    @Override
    protected String yourLine(UUID id) {
        return "§fPoints: §a" + fmt(score.getOrDefault(id, 0.0)) + "/" + TARGET;
    }

    @Override
    protected void begin(Player p) {
        if (coins.isEmpty()) {
            for (int i = 0; i < 10; i++) coins.add(make(1));
            for (int i = 0; i < 6; i++) coins.add(make(3));
            for (int i = 0; i < 2; i++) coins.add(make(10));
            booster = make(0);
        }
    }

    private Floating make(int points) {
        double y = switch (points) {
            case 0 -> 4 + rnd.nextInt(4);
            case 1 -> 2 + rnd.nextInt(4);
            case 3 -> 7 + rnd.nextInt(5);
            default -> 16 + rnd.nextInt(6);
        };
        Material m = points == 0 ? Material.SEA_LANTERN : points == 1 ? Material.LIME_CONCRETE
                : points == 3 ? Material.YELLOW_CONCRETE : Material.RED_CONCRETE;
        Location l = at(rnd.nextInt(17) - 8, y, rnd.nextInt(17) - 8);
        float size = points == 0 ? 1.8f : 0.8f;
        ItemDisplay d = spawn(l, ItemDisplay.class, e -> {
            e.setItemStack(new ItemStack(m));
            e.setTransformation(new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(size, size, size), new Quaternionf()));
        });
        TextDisplay t = spawn(l.clone().add(0, size / 2 + 0.2, 0), TextDisplay.class, e -> {
            e.setBillboard(Display.Billboard.CENTER);
            e.setText(points == 0 ? "§b§lBOOST" : (points == 1 ? "§a§l+" : points == 3 ? "§e§l+" : "§c§l+") + points);
        });
        return new Floating(d, t, points);
    }

    @Override
    protected void tick() {
        for (Player p : live()) {
            UUID id = p.getUniqueId();
            Location l = p.getLocation();
            double was = lastY.getOrDefault(id, l.getY());
            lastY.put(id, l.getY());
            Vector side = l.getDirection().setY(0).multiply(0.15);
            if (l.getY() - oy < 0.35 && ticks - bounced.getOrDefault(id, -99) > 6) {
                p.setVelocity(side.clone().setY(1.15));
                bounced.put(id, ticks);
                sound(p, "block.slime_block.fall", 0.6f, 1.2f);
            }
            Location chest = l.clone().add(0, 0.9, 0);
            if (booster != null && booster.block.getLocation().distanceSquared(chest) < 3.2) {
                boolean rising = l.getY() >= was;
                p.setVelocity(side.clone().setY(rising ? 2.2 : 1.45));
                p.setFallDistance(0f);
                bounced.put(id, ticks);
                sound(p, "entity.firework_rocket.launch", 1f, rising ? 0.8f : 1.2f);
                booster.remove();
                booster = make(0);
            }
            Iterator<Floating> it = coins.iterator();
            List<Integer> respawn = new ArrayList<>();
            while (it.hasNext()) {
                Floating c = it.next();
                if (c.block.getLocation().distanceSquared(chest) > 2.0) continue;
                it.remove();
                particle(Particle.TOTEM_OF_UNDYING, c.block.getLocation(), 10, 0.3);
                c.remove();
                add(id, c.points);
                sound(p, "entity.experience_orb.pickup", 1f, c.points == 10 ? 0.6f : c.points == 3 ? 1f : 1.5f);
                respawn.add(c.points);
            }
            for (int pts : respawn) coins.add(make(pts));
            if (score.getOrDefault(id, 0.0) >= TARGET) end();
        }
        // landing on someone on their way up bounces you back off them
        for (Player a : live()) {
            for (Player b : live()) {
                if (a == b || ticks - bounced.getOrDefault(a.getUniqueId(), -99) <= 6) continue;
                Location la = a.getLocation(), lb = b.getLocation();
                double dy = la.getY() - lb.getY();
                if (dy > 0.8 && dy < 2.2 && Math.hypot(la.getX() - lb.getX(), la.getZ() - lb.getZ()) < 0.8) {
                    a.setVelocity(la.getDirection().setY(0).multiply(0.15).setY(1.3));
                    bounced.put(a.getUniqueId(), ticks);
                }
            }
        }
    }
}
