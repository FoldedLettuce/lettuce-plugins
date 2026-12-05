package xyz.foldedlettuce.lettucegames.football;

/** One player's numbers for one game. */
class Stats {
    int attempts, completions, passYards, passTds, interceptionsThrown;
    int catches, recYards, recTds;
    int tackles, interceptions, blocks;
    int touchdowns;

    String passing() {
        long pct = attempts == 0 ? 0 : Math.round(100.0 * completions / attempts);
        return "§7Comp/Att §f" + completions + "/" + attempts + " §7(" + pct + "%)  §7Yds §f" + passYards
                + "  §7TD §f" + passTds + "  §7INT §f" + interceptionsThrown;
    }

    String receiving() {
        return "§7Catches §f" + catches + "  §7Yds §f" + recYards + "  §7TD §f" + recTds;
    }

    String defense() {
        return "§7Tackles §f" + tackles + "  §7INT §f" + interceptions + "  §7Blocked kicks §f" + blocks;
    }
}
