package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * Jungle Jump: one course through the jungle, over water, heading west. Everyone runs it together with extra speed.
 * One checkpoint, and once three have finished the rest get five more seconds.
 */
class Parkour extends MiniGame {
    private static final double START_X = -181.5, MID_Z = 2310.5;
    /** the pressure plates: checkpoint and finish */
    private static final double CHECKPOINT_X = -222, FINISH_X = -298;
    private static final float SPEED = 0.35f, NORMAL_SPEED = 0.2f;
    private final Set<UUID> checked = new HashSet<>();
    private boolean lastCall;

    Parkour(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.JUNGLE_JUMP; }

    @Override
    protected void build() {}

    @Override
    protected Location spawn(int i, int n) {
        // three wide, then back a row
        int k = i % 12;
        return spot(START_X + k / 3, 7, MID_Z + new int[]{0, -1, 1}[k % 3], 90f, 0f);
    }

    @Override
    protected Location viewpoint() {
        return spot(START_X, 18, MID_Z, 90f, 20f);
    }

    @Override
    protected void begin(Player p) {
        p.setWalkSpeed(SPEED);
        openGate();
    }

    /** The mossy wall across the start. The map is placed fresh each time, so it comes back. */
    private void openGate() {
        for (int x = (int) Math.floor(START_X) - 8; x < Math.floor(START_X); x++) {
            for (int y = 7; y <= 9; y++) {
                for (int z = (int) Math.floor(MID_Z) - 3; z <= Math.floor(MID_Z) + 3; z++) {
                    if (w.getBlockAt(x, y, z).getType().name().startsWith("MOSSY_")) {
                        w.getBlockAt(x, y, z).setType(Material.AIR, false);
                    }
                }
            }
        }
    }

    @Override
    protected void release(Player p) {
        p.setWalkSpeed(NORMAL_SPEED);
    }

    @Override
    protected String yourLine(UUID id) {
        return "§fDistance: §a" + fmt(score.getOrDefault(id, 0.0));
    }

    @Override
    protected void tick() {
        for (Player p : live()) {
            UUID id = p.getUniqueId();
            Location l = p.getLocation();
            if (l.getY() < 5 && l.getBlock().isLiquid() || l.getY() < 1) {
                p.setFallDistance(0f);
                p.setVelocity(new Vector());
                p.teleport(checked.contains(id) ? spot(-222.5, 7, MID_Z, 90f, 0f) : spot(START_X, 7, MID_Z, 90f, 0f));
                continue;
            }
            score.put(id, Math.max(0, Math.floor(START_X - l.getX())));
            if (!checked.contains(id) && l.getX() < CHECKPOINT_X && l.getY() >= 7 && l.getY() < 9) {
                checked.add(id);
                p.sendMessage("§a§lCheckpoint!");
                sound(p, "block.wooden_pressure_plate.click_on", 2f, 1f);
            }
            if (l.getX() < FINISH_X && l.getY() >= 11) {
                finishWith(p, game.name(id) + " §ehas finished the parkour!");
                p.setWalkSpeed(NORMAL_SPEED);
                sound(p, "entity.player.levelup", 1f, 1f);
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
            game.say("§eThe game has ended, you have 5 seconds to finish!");
            game.shorten(5);
        }
    }
}
