package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Pig;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Iron armor, iron sword and a pig that runs wherever you look. Kills heal you. After a minute the deathmatch starts and
 * everyone withers.
 */
class PigJousting extends MiniGame {
    private static final int DEATHMATCH = 60;
    private static final double SPEED = 0.35;
    private static final double[][] SPOTS = {{-2479.5, 711.5}, {-2432.5, 729.5}, {-2451.5, 701.5}, {-2442.5, 748.5},
            {-2479.5, 738.5}, {-2432.5, 711.5}, {-2451.5, 748.5}, {-2442.5, 701.5}};
    private final Map<UUID, Pig> pigs = new HashMap<>();

    PigJousting(PartyGame g, int x, int y, int z) {
        super(g, x, y, z);
    }

    @Override public Kind kind() { return Kind.PIG_JOUSTING; }

    @Override protected boolean freezeIntro() { return false; }

    @Override
    protected void build() {}

    @Override
    protected Location spawn(int i, int n) {
        double[] s = SPOTS[i % SPOTS.length];
        Location l = spot(s[0], 30, s[1], 0f, 0f);
        face(l, -2456.5, 724.5);
        return l;
    }

    @Override
    protected Location viewpoint() {
        return spot(-2456.5, 46, 724.5, 0f, 90f);
    }

    @Override
    protected void ready(Player p, int i) {
        Pig pig = mount(p, Pig.class);
        pig.setAdult();
        pig.setSaddle(true);
        pigs.put(p.getUniqueId(), pig);
        p.getInventory().setArmorContents(new ItemStack[]{new ItemStack(Material.IRON_BOOTS), new ItemStack(Material.IRON_LEGGINGS),
                new ItemStack(Material.IRON_CHESTPLATE), new ItemStack(Material.IRON_HELMET)});
        p.getInventory().setItem(0, item(Material.IRON_SWORD, "§fIron Sword"));
    }

    @Override
    protected String barLabel() {
        return ticks < DEATHMATCH * 20 ? "Deathmatch in" : "Deathmatch";
    }

    @Override
    protected int barValue(int left) {
        return ticks < DEATHMATCH * 20 ? DEATHMATCH - ticks / 20 : -1;
    }

    @Override
    protected List<String> sidebarLines(UUID id) {
        Player p = org.bukkit.Bukkit.getPlayer(id);
        int hp = p != null && playing(id) ? (int) Math.ceil(p.getHealth()) : 0;
        return List.of("§fHealth: §a" + hp, "§fPlayers Left: §a" + live().size());
    }

    @Override
    protected void tick() {
        if (ticks == DEATHMATCH * 20) {
            for (Player p : live()) {
                p.addPotionEffect(new PotionEffect(PotionEffectType.WITHER, PotionEffect.INFINITE_DURATION, 0));
                p.sendTitle("", "§4§lDEATHMATCH", 0, 30, 10);
                sound(p, "entity.wither.ambient", 0.7f, 1f);
            }
        }
        for (Player p : live()) {
            Pig pig = pigs.get(p.getUniqueId());
            if (pig == null || !pig.isValid()) continue;
            if (!pig.getPassengers().contains(p)) pig.addPassenger(p);
            drive(pig, slide(pig.getLocation(), steer(pig, p, SPEED, true)));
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
        victim.removePotionEffect(PotionEffectType.WITHER);
        victim.setHealth(20.0);
        Pig pig = pigs.remove(victim.getUniqueId());
        if (killer != null) {
            addTie(killer.getUniqueId(), 1);
            killer.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, 80, 2));
            eliminateWith(victim, game.name(victim.getUniqueId()) + "§e was chopped into a million pieces by "
                    + game.name(killer.getUniqueId()) + "§e!");
        } else {
            eliminate(victim, "withered away");
        }
        if (pig != null) pig.remove();
    }
}
