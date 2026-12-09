package xyz.foldedlettuce.lettucegames.baseball;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Display;
import org.bukkit.entity.TextDisplay;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

/**
 * The big scoreboard wall at the back of the stadium, drawn with two text displays so it needs no resource pack:
 * a large one for the score, inning and count, and a smaller one under it for who's batting and pitching.
 * Sizes come from baseball.board-score-scale and baseball.board-info-scale in config.yml.
 */
final class ScoreBoard {
    private final TextDisplay score;
    private final TextDisplay info;
    private String lastScore = "", lastInfo = "";

    ScoreBoard(World w, BaseballMaps.BoardSpot b, float scoreScale, float infoScale) {
        // text sits on top of its spot, so the score goes just above the middle of the wall and the info below it
        Location above = new Location(w, b.x(), b.y() - b.height() * 0.05, b.z());
        Location below = new Location(w, b.x(), b.y() - b.height() * 0.38, b.z());
        score = make(w, above, b.yaw(), scoreScale);
        info = make(w, below, b.yaw(), infoScale);
    }

    private static TextDisplay make(World w, Location at, float yaw, float scale) {
        TextDisplay d = w.spawn(at, TextDisplay.class);
        d.setPersistent(false);
        d.setBillboard(Display.Billboard.FIXED);
        d.setRotation(yaw, 0f);
        d.setAlignment(TextDisplay.TextAlignment.CENTER);
        d.setLineWidth(1000);
        d.setDefaultBackground(false);
        d.setBackgroundColor(Color.fromARGB(150, 0, 0, 0));
        d.setSeeThrough(false);
        d.setBrightness(new Display.Brightness(15, 15));
        // client side culling distance is 64 blocks times this, the field is a long way from the wall
        d.setViewRange(4f);
        d.setTransformation(new Transformation(new Vector3f(0, 0, 0), new AxisAngle4f(), new Vector3f(scale, scale, scale),
                new AxisAngle4f()));
        d.setText("");
        return d;
    }

    void update(String scoreText, String infoText) {
        if (!scoreText.equals(lastScore)) {
            score.setText(scoreText);
            lastScore = scoreText;
        }
        if (!infoText.equals(lastInfo)) {
            info.setText(infoText);
            lastInfo = infoText;
        }
    }

    void remove() {
        score.remove();
        info.remove();
    }
}
