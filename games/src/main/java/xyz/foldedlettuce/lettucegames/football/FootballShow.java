package xyz.foldedlettuce.lettucegames.football;

import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FireworkEffect;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.entity.Firework;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.util.Vector;
import xyz.foldedlettuce.lettucegames.LettuceGames;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The looks of a football game: top bar, ball trail, thrown flags, fireworks and the MVP. None of it affects play. */
class FootballShow {
    private final LettuceGames plugin;
    private final BossBar bar = Bukkit.createBossBar("§a§lFOOTBALL", BarColor.GREEN, BarStyle.SOLID);
    private final BossBar line = Bukkit.createBossBar("", BarColor.WHITE, BarStyle.SOLID);
    private final List<ItemDisplay> flags = new ArrayList<>();
    private final Map<UUID, Integer> points = new HashMap<>();
    private final Map<UUID, String> names = new HashMap<>();
    private final Map<UUID, Map<String, Integer>> feats = new HashMap<>();

    FootballShow(LettuceGames plugin) {
        this.plugin = plugin;
    }

    // ------------------------------------------------------------------ top bar

    void bar(List<Player> viewers, String title, double progress, BarColor color) {
        bar.setTitle(title);
        bar.setProgress(Math.max(0, Math.min(1, progress)));
        bar.setColor(color);
        viewers.forEach(bar::addPlayer);
    }

    void stats(List<Player> viewers, String text) {
        line.setTitle(text);
        line.setVisible(true);
        viewers.forEach(line::addPlayer);
    }

    void hideStats() {
        line.setVisible(false);
    }

    void hide(Player p) {
        line.removePlayer(p);
        bar.removePlayer(p);
    }

    void close() {
        bar.removeAll();
        line.removeAll();
        clearFlags();
    }

    // ------------------------------------------------------------------ the ball

    /** A trail behind the ball and a ring on the turf where it's headed. */
    void flight(Location ball, Vector velocity, double ground, boolean ring) {
        World w = ball.getWorld();
        w.spawnParticle(Particle.END_ROD, ball, 2, 0.05, 0.05, 0.05, 0);
        if (!ring) return;
        Vector at = ball.toVector(), v = velocity.clone();
        for (int i = 0; i < 200; i++) {
            at.add(v);
            v.multiply(0.99).setY(v.getY() - 0.03);
            if (v.getY() < 0 && at.getY() <= ground) break;
        }
        if (at.getY() > ground) return;
        Particle.DustOptions dust = new Particle.DustOptions(Color.YELLOW, 1.2f);
        for (int i = 0; i < 12; i++) {
            double a = Math.PI * 2 * i / 12;
            w.spawnParticle(Particle.DUST, at.getX() + Math.cos(a), ground + 0.15, at.getZ() + Math.sin(a), 1, 0, 0, 0, 0, dust);
        }
    }

    // ------------------------------------------------------------------ flags

    /** Tosses a yellow flag onto the turf at a foul. */
    void flag(Location where, double ground, boolean dressed) {
        Location l = new Location(where.getWorld(), where.getX(), ground + 0.1, where.getZ());
        ItemDisplay d = l.getWorld().spawn(l, ItemDisplay.class);
        ItemStack cloth = new ItemStack(Material.YELLOW_BANNER);
        d.setItemStack(dressed ? FootballPack.model(cloth, "flag") : cloth);
        d.setPersistent(false);
        d.setGlowing(true);
        d.setRotation((float) (Math.random() * 360), 80f);
        flags.add(d);
        l.getWorld().spawnParticle(Particle.DUST, l.clone().add(0, 1, 0), 30, 0.3, 0.8, 0.3, 0,
                new Particle.DustOptions(Color.YELLOW, 1.5f));
    }

    void clearFlags() {
        flags.forEach(ItemDisplay::remove);
        flags.clear();
    }

    // ------------------------------------------------------------------ celebrations

    /** A volley of fireworks in the team's color around a spot. */
    void fireworks(Location around, Team team, int count) {
        World w = around.getWorld();
        Color color = Color.fromRGB(team.dye);
        for (int i = 0; i < count; i++) {
            Location l = around.clone().add(Math.random() * 12 - 6, 1, Math.random() * 12 - 6);
            Runnable launch = () -> {
                // the game world may be gone by now
                if (Bukkit.getWorld(w.getUID()) == null) return;
                Firework f = w.spawn(l, Firework.class);
                FireworkMeta meta = f.getFireworkMeta();
                meta.addEffect(FireworkEffect.builder().with(FireworkEffect.Type.BALL_LARGE)
                        .withColor(color).withFade(Color.WHITE).trail(true).flicker(true).build());
                meta.setPower(1);
                f.setFireworkMeta(meta);
            };
            if (i == 0) launch.run();
            else if (plugin.isEnabled()) Bukkit.getScheduler().runTaskLater(plugin, launch, i * 8L);
        }
    }

    // ------------------------------------------------------------------ MVP

    void credit(UUID id, String feat, int worth) {
        Player p = id == null ? null : Bukkit.getPlayer(id);
        if (p == null) return;
        names.put(id, p.getName());
        points.merge(id, worth, Integer::sum);
        feats.computeIfAbsent(id, k -> new java.util.LinkedHashMap<>()).merge(feat, 1, Integer::sum);
    }

    /** "Name (2 touchdown, 1 tackle)", or null if nobody did anything. */
    String mvp() {
        UUID best = null;
        for (UUID id : points.keySet()) if (best == null || points.get(id) > points.get(best)) best = id;
        if (best == null) return null;
        List<String> parts = new ArrayList<>();
        feats.get(best).forEach((feat, n) -> parts.add(n + " " + feat + (n == 1 ? "" : "s")));
        return "§f" + names.get(best) + " §7(" + String.join(", ", parts) + ")";
    }
}
