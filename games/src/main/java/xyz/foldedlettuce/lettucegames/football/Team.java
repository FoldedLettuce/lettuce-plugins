package xyz.foldedlettuce.lettucegames.football;

enum Team {
    WHIZZERS("Whizzers", "§a", "whizzers", 0x1E7A4A),
    CLAUDES("Claudes", "§6", "claudes", 0xDA7756);

    final String display;
    final String color;
    final String key;
    /** default leather dye, football.<key>-color in config.yml overrides it */
    final int dye;

    Team(String display, String color, String key, int dye) {
        this.display = display;
        this.color = color;
        this.key = key;
        this.dye = dye;
    }

    Team other() {
        return this == WHIZZERS ? CLAUDES : WHIZZERS;
    }

    String tag() {
        return color + display + "§7";
    }
}
