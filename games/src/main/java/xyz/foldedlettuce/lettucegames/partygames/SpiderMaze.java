package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.data.type.Leaves;
import org.bukkit.entity.Player;
import org.bukkit.entity.Spider;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A big hedge maze, two blocks thick, with several routes to the middle and few dead ends. Everyone starts at a
 * different spot on the edge. Spiders come out behind players after three seconds and hunt through it. Each bite
 * hurts, the third takes you out.
 */
class SpiderMaze extends MiniGame {
    /** cells per side (odd, so there's a middle one) */
    private static final int N = 15, CELL = 2, WALL = 2, STEP = CELL + WALL, HEIGHT = 3;
    private static final int SIZE = N * STEP + WALL, OFF = SIZE / 2;
    private static final int RELEASE = 60, BITES = 3;
    private static final double SPIDER_SPEED = 0.17;
    private static final int[][] DIRS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    private static final class Hunter {
        final Spider spider;
        int cx, cz;
        /** where it's walking to, relative x and z */
        double tx, tz;

        Hunter(Spider spider) {
            this.spider = spider;
        }
    }

    private final boolean[][][] open = new boolean[N][N][4];
    /** one starting cell per player */
    private final List<int[]> starts = new ArrayList<>();
    private final List<Hunter> hunters = new ArrayList<>();
    private final Map<UUID, Integer> bites = new HashMap<>();
    private final Map<UUID, Integer> bittenAt = new HashMap<>();

    SpiderMaze(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.SPIDER_MAZE; }

    /** Block offset of a cell's first block. */
    private int cell(int c) {
        return c * STEP + WALL - OFF;
    }

    /** Middle of a cell, as a relative coordinate. */
    private double mid(int c) {
        return cell(c) + CELL / 2.0;
    }

    private int cellOf(double rel) {
        return Math.max(0, Math.min(N - 1, (int) Math.floor((rel + OFF - WALL / 2.0) / STEP)));
    }

    @Override
    protected void build() {
        Leaves hedge = (Leaves) Material.OAK_LEAVES.createBlockData();
        hedge.setPersistent(true);
        int far = SIZE - 1 - OFF;
        fill(-OFF, -1, -OFF, far, -1, far, Material.GRASS_BLOCK);
        for (int x = -OFF; x <= far; x++) for (int z = -OFF; z <= far; z++) for (int y = 0; y < HEIGHT; y++) set(x, y, z, hedge);
        // a depth-first walk first, so every cell can be reached, then loops get opened into it
        boolean[][] seen = new boolean[N][N];
        Deque<int[]> stack = new ArrayDeque<>();
        stack.push(new int[]{N / 2, N / 2});
        seen[N / 2][N / 2] = true;
        clear(N / 2, N / 2);
        while (!stack.isEmpty()) {
            int[] c = stack.peek();
            List<Integer> opts = new ArrayList<>();
            for (int d = 0; d < 4; d++) {
                int nx = c[0] + DIRS[d][0], nz = c[1] + DIRS[d][1];
                if (nx >= 0 && nz >= 0 && nx < N && nz < N && !seen[nx][nz]) opts.add(d);
            }
            if (opts.isEmpty()) {
                stack.pop();
                continue;
            }
            int d = opts.get(rnd.nextInt(opts.size()));
            int nx = c[0] + DIRS[d][0], nz = c[1] + DIRS[d][1];
            seen[nx][nz] = true;
            clear(nx, nz);
            link(c[0], c[1], d);
            stack.push(new int[]{nx, nz});
        }
        braid();
        pickStarts();
        for (int i = 0; i < 60; i++) {
            int x = rnd.nextInt(SIZE) - OFF, z = rnd.nextInt(SIZE) - OFF;
            if (block(x, 0, z).getType() == Material.AIR) set(x, HEIGHT - 1, z, Material.COBWEB);
        }
        walls(-OFF - 1, -OFF - 1, far + 1, far + 1, -1, HEIGHT + 2, Material.BARRIER);
        // a lid so nobody walks along the hedge tops, and the tower standing over the middle
        fill(-OFF, HEIGHT, -OFF, far, HEIGHT, far, Material.BARRIER);
        int t = cell(N / 2);
        fill(t, -1, t, t + CELL - 1, -1, t + CELL - 1, Material.GOLD_BLOCK);
        fill(t, HEIGHT + 1, t, t + CELL - 1, 16, t + CELL - 1, Material.STONE_BRICKS);
        fill(t - 1, 17, t - 1, t + CELL, 17, t + CELL, Material.STONE_BRICKS);
        fill(t, 18, t, t + CELL - 1, 18, t + CELL - 1, Material.SEA_LANTERN);
        // the big spider looming in the corner
        int s = far + 8;
        fill(s - 3, 5, s - 3, s + 3, 9, s + 3, Material.BLACK_WOOL);
        fill(s - 6, 6, s - 6, s - 3, 9, s - 3, Material.BLACK_WOOL);
        set(s - 7, 8, s - 5, Material.RED_CONCRETE);
        set(s - 5, 8, s - 7, Material.RED_CONCRETE);
        for (int k = 0; k < 8; k++) {
            set(s + 3 + k, 8 - k, s - 2 + k / 3, Material.BLACK_WOOL);
            set(s - 2 + k / 3, 8 - k, s + 3 + k, Material.BLACK_WOOL);
        }
    }

