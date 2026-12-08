package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.entity.Spider;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The big hedge maze. Everyone starts at their own gate on the edge with a spider behind them, and runs for the tower
 * in the middle. A bite takes 6 health, so the fourth one kills.
 */
class SpiderMaze extends MiniGame {
    private static final double TOWER_X = 45, TOWER_Z = 2099, TOWER_R = 12;
    /** the walkable part of the map */
    private static final int X0 = -26, Z0 = 2028, SIZE = 146, LOW = 4, HIGH = 6;
    private static final int RELEASE = 60;
    private static final double SPIDER_SPEED = 0.225;
    private static final int[][] DIRS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    private static final class Hunter {
        final Spider spider;
        final UUID prey;
        /** block it's walking to */
        int tx, tz;

        Hunter(Spider spider, UUID prey) {
            this.spider = spider;
            this.prey = prey;
        }
    }

    private final List<Location> starts = new ArrayList<>();
    private final List<Hunter> hunters = new ArrayList<>();
    private final Map<UUID, Integer> bittenAt = new HashMap<>();
    /** walking height of each column, 0 where it's blocked */
    private int[][] floor;
    /** steps to each player from every column */
    private final Map<UUID, short[][]> fields = new HashMap<>();
    private int dead;

    SpiderMaze(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.SPIDER_MAZE; }

    @Override
    protected void build() {
        // seven gates on each side, 16 apart
        for (int k = 0; k < 7; k++) {
            starts.add(spot(-16.5, 5, 2051 + 16 * k, -90f, 0f));
            starts.add(spot(106.5, 5, 2051 + 16 * k, 90f, 0f));
            starts.add(spot(-3 + 16 * k, 5, 2037.5, 0f, 0f));
            starts.add(spot(-3 + 16 * k, 5, 2160.5, 180f, 0f));
        }
        Collections.shuffle(starts, rnd);
        // take them one at a time, each as far from the ones already taken as possible
        for (int i = 1; i < starts.size(); i++) {
            int best = i;
            double far = -1;
            for (int j = i; j < starts.size(); j++) {
                double near = Double.MAX_VALUE;
                for (int k = 0; k < i; k++) near = Math.min(near, starts.get(j).distanceSquared(starts.get(k)));
                if (near > far) {
                    far = near;
                    best = j;
                }
            }
            Collections.swap(starts, i, best);
        }
    }

    @Override
    protected Location spawn(int i, int n) {
        Location l = starts.get(i % starts.size()).clone();
        l.setY(ground(l.getX(), 6, l.getZ()));
        return l;
    }

    @Override
    protected Location viewpoint() {
        return spot(TOWER_X, 30, TOWER_Z - 30, 0f, 45f);
    }

