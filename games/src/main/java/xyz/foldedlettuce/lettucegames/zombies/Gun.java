package xyz.foldedlettuce.lettucegames.zombies;

import org.bukkit.Material;
import org.bukkit.configuration.file.FileConfiguration;

import java.util.Locale;

/** The guns. Numbers can be overridden under zombies.guns.<id> in config.yml. */
enum Gun {
    PISTOL("Pistol", Material.WOODEN_HOE, 0, 40, 8, 80, 6, 1, 0.01, 30),
    SMG("SMG", Material.STONE_HOE, 1000, 35, 30, 150, 3, 1, 0.04, 35),
    SHOTGUN("Shotgun", Material.IRON_HOE, 1500, 45, 6, 48, 18, 8, 0.12, 40),
    RIFLE("Rifle", Material.GOLDEN_HOE, 1800, 100, 20, 120, 6, 1, 0.015, 45);

    final String display;
    final Material item;
    private final int price, damage, clip, reserve, fireTicks, pellets, reloadTicks;
    private final double spread;

    Gun(String display, Material item, int price, int damage, int clip, int reserve, int fireTicks, int pellets,
        double spread, int reloadTicks) {
        this.display = display;
        this.item = item;
        this.price = price;
        this.damage = damage;
        this.clip = clip;
        this.reserve = reserve;
        this.fireTicks = fireTicks;
        this.pellets = pellets;
        this.spread = spread;
        this.reloadTicks = reloadTicks;
    }

    String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    static Gun byId(String s) {
        for (Gun g : values()) if (g.id().equalsIgnoreCase(s)) return g;
        return null;
    }

    private int num(FileConfiguration c, String key, int def) {
        return c.getInt("zombies.guns." + id() + "." + key, def);
    }

    int price(FileConfiguration c) { return num(c, "price", price); }
    int damage(FileConfiguration c) { return num(c, "damage", damage); }
    int clip(FileConfiguration c) { return Math.max(1, num(c, "clip", clip)); }
    int reserve(FileConfiguration c) { return Math.max(0, num(c, "reserve", reserve)); }
    int fireTicks(FileConfiguration c) { return Math.max(1, num(c, "fire-ticks", fireTicks)); }
    int reloadTicks(FileConfiguration c) { return Math.max(1, num(c, "reload-ticks", reloadTicks)); }
    int pellets() { return pellets; }
    double spread() { return spread; }
}