    private void clear(int cx, int cz) {
        fill(cell(cx), 0, cell(cz), cell(cx) + CELL - 1, HEIGHT - 1, cell(cz) + CELL - 1, Material.AIR);
    }

    /** Opens the wall between a cell and its neighbour in direction d. */
    private void link(int cx, int cz, int d) {
        int nx = cx + DIRS[d][0], nz = cz + DIRS[d][1];
        open[cx][cz][d] = true;
        open[nx][nz][d ^ 1] = true;
        int ax = Math.min(cell(cx), cell(nx)), az = Math.min(cell(cz), cell(nz));
        if (DIRS[d][0] != 0) fill(ax + CELL, 0, az, ax + STEP - 1, HEIGHT - 1, az + CELL - 1, Material.AIR);
        else fill(ax, 0, az + CELL, ax + CELL - 1, HEIGHT - 1, az + STEP - 1, Material.AIR);
    }

    private int exits(int cx, int cz) {
        int n = 0;
        for (boolean b : open[cx][cz]) if (b) n++;
        return n;
    }

    /** Walls of a cell that could still be opened. */
    private List<Integer> shut(int cx, int cz) {
        List<Integer> l = new ArrayList<>();
        for (int d = 0; d < 4; d++) {
            int nx = cx + DIRS[d][0], nz = cz + DIRS[d][1];
            if (nx >= 0 && nz >= 0 && nx < N && nz < N && !open[cx][cz][d]) l.add(d);
        }
        return l;
    }

    /** Knocks through nearly every dead end, then a few more walls, so there's always another way round. */
    private void braid() {
        List<int[]> cells = new ArrayList<>();
        for (int x = 0; x < N; x++) for (int z = 0; z < N; z++) cells.add(new int[]{x, z});
        java.util.Collections.shuffle(cells, rnd);
        for (int[] c : cells) {
            if (exits(c[0], c[1]) != 1 || rnd.nextInt(10) == 0) continue;
            List<Integer> opts = shut(c[0], c[1]);
            if (opts.isEmpty()) continue;
            // joining two dead ends fixes both at once
            List<Integer> both = opts.stream().filter(d -> exits(c[0] + DIRS[d][0], c[1] + DIRS[d][1]) == 1).toList();
            List<Integer> from = both.isEmpty() ? opts : both;
            link(c[0], c[1], from.get(rnd.nextInt(from.size())));
        }
        for (int i = 0; i < 12; i++) {
            int[] c = cells.get(i);
            List<Integer> opts = shut(c[0], c[1]);
            if (!opts.isEmpty()) link(c[0], c[1], opts.get(rnd.nextInt(opts.size())));
        }
    }

