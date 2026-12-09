package xyz.foldedlettuce.lettucegames;

import org.bukkit.Material;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/** The game modes. Each has its own settings, sidebar, stats section and rules. */
public enum Mode {
    RIC("Random Items Challenge", "Random Items", "ric", Material.CHEST, "§c§lRANDOM ITEMS CHALLENGE",
            "Everyone gets a hotbar of random items on a timer.", "Last player or team alive wins."),
    DEATHSWAP("Death Swap", "Death Swap", "deathswap", Material.ENDER_PEARL, "§5§lDEATH SWAP",
            "Every few minutes everyone swaps places.", "Leave a trap behind. Last one alive wins."),
    BLOCKSHUFFLE("Block Shuffle", "Block Shuffle", "blockshuffle", Material.MOSS_BLOCK, "§a§lBLOCK SHUFFLE",
            "Every round you get a random block.", "Stand on it before time runs out or you're out."),
    MANHUNT("Manhunt", "Manhunt", "manhunt", Material.COMPASS, "§c§lMANHUNT",
            "Runners try to beat the Ender Dragon.", "Hunters respawn forever and try to stop them."),
    HITMAN("Hitman", "Hitman", "hitman", Material.IRON_SWORD, "§4§lHITMAN",
            "Survivors have to stay alive until the timer ends.", "Hitmen respawn forever and hunt them down."),
    SPEEDRUN("Speedrun", "Speedrun", "speedrun", Material.ENDER_EYE, "§b§lSPEEDRUN",
            "Everyone works together to kill the", "Ender Dragon as fast as possible."),
    CHAOS("Chaos Survival", "Chaos Survival", "chaos", Material.TNT, "§d§lCHAOS SURVIVAL",
            "Blocks you break drop random items.", "Team up and kill the Ender Dragon. No PvP."),
    BINGO("Bingo", "Bingo", "bingo", Material.PAPER, "§e§lBINGO",
            "Race to complete a card of random tasks.", "First to a line (or most tiles) wins."),
    DEATHSHUFFLE("Death Shuffle", "Death Shuffle", "deathshuffle", Material.SKELETON_SKULL, "§4§lDEATH SHUFFLE",
            "Every round you get a way to die.", "Pull it off before time runs out or you're out."),
    SURVIVALGAMES("Survival Games", "Survival Games", "survivalgames", Material.STONE_SWORD, "§6§lSURVIVAL GAMES",
            "Loot chests on a classic arena map.", "Last one alive wins."),
    COPSANDROBBERS("Cops and Robbers", "Cops & Robbers", "copsandrobbers", Material.IRON_BARS, "§9§lCOPS AND ROBBERS",
            "Robbers try to break out of prison.", "One escape wins it, cops hold them until time's up."),
    ONEINTHECHAMBER("One in the Chamber", "One in the Chamber", "oneinthechamber", Material.BOW, "§e§lONE IN THE CHAMBER",
            "One arrow hit kills. Kills earn arrows.", "Last one with lives left wins."),
    ZOMBIES("Zombies", "Zombies", "zombies", Material.ZOMBIE_HEAD, "§2§lZOMBIES",
            "Co-op survival against rounds of zombies.", "Buy doors and guns, revive your friends."),
    FOOTBALL("Football", "Football", "football", Material.SNOWBALL, "§a§lFOOTBALL",
            "Whizzers against Claudes, two halves.", "Pass the snowball and score."),
    HIDEANDSEEK("Hide and Seek", "Hide & Seek", "hideandseek", Material.BOOKSHELF, "§d§lHIDE AND SEEK",
            "Hiders turn into blocks and go solid when still.", "Seekers find them before time runs out."),
    PARTYGAMES("Party Games", "Party Games", "partygames", Material.CAKE, "§d§lPARTY GAMES",
            "Hypixel's 26 minigames, a few at a time.", "Top 3 of each get stars, most stars wins."),
    BASEBALL("Baseball", "Baseball", "baseball", Material.SNOWBALL, "§c§lBASEBALL",
            "Red against Blue on a real stadium.", "Pitch, swing, catch and score the most runs.");

    public final String display;
    public final String shortName;
    /** used as the stats section name */
    public final String key;
    public final Material icon;
    public final String sidebarTitle;
    public final String[] desc;

