package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.Minecart;
import org.bukkit.entity.Player;
import org.bukkit.entity.minecart.RideableMinecart;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.inventory.ItemStack;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Eight carts side by side down a long tunnel, one rail each, always rolling. Every lane has its own color. Walls of
 * random wool hang over the track: shoot any of it to knock it out, and shooting your own color boosts your cart.
 * First cart over the finish line wins and the round ends on the spot. Uses the saved map minecart_racing.lgmap,
 * cut from the replay at its own coordinates (the lanes run along +z).
 */
class MinecartRacing extends MiniGame {
    /** carts start at z -2072.5 on the rails (top at y 49.0625), lane 0 at x -1708.5 and one lane every 2 blocks */
    private static final double START_Z = -2072.5, RAIL_Y = 49.0625, LANE_X = -1708.5, LANE_STEP = 2.0;
    /** the score is how many blocks you've come, the first to 412 wins */
    private static final double FINISH = 412;
    /** blocks per tick: 4 a second to start with, 30 a second at the most. Each tick keeps 99.7% of it, a hit adds 30% */
    private static final double START = 0.2, MAX = 1.5, MIN = 0.05, KEEP = 0.997, BOOST = 1.3;
    /** lane colors from the lane at x -1709 outwards, with the chat color of their name */
    private static final String[] LANES = {"ORANGE", "PURPLE", "BLUE", "YELLOW", "LIME", "PINK", "RED", "WHITE"};
    private static final String[] LANE_CODE = {"§6", "§5", "§9", "§e", "§a", "§d", "§c", "§f"};
    private final Map<UUID, Minecart> carts = new HashMap<>();
    private final Map<UUID, Double> speed = new HashMap<>();

    MinecartRacing(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.MINECART_RACING; }

    @Override protected boolean freezeIntro() { return true; }

    /** the arena is the saved map */
    @Override protected void build() {}

    private int lane(UUID id) {
        return Math.max(0, players.indexOf(id)) % LANES.length;
    }

    private Material laneWool(UUID id) {
        return Material.valueOf(LANES[lane(id)] + "_WOOL");
    }

    private double laneX(UUID id) {
        return LANE_X - LANE_STEP * lane(id);
    }

    @Override
    protected Location spawn(int i, int n) {
        return spot(LANE_X - LANE_STEP * (i % LANES.length), 50.1, START_Z - 1, 0f, 0f);
    }

    @Override
    protected Location viewpoint() {
        return spot(-1715.5, 54, -2075.5, 0f, 20f);
    }

    @Override
    protected void ready(Player p, int i) {
        UUID id = p.getUniqueId();
        // four of your color in the middle of the hotbar the whole round, so you know which one to shoot
        ItemStack wool = new ItemStack(laneWool(id));
        for (int slot = 3; slot <= 6; slot++) p.getInventory().setItem(slot, wool.clone());
        String name = LANES[lane(id)].toLowerCase(Locale.ROOT);
        p.sendMessage(PartyGame.centered("§eYou are " + LANE_CODE[lane(id)] + name + "§e!"));
    }

    @Override
    protected void begin(Player p) {
        UUID id = p.getUniqueId();
        Location l = spot(laneX(id), RAIL_Y, START_Z, 0f, 0f);
        Minecart m = spawn(l, RideableMinecart.class, c -> {
            c.setInvulnerable(true);
            c.setSlowWhenEmpty(false);
            c.setMaxSpeed(0.0);
        });
        m.addPassenger(p);
        carts.put(id, m);
        speed.put(id, START);
        ItemStack bow = new ItemStack(Material.BOW);
        bow.addUnsafeEnchantment(Enchantment.INFINITY, 1);
        p.getInventory().setItem(0, bow);
        p.getInventory().setItem(1, new ItemStack(Material.ARROW));
    }

    /** the boss bar is the speed readout, still draining with the round's clock */
    @Override
    protected String barTitle(UUID id, int left) {
        return String.format(Locale.ROOT, "§b§lCurrent Speed: §6§l%.2f Blocks/s", speed.getOrDefault(id, 0.0) * 20);
    }

    @Override
    protected void tick() {
        for (Player p : live()) {
            UUID id = p.getUniqueId();
            Minecart m = carts.get(id);
            if (m == null || !m.isValid()) continue;
            double s = Math.max(MIN, speed.getOrDefault(id, START) * KEEP);
            speed.put(id, s);
            Location to = m.getLocation().add(0, 0, s);
            drive(m, to);
            double came = to.getZ() - START_Z;
            score.put(id, Math.floor(Math.min(FINISH, came)));
            if (came >= FINISH) {
                finish(p);
                end();
                return;
            }
        }
    }

    @Override
    protected void onLaunch(ProjectileLaunchEvent e, Player shooter) {
        if (e.getEntity() instanceof AbstractArrow a) a.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
    }

    @Override
    protected void onProjectileHit(ProjectileHitEvent e) {
        if (!(e.getEntity() instanceof Arrow arrow)) return;
        e.setCancelled(true);
        arrow.remove();
        Player shooter = owner(arrow.getShooter());
        Block b = e.getHitBlock();
        if (shooter == null || !playing(shooter) || b == null) return;
        // the wool hanging over the track, not the lane marker under each rail
        if (!b.getType().name().endsWith("_WOOL") || b.getY() < 51) return;
        Location at = b.getLocation().add(0.5, 0.5, 0.5);
        BlockData data = b.getBlockData();
        Material mine = laneWool(shooter.getUniqueId());
        boolean own = b.getType() == mine;
        b.setType(Material.AIR, false);
        try {
            w.spawnParticle(Particle.BLOCK, at, 30, 0.25, 0.25, 0.25, 0, data);
        } catch (RuntimeException ignored) {
            // particles never take a round down
        }
        sound(at, "entity.arrow.hit", 1f, 1.16f);
        sound(at, "block.wool.break", 1f, 1f);
        if (own) {
            speed.merge(shooter.getUniqueId(), BOOST, (cur, f) -> Math.min(MAX, cur * f));
            sound(shooter, "entity.experience_orb.pickup", 1f, 1f);
        }
    }
}