    /** Edge cells spread well apart, all about the same walk from the middle. */
    private void pickStarts() {
        int[][] dist = new int[N][N];
        for (int[] row : dist) java.util.Arrays.fill(row, -1);
        Deque<int[]> q = new ArrayDeque<>();
        q.add(new int[]{N / 2, N / 2});
        dist[N / 2][N / 2] = 0;
        while (!q.isEmpty()) {
            int[] c = q.poll();
            for (int d = 0; d < 4; d++) {
                if (!open[c[0]][c[1]][d]) continue;
                int nx = c[0] + DIRS[d][0], nz = c[1] + DIRS[d][1];
                if (dist[nx][nz] >= 0) continue;
                dist[nx][nz] = dist[c[0]][c[1]] + 1;
                q.add(new int[]{nx, nz});
            }
        }
        List<int[]> edge = new ArrayList<>();
        for (int x = 0; x < N; x++)
            for (int z = 0; z < N; z++)
                if (x == 0 || z == 0 || x == N - 1 || z == N - 1) edge.add(new int[]{x, z});
        List<Integer> lengths = edge.stream().map(c -> dist[c[0]][c[1]]).sorted().toList();
        int typical = lengths.get(lengths.size() / 2);
        java.util.Collections.shuffle(edge, rnd);
        edge.sort(java.util.Comparator.comparingInt(c -> Math.abs(dist[c[0]][c[1]] - typical)));
        for (int gap = 10; gap >= 0 && starts.size() < players.size(); gap--) {
            for (int[] c : edge) {
                if (starts.size() >= players.size()) break;
                int need = Math.max(1, gap);
                if (starts.stream().allMatch(s -> Math.abs(s[0] - c[0]) + Math.abs(s[1] - c[1]) >= need)) starts.add(c);
            }
        }
        java.util.Collections.shuffle(starts, rnd);
    }

    /** Everyone starts somewhere different round the edge. */
    @Override
    protected Location spawn(int i, int n) {
        int[] c = starts.get(i % starts.size());
        Location l = new Location(w, ox + mid(c[0]), oy, oz + mid(c[1]));
        face(l, ox + 0.5, oz + 0.5);
        return l;
    }

    @Override
    protected Location viewpoint() {
        return new Location(w, ox + 0.5, oy + 45, oz - OFF - 8.5, 0f, 55f);
    }

    @Override
    protected String yourLine(UUID id) {
        return "§fBites: §c" + bites.getOrDefault(id, 0) + "/" + BITES;
    }

    /** A spider comes out where one of the players started. */
    private void release() {
        int[] c = starts.get(hunters.size() % starts.size());
        Location l = new Location(w, ox + mid(c[0]), oy, oz + mid(c[1]));
        Spider s = spawn(l, Spider.class, m -> {
            m.setAI(false);
            m.setInvulnerable(true);
            m.setRemoveWhenFarAway(false);
            var size = m.getAttribute(Attribute.SCALE);
            if (size != null) size.setBaseValue(0.9);
        });
        Hunter h = new Hunter(s);
        h.cx = c[0];
        h.cz = c[1];
        h.tx = mid(c[0]);
        h.tz = mid(c[1]);
        hunters.add(h);
        for (Player p : all()) sound(p, "entity.spider.ambient", 1f, 0.6f);
    }

