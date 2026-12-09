package xyz.foldedlettuce.lettucegames.baseball;

import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.List;

/**
 * The five pitches a pitcher can pick from (hotbar slots 1 to 5). Every one is a snowball that bends on the way in.
 * The game works out the throw so a pitch lands where the pitcher aimed, so the bend is what the batter has to read.
 *
 * @param speed  blocks per tick leaving the hand
 * @param lat    sideways pull in blocks per tick squared, positive is to the pitcher's right
 * @param up     vertical pull on top of gravity, negative drops
 * @param spread how far it can stray from the aim point at the plate, in blocks
 * @param late   the bend mostly happens near the plate
 */
enum Pitch {
    FOUR_SEAM("4-Seam Fastball", "§c", 1.75, 0.0, 0.0015, 0.12, false, "Fastest, nearly straight."),
    TWO_SEAM("2-Seam Fastball", "§6", 1.50, 0.0040, -0.0010, 0.16, false, "Fast, tails to your right."),
    CURVE("Curveball", "§a", 1.15, -0.0015, -0.0080, 0.28, false, "Slow, drops hard."),
    SLIDER("Slider", "§b", 1.35, -0.0070, -0.0010, 0.26, true, "Sweeps to your left late."),
    CHANGEUP("Changeup", "§e", 0.95, 0.0020, -0.0050, 0.22, false, "Slowest, fades down.");

    final String display;
    final String color;
    final double speed, lat, up, spread;
    final boolean late;
    final String blurb;

    Pitch(String display, String color, double speed, double lat, double up, double spread, boolean late, String blurb) {
        this.display = display;
        this.color = color;
        this.speed = speed;
        this.lat = lat;
        this.up = up;
        this.spread = spread;
        this.late = late;
        this.blurb = blurb;
    }

    String tag() {
        return color + "§l" + display + "§7";
    }

    /** The hotbar item for this pitch. */
    ItemStack item(int speedPercent) {
        ItemStack it = new ItemStack(Material.SNOWBALL);
        ItemMeta m = it.getItemMeta();
        m.setDisplayName(color + "§l" + display);
        m.setLore(List.of("§7" + blurb, "§8Speed " + speedPercent + "%", "§7Right-click to throw it."));
        it.setItemMeta(m);
        return it;
    }
}
