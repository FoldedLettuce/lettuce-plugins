package xyz.foldedlettuce.lettucegames.football;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Halftime: everyone is lifted into an invisible sky box high over the sideline at the 50, one of the acts puts on its
 * show at midfield, the first-half leaders go up partway through, and everyone is put back where they were at the end.
 * Which act runs rotates game to game (see FootballManager#nextHalftime).
 */
class HalftimeShow {
    static final List<String> ACTS = List.of("bands", "drones", "concert");

    private final HalftimeAct act;
    private final HalftimeAct.Ctx ctx;
    private final int length;
    private final Runnable recap;
    private final Map<Block, BlockData> saved = new LinkedHashMap<>();
    private final Map<UUID, Location> returnTo = new HashMap<>();
    private final List<Location> seats = new ArrayList<>();
    private String playing;
    private int t;
    private boolean done;

    static HalftimeAct make(String key, HalftimeAct.Ctx ctx, int length) {
        return switch (key) {
            case "drones" -> new DroneAct(ctx, length);
            case "concert" -> new ConcertAct(ctx, length);
            default -> new BandAct(ctx, length);
        };
    }

    /**
     * @param height how far above the turf the sky box floats
     * @param back   how far past the sideline it sits
     */
    HalftimeShow(String key, HalftimeAct.Ctx base, int length, double height, double back, Runnable recap) {
        Location view = base.field().mid(base.world()).add(base.field().side().multiply(-(base.field().halfWidth() + back))).add(0, height, 0);
        view = clear(view);
        this.ctx = new HalftimeAct.Ctx(base.world(), base.field(), base.fx(), base.dressed(), base.armor(), base.viewers(),
                base.score(), base.teams(), base.sideA(), base.sideB(), view);
        this.length = length;
        this.recap = recap;
        this.act = make(key, ctx, length);
    }

    String key() {
        return act.key();
    }

    boolean done() {
        return done;
    }

    // ------------------------------------------------------------------ the sky box

    /** Moves the box up until there's open air for it, so it never lands inside the stands or a roof. */
    private static Location clear(Location l) {
        World w = l.getWorld();
        for (int up = 0; up < 40; up++) {
            Location at = l.clone().add(0, up, 0);
            boolean open = true;
            for (int dx = -3; dx <= 3 && open; dx += 3) {
                for (int dz = -3; dz <= 3 && open; dz += 3) {
                    for (int dy = -1; dy <= 3; dy++) {
                        if (!w.getBlockAt(at.getBlockX() + dx, at.getBlockY() + dy, at.getBlockZ() + dz).getType().isAir()) {
                            open = false;
                            break;
                        }
                    }
                }
            }
            if (open) return at;
        }
        return l;
    }

    private static long cellKey(int x, int z) {
        return ((long) x << 32) ^ (z & 0xffffffffL);
    }

    /** Barrier floor and walls, only in empty air. Everything changed is put back by {@link #stop}. */
    private void buildBox(int people) {
        World w = ctx.world();
        Vector along = ctx.field().axis(), across = ctx.field().side();
        double half = Math.max(5, people * 0.8 + 2);
        Location view = ctx.view();
        int floorY = view.getBlockY();
        Set<Long> floor = new HashSet<>();
        List<int[]> cells = new ArrayList<>();
        for (double u = -half; u <= half; u += 0.5) {
            for (double v = -2.5; v <= 2.5; v += 0.5) {
                Vector p = view.toVector().add(along.clone().multiply(u)).add(across.clone().multiply(v));
                int x = p.getBlockX(), z = p.getBlockZ();
                if (floor.add(cellKey(x, z))) cells.add(new int[]{x, z});
            }
        }
        for (int[] cell : cells) {
            place(w.getBlockAt(cell[0], floorY - 1, cell[1]));
            boolean edge = false;
            for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                if (!floor.contains(cellKey(cell[0] + d[0], cell[1] + d[1]))) edge = true;
            }
            if (edge) {
                place(w.getBlockAt(cell[0], floorY, cell[1]));
                place(w.getBlockAt(cell[0], floorY + 1, cell[1]));
            }
        }
        // seats along the middle of the box, everyone looking at midfield
        Location target = ctx.field().mid(w).add(0, 6, 0);
        double gap = people <= 1 ? 0 : Math.min(1.6, (half * 2 - 3) / (people - 1));
        for (int i = 0; i < Math.max(1, people); i++) {
            Location seat = view.clone().add(along.clone().multiply((i - (people - 1) / 2.0) * gap));
            seat.setY(floorY);
            seat.setDirection(target.toVector().subtract(seat.clone().add(0, 1.6, 0).toVector()));
            seats.add(seat);
        }
    }

    private void place(Block b) {
        if (!b.getType().isAir() || saved.containsKey(b)) return;
        saved.put(b, b.getBlockData());
        b.setType(Material.BARRIER, false);
    }

    // ------------------------------------------------------------------ running

    void start() {
        List<Player> people = ctx.viewers().get();
        buildBox(people.size());
        for (int i = 0; i < people.size(); i++) {
            Player p = people.get(i);
            returnTo.put(p.getUniqueId(), p.getLocation());
            p.setFallDistance(0);
            p.teleport(seats.get(i));
        }
        act.start();
    }

    void tick() {
        if (done) return;
        t++;
        if (t == 15) for (Player p : ctx.viewers().get()) p.sendTitle(act.title(), "§7Halftime show", 5, 50, 10);
        act.tick(t);
        if (t == Math.max(1, act.musicStart())) music();
        if (t == Math.round(length * act.recapAt())) recap.run();
        // the crowd keeps going in the background
        if (ctx.dressed() && t % 100 == 50) {
            for (Player p : ctx.viewers().get()) p.playSound(p.getLocation(), "lettuce:football.crowd", SoundCategory.AMBIENT, 0.35f, 1f);
        }
        // nobody climbs out of the box
        if (t % 20 == 0) {
            for (Player p : ctx.viewers().get()) {
                if (!returnTo.containsKey(p.getUniqueId())) continue;
                Location seat = nearestSeat(p);
                if (seat != null && (!seat.getWorld().equals(p.getWorld()) || p.getLocation().distanceSquared(seat) > 64)) p.teleport(seat);
            }
        }
        if (t >= length - 5) stop();
    }

    private Location nearestSeat(Player p) {
        Location best = null;
        if (!p.getWorld().equals(ctx.world())) return seats.isEmpty() ? null : seats.get(0);
        for (Location s : seats) if (best == null || s.distanceSquared(p.getLocation()) < best.distanceSquared(p.getLocation())) best = s;
        return best;
    }

    /**
     * The act's track: the pack's own when everyone has it, a vanilla disc otherwise. Played at each player's own spot
     * in the jukebox channel, so the "Jukebox/Note Blocks" volume slider controls it.
     */
    private void music() {
        playing = ctx.dressed() ? act.packMusic() : act.music();
        for (Player p : ctx.viewers().get()) p.playSound(p.getLocation(), playing, SoundCategory.RECORDS, 4f, 1f);
    }

    /** Clears the act, cuts the music, puts everyone back and takes the box down. Safe to call more than once. */
    void stop() {
        if (done) return;
        done = true;
        act.stop();
        for (Player p : ctx.viewers().get()) {
            if (playing != null) p.stopSound(playing, SoundCategory.RECORDS);
            Location back = returnTo.get(p.getUniqueId());
            if (back != null) {
                p.setFallDistance(0);
                p.teleport(back);
            }
        }
        saved.forEach((b, data) -> b.setBlockData(data, false));
        saved.clear();
    }
}
