package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Pig;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Everyone on a saddled pig with a carrot and a sword. Kills heal you. Deathmatch at 0:25 adds wither. */
class PigJousting extends MiniGame {
    private static final double R = 14;
    private final Map<UUID, Pig> pigs = new HashMap<>();

    PigJousting(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.PIG_JOUSTING; }

    @Override protected boolean freezeIntro() { return false; }

    @Override
    protected void build() {
        disc(-1, R, 0, Material.COARSE_DIRT);
        disc(-1, R - 4, 0, Material.DIRT_PATH);
        disc(-2, R, 0, Material.DIRT);
        circleWall(R + 0.5, 0, 1, Material.SPRUCE_FENCE);
        circleWall(R + 0.5, 2, 3, Material.BARRIER);
    }

    @Override
    protected Location spawn(int i, int n) {
        return ring(i, n, R - 3, 0);
    }

    @Override
    protected void ready(Player p, int i) {
        Pig pig = spawn(p.getLocation(), Pig.class, m -> {
            m.setAdult();
            m.setSaddle(true);
            m.setInvulnerable(true);
            m.setRemoveWhenFarAway(false);
        });
        pig.addPassenger(p);
        pigs.put(p.getUniqueId(), pig);
    }

    @Override
    protected void begin(Player p) {
        p.getInventory().setItem(0, item(Material.STONE_SWORD, "§fLance"));
        p.getInventory().setItem(1, item(Material.CARROT_ON_A_STICK, "§6Steering Carrot", "§7Hold to steer, right-click to boost"));
        p.getInventory().setHeldItemSlot(1);
    }

    @Override
    protected void tick() {
        if (ticks == 25 * 20) {
            for (Player p : live()) {
                p.addPotionEffect(new PotionEffect(PotionEffectType.WITHER, 20 * 600, 0));
                p.sendTitle("", "§4§lDEATHMATCH", 0, 30, 10);
                sound(p, "entity.wither.ambient", 0.7f, 1f);
            }
        }
        for (Player p : live()) {
            Pig pig = pigs.get(p.getUniqueId());
            if (pig != null && pig.isValid() && !pig.getPassengers().contains(p)) pig.addPassenger(p);
        }
    }

    @Override
    protected void onDamage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player victim) || !playing(victim)) return;
        Player killer = null;
        if (e instanceof EntityDamageByEntityEvent be) {
            if (!(be.getDamager() instanceof Player from) || !playing(from) || from.equals(victim)) return;
            killer = from;
        } else if (e.getCause() != EntityDamageEvent.DamageCause.WITHER) {
            return;
        }
        if (e.getFinalDamage() < victim.getHealth()) {
            e.setCancelled(false);
            return;
        }
        if (killer != null) {
            addTie(killer.getUniqueId(), 1);
            killer.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, 20 * 5, 1));
            sound(killer, "entity.player.levelup", 0.8f, 1.6f);
            eliminate(victim, "was jousted by " + game.name(killer.getUniqueId()));
        } else {
            eliminate(victim, "withered away");
        }
        Pig pig = pigs.remove(victim.getUniqueId());
        if (pig != null) pig.remove();
        victim.removePotionEffect(PotionEffectType.WITHER);
        victim.setHealth(20.0);
    }
}
