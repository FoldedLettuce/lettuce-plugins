package xyz.foldedlettuce.lettucegames.football;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.DyedItemColor;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Supplier;

/**
 * One kind of halftime show. {@link HalftimeShow} handles the viewing box, music and leaders, an act just puts on the
 * show at midfield for {@code length} ticks.
 *
 * Acts work in "screen" coordinates as seen from the viewing box: x to the viewers' right, y up, and "far" away from
 * them across the field. (0, 0, 0) is the middle of the 50 on the turf.
 */
abstract class HalftimeAct {
    /** Everything an act can use. */
    record Ctx(World world, Field field, FootballShow fx, boolean dressed, BiFunction<Material, Team, ItemStack> armor,
               Supplier<List<Player>> viewers, Map<Team, Integer> score, Map<java.util.UUID, Team> teams, Team sideA, Team sideB, Location view) {
    }

    final Ctx c;
    final int length;
    private final List<Entity> spawned = new ArrayList<>();

    HalftimeAct(Ctx c, int length) {
        this.c = c;
        this.length = length;
    }

    /** Short name used in config and commands. */
    abstract String key();

    /** Shown in the title when the show starts. */
    abstract String title();

    /** Sound from the football pack, played when everyone has it. */
    String packMusic() {
        return "lettuce:football.halftime_" + key();
    }

    /** Vanilla fallback when someone doesn't have the pack. */
    abstract String music();

    /** Tick the music starts on. */
    int musicStart() {
        return 1;
    }

    /** Fraction of the show (0 to 1) where the first-half leaders go up. */
    double recapAt() {
        return 0.7;
    }

    abstract void start();

    abstract void tick(int t);

    void stop() {
        spawned.forEach(Entity::remove);
        spawned.clear();
    }

    // ------------------------------------------------------------------ places

    Vector right() {
        return c.field().axis().multiply(-1);
    }

    Vector far() {
        return c.field().side();
    }

    /** A spot in screen coordinates. */
    Location at(double x, double y, double far) {
        Location l = c.field().mid(c.world()).add(right().multiply(x)).add(far().multiply(far)).add(0, y, 0);
        l.setDirection(c.view().toVector().subtract(l.toVector()).setY(0));
        l.setPitch(0);
        return l;
    }

    /** Yaw that faces the viewers. */
    float facingViewers() {
        return at(0, 0, 0).getYaw();
    }

    double halfWidth() {
        return c.field().halfWidth();
    }

    // ------------------------------------------------------------------ things

    <T extends Entity> T keep(T e) {
        e.setPersistent(false);
        spawned.add(e);
        return e;
    }

    ItemStack item(Material vanilla, String model) {
        ItemStack it = new ItemStack(vanilla);
        return c.dressed() && model != null ? FootballPack.model(it, model) : it;
    }

    /** A pack item tinted to a color, for models with a dyed layer. */
    ItemStack tinted(Material vanilla, String model, Color color) {
        ItemStack it = item(vanilla, model);
        if (c.dressed()) it.setData(DataComponentTypes.DYED_COLOR, DyedItemColor.dyedItemColor().color(color).build());
        return it;
    }

    ItemDisplay itemDisplay(Location at, ItemStack it, float scale) {
        return keep(c.world().spawn(at, ItemDisplay.class, d -> {
            d.setItemStack(it);
            d.setBrightness(new Display.Brightness(15, 15));
            d.setTransformation(scaled(scale, scale, scale));
            d.setViewRange(4f);
        }));
    }

    BlockDisplay blockDisplay(Location at, BlockData block, Transformation shape) {
        return keep(c.world().spawn(at, BlockDisplay.class, d -> {
            d.setBlock(block);
            d.setTransformation(shape);
            d.setViewRange(4f);
        }));
    }

    TextDisplay text(Location at, String text, float scale, Color background) {
        return keep(c.world().spawn(at, TextDisplay.class, d -> {
            d.setText(text);
            d.setBillboard(Display.Billboard.FIXED);
            d.setBackgroundColor(background);
            d.setBrightness(new Display.Brightness(15, 15));
            d.setTransformation(scaled(scale, scale, scale));
            d.setAlignment(TextDisplay.TextAlignment.CENTER);
            d.setViewRange(4f);
        }));
    }

    static Transformation scaled(float x, float y, float z) {
        return new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(x, y, z), new Quaternionf());
    }

    /** A box of the given size, its bottom centre at the entity, turned by yaw degrees and tipped by pitch. */
    static Transformation box(float w, float h, float d, float pitchDeg, float rollDeg) {
        Quaternionf turn = new Quaternionf().rotateX((float) Math.toRadians(pitchDeg)).rotateZ((float) Math.toRadians(rollDeg));
        Vector3f shift = new Vector3f(-w / 2, 0, -d / 2);
        turn.transform(shift);
        return new Transformation(shift, turn, new Vector3f(w, h, d), new Quaternionf());
    }

    static Quaternionf angle(float radians, float x, float y, float z) {
        return new Quaternionf(new AxisAngle4f(radians, x, y, z));
    }

    // ------------------------------------------------------------------ sound

    void sound(String key, float volume, float pitch) {
        String k = key.contains(":") ? key : "minecraft:" + key;
        for (Player p : c.viewers().get()) p.playSound(p.getLocation(), k, volume, pitch);
    }

    void cheer() {
        if (c.dressed()) sound("lettuce:football.crowd", 1f, 1f);
        sound("entity.villager.celebrate", 0.8f, 1f);
    }

    static int rgb(Team t) {
        return t.dye;
    }
}