    @Override
    protected void ready(Player p, int i) {
        p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, PotionEffect.INFINITE_DURATION, 0, false, false, true));
        Location s = starts.get(i % starts.size());
        Vector back = s.getDirection().multiply(-5.5);
        Location l = s.clone().add(back);
        // look from under the cage roof, or it lands on top inside the leaves
        l.setY(ground(l.getX(), 5, l.getZ()));
        Spider spider = spawn(l, Spider.class, m -> {
            m.setAI(false);
            m.setInvulnerable(true);
            m.setRemoveWhenFarAway(false);
        });
        hunters.add(new Hunter(spider, p.getUniqueId()));
    }

    @Override
    protected void introTick(int left) {
        if (left <= 5) game.say("§eYou will be able to move in §c" + left + "§e second" + (left == 1 ? "!" : "s!"));
    }

    @Override
    protected void begin(Player p) {
        p.sendMessage("§eGo!");
    }

    @Override
    protected void release(Player p) {
        p.removePotionEffect(PotionEffectType.SPEED);
        p.setHealth(20.0);
    }

    @Override
    protected List<String> sidebarLines(UUID id) {
        return List.of("§fPlayers Alive:§f §a" + live().size(), "§fPlayers Finished: §a" + finished.size(),
                "§fPlayers Dead: §a" + dead);
    }

    private void scan() {
        floor = new int[SIZE][SIZE];
        for (int x = 0; x < SIZE; x++) {
            for (int z = 0; z < SIZE; z++) {
                for (int y = LOW; y <= HIGH; y++) {
                    if (w.getBlockAt(X0 + x, y, Z0 + z).isPassable() && w.getBlockAt(X0 + x, y + 1, Z0 + z).isPassable()
                            && !w.getBlockAt(X0 + x, y - 1, Z0 + z).isPassable()) {
                        floor[x][z] = y;
                        break;
                    }
                }
            }
        }
    }

    /** Takes the cages apart. A spider that still can't walk to its gate is put on it. */
    private void openCages() {
        for (Hunter h : hunters) {
            org.bukkit.block.Block at = h.spider.getLocation().getBlock();
            for (int x = -2; x <= 2; x++) {
                for (int y = 0; y <= 2; y++) {
                    for (int z = -2; z <= 2; z++) {
                        org.bukkit.block.Block b = at.getRelative(x, y, z);
                        String n = b.getType().name();
                        if (b.getType() == Material.IRON_BARS || n.endsWith("_FENCE") || n.endsWith("_FENCE_GATE")) {
                            b.setType(Material.AIR, false);
                        }
                    }
                }
            }
        }
        scan();
        for (Hunter h : hunters) {
            Player prey = org.bukkit.Bukkit.getPlayer(h.prey);
            if (prey == null || !playing(prey)) continue;
            short[][] d = field(prey.getLocation());
            Location l = h.spider.getLocation();
            int x = l.getBlockX() - X0, z = l.getBlockZ() - Z0;
            if (d != null && (!walkable(x, z) || d[x][z] == 0)) h.spider.teleport(prey.getLocation());
        }
    }

    private boolean walkable(int x, int z) {
        return x >= 0 && z >= 0 && x < SIZE && z < SIZE && floor[x][z] > 0;
    }

    /** Walking distance to one player from everywhere in the maze. */
    private short[][] field(Location to) {
        short[][] d = new short[SIZE][SIZE];
        int sx = to.getBlockX() - X0, sz = to.getBlockZ() - Z0;
        if (!walkable(sx, sz)) return null;
        ArrayDeque<int[]> q = new ArrayDeque<>();
        q.add(new int[]{sx, sz});
        d[sx][sz] = 1;
        while (!q.isEmpty()) {
            int[] c = q.poll();
            for (int[] dir : DIRS) {
                int x = c[0] + dir[0], z = c[1] + dir[1];
                if (!walkable(x, z) || d[x][z] != 0 || Math.abs(floor[x][z] - floor[c[0]][c[1]]) > 1) continue;
                d[x][z] = (short) (d[c[0]][c[1]] + 1);
                q.add(new int[]{x, z});
            }
        }
        return d;
    }

    private void hunt(Hunter h) {
        Player prey = org.bukkit.Bukkit.getPlayer(h.prey);
        if (prey == null || !playing(prey)) {
            // its own player is done with, go after the closest one left
            Location at = h.spider.getLocation();
            prey = live().stream().min(java.util.Comparator.comparingDouble(p -> p.getLocation().distanceSquared(at))).orElse(null);
        }
        if (prey == null) return;
        UUID id = prey.getUniqueId();
        short[][] d = fields.get(id);
        Location l = h.spider.getLocation();
        if (Math.hypot(h.tx + 0.5 - l.getX(), h.tz + 0.5 - l.getZ()) < SPIDER_SPEED || h.tx == 0 && h.tz == 0) {
            int x = l.getBlockX() - X0, z = l.getBlockZ() - Z0;
            int bx = x, bz = z;
            if (d != null && walkable(x, z)) {
                int best = d[x][z] == 0 ? Integer.MAX_VALUE : d[x][z];
                for (int[] dir : DIRS) {
                    int nx = x + dir[0], nz = z + dir[1];
                    if (walkable(nx, nz) && d[nx][nz] != 0 && d[nx][nz] < best) {
                        best = d[nx][nz];
                        bx = nx;
                        bz = nz;
                    }
                }
            }
            h.tx = X0 + bx;
            h.tz = Z0 + bz;
        }
        double tx = h.tx + 0.5, tz = h.tz + 0.5;
        // same block as the player: close the last bit directly
        if (l.getBlockX() == prey.getLocation().getBlockX() && l.getBlockZ() == prey.getLocation().getBlockZ()) {
            tx = prey.getLocation().getX();
            tz = prey.getLocation().getZ();
        }
        double dx = tx - l.getX(), dz = tz - l.getZ(), len = Math.hypot(dx, dz);
        if (len < 1.0E-4) return;
        double step = Math.min(SPIDER_SPEED, len);
        Location to = l.clone().add(dx / len * step, 0, dz / len * step);
        int cx = to.getBlockX() - X0, cz = to.getBlockZ() - Z0;
        if (walkable(cx, cz)) to.setY(floor[cx][cz]);
        to.setDirection(new Vector(dx, 0, dz));
        h.spider.teleport(to);
    }

    @Override
    protected void tick() {
        if (floor == null) scan();
        if (ticks == RELEASE) {
            openCages();
            game.say("§eThe spiders have been released!");
        }
        for (Player p : live()) {
            Location l = p.getLocation();
            score.put(p.getUniqueId(), -Math.hypot(l.getX() - TOWER_X, l.getZ() - TOWER_Z));
            // only the iron pressure plates in the middle count
            if (l.getBlock().getType() == Material.HEAVY_WEIGHTED_PRESSURE_PLATE
                    && Math.hypot(l.getX() - TOWER_X, l.getZ() - TOWER_Z) <= TOWER_R) {
                finishWith(p, game.name(p.getUniqueId()) + " §ehas finished the maze.");
                p.removePotionEffect(PotionEffectType.SPEED);
                sound(p, "entity.player.levelup", 1f, 1f);
                for (Player o : all()) if (!o.equals(p)) sound(o, "entity.arrow.hit_player", 1f, 1f);
            }
        }
        if (ticks < RELEASE) return;
        if (ticks == RELEASE) for (Player p : live()) bittenAt.put(p.getUniqueId(), ticks + 20);
        List<Player> live = live();
        // one distance map a tick is plenty, and cheap
        if (!live.isEmpty()) {
            if (fields.isEmpty()) {
                for (Player p : live) fields.put(p.getUniqueId(), field(p.getLocation()));
            } else if (ticks % 2 == 0) {
                Player p = live.get(ticks / 2 % live.size());
                short[][] d = field(p.getLocation());
                if (d != null) fields.put(p.getUniqueId(), d);
            }
        }
        for (Hunter h : hunters) {
            if (!h.spider.isValid()) continue;
            hunt(h);
            if (rnd.nextInt(80) == 0) sound(h.spider.getLocation(), "entity.spider.ambient", 1f, 0.9f + rnd.nextFloat() * 0.3f);
            for (Player p : live()) {
                UUID id = p.getUniqueId();
                if (ticks - bittenAt.getOrDefault(id, -999) < 20 || p.getLocation().distanceSquared(h.spider.getLocation()) > 1.7) continue;
                bittenAt.put(id, ticks);
                p.playHurtAnimation(0f);
                sound(p, "entity.player.hurt", 1f, 1f);
                double hp = p.getHealth() - 6;
                if (hp > 0) {
                    p.setHealth(hp);
                    continue;
                }
                p.setHealth(20.0);
                dead++;
                eliminateWith(p, game.name(id) + " §ewas murdered by a spider.");
                for (Player o : all()) sound(o, "entity.lightning_bolt.thunder", 1f, 1f);
            }
        }
    }

    @Override
    void drop(UUID id) {
        if (playing(id)) game.say(game.name(id) + " §ewas too scared to face the spiders.");
        super.drop(id);
    }

    @Override
    protected void checkEnd() {
        if (over) return;
        if (live().isEmpty()) {
            end();
        } else if (!lastCall && finished.size() >= 3) {
            lastCall = true;
            game.say("§e3 players have finished the maze, you have 5 seconds to finish!");
            game.shorten(5);
        }
    }

    private boolean lastCall;
}
