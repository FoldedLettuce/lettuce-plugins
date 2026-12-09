package xyz.foldedlettuce.lettucegames.football;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Display;
import org.bukkit.entity.TextDisplay;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

/**
 * The big hologram scoreboard floating over midfield: a single text display that turns to face whoever is looking
 * (staying upright), so it reads from both sidelines and needs no resource pack. Height and size come from
 * football.scoreboard.height and football.scoreboard.scale in config.yml.
 */
final class StadiumBoard {
    private final Location at;
    private final float scale;
    private TextDisplay display;
    private String last = "";

    StadiumBoard(Location at, float scale) {
        this.at = at;
        this.scale = scale;
    }

    /** Shows this text, bringing the board back if it was hidden. */
    void update(String text) {
        World w = at.getWorld();
        if (w == null) return;
        if (display == null || !display.isValid()) {
            display = w.spawn(at, TextDisplay.class, d -> {
                d.setPersistent(false);
                d.setBillboard(Display.Billboard.VERTICAL);
                d.setAlignment(TextDisplay.TextAlignment.CENTER);
                d.setLineWidth(1000);
                d.setDefaultBackground(false);
                d.setBackgroundColor(Color.fromARGB(170, 0, 0, 0));
                d.setSeeThrough(false);
                d.setShadowed(true);
                d.setBrightness(new Display.Brightness(15, 15));
                // client side culling distance is 64 blocks times this, the far end zone is a long way off
                d.setViewRange(4f);
                d.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(scale, scale, scale),
                        new AxisAngle4f()));
                d.setText("");
            });
            last = "";
        }
        if (!text.equals(last)) {
            display.setText(text);
            last = text;
        }
    }

    /** Takes it down (halftime shows use the sky). The next update puts it back. */
    void hide() {
        remove();
    }

    void remove() {
        if (display != null) display.remove();
        display = null;
        last = "";
    }
}
