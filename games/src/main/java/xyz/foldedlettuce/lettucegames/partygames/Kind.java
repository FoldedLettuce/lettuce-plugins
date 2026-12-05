package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Material;

import java.util.Locale;

/** Every Party Games minigame, the same 26 Hypixel has. */
public enum Kind {
    ANIMAL_SLAUGHTER("Animal Slaughter", Material.PORKCHOP, MiniGame.Style.SCORE, 60, 1, AnimalSlaughter::new,
            "Kill chickens (1), pigs (3) and cows (5).", "§c-50% §7animals halve your points!"),
    ANVIL_SPLEEF("Anvil Spleef", Material.ANVIL, MiniGame.Style.SURVIVE, 120, 1, AnvilSpleef::new,
            "Anvils rain down and smash the floor.", "Don't get crushed or fall. Last one standing wins."),
    AVALANCHE("Avalanche", Material.SNOW_BLOCK, MiniGame.Style.SURVIVE, 180, 1, Avalanche::new,
            "Get under a slab before the snow falls.", "There's one fewer spot than players. Survive 14 waves."),
    BOMBARDMENT("Bombardment", Material.FIRE_CHARGE, MiniGame.Style.SURVIVE, 120, 1, Bombardment::new,
            "The airship fires cannonballs at the deck.", "Don't get knocked into the sea. Sudden death at 1:00."),
    CANNON_PAINTING("Cannon Painting", Material.EGG, MiniGame.Style.SCORE, 60, 1, CannonPainting::new,
            "Throw eggs at the canvas to paint it.", "Most of the canvas in your color wins."),
    CHICKEN_RINGS("Chicken Rings", Material.FEATHER, MiniGame.Style.RACE, 90, 1, ChickenRings::new,
            "Fly your chicken through the rings by looking.", "Each ring speeds you up, a miss resets it."),
    DIVE("Dive", Material.WATER_BUCKET, MiniGame.Style.SCORE, 60, 1, Dive::new,
            "Jump into the pool. Where you land turns your color.", "Land on color and it doesn't count."),
    FIRE_LEAPERS("Fire Leapers", Material.BLAZE_POWDER, MiniGame.Style.SURVIVE, 150, 1, FireLeapers::new,
            "Lines of fire sweep the floor, faster every wave.", "Jump over them. Survive 50 waves to tie for first."),
    FROZEN_FLOOR("Frozen Floor", Material.PACKED_ICE, MiniGame.Style.SURVIVE, 120, 1, FrozenFloor::new,
            "The ice is melting. Knock others off with snowballs.", "Last one on the ice wins."),
    HIGH_GROUND("High Ground", Material.RED_CONCRETE, MiniGame.Style.SCORE, 60, 1, HighGround::new,
            "Stand on red for a point every second.", "Smack people off with your knockback fish."),
    HOE_HOE_HOE("Hoe Hoe Hoe", Material.GOLDEN_HOE, MiniGame.Style.SCORE, 60, 1, HoeHoeHoe::new,
            "Walk or hoe grass to claim it in your color.", "New blocks must touch your color. Most land wins."),
    JIGSAW_RUSH("Jigsaw Rush", Material.ORANGE_WOOL, MiniGame.Style.RACE, 120, 1, JigsawRush::new,
            "Copy the picture above onto your 3x3 board.", "Left-click a block to take it back. 3 puzzles."),
    JUNGLE_JUMP("Jungle Jump", Material.JUNGLE_LOG, MiniGame.Style.RACE, 120, 1, (g, x, y, z) -> new Parkour(g, x, y, z, false),
            "Parkour across the jungle.", "Fall in the water and it's back to your checkpoint."),
    LAB_ESCAPE("Lab Escape", Material.CAKE, MiniGame.Style.RACE, 135, 1, LabEscape::new,
            "Dig down to the cake with the right tools.", "Shovel for dirt, pickaxe for stone, axe for wood."),
    LAWN_MOOWER("Lawn Moower", Material.SHORT_GRASS, MiniGame.Style.SCORE, 60, 1, LawnMoower::new,
            "Ride your cow over the grass to mow it.", "Steer by looking. Most grass wins."),
    MINECART_RACING("Minecart Racing", Material.MINECART, MiniGame.Style.RACE, 120, 1, MinecartRacing::new,
            "Shoot wool of your color to speed up your cart.", "Hitting someone else's color speeds them up!"),
    PIG_FISHING("Pig Fishing", Material.FISHING_ROD, MiniGame.Style.SCORE, 90, 1, PigFishing::new,
            "Hook pigs and reel them into the pit in front of you.", "§dSuper Bacon §7raises pistons around everyone else's pit."),
    PIG_JOUSTING("Pig Jousting", Material.CARROT_ON_A_STICK, MiniGame.Style.SURVIVE, 120, 2, PigJousting::new,
            "Ride your pig and knock out everyone else.", "Kills heal you. Deathmatch at 1:00."),
    RPG_16("RPG-16", Material.PIG_SPAWN_EGG, MiniGame.Style.SCORE, 90, 2, Rpg16::new,
            "Right-click to fire a pig rocket, steer it by looking.", "Double jump to dodge. 3 hits and you respawn."),
    SHOOTING_RANGE("Shooting Range", Material.BOW, MiniGame.Style.SCORE, 120, 1, ShootingRange::new,
            "Shoot: zombie 1, skeleton 2, gold zombie 10, gold skeleton 20.", "TNT zombies give 2 exploding arrows. First to 60."),
    SPIDER_MAZE("Spider Maze", Material.COBWEB, MiniGame.Style.RACE, 120, 1, SpiderMaze::new,
            "Find your way to the tower in the middle.", "Spiders slow you down."),
    SUPER_SHEEP("Super Sheep", Material.WHITE_WOOL, MiniGame.Style.SURVIVE, 120, 1, SuperSheep::new,
            "Your sheep leaves a fading glass trail. Steer by looking.", "Don't hit walls, the pillar or trails. Right-click for gas."),
    THE_FLOOR_IS_LAVA("The Floor Is Lava", Material.LAVA_BUCKET, MiniGame.Style.RACE, 120, 1, (g, x, y, z) -> new Parkour(g, x, y, z, true),
            "Parkour across the stone over the lava.", "Fall and it's back to your checkpoint."),
    TRAMPOLINIO("Trampolinio", Material.SLIME_BLOCK, MiniGame.Style.SCORE, 60, 1, Trampolinio::new,
            "Bounce and grab coins: green 1, gold 3, red 10.", "Redstone pads launch you. First to 40."),
    VOLCANO("Volcano", Material.MAGMA_BLOCK, MiniGame.Style.SURVIVE, 150, 1, Volcano::new,
            "The wool melts wherever anyone stands.", "Keep moving. Last one out of the lava wins."),
    WORKSHOP("Workshop", Material.CRAFTING_TABLE, MiniGame.Style.RACE, 150, 1, Workshop::new,
            "Click the shelves for materials, craft what's asked.", "First to finish 5 orders wins.");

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
