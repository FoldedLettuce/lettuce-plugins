package xyz.foldedlettuce.lettucegames.baseball;

import java.util.Locale;

/** The two sides. Red is the away team (bats in the top of each inning), Blue is the home team. */
enum Team {
    RED("Red", "§c", 0xC03030),
    BLUE("Blue", "§9", 0x3050C8);

    final String display;
    final String color;
    /** leather dye for the cap and jersey */
    final int dye;

    Team(String display, String color, int dye) {
        this.display = display;
        this.color = color;
        this.dye = dye;
    }

    Team other() {
        return this == RED ? BLUE : RED;
    }

    /** Colored name for chat, like "§c§lRED§7". */
    String tag() {
        return color + "§l" + display.toUpperCase(Locale.ROOT) + "§7";
    }
}
