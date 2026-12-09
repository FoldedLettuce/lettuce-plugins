package xyz.foldedlettuce.lettucegames;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Registry;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.potion.PotionType;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Pattern;

/**
 * Chaos Survival: every block broken drops a random item (freshly rolled each time, or fixed per
 * block type for the game with Consistent Drops), and the whole group's mining fills one bar. A full bar sets off a random event on everybody.
 */
final class ChaosSurvival {
    private final LettuceGames plugin;
    private final Match m;
    private final List<Material> pool = new ArrayList<>();
    private final List<Material> junk = new ArrayList<>();
    /** the filler: decorations, dyes, building block shapes and the like */
    private static final Pattern JUNK = Pattern.compile(
            "_(DYE|POTTERY_SHERD|BANNER_PATTERN|BANNER|CARPET|CANDLE|SLAB|STAIRS|WALL|FENCE|FENCE_GATE|BUTTON"
            + "|PRESSURE_PLATE|SIGN|TRAPDOOR|PANE|STAINED_GLASS|TERRACOTTA|CONCRETE_POWDER|CORAL|CORAL_FAN"
            + "|CORAL_BLOCK|SAPLING|TULIP|HEAD|SKULL|ARMOR_TRIM_SMITHING_TEMPLATE)$"
            + "|^(MUSIC_DISC|DISC_FRAGMENT|INFESTED|DEAD)_"
            + "|^(STICK|STRING|DANDELION|POPPY|BLUE_ORCHID|ALLIUM|AZURE_BLUET|OXEYE_DAISY|CORNFLOWER"
            + "|LILY_OF_THE_VALLEY|SHORT_GRASS|TALL_GRASS|FERN|LARGE_FERN|SEAGRASS|POISONOUS_POTATO)$");
    /** how often a roll comes from the junk list when Junk Items is on Some */
    private static final double JUNK_CHANCE = 0.1;
    /** Consistent Drops: what each block type gives this game */
    private final Map<Material, ItemStack> fixed = new EnumMap<>(Material.class);
    private BossBar bar;
    private int progress;
    private int lastEvent = -1;

    ChaosSurvival(LettuceGames plugin, Match m) {
        this.plugin = plugin;
        this.m = m;
        pool.addAll(plugin.pool().everyItem());
        for (Material t : Material.values()) {
            if (!t.isLegacy() && t.name().endsWith("_SPAWN_EGG")
                    && !t.name().startsWith("ENDER_DRAGON") && !t.name().startsWith("WITHER_SPAWN")) pool.add(t);
        }
        if (m.s.get(Setting.CHAOS_JUNK) == 0) {
            for (Material t : pool) if (JUNK.matcher(t.name()).find()) junk.add(t);
            pool.removeAll(junk);
        }
    }

    void broke(Player p, Material block, Location at) {
        if (m.counted()) plugin.stats().add(p.getUniqueId(), p.getName(), m.mode.key, Stats.Stat.BLOCKS, 1);
        ItemStack drop = m.s.on(Setting.CHAOS_FIXED)
                ? fixed.computeIfAbsent(block, k -> roll()).clone()
                : roll();
        Bukkit.getScheduler().runTask(plugin, () -> drop(at, drop));
        int goal = m.s.get(Setting.CHAOS_EVERY);
        if (goal > 0 && ++progress >= goal) {
            progress = 0;
            Bukkit.getScheduler().runTask(plugin, this::event);
        }
        update();
    }

    private ItemStack roll() {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        List<Material> from = !junk.isEmpty() && r.nextDouble() < JUNK_CHANCE ? junk : pool;
        ItemStack it = new ItemStack(from.get(r.nextInt(from.size())));
        // otherwise every potion is a water bottle and every book is blank
        if (it.getItemMeta() instanceof PotionMeta pm) {
            PotionType[] types = PotionType.values();
            pm.setBasePotionType(types[r.nextInt(types.length)]);
            it.setItemMeta(pm);
        } else if (it.getItemMeta() instanceof EnchantmentStorageMeta em) {
            List<Enchantment> all = Registry.ENCHANTMENT.stream().toList();
            Enchantment e = all.get(r.nextInt(all.size()));
            em.addStoredEnchant(e, r.nextInt(1, e.getMaxLevel() + 1), true);
            it.setItemMeta(em);
        }
        return it;
    }

