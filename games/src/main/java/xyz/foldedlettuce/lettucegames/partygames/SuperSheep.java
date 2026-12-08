package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.MultipleFacing;
import org.bukkit.entity.Player;
import org.bukkit.entity.Sheep;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Slither on sheep. Yours leaves a trail of glass panes that lasts longer and longer. Touch any trail or the wall and
 * you're out. Hold forward to boost while there's gas.
 */
class SuperSheep extends MiniGame {
    private static final double MID_X = -910.5, MID_Z = -3608.5;
    private static final int FLOOR_Y = 2;
    private static final double SPEED = 0.31, BOOST = 0.5, DRAIN = 0.025, REFILL = 0.007;
    private static final double[][] SPOTS = {{0, 30}, {0, -30}, {30, 0}, {-30, 0}, {30, 30}, {-30, -30}, {30, -30}, {-30, 30}};
    private final Map<UUID, Sheep> sheep = new HashMap<>();
    /** the block each sheep is in, so the trail is only laid once it moves on */
    private final Map<UUID, Block> cellOf = new HashMap<>();
    /** the last piece of each trail, to join the next one to */
    private final Map<UUID, Block> last = new HashMap<>();
    private record Piece(Block block, int laid) {}
    private final ArrayDeque<Piece> trail = new ArrayDeque<>();
    /** gas left, 0 to 1, shown on the XP bar */
    private final Map<UUID, Double> gas = new HashMap<>();
    private final Set<UUID> empty = new HashSet<>();

    SuperSheep(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.SUPER_SHEEP; }

    @Override protected boolean freezeIntro() { return false; }

    @Override
    protected void build() {}

    @Override
    protected Location spawn(int i, int n) {
        double[] s = SPOTS[i % SPOTS.length];
        Location l = spot(MID_X + s[0], FLOOR_Y, MID_Z + s[1], 0f, 0f);
        face(l, MID_X, MID_Z);
        return l;
    }

    @Override
    protected Location viewpoint() {
        return spot(MID_X, 30, MID_Z, 0f, 90f);
    }

    @Override
    protected void ready(Player p, int i) {
        Sheep s = mount(p, Sheep.class);
        s.setColor(color(p.getUniqueId()));
        sheep.put(p.getUniqueId(), s);
    }

    @Override
    protected void begin(Player p) {
        gas.put(p.getUniqueId(), 1.0);
        p.setLevel(0);
        p.setExp(1f);
    }

    @Override
    protected void release(Player p) {
        p.setExp(0f);
    }

    @Override
    protected void tick() {
        // a trail lasts about a second and a half at the start and a quarter second longer every second
        int life = 30 + (int) (ticks * 0.24);
        while (!trail.isEmpty() && ticks - trail.peekFirst().laid() >= life) {
            trail.pollFirst().block().setType(Material.AIR, false);
        }
        for (Player p : live()) {
            UUID id = p.getUniqueId();
            Sheep s = sheep.get(id);
            if (s == null || !s.isValid()) continue;
            double meter = gas.getOrDefault(id, 1.0);
            boolean wants = p.getCurrentInput().isForward();
            boolean boosting = wants && meter > 0;
            meter = Math.max(0, Math.min(1, meter + (boosting ? -DRAIN : wants ? 0 : REFILL)));
            gas.put(id, meter);
            p.setExp((float) Math.min(0.999, meter));
            if (boosting && ticks % 3 == 0) sound(p, "block.note_block.bass", 1f, (float) (2 - meter));
            if (wants && meter <= 0) {
                empty.add(id);
                p.sendActionBar("§cOut of Gas!");
            } else if (empty.remove(id)) {
                p.sendActionBar("");
            }
            Location from = s.getLocation();
            Location to = steer(s, p, boosting ? BOOST : SPEED, true);
            to.setY(FLOOR_Y);
            Block now = from.getBlock();
            Block next = to.getBlock();
            if (!next.equals(now) && !next.getType().isAir()) {
                crash(p, s, next.getType().name().endsWith("_PANE") ? "crashed into a tail" : "crashed into the wall");
                continue;
            }
            drive(s, to);
            if (ticks % 10 == 0) sound(from, "entity.sheep.step", 0.5f, 1f);
            Block was = cellOf.put(id, next);
            if (was != null && !was.equals(next)) lay(id, was);
        }
    }

    private void lay(UUID id, Block b) {
        Material pane = Material.valueOf(color(id).name() + "_STAINED_GLASS_PANE");
        b.setType(pane, false);
        Block before = last.put(id, b);
        if (before != null && before.getType() == pane) {
            BlockFace f = b.getFace(before);
            if (f != null && f.isCartesian()) {
                join(b, f);
                join(before, f.getOppositeFace());
            }
        }
        trail.add(new Piece(b, ticks));
    }

    private void join(Block b, BlockFace f) {
        if (b.getBlockData() instanceof MultipleFacing m) {
            m.setFace(f, true);
            b.setBlockData(m, false);
        }
    }

    private void crash(Player p, Sheep s, String why) {
        particle(Particle.EXPLOSION, s.getLocation(), 1, 0);
        sound(s.getLocation(), "entity.sheep.hurt", 1f, 0.8f);
        s.remove();
        eliminate(p, why);
    }
}
