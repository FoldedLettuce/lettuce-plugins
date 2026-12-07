package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Input;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Chicken;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Fly a chicken north through 32 rings: A/D to steer, jump to climb, sneak to dive. Each ring raises your speed
 * (shown on the XP bar), a miss resets it. First past the finish line wins.
 */
class ChickenRings extends MiniGame {
    private static final int[][] RINGS = {{2511, 79}, {2495, 81}, {2512, 77}, {2505, 74}, {2497, 78}, {2512, 79},
            {2499, 76}, {2506, 81}, {2495, 75}, {2509, 81}, {2494, 81}, {2501, 80}, {2506, 76}, {2506, 80},
            {2506, 74}, {2504, 79}, {2497, 76}, {2499, 77}, {2511, 79}, {2503, 79}, {2508, 75}, {2504, 77},
            {2497, 73}, {2503, 80}, {2494, 76}, {2509, 74}, {2510, 78}, {2498, 73}, {2498, 78}, {2498, 79},
            {2501, 78}, {2500, 81}};
    private static final double START_Z = 220, FINISH_Z = -590, RADIUS = 3.2;
    /** blocks per tick with no speed, and what a full XP bar adds */
    private static final double BASE = 0.4, EXTRA = 0.6, CLIMB = 0.45;

    private final List<List<Location>> blocks = new ArrayList<>();
    private final Map<UUID, Chicken> chickens = new HashMap<>();
    private final Map<UUID, Integer> next = new HashMap<>();
    /** speed level, 0 to 5 */
    private final Map<UUID, Integer> level = new HashMap<>();
    private final Map<UUID, Set<Integer>> missed = new HashMap<>();

    ChickenRings(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.CHICKEN_RINGS; }

    @Override protected boolean freezeIntro() { return false; }

    @Override protected String barLabel() { return "Fly Chicken, Fly"; }

    private static int ringZ(int i) { return 194 - 25 * i; }

    @Override
    protected void build() {
        for (int i = 0; i < RINGS.length; i++) {
            List<Location> ring = new ArrayList<>();
            for (int x = RINGS[i][0] - 4; x <= RINGS[i][0] + 4; x++)
                for (int y = RINGS[i][1] - 4; y <= RINGS[i][1] + 4; y++)
                    if (block(x, y, ringZ(i)).getType() == Material.GRAY_WOOL) ring.add(block(x, y, ringZ(i)).getLocation());
            blocks.add(ring);
        }
    }

    @Override
    protected Location spawn(int i, int n) {
        int row = i / 8, across = Math.min(8, n - row * 8);
        return spot(2503.5 + (i % 8 - (across - 1) / 2.0) * 3, 72, START_Z - row * 2.5, 180f, 0f);
    }

    @Override
    protected Location viewpoint() {
        return spot(2503.5, 90, START_Z + 6, 180f, 15f);
    }

    @Override
    protected void ready(Player p, int i) {
        // no floor at the start, so put them back on their spot before the chicken takes over
        p.teleport(spawn(i, players.size()));
        chickens.put(p.getUniqueId(), mount(p, Chicken.class));
        next.put(p.getUniqueId(), 0);
        level.put(p.getUniqueId(), 0);
    }

    @Override
    protected void begin(Player p) {
        p.sendMessage("§aGo!");
    }

    private void paint(Player p, int i, Material m) {
        if (i < 0 || i >= RINGS.length) return;
        for (Location b : blocks.get(i)) p.sendBlockChange(b, m.createBlockData());
    }

    @Override
    protected void tick() {
        for (Player p : live()) {
            UUID id = p.getUniqueId();
            Chicken c = chickens.get(id);
            if (c == null || !c.isValid()) continue;
            int lvl = level.getOrDefault(id, 0);
            double s = BASE + EXTRA * lvl / 5.0;
            double side = 0.45 + 0.45 * lvl / 5.0;
            Input in = p.getCurrentInput();
            Location from = c.getLocation();
            // flying north, so left is west (-x)
            Location to = from.clone().add(0, 0, -s);
            if (in.isLeft()) to.add(-side, 0, 0);
            if (in.isRight()) to.add(side, 0, 0);
            if (in.isJump()) to.add(0, CLIMB, 0);
            if (in.isSneak()) to.add(0, -CLIMB, 0);
            to.setX(Math.max(2473, Math.min(2514, to.getX())));
            to.setY(Math.max(61, Math.min(87, to.getY())));
            to.setYaw(180f);
            to.setPitch(0f);
            drive(c, to);
            score.put(id, Math.floor(START_Z - to.getZ()));
            p.setExp(Math.min(0.999f, lvl / 5f));
            int i = next.getOrDefault(id, 0);
            if (ticks % 10 == 0) {
                // chunks further along load as you fly, so keep sending the colors
                for (int k = Math.max(0, i - 2); k < Math.min(RINGS.length, i + 4); k++) {
                    paint(p, k, k >= i ? Material.LIME_WOOL
                            : missed.getOrDefault(id, Set.of()).contains(k) ? Material.RED_WOOL : Material.GREEN_WOOL);
                }
            }
            if (to.getZ() <= FINISH_Z) {
                finishWith(p, game.name(id) + "§e has reached the finish line!");
                continue;
            }
            if (i >= RINGS.length) continue;
            double rz = ringZ(i) + 0.5;
            if (from.getZ() > rz && to.getZ() <= rz) {
                double dx = to.getX() - (RINGS[i][0] + 0.5), dy = to.getY() + 0.4 - (RINGS[i][1] + 0.5);
                boolean hit = Math.sqrt(dx * dx + dy * dy) <= RADIUS;
                next.put(id, i + 1);
                if (hit) {
                    level.put(id, Math.min(5, lvl + 1));
                    sound(p, "entity.chicken.ambient", 3f, 1f);
                } else {
                    missed.computeIfAbsent(id, k -> new HashSet<>()).add(i);
                    level.put(id, 0);
                }
                paint(p, i, hit ? Material.GREEN_WOOL : Material.RED_WOOL);
                if (i + 1 == RINGS.length) p.sendMessage("§eYou've completed all rings! Go for the finish line!");
            }
        }
    }
}
