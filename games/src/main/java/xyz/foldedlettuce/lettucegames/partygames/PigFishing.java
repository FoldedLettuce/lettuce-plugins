package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Pig;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Hook pigs and drag them into your own trap at the edge of the pool. A Super Bacon pig raises the rim of every other
 * trap on pistons for a few seconds. Eight traps per pool, more players get a second pool.
 */
class PigFishing extends MiniGame {
    private record Trap(String name, String color, int x, int z, double standX, double standZ) {}

    private static final Trap[] TRAPS = {
            new Trap("YELLOW", "§e", 437, -1866, 435.5, -1864),
            new Trap("PINK", "§d", 437, -1877, 434.2, -1876.5),
            new Trap("PURPLE", "§5", 442, -1882, 442.2, -1883.9),
            new Trap("ORANGE", "§6", 453, -1882, 455, -1883.5),
            new Trap("RED", "§c", 458, -1877, 465.3, -1873.4),
            new Trap("WHITE", "§f", 458, -1866, 463.5, -1864),
            new Trap("LIME", "§a", 453, -1861, 455.7, -1856.9),
            new Trap("BLUE", "§9", 442, -1861, 443, -1856.3)};
    private static final int PISTON_Y = 21, PIGS = 64, PISTON_TICKS = 100;

    private final Map<UUID, Integer> trapOf = new HashMap<>();
    /** pig to whether it's a Super Bacon */
    private final Map<Pig, Boolean> pigs = new HashMap<>();
    /** raised piston to {trap, tick it drops} */
    private final Map<Block, int[]> raised = new HashMap<>();
    private final List<Block> pistons = new ArrayList<>();
    private final Map<Block, Integer> pistonTrap = new HashMap<>();
    private final Map<Integer, Integer> dropped = new HashMap<>();

    PigFishing(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.PIG_FISHING; }

    @Override
    protected void build() {
        for (int c = 0; c < copies(players.size()); c++) {
            for (int t = 0; t < TRAPS.length; t++) {
                for (int x = TRAPS[t].x; x < TRAPS[t].x + 4; x++) {
                    for (int z = TRAPS[t].z; z < TRAPS[t].z + 4; z++) {
                        Block b = block(x, PISTON_Y, z + c * ArenaMaps.COPY_GAP);
                        if (b.getType() != Material.STICKY_PISTON) continue;
                        pistons.add(b);
                        pistonTrap.put(b, c * 8 + t);
                    }
                }
            }
        }
    }

    @Override
    protected Location spawn(int i, int n) {
        trapOf.put(players.get(i), i);
        Trap t = TRAPS[i % 8];
        Location l = spot(t.standX, 27, t.standZ + i / 8 * ArenaMaps.COPY_GAP, 0f, 0f);
        face(l, 449.5, -1869.5 + i / 8 * ArenaMaps.COPY_GAP);
        l.setPitch(30f);
        return l;
    }

    @Override
    protected Location viewpoint() {
        return spot(449.5, 42, -1869.5, 0f, 70f);
    }

    @Override
    protected void ready(Player p, int i) {
        Trap t = TRAPS[i % 8];
        p.sendMessage("§eYou are " + t.color + t.name + "§e!");
    }

    @Override
    protected void begin(Player p) {
        p.getInventory().setItem(0, new org.bukkit.inventory.ItemStack(Material.FISHING_ROD));
    }

    private Location drop(int pool) {
        return spot(450, 38, -1869 + pool * ArenaMaps.COPY_GAP, 0f, 0f);
    }

    @Override
    protected void tick() {
        if (ticks % 20 == 1) {
            for (int pool = 0; pool < copies(players.size()); pool++) {
                if (dropped.getOrDefault(pool, 0) >= PIGS) continue;
                dropped.merge(pool, 1, Integer::sum);
                boolean bacon = rnd.nextInt(10) == 0;
                Pig pig = spawn(drop(pool), Pig.class, m -> {
                    m.setRemoveWhenFarAway(false);
                    m.setInvulnerable(true);
                    if (bacon) {
                        m.setCustomName("§cSuper Bacon");
                        m.setCustomNameVisible(true);
                    }
                });
                pigs.put(pig, bacon);
            }
        }
        for (Pig pig : new ArrayList<>(pigs.keySet())) {
            if (!pig.isValid()) {
                pigs.remove(pig);
                continue;
            }
            Location l = pig.getLocation();
            int pool = (int) Math.round((l.getZ() + 1869) / ArenaMaps.COPY_GAP);
            int t = trapAt(l, pool);
            if (t >= 0) {
                caught(pig, pool * 8 + t);
            } else if (l.getY() < 15) {
                pig.teleport(drop(pool));
            }
        }
        for (Map.Entry<Block, int[]> e : new ArrayList<>(raised.entrySet())) {
            if (ticks < e.getValue()[1]) continue;
            lower(e.getKey());
            raised.remove(e.getKey());
        }
        for (Player p : live()) {
            if (p.getLocation().getY() < 24) p.teleport(spawn(trapOf.getOrDefault(p.getUniqueId(), 0), players.size()));
        }
    }

    /** Which trap's hole this is down, or -1. */
    private int trapAt(Location l, int pool) {
        if (l.getY() >= 21.6) return -1;
        for (int t = 0; t < TRAPS.length; t++) {
            double z = l.getZ() - pool * ArenaMaps.COPY_GAP;
            if (l.getX() >= TRAPS[t].x && l.getX() < TRAPS[t].x + 4 && z >= TRAPS[t].z && z < TRAPS[t].z + 4) return t;
        }
        return -1;
    }

    private void caught(Pig pig, int trap) {
        boolean bacon = pigs.remove(pig);
        pig.remove();
        UUID owner = null;
        for (Map.Entry<UUID, Integer> e : trapOf.entrySet()) if (e.getValue() == trap) owner = e.getKey();
        if (owner == null || !playing(owner)) return;
        add(owner, 1);
        Player p = org.bukkit.Bukkit.getPlayer(owner);
        if (p != null) sound(p, "entity.experience_orb.pickup", 1f, 1f);
        if (!bacon) return;
        game.say("§e" + game.name(owner) + " §ehas captured a Super Bacon and activated piston blocks!");
        for (Block b : pistons) {
            int t = pistonTrap.get(b);
            if (t == trap || t / 8 != trap / 8) continue;
            if (!raised.containsKey(b)) raise(b);
            raised.put(b, new int[]{t, ticks + PISTON_TICKS});
        }
        for (Player all : all()) sound(all, "block.piston.extend", 1f, 1f);
    }

    private void raise(Block piston) {
        Block rim = piston.getRelative(0, 1, 0);
        rim.getRelative(0, 1, 0).setBlockData(rim.getBlockData(), false);
        BlockData head = org.bukkit.Bukkit.createBlockData("minecraft:piston_head[type=sticky,facing=up]");
        rim.setBlockData(head, false);
        piston.setBlockData(org.bukkit.Bukkit.createBlockData("minecraft:sticky_piston[extended=true,facing=up]"), false);
    }

    private void lower(Block piston) {
        Block rim = piston.getRelative(0, 1, 0), top = rim.getRelative(0, 1, 0);
        rim.setBlockData(top.getBlockData(), false);
        top.setType(Material.AIR, false);
        piston.setBlockData(org.bukkit.Bukkit.createBlockData("minecraft:sticky_piston[extended=false,facing=up]"), false);
    }
}