    private void drop(Location at, ItemStack it) {
        if (m.ended) return;
        plugin.allowItemSpawn = true;
        try {
            at.getWorld().dropItemNaturally(at, it);
        } finally {
            plugin.allowItemSpawn = false;
        }
    }

    /** Keeps the shared bar on everyone who's in or watching. */
    void update() {
        int goal = m.s.get(Setting.CHAOS_EVERY);
        if (goal <= 0 || m.ended) return;
        if (bar == null) bar = Bukkit.createBossBar("", BarColor.PURPLE, BarStyle.SEGMENTED_10);
        bar.setTitle("§d§lCHAOS METER §f" + progress + "§7/" + goal + " blocks");
        bar.setProgress(Math.min(1.0, progress / (double) goal));
        List<Player> viewers = m.viewers();
        for (Player p : new ArrayList<>(bar.getPlayers())) if (!viewers.contains(p)) bar.removePlayer(p);
        for (Player p : viewers) bar.addPlayer(p);
    }

    void stop() {
        if (bar != null) bar.removeAll();
    }

    private void event() {
        if (m.ended) return;
        ThreadLocalRandom r = ThreadLocalRandom.current();
        int pick = r.nextInt(8);
        if (pick == lastEvent) pick = (pick + 1) % 8;
        lastEvent = pick;
        String name = switch (pick) {
            case 0 -> "§6Loot Shower";
            case 1 -> "§aMoon Gravity";
            case 2 -> "§eMining Frenzy";
            case 3 -> "§cAmbush!";
            case 4 -> "§fChicken Rain";
            case 5 -> "§dGiants";
            case 6 -> "§bShrink Ray";
            default -> "§6Feast";
        };
        m.broadcast(m.tag() + "§d§lCHAOS EVENT: " + name);
        EntityType[] mobs = {EntityType.ZOMBIE, EntityType.SKELETON, EntityType.SPIDER, EntityType.CREEPER};
        for (UUID id : m.alive) {
            Player p = Bukkit.getPlayer(id);
            if (p == null) continue;
            p.sendTitle("§d§lCHAOS!", name, 5, 40, 10);
            p.playSound(p.getLocation(), "minecraft:entity.ender_dragon.growl", 0.5f, 1.6f);
            switch (pick) {
                case 0 -> {
                    for (int i = 0; i < 10; i++) drop(p.getLocation().add(r.nextDouble(-3, 3), 5, r.nextDouble(-3, 3)), roll());
                }
                case 1 -> {
                    p.addPotionEffect(new PotionEffect(PotionEffectType.JUMP_BOOST, 20 * 45, 3));
                    p.addPotionEffect(new PotionEffect(PotionEffectType.SLOW_FALLING, 20 * 45, 0));
                }
                case 2 -> {
                    p.addPotionEffect(new PotionEffect(PotionEffectType.HASTE, 20 * 60, 2));
                    p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 20 * 60, 1));
                }
                case 3 -> {
                    for (int i = 0; i < 3; i++) {
                        int x = p.getLocation().getBlockX() + r.nextInt(-6, 7);
                        int z = p.getLocation().getBlockZ() + r.nextInt(-6, 7);
                        Location l = p.getLocation().set(x + 0.5, p.getLocation().getY(), z + 0.5);
                        // same level as the player so it works in caves, skipped if that's inside rock
                        if (l.getBlock().isPassable() && l.clone().add(0, 1, 0).getBlock().isPassable()) {
                            p.getWorld().spawnEntity(l, mobs[r.nextInt(mobs.length)]);
                        }
                    }
                }
                case 4 -> {
                    for (int i = 0; i < 12; i++) p.getWorld().spawnEntity(p.getLocation().add(0, 3, 0), EntityType.CHICKEN);
                }
                case 5, 6 -> {
                    LettuceGames.setScale(p, pick == 5 ? 2.0 : 0.4);
                    Bukkit.getScheduler().runTaskLater(plugin, () -> {
                        if (!m.ended && p.isOnline() && m.alive.contains(id)) LettuceGames.setScale(p, 1.0);
                    }, 20L * 45);
                }
                default -> p.getInventory().addItem(new ItemStack(Material.COOKED_BEEF, 16), new ItemStack(Material.GOLDEN_APPLE, 2))
                        .values().forEach(it -> drop(p.getLocation(), it));
            }
        }
    }
}