    /** The first step on the way from one cell to another, or -1 if already there. */
    private int route(int fx, int fz, int gx, int gz) {
        if (fx == gx && fz == gz) return -1;
        // search backwards from the goal, the cell we reach us from is the next step
        boolean[][] seen = new boolean[N][N];
        Deque<int[]> q = new ArrayDeque<>();
        q.add(new int[]{gx, gz});
        seen[gx][gz] = true;
        while (!q.isEmpty()) {
            int[] c = q.poll();
            for (int d = 0; d < 4; d++) {
                if (!open[c[0]][c[1]][d]) continue;
                int nx = c[0] + DIRS[d][0], nz = c[1] + DIRS[d][1];
                if (seen[nx][nz]) continue;
                if (nx == fx && nz == fz) return d ^ 1;
                seen[nx][nz] = true;
                q.add(new int[]{nx, nz});
            }
        }
        return -1;
    }

    private void hunt(Hunter h, List<Player> live) {
        Location l = h.spider.getLocation();
        Player prey = null;
        double best = Double.MAX_VALUE;
        for (Player p : live) {
            // skip whoever was only just bitten so they get a head start
            if (ticks - bittenAt.getOrDefault(p.getUniqueId(), -999) < 50) continue;
            double d = p.getLocation().distanceSquared(l);
            if (d < best) {
                best = d;
                prey = p;
            }
        }
        if (prey == null) return;
        double x = l.getX() - ox, z = l.getZ() - oz;
        if (Math.hypot(h.tx - x, h.tz - z) < SPIDER_SPEED) {
            int gx = cellOf(prey.getLocation().getX() - ox), gz = cellOf(prey.getLocation().getZ() - oz);
            int d = route(h.cx, h.cz, gx, gz);
            if (d >= 0) {
                h.cx += DIRS[d][0];
                h.cz += DIRS[d][1];
                h.tx = mid(h.cx);
                h.tz = mid(h.cz);
            } else {
                h.tx = Math.max(cell(h.cx) + 0.5, Math.min(cell(h.cx) + CELL - 0.5, prey.getLocation().getX() - ox));
                h.tz = Math.max(cell(h.cz) + 0.5, Math.min(cell(h.cz) + CELL - 0.5, prey.getLocation().getZ() - oz));
            }
        }
        double dx = h.tx - x, dz = h.tz - z, len = Math.hypot(dx, dz);
        if (len < 1.0E-4) return;
        double step = Math.min(SPIDER_SPEED, len);
        Location to = new Location(w, l.getX() + dx / len * step, oy, l.getZ() + dz / len * step);
        to.setDirection(new org.bukkit.util.Vector(dx, 0, dz));
        h.spider.teleport(to);
    }

    @Override
    protected void tick() {
        int count = 1 + players.size() / 3;
        if (ticks >= RELEASE && hunters.size() < count && (ticks - RELEASE) % 40 == 0) release();
        int t = cell(N / 2);
        for (Player p : live()) {
            Location l = p.getLocation();
            double x = l.getX() - ox, z = l.getZ() - oz;
            score.put(p.getUniqueId(), -Math.hypot(x, z));
            if (x >= t && x < t + CELL && z >= t && z < t + CELL) finish(p);
        }
        List<Player> live = live();
        for (Hunter h : hunters) {
            if (!h.spider.isValid()) continue;
            hunt(h, live);
            for (Player p : live()) {
                UUID id = p.getUniqueId();
                if (ticks - bittenAt.getOrDefault(id, -999) < 40 || p.getLocation().distanceSquared(h.spider.getLocation()) > 1.7) continue;
                bittenAt.put(id, ticks);
                int n = bites.merge(id, 1, Integer::sum);
                p.playHurtAnimation(0f);
                p.setHealth(Math.max(1.0, 20.0 - n * 7.0));
                sound(p, "entity.player.hurt", 1f, 1f);
                if (n >= BITES) {
                    p.setHealth(20.0);
                    eliminate(p, "was caught by a spider");
                } else {
                    p.sendTitle("", "§cBitten! §7" + (BITES - n) + " left", 0, 25, 5);
                }
            }
        }
    }

    @Override
    void cleanup() {
        for (Player p : all()) p.setHealth(20.0);
        super.cleanup();
    }
}
