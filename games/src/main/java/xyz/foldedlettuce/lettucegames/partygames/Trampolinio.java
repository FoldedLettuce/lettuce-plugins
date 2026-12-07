package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Bounce on the glass and grab floating wool coins: green 1, yellow 3, red 10. First to 40 wins. */
class Trampolinio extends MiniGame {
    private static final int TARGET = 40;
    private static final double FLOOR = 38;

    private record Floating(BlockDisplay block, TextDisplay label, int points) {
        void remove() {
            block.remove();
            label.remove();
        }
    }

    private final List<Floating> coins = new ArrayList<>();
    private Floating booster;
    /** the +10 coin the cobweb is sitting under */
    private Floating beside;
    /** players whose next bounce goes higher */
    private final java.util.Set<UUID> charged = new java.util.HashSet<>();
    private final Map<UUID, Integer> bounced = new HashMap<>();

    Trampolinio(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.TRAMPOLINIO; }

    @Override protected void build() {}

    @Override protected boolean freezeIntro() { return true; }

    @Override
    protected Location spawn(int i, int n) {
        double a = 2 * Math.PI * i / Math.max(1, n);
        Location l = spot(2581.5 + Math.cos(a) * 7, 39.25, -1871.5 + Math.sin(a) * 7, 0f, 0f);
        face(l, 2581.5, -1871.5);
        return l;
    }

    @Override
    protected Location viewpoint() {
        return spot(2581.5, 55, -1871.5, 0f, 70f);
    }

    @Override
    protected void begin(Player p) {
        if (!coins.isEmpty()) return;
        for (int i = 0; i < 10; i++) coins.add(make(1));
        for (int i = 0; i < 6; i++) coins.add(make(3));
        for (int i = 0; i < 3; i++) coins.add(make(10));
        moveBooster();
    }

    /** Puts the cobweb right by one of the +10 coins, low enough to reach with a normal bounce. */
    private void moveBooster() {
        if (booster != null) booster.remove();
        List<Floating> reds = coins.stream().filter(c -> c.points() == 10).toList();
        beside = reds.get(rnd.nextInt(reds.size()));
        Location red = beside.block().getLocation();
        booster = make(0, spot(red.getX() + (rnd.nextBoolean() ? 2 : -2), 45, red.getZ(), 0f, 0f));
    }

    private Floating make(int points) {
        double y = points == 1 ? 42 : points == 10 ? 52 : 45;
        return make(points, spot(2581.5 + rnd.nextInt(29) - 14, y, -1871.5 + rnd.nextInt(29) - 14, 0f, 0f));
    }

    private Floating make(int points, Location l) {
        Material m = points == 0 ? Material.COBWEB : points == 1 ? Material.LIME_WOOL
                : points == 3 ? Material.YELLOW_WOOL : Material.RED_WOOL;
        BlockDisplay d = spawn(l, BlockDisplay.class, e -> {
            e.setBlock(m.createBlockData());
            e.setTransformation(new Transformation(new Vector3f(-0.5f, 0f, -0.5f), new Quaternionf(),
                    new Vector3f(1, 1, 1), new Quaternionf()));
        });
        TextDisplay t = hologram(l.clone().add(0, 1.2, 0), points == 0 ? "§f§lBOOSTER"
                : (points == 1 ? "§a+" : points == 3 ? "§e+" : "§c+") + points);
        sound(l, "block.wool.step", 1f, 2f);
        return new Floating(d, t, points);
    }

    private boolean touches(Floating f, Location feet) {
        Location c = f.block().getLocation();
        return Math.abs(c.getX() - feet.getX()) < 0.9 && Math.abs(c.getZ() - feet.getZ()) < 0.9
                && c.getY() < feet.getY() + 1.9 && c.getY() + 1 > feet.getY();
    }

    @Override
    protected void tick() {
        for (Player p : live()) {
            UUID id = p.getUniqueId();
            Location l = p.getLocation();
            Vector side = p.getVelocity().setY(0).add(l.getDirection().setY(0).multiply(0.15));
            if (l.getY() < FLOOR + 0.4 && ticks - bounced.getOrDefault(id, -99) > 6) {
                p.setVelocity(side.setY(charged.remove(id) ? 1.9 : 1.25));
                p.setFallDistance(0f);
                bounced.put(id, ticks);
            }
            if (booster != null && touches(booster, l)) {
                charged.add(id);
                sound(p, "entity.firework_rocket.launch", 1f, 1f);
                moveBooster();
            }
            for (Floating c : new ArrayList<>(coins)) {
                if (!touches(c, l)) continue;
                coins.remove(c);
                c.remove();
                add(id, c.points());
                p.sendMessage(c.points() == 1 ? "§eYou've collected §a1 coin§e!"
                        : "§eYou've collected " + (c.points() == 3 ? "§e" : "§c") + c.points() + " coins§e!");
                sound(p, "entity.player.levelup", 1f, 2f);
                coins.add(make(c.points()));
                if (c == beside) moveBooster();
            }
            if (score.getOrDefault(id, 0.0) >= TARGET) end();
        }
    }
}
