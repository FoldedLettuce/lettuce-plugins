package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Material;

import java.util.Locale;

/** Every Party Games minigame, the same 26 Hypixel has. */
public enum Kind {
    ANIMAL_SLAUGHTER("Animal Slaughter", Material.PORKCHOP, MiniGame.Style.SCORE, 45, 1, AnimalSlaughter::new,
            "Chickens take 1 hit (1 point), pigs 2 (3), cows 3 (5).",
            "§c-50% §7animals halve your points!"),
    ANVIL_SPLEEF("Anvil Spleef", Material.ANVIL, MiniGame.Style.SURVIVE, 45, 1, AnvilSpleef::new,
            "Anvils rain down and smash the floor.", "Don't get crushed or fall. Last one standing wins."),
    AVALANCHE("Avalanche", Material.SNOW_BLOCK, MiniGame.Style.SURVIVE, 60, 1, Avalanche::new,
            "Snowballs pour down in waves. Get under a slab.",
            "Fewer slabs and less time each wave. Survive 8 waves."),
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
    FROZEN_FLOOR("Frozen Floor", Material.PACKED_ICE, MiniGame.Style.SURVIVE, 45, 1, FrozenFloor::new,
            "The ice is melting. Knock others off with snowballs.", "Last one on the ice wins."),
    HIGH_GROUND("High Ground", Material.RED_CONCRETE, MiniGame.Style.SCORE, 45, 1, HighGround::new,
            "Stand on red for a point every second.", "Smack people off with your knockback fish."),
    HOE_HOE_HOE("Hoe Hoe Hoe", Material.GOLDEN_HOE, MiniGame.Style.SCORE, 45, 1, HoeHoeHoe::new,
            "Right-click ground next to your color to claim it.",
            "Claimed land can't be taken. Most land wins."),
    JIGSAW_RUSH("Jigsaw Rush", Material.ORANGE_WOOL, MiniGame.Style.RACE, 90, 1, JigsawRush::new,
            "Copy the pattern from the large canvas with the",
            "blocks provided."),
    JUNGLE_JUMP("Jungle Jump", Material.JUNGLE_LOG, MiniGame.Style.RACE, 60, 1, (g, x, y, z) -> new Parkour(g, x, y, z, false),
            "Parkour across the jungle.", "Fall in the water and it's back to your checkpoint."),
    LAB_ESCAPE("Lab Escape", Material.CAKE, MiniGame.Style.RACE, 60, 1, LabEscape::new,
            "Dig down to the cake with the right tools.", "Shovel for dirt, pickaxe for stone, axe for wood."),
    LAWN_MOOWER("Lawn Moower", Material.SHORT_GRASS, MiniGame.Style.SCORE, 45, 1, LawnMoower::new,
            "Ride your cow and punch the tall grass.",
            "Hold W to go faster. Most grass wins."),
    MINECART_RACING("Minecart Racing", Material.MINECART, MiniGame.Style.RACE, 45, 1, MinecartRacing::new,
            "Shoot wool of your color to speed up your cart.",
            "First cart to the end of the tunnel wins."),
    PIG_FISHING("Pig Fishing", Material.FISHING_ROD, MiniGame.Style.SCORE, 75, 1, PigFishing::new,
            "Use your fishing pole to get pigs in your",
            "trap!"),
    PIG_JOUSTING("Pig Jousting", Material.CARROT_ON_A_STICK, MiniGame.Style.SURVIVE, 45, 2, PigJousting::new,
            "Ride your pig and knock out everyone else.", "Kills heal you. Deathmatch at 0:25."),
    RPG_16("RPG-16", Material.PIG_SPAWN_EGG, MiniGame.Style.SCORE, 60, 2, Rpg16::new,
            "Exterminate your foes and destroy the world!",
            "Tip: Double tap space for Double-Jump!"),
    SHOOTING_RANGE("Shooting Range", Material.BOW, MiniGame.Style.SCORE, 45, 1, ShootingRange::new,
            "Shoot: zombie 1, skeleton 2, gold zombie 3, gold skeleton 5.",
            "TNT zombies give 2 exploding arrows. Most points wins."),
    SPIDER_MAZE("Spider Maze", Material.COBWEB, MiniGame.Style.RACE, 60, 1, SpiderMaze::new,
            "Race through the maze to the tower in the middle.",
            "Spiders chase you. Three bites and you're out."),
    SUPER_SHEEP("Super Sheep", Material.WHITE_WOOL, MiniGame.Style.SURVIVE, 45, 1, SuperSheep::new,
            "Your sheep leaves a fading glass trail. Steer by looking.",
            "Don't hit walls, the pillar or trails. Hold W to boost."),
    THE_FLOOR_IS_LAVA("The Floor Is Lava", Material.LAVA_BUCKET, MiniGame.Style.RACE, 60, 1, (g, x, y, z) -> new Parkour(g, x, y, z, true),
            "Parkour across the stone over the lava.", "Fall and it's back to your checkpoint."),
    TRAMPOLINIO("Trampolinio", Material.SLIME_BLOCK, MiniGame.Style.SCORE, 60, 1, Trampolinio::new,
            "Catch as many coins as you can!",
            "First to 40 points wins!"),
    VOLCANO("Volcano", Material.MAGMA_BLOCK, MiniGame.Style.SURVIVE, 0, 1, Volcano::new,
            "Don't take a bath in lava!"),
    WORKSHOP("Workshop", Material.CRAFTING_TABLE, MiniGame.Style.RACE, 90, 1, Workshop::new,
            "Break shelf blocks, smelt, craft, then give it to the Foreman.",
            "First to finish 3 orders wins.");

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
            case CANNON_PAINTING, CHICKEN_RINGS, DIVE, JIGSAW_RUSH, PIG_FISHING, RPG_16, TRAMPOLINIO, VOLCANO -> true;
            default -> false;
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
