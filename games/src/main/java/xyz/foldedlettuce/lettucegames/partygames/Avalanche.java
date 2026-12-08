package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.data.type.Slab;
import org.bukkit.entity.Player;
import org.bukkit.entity.Snowball;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Snow pours down in waves, with a few oak slabs to hide under. Less warning and fewer slabs each wave, and from wave
 * 10 players can knock each other about. It runs until one is left.
 */
class Avalanche extends MiniGame {
    private static final int MIN_X = -2405, MAX_X = -2381, MIN_Z = -1892, MAX_Z = -1868, FLOOR = 46, ROOF = 49, SKY = 62;
    private static final int POUR = 60, PUSH_WAVE = 10;
    /** seconds of warning and safe points, the last entry repeats */
    private static final int[] WARN = {8, 7, 6, 5, 4, 3};
    private static final int[] SAFE = {4, 4, 4, 4, 4, 4, 3, 2, 1};
    private final List<int[]> roofs = new ArrayList<>();
    private int wave;
    /** ticks until the snow starts */
    private int countdown;
    private int pouring;

    Avalanche(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.AVALANCHE; }

    @Override
    protected void build() {}

    @Override
    protected Location spawn(int i, int n) {
        double a = 2 * Math.PI * i / Math.max(1, n);
        Location l = spot(-2392.5 + Math.cos(a) * 8, FLOOR, -1879.5 + Math.sin(a) * 8, 0f, 0f);
        face(l, -2392.5, -1879.5);
        return l;
    }

    @Override
    protected Location viewpoint() {
        return spot(-2392.5, 56, -1900, 0f, 35f);
    }

    @Override
    protected String barLabel() {
        if (pouring > 0) return ticks / 10 % 2 == 0 ? "§b§lTake Cover!!" : "§c§lTake Cover!!";
        return "Next Avalanche";
    }

    @Override
    protected int barValue(int left) {
        return pouring > 0 ? -1 : (countdown + 19) / 20;
    }

    @Override
    protected List<String> sidebarLines(UUID id) {
        int s = ticks / 20;
        return List.of("§fWave: §a" + wave, "§fPlayers Left: §a" + live().size(),
                "§fElapsed Time: §a" + s / 60 + ":" + (s % 60 < 10 ? "0" : "") + s % 60);
    }

    private boolean sheltered(Player p) {
        Location l = p.getLocation();
        for (int[] r : roofs) if (l.getBlockX() == r[0] && l.getBlockZ() == r[1] && l.getY() < ROOF) return true;
        return false;
    }

    @Override
    protected void tick() {
        if (wave == 0) startWave();
        if (pouring > 0) {
            pouring--;
            for (int i = 0; i < 30; i++) {
                Location l = spot(MIN_X + rnd.nextDouble() * (MAX_X - MIN_X + 1), SKY + rnd.nextDouble() * 4,
                        MIN_Z + rnd.nextDouble() * (MAX_Z - MIN_Z + 1), 0f, 0f);
                spawn(l, Snowball.class, s -> s.setVelocity(new Vector(0, -1, 0)));
            }
            if (pouring == 0) {
                for (Player p : live()) if (!sheltered(p)) bury(p);
                clearRoofs();
                startWave();
            }
            return;
        }
        if (--countdown <= 0) {
            countdown = 0;
            pouring = POUR;
        }
    }

    private void startWave() {
        wave++;
        clearRoofs();
        Slab slab = (Slab) Material.OAK_SLAB.createBlockData();
        slab.setType(Slab.Type.BOTTOM);
        int spots = SAFE[Math.min(wave, SAFE.length) - 1];
        for (int tries = 0; roofs.size() < spots && tries < 200; tries++) {
            int x = MIN_X + rnd.nextInt(MAX_X - MIN_X + 1), z = MIN_Z + rnd.nextInt(MAX_Z - MIN_Z + 1);
            if (roofs.stream().anyMatch(r -> Math.abs(r[0] - x) < 3 && Math.abs(r[1] - z) < 3)) continue;
            roofs.add(new int[]{x, z});
            w.getBlockAt(x, ROOF, z).setBlockData(slab, false);
        }
        int warn = WARN[Math.min(wave, WARN.length) - 1];
        countdown = 20 * warn;
        game.say("§eWave §c" + wave + " §ewill begin in §c" + warn + " §eseconds with §c" + spots + " §esafe point"
                + (spots == 1 ? "" : "s") + "! Find cover!");
        for (Player p : all()) sound(p, "block.note_block.pling", 5f, 2f);
        if (wave == PUSH_WAVE) game.say("§aYou can hit other players now!");
    }

    private void bury(Player p) {
        eliminateWith(p, game.name(p.getUniqueId()) + " §7was a player, but then they took a snowball to the head!");
    }

    @Override
    protected void onProjectileHit(ProjectileHitEvent e) {
        if (e.getHitEntity() instanceof Player p) {
            e.setCancelled(true);
            e.getEntity().remove();
            if (playing(p) && !sheltered(p)) bury(p);
        }
    }

    @Override
    protected void onDamage(EntityDamageEvent e) {
        if (wave < PUSH_WAVE || !(e.getEntity() instanceof Player victim) || !(e instanceof EntityDamageByEntityEvent be)
                || !(be.getDamager() instanceof Player from) || !playing(victim) || !playing(from)) return;
        Vector d = victim.getLocation().toVector().subtract(from.getLocation().toVector()).setY(0);
        if (d.lengthSquared() < 1.0E-4) return;
        victim.setVelocity(d.normalize().multiply(0.6).setY(0.3));
        addTie(from.getUniqueId(), 1);
    }

    private void clearRoofs() {
        for (int[] r : roofs) w.getBlockAt(r[0], ROOF, r[1]).setType(Material.AIR, false);
        roofs.clear();
    }
}
