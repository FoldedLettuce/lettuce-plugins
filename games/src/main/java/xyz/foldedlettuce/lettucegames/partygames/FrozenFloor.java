package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.entity.Snowball;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Snowball each other off a big ice ring. After 15 seconds the outside starts melting, one ring at a time, west to
 * east. No time limit, last one standing wins.
 */
class FrozenFloor extends MiniGame {
    private static final int MID_X = -568, MID_Z = 1606, LOW = 57, HIGH = 58;
    private static final double OUTER = 26.25;
    /** ticks before the melting starts, then this many columns every STEP ticks */
    private static final int MELT_AT = 300, STEP = 5, COLUMNS = 8;
    private final List<int[]> columns = new ArrayList<>();
    private int melted;
    private final Map<UUID, Integer> shots = new HashMap<>();
    private final Map<UUID, UUID> lastHit = new HashMap<>();
    private final Map<UUID, Integer> lastHitAt = new HashMap<>();

    FrozenFloor(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.FROZEN_FLOOR; }

    @Override protected int seconds() { return 0; }

    private static double radius(int x, int z) {
        return Math.hypot(x + 0.5 - MID_X, z + 0.5 - MID_Z);
    }

    private static boolean ice(Block b) {
        return b.getType() == Material.ICE || b.getType() == Material.PACKED_ICE;
    }

    @Override
    protected void build() {
        for (int x = MID_X - 27; x <= MID_X + 27; x++)
            for (int z = MID_Z - 27; z <= MID_Z + 27; z++)
                if (radius(x, z) <= OUTER && (ice(block(x, LOW, z)) || ice(block(x, HIGH, z)))) columns.add(new int[]{x, z});
        columns.sort(Comparator.<int[]>comparingInt(c -> (int) (OUTER - radius(c[0], c[1])))
                .thenComparingInt(c -> c[0]).thenComparingInt(c -> c[1]));
    }

    @Override
    protected Location spawn(int i, int n) {
        double a = 2 * Math.PI * i / Math.max(1, n);
        Location l = spot(MID_X + Math.cos(a) * 15, HIGH + 1, MID_Z + Math.sin(a) * 15, 0f, 0f);
        face(l, MID_X, MID_Z);
        return l;
    }

    @Override
    protected Location viewpoint() {
        return spot(MID_X, HIGH + 4, MID_Z, 0f, 30f);
    }

    @Override
    protected void begin(Player p) {
        p.setWalkSpeed(0.35f);
        refill(p);
    }

    @Override
    protected void release(Player p) {
        p.setWalkSpeed(0.2f);
    }

    private void refill(Player p) {
        for (int i = 0; i < 9; i++) {
            ItemStack it = p.getInventory().getItem(i);
            if (it == null || it.getType() != Material.SNOWBALL || it.getAmount() < 64) {
                p.getInventory().setItem(i, new ItemStack(Material.SNOWBALL, 64));
            }
        }
    }

    @Override
    protected List<String> sidebarLines(UUID id) {
        return List.of("\u00a7fElapsed Time: \u00a7a" + String.format("%02d:%02d", ticks / 20 / 60, ticks / 20 % 60),
                "\u00a7fPlayers Left: \u00a7a" + live().size(), "\u00a7fShots Fired: \u00a7a" + shots.getOrDefault(id, 0));
    }

    @Override
    protected void tick() {
        // never runs out: topped back up after the throw has been taken off the stack
        for (Player p : live()) refill(p);
        if (ticks == MELT_AT) game.say("\u00a7eThe outside of the map has started melting!");
        if (ticks >= MELT_AT && ticks % STEP == 0) {
            for (int i = 0; i < COLUMNS && melted < columns.size(); i++, melted++) {
                int[] c = columns.get(melted);
                set(c[0], LOW, c[1], Material.AIR);
                set(c[0], HIGH, c[1], Material.AIR);
            }
        }
        for (Player p : live()) {
            if (p.getLocation().getY() >= LOW - 5) continue;
            UUID by = lastHit.get(p.getUniqueId());
            if (by != null && ticks - lastHitAt.getOrDefault(p.getUniqueId(), -999) < 100 && players.contains(by)) {
                eliminateWith(p, game.name(p.getUniqueId()) + " \u00a7ewas thrown into the void by " + game.name(by) + "\u00a7e.");
            } else {
                eliminate(p, "slipped off the ice");
            }
        }
    }

    @Override
    protected void onLaunch(ProjectileLaunchEvent e, Player shooter) {
        if (shooter != null) shots.merge(shooter.getUniqueId(), 1, Integer::sum);
    }

    @Override
    protected void onProjectileHit(ProjectileHitEvent e) {
        if (!(e.getEntity() instanceof Snowball s) || !(e.getHitEntity() instanceof Player victim) || !playing(victim)) return;
        Player from = owner(s.getShooter());
        if (from == null || from.equals(victim)) return;
        Vector d = s.getVelocity().setY(0);
        if (d.lengthSquared() < 1.0E-4) return;
        victim.setVelocity(d.normalize().multiply(1.03).setY(0.4));
        victim.playHurtAnimation(0f);
        sound(victim.getLocation(), "entity.player.hurt", 1f, 1f);
        lastHit.put(victim.getUniqueId(), from.getUniqueId());
        lastHitAt.put(victim.getUniqueId(), ticks);
    }
}
