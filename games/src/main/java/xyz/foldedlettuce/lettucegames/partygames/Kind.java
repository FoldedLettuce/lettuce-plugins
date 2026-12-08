package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Material;

import java.util.Locale;

/** Every Party Games minigame, the same 26 Hypixel has. */
public enum Kind {
    ANIMAL_SLAUGHTER("Animal Slaughter", Material.PORKCHOP, MiniGame.Style.SCORE, 60, 1, AnimalSlaughter::new,
            "Goal: Kill animals!"),
    ANVIL_SPLEEF("Anvil Spleef", Material.ANVIL, MiniGame.Style.SURVIVE, 0, 1, AnvilSpleef::new,
            "Goal: Avoid the falling anvils!"),
    AVALANCHE("Avalanche", Material.SNOW_BLOCK, MiniGame.Style.SURVIVE, 900, 1, Avalanche::new,
            "Goal: Survive the falling snow by getting under",
            "safe points!",
            "",
            "You will be able to knock opponents around at",
            "wave 10!"),
    BOMBARDMENT("Bombardment", Material.FIRE_CHARGE, MiniGame.Style.SURVIVE, 45, 1, Bombardment::new,
            "The airship fires cannonballs at the deck.", "Don't get knocked into the sea. Sudden death at 0:25."),
    CANNON_PAINTING("Cannon Painting", Material.EGG, MiniGame.Style.SCORE, 30, 1, CannonPainting::new,
            "Color as much canvas as possible with your eggs!"),
    CHICKEN_RINGS("Chicken Rings", Material.FEATHER, MiniGame.Style.RACE, 120, 1, ChickenRings::new,
            "Using your move keys, fly though all the",
            "rings to achieve victory!",
            "Tip: Jump to go up, and sneak to go down!"),
    DIVE("Dive", Material.WATER_BUCKET, MiniGame.Style.SCORE, 60, 1, Dive::new,
            "Get points by landing in the pool!"),
    FIRE_LEAPERS("Fire Leapers", Material.BLAZE_POWDER, MiniGame.Style.SURVIVE, 60, 1, FireLeapers::new,
            "Lines of smoke race down the beam. Jump them.",
            "Don't fall in the lava. Survive 30 waves to tie for first."),
    FROZEN_FLOOR("Frozen Floor", Material.PACKED_ICE, MiniGame.Style.SURVIVE, 0, 1, FrozenFloor::new,
            "Knock other players off the map. Watch your feet,",
            "ice might be melting underneath!"),
    HIGH_GROUND("High Ground", Material.RED_CONCRETE, MiniGame.Style.SCORE, 60, 1, HighGround::new,
            "Goal: Stand on the red platform to gain points!"),
    HOE_HOE_HOE("Hoe Hoe Hoe", Material.DIAMOND_HOE, MiniGame.Style.SCORE, 60, 1, HoeHoeHoe::new,
            "Goal: Claim as much land as possible with your hoe!"),
    JIGSAW_RUSH("Jigsaw Rush", Material.ORANGE_WOOL, MiniGame.Style.RACE, 90, 1, JigsawRush::new,
            "Copy the pattern from the large canvas with the",
            "blocks provided."),
    JUNGLE_JUMP("Jungle Jump", Material.JUNGLE_LOG, MiniGame.Style.RACE, 90, 1, Parkour::new,
            "Beat the parkour by keeping a good rhythm!"),
    LAB_ESCAPE("Lab Escape", Material.CAKE, MiniGame.Style.RACE, 135, 1, LabEscape::new,
            "Goal: Dig down to get to the cake!",
            "",
            "Tip: Mining with the correct tool really helps!"),
    LAWN_MOOWER("Lawn Moower", Material.SHORT_GRASS, MiniGame.Style.SCORE, 60, 1, LawnMoower::new,
            "Goal: Break as much grass as possible!",
            "",
            "Moooooooo!"),
    MINECART_RACING("Minecart Racing", Material.MINECART, MiniGame.Style.RACE, 45, 1, MinecartRacing::new,
            "Shoot wool of your color to speed up your cart.",
            "First cart to the end of the tunnel wins."),
    PIG_FISHING("Pig Fishing", Material.FISHING_ROD, MiniGame.Style.SCORE, 75, 1, PigFishing::new,
            "Use your fishing pole to get pigs in your",
            "trap!"),
    PIG_JOUSTING("Pig Jousting", Material.CARROT_ON_A_STICK, MiniGame.Style.SURVIVE, 600, 2, PigJousting::new,
            "Goal: Kill all your opponents!"),
    RPG_16("RPG-16", Material.PIG_SPAWN_EGG, MiniGame.Style.SCORE, 60, 2, Rpg16::new,
            "Exterminate your foes and destroy the world!",
            "Tip: Double tap space for Double-Jump!"),
    SHOOTING_RANGE("Shooting Range", Material.BOW, MiniGame.Style.SCORE, 120, 1, ShootingRange::new,
            "Goal: Shoot the moving targets.",
            "",
            "First to 60 points wins!"),
    SPIDER_MAZE("Spider Maze", Material.COBWEB, MiniGame.Style.RACE, 120, 1, SpiderMaze::new,
            "Make your way through the maze to get to the",
            "tower in the middle. Avoid getting eaten by the",
            "spider behind you!"),
    SUPER_SHEEP("Super Sheep", Material.WHITE_WOOL, MiniGame.Style.SURVIVE, 0, 1, SuperSheep::new,
            "Goal: Avoid other players' tails!"),
    THE_FLOOR_IS_LAVA("The Floor Is Lava", Material.LAVA_BUCKET, MiniGame.Style.RACE, 90, 1, FloorIsLava::new,
            "Beat the parkour by keeping a good rhythm!"),
    TRAMPOLINIO("Trampolinio", Material.SLIME_BLOCK, MiniGame.Style.SCORE, 60, 1, Trampolinio::new,
            "Catch as many coins as you can!",
            "First to 40 points wins!"),
    VOLCANO("Volcano", Material.MAGMA_BLOCK, MiniGame.Style.SURVIVE, 0, 1, Volcano::new,
            "Don't take a bath in lava!"),
    WORKSHOP("Workshop", Material.CRAFTING_TABLE, MiniGame.Style.RACE, 150, 1, Workshop::new,
            "Goal: Craft the needed items and give them to your",
            "foreman!",
            "Tip: Break the ores on your shelf to match the",
            "recipe under your stairs and furnaces",
            "are insta-smelt!!");

