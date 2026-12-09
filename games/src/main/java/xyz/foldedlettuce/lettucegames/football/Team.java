package xyz.foldedlettuce.lettucegames.football;

import org.bukkit.Material;

/**
 * Every team a football game can use. A game is always between two of them (FootballGame#a and #b), picked when it
 * starts from what players chose with /football team.
 */
enum Team {
    WHIZZERS("Whizzers", "§a", "whizzers", 0x1E7A4A, 'W', Material.LIME_WOOL, Material.GREEN_BANNER, Material.LIME_CONCRETE, 0x2FBF6A),
    CLAUDES("Claudes", "§6", "claudes", 0xDA7756, 'C', Material.ORANGE_WOOL, Material.ORANGE_BANNER, Material.ORANGE_CONCRETE, 0xF08A5D),
    /** themed on Maxx Force at Six Flags Great America */
    MAXXS("Maxx's", "§b", "maxxs", 0x1F6FD6, 'M', Material.LIGHT_BLUE_WOOL, Material.LIGHT_BLUE_BANNER, Material.LIGHT_BLUE_CONCRETE, 0x4FA3FF),
    /** themed on Raging Bull at Six Flags Great America */
    BULLS("Bulls", "§c", "bulls", 0xC8202E, 'B', Material.RED_WOOL, Material.RED_BANNER, Material.RED_CONCRETE, 0xFF5A5F);

    final String display;
    final String color;
    final String key;
    /** default leather dye, football.<key>-color in config.yml overrides it */
    final int dye;
    /** the letter on the chest, flags and the drone show */
    final char letter;
    final Material wool, banner, lamp;
    /** the brighter shade used for drone lights */
    final int light;

    Team(String display, String color, String key, int dye, char letter, Material wool, Material banner, Material lamp, int light) {
        this.display = display;
        this.color = color;
        this.key = key;
        this.dye = dye;
        this.letter = letter;
        this.wool = wool;
        this.banner = banner;
        this.lamp = lamp;
        this.light = light;
    }

    String tag() {
        return color + display + "§7";
    }

    /** Bold upper-case name in the team's color, like "§a§lWHIZZERS". */
    String title() {
        return color + "§l" + display.toUpperCase(java.util.Locale.ROOT);
    }
}
