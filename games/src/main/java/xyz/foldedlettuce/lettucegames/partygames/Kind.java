package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Material;

import java.util.Locale;

/** Every Party Games minigame, the same 26 Hypixel has. */
public enum Kind {
    ANIMAL_SLAUGHTER("Animal Slaughter", Material.PORKCHOP, MiniGame.Style.SCORE, 60, 1, AnimalSlaughter::new,
            "Chickens take 1 hit (1 point), pigs 2 (3), cows 3 (5).",
            "§c-50% §7animals halve your points!"),
    ANVIL_SPLEEF("Anvil Spleef", Material.ANVIL, MiniGame.Style.SURVIVE, 120, 1, AnvilSpleef::new,
            "Anvils rain down and smash the floor.", "Don't get crushed or fall. Last one standing wins."),
    AVALANCHE("Avalanche", Material.SNOW_BLOCK, MiniGame.Style.SURVIVE, 130, 1, Avalanche::new,
            "Snowballs pour down in waves. Get under a slab.",
            "Fewer slabs and less time each wave. Survive 14 waves."),
    BOMBARDMENT("Bombardment", Material.FIRE_CHARGE, MiniGame.Style.SURVIVE, 120, 1, Bombardment::new,
            "The airship fires cannonballs at the deck.", "Don't get knocked into the sea. Sudden death at 1:00."),
    CANNON_PAINTING("Cannon Painting", Material.EGG, MiniGame.Style.SCORE, 30, 1, CannonPainting::new,
            "Throw eggs at the canvas to paint it.", "Most of the canvas in your color wins."),
    CHICKEN_RINGS("Chicken Rings", Material.FEATHER, MiniGame.Style.RACE, 120, 1, ChickenRings::new,
            "Fly with A/D, W or jump to climb, S to dive.",
            "Each ring speeds you up, a miss resets it."),
    DIVE("Dive", Material.WATER_BUCKET, MiniGame.Style.SCORE, 60, 1, Dive::new,
            "Jump into the pool. Where you land turns your color.", "Land on color and it doesn't count."),
    FIRE_LEAPERS("Fire Leapers", Material.BLAZE_POWDER, MiniGame.Style.SURVIVE, 150, 1, FireLeapers::new,
            "Lines of smoke race down the beam. Jump them.",
            "Don't fall in the lava. Survive 50 waves to tie for first."),
    FROZEN_FLOOR("Frozen Floor", Material.PACKED_ICE, MiniGame.Style.SURVIVE, 120, 1, FrozenFloor::new,
            "The ice is melting. Knock others off with snowballs.", "Last one on the ice wins."),
    HIGH_GROUND("High Ground", Material.RED_CONCRETE, MiniGame.Style.SCORE, 60, 1, HighGround::new,
            "Stand on red for a point every second.", "Smack people off with your knockback fish."),
    HOE_HOE_HOE("Hoe Hoe Hoe", Material.GOLDEN_HOE, MiniGame.Style.SCORE, 60, 1, HoeHoeHoe::new,
            "Right-click ground next to your color to claim it.",
            "Claimed land can't be taken. Most land wins."),
    JIGSAW_RUSH("Jigsaw Rush", Material.ORANGE_WOOL, MiniGame.Style.RACE, 120, 1, JigsawRush::new,
            "Copy the picture on the right onto the board on the left.",
            "Left-click a block to take it back. 3 puzzles."),
    JUNGLE_JUMP("Jungle Jump", Material.JUNGLE_LOG, MiniGame.Style.RACE, 90, 1, (g, x, y, z) -> new Parkour(g, x, y, z, false),
            "Parkour across the jungle.", "Fall in the water and it's back to your checkpoint."),
    LAB_ESCAPE("Lab Escape", Material.CAKE, MiniGame.Style.RACE, 135, 1, LabEscape::new,
            "Dig down to the cake with the right tools.", "Shovel for dirt, pickaxe for stone, axe for wood."),
    LAWN_MOOWER("Lawn Moower", Material.SHORT_GRASS, MiniGame.Style.SCORE, 60, 1, LawnMoower::new,
            "Ride your cow and punch the tall grass.",
            "Hold W to go faster. Most grass wins."),
    MINECART_RACING("Minecart Racing", Material.MINECART, MiniGame.Style.RACE, 120, 1, MinecartRacing::new,
            "Shoot wool of your color to speed up your cart.",
            "First cart to the end of the tunnel wins."),
    PIG_FISHING("Pig Fishing", Material.FISHING_ROD, MiniGame.Style.SCORE, 75, 1, PigFishing::new,
            "Hook a pig and reel it into your goal below your dock.",
            "§dSuper Bacon §7puts pistons over everyone else's goal."),
    PIG_JOUSTING("Pig Jousting", Material.CARROT_ON_A_STICK, MiniGame.Style.SURVIVE, 90, 2, PigJousting::new,
            "Ride your pig and knock out everyone else.", "Kills heal you. Deathmatch at 1:00."),
    RPG_16("RPG-16", Material.PIG_SPAWN_EGG, MiniGame.Style.SCORE, 60, 2, Rpg16::new,
            "Right-click to fire a pig rocket, steer it by looking.", "Double jump to dodge. 3 hits and you respawn."),
    SHOOTING_RANGE("Shooting Range", Material.BOW, MiniGame.Style.SCORE, 120, 1, ShootingRange::new,
            "Shoot: zombie 1, skeleton 2, gold zombie 3, gold skeleton 5.",
            "TNT zombies give 2 exploding arrows. Most points wins."),
    SPIDER_MAZE("Spider Maze", Material.COBWEB, MiniGame.Style.RACE, 120, 1, SpiderMaze::new,
            "Race through the maze to the tower in the middle.",
            "Spiders chase you. Three bites and you're out."),
    SUPER_SHEEP("Super Sheep", Material.WHITE_WOOL, MiniGame.Style.SURVIVE, 120, 1, SuperSheep::new,
            "Your sheep leaves a fading glass trail. Steer by looking.",
            "Don't hit walls, the pillar or trails. Hold W to boost."),
    THE_FLOOR_IS_LAVA("The Floor Is Lava", Material.LAVA_BUCKET, MiniGame.Style.RACE, 90, 1, (g, x, y, z) -> new Parkour(g, x, y, z, true),
            "Parkour across the stone over the lava.", "Fall and it's back to your checkpoint."),
    TRAMPOLINIO("Trampolinio", Material.SLIME_BLOCK, MiniGame.Style.SCORE, 60, 1, Trampolinio::new,
            "Bounce and grab coins: green 1, yellow 3, red 10.",
            "Hit the BOOST block to fly high. First to 40."),
    VOLCANO("Volcano", Material.MAGMA_BLOCK, MiniGame.Style.SURVIVE, 120, 1, Volcano::new,
            "The wool melts wherever anyone stands.", "Keep moving. Last one out of the lava wins."),
    WORKSHOP("Workshop", Material.CRAFTING_TABLE, MiniGame.Style.RACE, 150, 1, Workshop::new,
            "Break shelf blocks, smelt, craft, then give it to the Foreman.",
            "First to finish 5 orders wins.");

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

    public static Kind find(String s) {
        String k = s.toLowerCase(Locale.ROOT).replace("-", "_").replace(" ", "_");
        for (Kind kind : values()) {
            if (kind.id().equals(k) || kind.id().replace("_", "").equals(k.replace("_", ""))) return kind;
        }
        return null;
    }
}