    @FunctionalInterface
    interface Factory {
        MiniGame make(PartyGame game, int x, int y, int z);
    }

    public final String display;
    public final Material icon;
    public final MiniGame.Style style;
    public final int seconds;
    /** fewest players it makes sense with (admins testing alone get everything) */
    public final int minPlayers;
    final Factory factory;
    public final String[] howTo;

    Kind(String display, Material icon, MiniGame.Style style, int seconds, int minPlayers, Factory factory, String... howTo) {
        this.display = display;
        this.icon = icon;
        this.style = style;
        this.seconds = seconds;
        this.minPlayers = minPlayers;
        this.factory = factory;
        this.howTo = howTo;
    }

    /** Name for commands, like anvil_spleef. */
    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** Played on a saved map from the partymaps folder instead of an arena built in code. */
    public boolean usesMap() {
        return switch (this) {
            case BOMBARDMENT, FIRE_LEAPERS, MINECART_RACING -> false;
            default -> true;
        };
    }

    /** Copies of the map needed: Jigsaw and Pig Fishing have eight stations each. */
    int copies(int players) {
        return this == JIGSAW_RUSH || this == PIG_FISHING ? Math.max(1, (players + 7) / 8) : 1;
    }

    public static Kind find(String s) {
        String k = s.toLowerCase(Locale.ROOT).replace("-", "_").replace(" ", "_");
        for (Kind kind : values()) {
            if (kind.id().equals(k) || kind.id().replace("_", "").equals(k.replace("_", ""))) return kind;
        }
        return null;
    }
}
