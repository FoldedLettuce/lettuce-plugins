package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A wool floor in a volcano. Wool underfoot, and a growing amount picked at random, turns yellow, orange, red and
 * falls away. No time limit, last one out of the lava wins.
 */
class Volcano extends MiniGame {
    private static final int FLOOR = 24;
    /** ticks after it starts at which a block turns orange, red, then goes */
    private static final int ORANGE = 25, RED = 50, GONE = 80;
    /** untouched floor blocks, shuffled */
    private final List<Block> fresh = new ArrayList<>();
    private final Map<Block, Integer> melting = new HashMap<>();
    private int left, startedThisSecond;

    Volcano(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.VOLCANO; }

    @Override protected int seconds() { return 0; }

    @Override
    protected void build() {
        for (int x = -316; x <= -276; x++)
            for (int z = -1908; z <= -1868; z++)
                if (block(x, FLOOR, z).getType() == Material.LIGHT_GRAY_WOOL) fresh.add(block(x, FLOOR, z));
        Collections.shuffle(fresh, rnd);
        left = fresh.size();
    }

    @Override
    protected Location spawn(int i, int n) {
        double a = 2 * Math.PI * i / Math.max(1, n);
        Location l = spot(-295.5 + Math.cos(a) * 13, FLOOR + 1, -1887.5 + Math.sin(a) * 13, 0f, 0f);
        face(l, -295.5, -1887.5);
        l.setPitch(20f);
        return l;
    }

    @Override
    protected Location viewpoint() {
        return spot(-295.5, 40, -1887.5, 90f, 60f);
    }

    @Override
    protected List<String> sidebarLines(UUID id) {
        return List.of("§fBlocks Left: §a" + left, "§fPlayers Left: §a" + live().size(),
                "§fElapsed Time: §a" + String.format("%02d:%02d", ticks / 20 / 60, ticks / 20 % 60));
    }

    private void melt(Block b) {
        if (b.getType() != Material.LIGHT_GRAY_WOOL) return;
        b.setType(Material.YELLOW_WOOL, false);
        melting.put(b, ticks);
        startedThisSecond++;
    }

    @Override
    protected void tick() {
        for (Player p : live()) {
            Location l = p.getLocation();
            if (l.getY() < FLOOR - 2.5) {
                p.setFireTicks(0);
                String who = game.name(p.getUniqueId());
                eliminateWith(p, who + "§e has charred to a well-done \"" + who + "§e\" steak!");
                continue;
            }
            for (double dx = -0.3; dx <= 0.3; dx += 0.6)
                for (double dz = -0.3; dz <= 0.3; dz += 0.6)
                    melt(w.getBlockAt((int) Math.floor(l.getX() + dx), FLOOR, (int) Math.floor(l.getZ() + dz)));
        }
        // about 33 blocks a second start going (stepped ones included), 47 after 18 seconds
        int perSecond = ticks <= 18 * 20 ? 33 : 47;
        int due = perSecond * ((ticks - 1) % 20 + 1) / 20;
        while (startedThisSecond < due && !fresh.isEmpty()) melt(fresh.remove(fresh.size() - 1));
        if (ticks % 20 == 0) startedThisSecond = 0;
        Iterator<Map.Entry<Block, Integer>> it = melting.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Block, Integer> m = it.next();
            int age = ticks - m.getValue();
            if (age == ORANGE) m.getKey().setType(Material.ORANGE_WOOL, false);
            else if (age == RED) m.getKey().setType(Material.RED_WOOL, false);
            else if (age >= GONE) {
                m.getKey().setType(Material.AIR, false);
                left--;
                it.remove();
            }
        }
    }
}
