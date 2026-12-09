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
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;

/**
 * Chaos Survival: every block broken drops a random item (freshly rolled each time, or fixed per
 * block type for the game with Consistent Drops), and the whole group's mining fills one bar. A full bar sets off a random event on everybody.
 */
final class ChaosSurvival {
    private final LettuceGames plugin;
    private final Match m;
    private final List<Material> pool = new ArrayList<>();
    private final List<Material> junk = new ArrayList<>();
    /** The hand-picked drops: one colour and one wood type, nothing that's only decoration. */
    private static final String USEFUL = """
            OAK_LOG OAK_PLANKS COBBLESTONE STONE DIRT SAND GRAVEL GLASS OBSIDIAN WHITE_WOOL WHITE_BED
            CRAFTING_TABLE FURNACE BLAST_FURNACE SMOKER CHEST ENDER_CHEST SHULKER_BOX ANVIL ENCHANTING_TABLE
            BOOKSHELF BREWING_STAND CAULDRON GRINDSTONE SMITHING_TABLE LADDER SCAFFOLDING TORCH LANTERN
            OAK_DOOR OAK_BOAT TNT COBWEB SLIME_BLOCK HAY_BLOCK RESPAWN_ANCHOR GLOWSTONE END_CRYSTAL
            COAL CHARCOAL RAW_IRON IRON_INGOT IRON_NUGGET IRON_BLOCK RAW_GOLD GOLD_INGOT GOLD_BLOCK
            DIAMOND DIAMOND_BLOCK EMERALD EMERALD_BLOCK LAPIS_LAZULI REDSTONE QUARTZ NETHERITE_SCRAP
            NETHERITE_INGOT NETHERITE_UPGRADE_SMITHING_TEMPLATE
            FLINT FEATHER LEATHER PAPER BOOK GUNPOWDER BLAZE_ROD BLAZE_POWDER ENDER_PEARL ENDER_EYE NETHER_WART
            GHAST_TEAR MAGMA_CREAM GLOWSTONE_DUST SLIME_BALL SPIDER_EYE FERMENTED_SPIDER_EYE GLASS_BOTTLE
            EXPERIENCE_BOTTLE BONE_MEAL
            STONE_SWORD STONE_PICKAXE STONE_AXE IRON_SWORD IRON_PICKAXE IRON_AXE IRON_SHOVEL
            DIAMOND_SWORD DIAMOND_PICKAXE DIAMOND_AXE DIAMOND_SHOVEL NETHERITE_SWORD NETHERITE_PICKAXE
            IRON_HELMET IRON_CHESTPLATE IRON_LEGGINGS IRON_BOOTS
            DIAMOND_HELMET DIAMOND_CHESTPLATE DIAMOND_LEGGINGS DIAMOND_BOOTS NETHERITE_CHESTPLATE
            BOW CROSSBOW ARROW SPECTRAL_ARROW TIPPED_ARROW TRIDENT MACE SHIELD TOTEM_OF_UNDYING ELYTRA
            FIREWORK_ROCKET FISHING_ROD FLINT_AND_STEEL SHEARS BUCKET WATER_BUCKET LAVA_BUCKET COMPASS
            SNOWBALL EGG WIND_CHARGE FIRE_CHARGE SADDLE LEAD NAME_TAG
            BREAD APPLE COOKED_BEEF COOKED_PORKCHOP COOKED_CHICKEN BAKED_POTATO GOLDEN_CARROT GOLDEN_APPLE
            ENCHANTED_GOLDEN_APPLE CAKE PUMPKIN_PIE
            POTION SPLASH_POTION LINGERING_POTION ENCHANTED_BOOK
            COW_SPAWN_EGG PIG_SPAWN_EGG SHEEP_SPAWN_EGG HORSE_SPAWN_EGG WOLF_SPAWN_EGG IRON_GOLEM_SPAWN_EGG
            VILLAGER_SPAWN_EGG ENDERMAN_SPAWN_EGG BLAZE_SPAWN_EGG CREEPER_SPAWN_EGG
            """;
    /** the bullshit that survived */
    private static final String SILLY = """
            STICK POISONOUS_POTATO ROTTEN_FLESH DEAD_BUSH CLOCK SPYGLASS GOAT_HORN CARROT_ON_A_STICK
            JUKEBOX MUSIC_DISC_PIGSTEP BELL FLOWER_POT PUFFERFISH DRAGON_EGG SPONGE NOTE_BLOCK
            """;
    private static final double JUNK_CHANCE = 0.05;
    /** a guaranteed delivery every this many blocks, so the dragon is always reachable */
    private static final int SUPPLY_EVERY = 30;
    private int supplyProgress;
    private int supplies;
    /** Consistent Drops: what each block type gives this game */
    private final Map<Material, ItemStack> fixed = new EnumMap<>(Material.class);
    private BossBar bar;
    private int progress;
    private int lastEvent = -1;

    ChaosSurvival(LettuceGames plugin, Match m) {
        this.plugin = plugin;
        this.m = m;
        if (m.s.get(Setting.CHAOS_JUNK) == 0) {
            add(pool, USEFUL);
            add(junk, SILLY);
            return;
        }
        pool.addAll(plugin.pool().everyItem());
        for (Material t : Material.values()) {
            if (!t.isLegacy() && t.name().endsWith("_SPAWN_EGG")
                    && !t.name().startsWith("ENDER_DRAGON") && !t.name().startsWith("WITHER_SPAWN")) pool.add(t);
        }
    }

    private void add(List<Material> to, String names) {
        for (String n : names.trim().split("\\s+")) {
            Material t = Material.matchMaterial(n);
            if (t == null) plugin.getLogger().warning("Chaos Survival: unknown item " + n);
            else to.add(t);
        }
    }

    /** Eyes of ender and gear the group is owed for mining, whatever the random drops do. */
    private void supply(Location at) {
        if (m.ended) return;
        int n = supplies++;
        ItemStack eyes = new ItemStack(Material.ENDER_EYE, 4);
        List<ItemStack> items = switch (n) {
            case 0, 2, 4, 6 -> List.of(eyes);
            case 1 -> List.of(new ItemStack(Material.BOW), new ItemStack(Material.ARROW, 32));
            case 3 -> List.of(new ItemStack(Material.IRON_SWORD), new ItemStack(Material.IRON_PICKAXE),
                    new ItemStack(Material.IRON_CHESTPLATE));
            case 5 -> List.of(new ItemStack(Material.COOKED_BEEF, 32), new ItemStack(Material.WATER_BUCKET));
            default -> List.of(eyes, new ItemStack(Material.ARROW, 16));
        };
        for (ItemStack it : items) drop(at, it);
        m.broadcast(m.tag() + "§a§lDRAGON SUPPLY §7dropped: §f" + items.stream()
                .map(it -> it.getAmount() + "x " + it.getType().name().toLowerCase(Locale.ROOT).replace('_', ' '))
                .collect(Collectors.joining(", ")));
    }

    void broke(Player p, Material block, Location at) {
        if (m.counted()) plugin.stats().add(p.getUniqueId(), p.getName(), m.mode.key, Stats.Stat.BLOCKS, 1);
        ItemStack drop = m.s.on(Setting.CHAOS_FIXED)
                ? fixed.computeIfAbsent(block, k -> roll()).clone()
                : roll();
        Bukkit.getScheduler().runTask(plugin, () -> drop(at, drop));
        if (++supplyProgress >= SUPPLY_EVERY) {
            supplyProgress = 0;
            Bukkit.getScheduler().runTask(plugin, () -> supply(at));
        }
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
