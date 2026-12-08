package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * One fast parkour course over lava, heading west. Everyone runs it together with extra speed. One checkpoint, and
 * once three have finished the rest get five more seconds.
 */
class FloorIsLava extends MiniGame {
    private static final double START_X = -181.5, MID_Z = 2293.5;
    /** west of this is past the checkpoint plate, and past the finish ledge */
    private static final double CHECKPOINT_X = -221, FINISH_X = -294;
    private static final float SPEED = 0.35f, NORMAL_SPEED = 0.2f;
    private final Set<UUID> checked = new HashSet<>();
    private boolean lastCall;

    FloorIsLava(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.THE_FLOOR_IS_LAVA; }

    @Override
    protected void build() {}

    @Override
    protected Location spawn(int i, int n) {
        // across the start pen: three wide, then back a row
        int k = i % 12;
        return spot(-182.5 + k / 3, 7, MID_Z + new int[]{0, -1, 1}[k % 3], 90f, 0f);
    }

    @Override
    protected Location viewpoint() {
        return spot(START_X, 14, MID_Z, 90f, 20f);
    }

    @Override
    protected void begin(Player p) {
        p.setWalkSpeed(SPEED);
    }

    @Override
    protected void release(Player p) {
        p.setWalkSpeed(NORMAL_SPEED);
    }

    @Override
    protected String yourLine(UUID id) {
        return "\u00a7fDistance: \u00a7a" + fmt(score.getOrDefault(id, 0.0));
    }

    @Override
    protected void tick() {
        if (ticks == 1) {
            for (int z = 2292; z <= 2294; z++) set(-184, 7, z, Material.AIR);
        }
        for (Player p : live()) {
            UUID id = p.getUniqueId();
            Location l = p.getLocation();
            if (l.getY() < 4) {
                p.setFireTicks(0);
                p.setFallDistance(0f);
                p.setVelocity(new Vector());
                p.teleport(checked.contains(id) ? spot(-221.5, 7, MID_Z, 90f, 0f) : spot(START_X, 7, MID_Z, 90f, 0f));
                continue;
            }
            score.put(id, Math.max(0, Math.floor(START_X - l.getX())));
            if (!checked.contains(id) && l.getX() < CHECKPOINT_X && l.getY() >= 7 && l.getY() < 9) {
                checked.add(id);
                p.sendMessage("\u00a7a\u00a7lCheckpoint!");
                sound(p, "block.wooden_pressure_plate.click_on", 2f, 1f);
            }
            if (l.getX() < FINISH_X && l.getY() >= 21) {
                finishWith(p, game.name(id) + " \u00a7ehas finished the parkour!");
            }
        }
    }

    @Override
    protected void checkEnd() {
        if (over) return;
        if (live().isEmpty()) {
            end();
        } else if (!lastCall && finished.size() >= 3) {
            lastCall = true;
            game.say("\u00a7eThe game has ended, you have 5 seconds to finish!");
            game.shorten(5);
        }
    }
}
