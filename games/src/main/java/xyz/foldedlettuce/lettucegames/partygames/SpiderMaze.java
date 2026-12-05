package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.data.type.Leaves;
import org.bukkit.entity.Player;
import org.bukkit.entity.Spider;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;

/** A hedge maze with a tower in the middle. First there wins. Spiders slow you down. */
class SpiderMaze extends MiniGame {
    /** cells per side (odd, so there's a middle one), each cell is CELL blocks plus a wall */
    private static final int N = 11, CELL = 3, STEP = CELL + 1, HEIGHT = 3;
    private static final int SIZE = N * STEP + 1, OFF = SIZE / 2;
    private final List<Spider> spiders = new ArrayList<>();

    SpiderMaze(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.SPIDER_MAZE; }

    /** Block offset of a cell's first block. */
    private int cell(int c) {
        return c * STEP + 1 - OFF;
    }

    @Override
    protected void build() {
        Leaves hedge = (Leaves) Material.OAK_LEAVES.createBlockData();
        hedge.setPersistent(true);
        fill(-OFF, -1, -OFF, SIZE - 1 - OFF, -1, SIZE - 1 - OFF, Material.GRASS_BLOCK);
        for (int x = 0; x < SIZE; x++) for (int z = 0; z < SIZE; z++) for (int y = 0; y < HEIGHT; y++) set(x - OFF, y, z - OFF, hedge);
        // carve with a depth-first walk from the middle
        boolean[][] seen = new boolean[N][N];
        Deque<int[]> stack = new ArrayDeque<>();
        int mid = N / 2;
        stack.push(new int[]{mid, mid});
        seen[mid][mid] = true;
        open(mid, mid);
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        while (!stack.isEmpty()) {
            int[] c = stack.peek();
            List<int[]> opts = new ArrayList<>();
            for (int[] d : dirs) {
                int nx = c[0] + d[0], nz = c[1] + d[1];
                if (nx >= 0 && nz >= 0 && nx < N && nz < N && !seen[nx][nz]) opts.add(new int[]{nx, nz, d[0], d[1]});
            }
            if (opts.isEmpty()) {
                stack.pop();
                continue;
            }
            int[] o = opts.get(rnd.nextInt(opts.size()));
            seen[o[0]][o[1]] = true;
            open(o[0], o[1]);
            // knock out the wall between
            int wx = cell(c[0]) + (o[2] > 0 ? CELL : o[2] < 0 ? -1 : 0);
            int wz = cell(c[1]) + (o[3] > 0 ? CELL : o[3] < 0 ? -1 : 0);
            for (int i = 0; i < CELL; i++) {
                int bx = o[2] != 0 ? wx : cell(c[0]) + i;
                int bz = o[3] != 0 ? wz : cell(c[1]) + i;
                fill(bx, 0, bz, bx, HEIGHT - 1, bz, Material.AIR);
            }
            stack.push(new int[]{o[0], o[1]});
        }
        // a few extra gaps so it's not one single path
        for (int i = 0; i < N * 2; i++) {
            int x = rnd.nextInt(SIZE - 2) + 1 - OFF, z = rnd.nextInt(SIZE - 2) + 1 - OFF;
            fill(x, 0, z, x, HEIGHT - 1, z, Material.AIR);
        }
        // the tower
        int t = cell(mid) + 1;
        fill(t, 0, t, t, 9, t, Material.GOLD_BLOCK);
        set(t, 10, t, Material.BEACON);
        fill(-OFF - 2, -1, -OFF - 2, SIZE + 1 - OFF, -1, SIZE + 1 - OFF, Material.GRASS_BLOCK);
        walls(-OFF - 2, -OFF - 2, SIZE + 1 - OFF, SIZE + 1 - OFF, 0, 5, Material.BARRIER);
        // a lid so nobody walks along the hedge tops, except over the tower
        for (int x = 0; x < SIZE; x++) {
            for (int z = 0; z < SIZE; z++) {
                int bx = x - OFF, bz = z - OFF;
                if (bx == t && bz == t) continue;
                set(bx, HEIGHT, bz, Material.BARRIER);
            }
        }
    }

    private void open(int cx, int cz) {
        fill(cell(cx), 0, cell(cz), cell(cx) + CELL - 1, HEIGHT - 1, cell(cz) + CELL - 1, Material.AIR);
    }

    @Override
    protected Location spawn(int i, int n) {
        int[][] corners = {{0, 0}, {N - 1, N - 1}, {0, N - 1}, {N - 1, 0}};
        int[] c = corners[i % 4];
        Location l = at(cell(c[0]) + 1, 0, cell(c[1]) + 1);
        face(l, ox + 0.5, oz + 0.5);
        return l;
    }

    @Override
    protected Location viewpoint() {
        return new Location(w, ox + 0.5, oy + 30, oz - OFF - 10.5, 0f, 55f);
    }

    @Override
    protected void begin(Player p) {
        if (spiders.isEmpty()) {
            int count = 4 + players.size();
            for (int i = 0; i < count; i++) {
                int cx = rnd.nextInt(N), cz = rnd.nextInt(N);
                if (Math.abs(cx - N / 2) + Math.abs(cz - N / 2) < 2) continue;
                spiders.add(spawn(at(cell(cx) + 1, 0, cell(cz) + 1), Spider.class, s -> s.setRemoveWhenFarAway(false)));
            }
        }
    }

    @Override
    protected String yourLine(java.util.UUID id) {
        return null;
    }

    @Override
    protected void tick() {
        int mid = cell(N / 2);
        for (Player p : live()) {
            Location l = p.getLocation();
            double dx = l.getX() - ox, dz = l.getZ() - oz;
            score.put(p.getUniqueId(), -Math.sqrt(dx * dx + dz * dz));
            int bx = l.getBlockX() - ox, bz = l.getBlockZ() - oz;
            if (bx >= mid && bx < mid + CELL && bz >= mid && bz < mid + CELL) finish(p);
        }
        if (ticks % 20 == 0) {
            List<Player> live = live();
            if (live.isEmpty()) return;
            for (Spider s : spiders) {
                if (!s.isValid()) continue;
                Player near = Collections.min(live, (a, b) -> Double.compare(a.getLocation().distanceSquared(s.getLocation()),
                        b.getLocation().distanceSquared(s.getLocation())));
                s.setTarget(near);
            }
        }
    }

    @Override
    protected void onDamage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p) || !(e instanceof EntityDamageByEntityEvent be) || !(be.getDamager() instanceof Spider s)) return;
        if (!playing(p)) return;
        p.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 50, 2));
        Vector push = p.getLocation().toVector().subtract(s.getLocation().toVector()).setY(0);
        if (push.lengthSquared() > 1.0E-4) p.setVelocity(push.normalize().multiply(0.5).setY(0.3));
        sound(p, "entity.spider.ambient", 1f, 1.2f);
    }
}
