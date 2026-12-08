package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Entity;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** A downpour of anvils, each one taking a block of the floor with it. No clock, last one standing wins. */
class AnvilSpleef extends MiniGame {
    private static final int MIN_X = -264, MIN_Z = -3629, SIZE = 41, FLOOR = 0;
    private static final double SKY = 25.5;
    private final Set<UUID> anvils = new HashSet<>();
    private final Set<UUID> dead = new HashSet<>();

    AnvilSpleef(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.ANVIL_SPLEEF; }

    @Override
    protected void build() {}

    @Override
    protected Location spawn(int i, int n) {
        // round the floor, well apart
        double a = 2 * Math.PI * i / Math.max(1, n) + Math.PI / 4;
        Location l = spot(Math.floor(-243.5 + Math.cos(a) * 15) + 0.5, FLOOR + 1, Math.floor(-3608.5 + Math.sin(a) * 15) + 0.5, 0f, 0f);
        face(l, -243.5, -3608.5);
        return l;
    }

    @Override
    protected Location viewpoint() {
        return spot(-243.5, 16, -3640, 0f, 30f);
    }

    @Override
    protected void tick() {
        // steady all game: about 14 a second land on the floor, starting a moment after go
        if (ticks > 20) {
            int count = ticks < 120 ? (ticks % 2 == 0 ? 1 : 0) : ticks % 10 < 7 ? 1 : 0;
            for (int i = 0; i < count; i++) drop();
        }
        for (Player p : live()) if (p.getLocation().getY() < FLOOR - 4) crush(p);
        if (ticks % 20 == 0) {
            // anvils that went through a hole
            for (Entity e : w.getEntitiesByClass(FallingBlock.class)) {
                if (e.getLocation().getY() < FLOOR - 10) {
                    anvils.remove(e.getUniqueId());
                    e.remove();
                }
            }
        }
    }

    private void drop() {
        Location l = spot(MIN_X + rnd.nextInt(SIZE) + 0.5, SKY, MIN_Z + rnd.nextInt(SIZE) + 0.5, 0f, 0f);
        FallingBlock fb = w.spawnFallingBlock(l, Material.ANVIL.createBlockData());
        fb.setDropItem(false);
        fb.setHurtEntities(false);
        anvils.add(fb.getUniqueId());
    }

    private void crush(Player p) {
        if (!dead.add(p.getUniqueId())) return;
        sound(p, "entity.villager.no", 1f, 1f);
        sound(p, "block.anvil.land", 1f, 1f);
        eliminateWith(p, game.name(p.getUniqueId()) + "§e §ewas crushed either by an anvil or the pressure of the void.");
    }

    @Override
    protected void onChangeBlock(EntityChangeBlockEvent e) {
        if (!anvils.remove(e.getEntity().getUniqueId())) return;
        e.getEntity().remove();
        int x = e.getBlock().getX(), z = e.getBlock().getZ();
        for (Player p : live()) {
            Location pl = p.getLocation();
            if (pl.getBlockX() == x && pl.getBlockZ() == z && pl.getY() < FLOOR + 3) crush(p);
        }
        w.getBlockAt(x, FLOOR, z).setType(Material.AIR, false);
        if (rnd.nextInt(6) == 0) sound(e.getBlock().getLocation(), "block.anvil.land", 0.5f, 1f);
    }

    @Override
    protected void onDamage(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player p && playing(p) && e instanceof EntityDamageByEntityEvent be
                && be.getDamager() instanceof FallingBlock) crush(p);
    }
}