    Mode(String display, String shortName, String key, Material icon, String sidebarTitle, String... desc) {
        this.display = display;
        this.shortName = shortName;
        this.key = key;
        this.icon = icon;
        this.sidebarTitle = sidebarTitle;
        this.desc = desc;
    }

    /** Chat prefix for messages about a game of this mode. */
    public String tag() {
        return switch (this) {
            case RIC -> "§c§lRIC §8» §7";
            case DEATHSWAP -> "§5§lSWAP §8» §7";
            case BLOCKSHUFFLE -> "§a§lSHUFFLE §8» §7";
            case MANHUNT -> "§c§lMANHUNT §8» §7";
            case HITMAN -> "§4§lHITMAN §8» §7";
            case SPEEDRUN -> "§b§lSPEEDRUN §8» §7";
            case CHAOS -> "§d§lCHAOS §8» §7";
            case BINGO -> "§e§lBINGO §8» §7";
            case DEATHSHUFFLE -> "§4§lDEATH §8» §7";
            case SURVIVALGAMES -> "§6§lSG §8» §7";
            case COPSANDROBBERS -> "§9§lC&R §8» §7";
            case ONEINTHECHAMBER -> "§e§lOITC §8» §7";
            case ZOMBIES -> "§2§lZOMBIES §8» §7";
            case FOOTBALL -> "§a§lFOOTBALL §8» §7";
            case HIDEANDSEEK -> "§d§lH&S §8» §7";
            case PARTYGAMES -> "§d§lPARTY §8» §7";
            case BASEBALL -> "§c§lBASEBALL §8» §7";
        };
    }

    /** Modes played on a saved map, each with its own setup command. */
    public boolean isArena() {
        return this == SURVIVALGAMES || this == COPSANDROBBERS || this == ONEINTHECHAMBER || this == HIDEANDSEEK;
    }

    /** Manhunt and Hitman: runners/survivors vs hunters/hitmen. */
    public boolean isHunt() {
        return this == MANHUNT || this == HITMAN;
    }

    /** Modes where the End is open and killing the dragon matters. */
    public boolean hasEnd() {
        return this == MANHUNT || coop();
    }

    /** Modes with the OP Loot twist menu. */
    public boolean hasOpLoot() {
        return this == DEATHSWAP || this == SPEEDRUN || isHunt();
    }

    /** Everyone on one side against the game. */
    public boolean coop() {
        return this == SPEEDRUN || this == CHAOS;
    }

    /** Modes where dying just sends you back to spawn. */
    public boolean respawns() {
        return coop() || this == BINGO;
    }

    public String runner() { return this == HITMAN ? "Survivor" : "Runner"; }
    public String runners() { return this == HITMAN ? "Survivors" : "Runners"; }
    public String hunter() { return this == HITMAN ? "Hitman" : "Hunter"; }
    public String hunters() { return this == HITMAN ? "Hitmen" : "Hunters"; }

    /** Swaps Runner/Hunter wording for Survivor/Hitman in Hitman. */
    public String words(String text) {
        if (this != HITMAN || text == null) return text;
        return text.replace("Runners", "Survivors").replace("runners", "survivors")
                .replace("Runner", "Survivor").replace("runner", "survivor")
                .replace("Hunters", "Hitmen").replace("hunters", "hitmen")
                .replace("Hunter", "Hitman").replace("hunter", "hitman");
    }

    /** Archived modes (disabled-modes in config.yml): kept in the code, left out of the menus. */
    private static final Set<Mode> HIDDEN = EnumSet.noneOf(Mode.class);

    public static void loadHidden(List<String> keys) {
        HIDDEN.clear();
        for (Mode m : values()) if (keys.stream().anyMatch(m.key::equalsIgnoreCase)) HIDDEN.add(m);
        if (HIDDEN.size() == values().length) HIDDEN.clear();
    }

    public boolean hidden() {
        return HIDDEN.contains(this);
    }

    /** The next shown mode going down the list (step 1) or up it (step -1). */
    public Mode step(int step) {
        Mode[] all = values();
        for (int i = 1; i <= all.length; i++) {
            Mode m = all[Math.floorMod(ordinal() + step * i, all.length)];
            if (!m.hidden()) return m;
        }
        return this;
    }

    public static Mode first() {
        return values()[values().length - 1].step(1);
    }
}
