package xyz.foldedlettuce.lettucegames.football;

import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * A drone light show over midfield: the fleet lifts off the turf and flies through a football, the team letters, a
 * spinning globe, the score and LETTUCE MC, then bursts apart for the finale.
 */
class DroneAct extends HalftimeAct {
    private static final int FLEET = 96;
    /** how high above the turf the middle of the picture hangs */
    private static final double HEIGHT = 20;

    /** A light color and the concrete that stands in for it without the pack. */
    private record Light(Color color, Material block) {
    }

    private static final Light WHITE = new Light(Color.fromRGB(0xF5F5F5), Material.WHITE_CONCRETE);
    private static final Light GOLD = new Light(Color.fromRGB(0xFFC20E), Material.YELLOW_CONCRETE);
    private static final Light BROWN = new Light(Color.fromRGB(0x8C4A26), Material.BROWN_CONCRETE);
    private static final Light BLUE = new Light(Color.fromRGB(0x4FB3FF), Material.LIGHT_BLUE_CONCRETE);
    private static final Light LETTUCE = new Light(Color.fromRGB(0x7ED957), Material.LIME_CONCRETE);

    private record Spot(double x, double y, double far, Light light) {
    }

    private final List<ItemDisplay> fleet = new ArrayList<>();
    private final Light[] showing = new Light[FLEET];
    private final double cell;
    private final long[] cues;
    private final Random random = new Random();
    private Vector[] burst;
    private int t;

    DroneAct(Ctx c, int length) {
        super(c, length);
        cell = Math.max(1.4, c.field().halfWidth() * 0.06);
        // liftoff, football, letters, globe, score, LETTUCE MC, finale
        double[] at = {0, 0.1, 0.24, 0.38, 0.54, 0.7, 0.86};
        cues = new long[at.length];
        for (int i = 0; i < at.length; i++) cues[i] = Math.round(length * at[i]);
    }

    @Override
    String key() {
        return "drones";
    }

    @Override
    String title() {
        return "§b§lDRONE LIGHT SHOW";
    }

    @Override
    String music() {
        return "minecraft:music_disc.creator";
    }

    private static Light team(Team t) {
        return t == Team.WHIZZERS ? new Light(Color.fromRGB(0x2FBF6A), Material.LIME_CONCRETE)
                : new Light(Color.fromRGB(0xF08A5D), Material.ORANGE_CONCRETE);
    }

    @Override
    void start() {
        // parked in a grid on the turf
        int cols = 12;
        for (int i = 0; i < FLEET; i++) {
            double x = (i % cols - (cols - 1) / 2.0) * 2;
            double far = (i / cols - (FLEET / cols - 1) / 2.0) * 2;
            ItemDisplay d = itemDisplay(at(x, 0.3, far), new org.bukkit.inventory.ItemStack(Material.WHITE_CONCRETE), 0.55f);
            d.setGlowing(true);
            d.setBillboard(Display.Billboard.FIXED);
            fleet.add(d);
            paint(i, WHITE);
        }
    }

    private void paint(int i, Light light) {
        if (light.equals(showing[i])) return;
        showing[i] = light;
        ItemDisplay d = fleet.get(i);
        d.setItemStack(c.dressed() ? tinted(Material.PAPER, "drone", light.color()) : item(light.block(), null));
        d.setTransformation(scaled(c.dressed() ? 1.6f : 0.55f, c.dressed() ? 1.6f : 0.55f, c.dressed() ? 1.6f : 0.55f));
        d.setGlowColorOverride(light.color());
    }

    /** Flies every drone to its spot in a picture over this many ticks. */
    private void fly(List<Spot> picture, int ticks) {
        List<Spot> spots = Glyphs.spread(picture, FLEET);
        for (int i = 0; i < FLEET; i++) {
            Spot s = spots.get(i);
            ItemDisplay d = fleet.get(i);
            if (!d.isValid()) continue;
            d.setTeleportDuration(Math.min(59, ticks));
            d.teleport(at(s.x(), s.y(), s.far()));
            paint(i, s.light());
        }
    }

    /** Pixels of a line of text standing up over midfield, facing the viewers. */
    private List<Spot> words(String text, double scale, double y, java.util.function.IntFunction<Light> colorOf) {
        List<Spot> out = new ArrayList<>();
        for (Glyphs.Px p : Glyphs.text(text)) out.add(new Spot(p.x() * scale, y + p.y() * scale, 0, colorOf.apply(p.ch())));
        return out;
    }

    private List<Spot> grid() {
        List<Spot> out = new ArrayList<>();
        int cols = 16;
        for (int i = 0; i < FLEET; i++) {
            double x = (i % cols - (cols - 1) / 2.0) * cell * 1.3;
            double y = HEIGHT + (i / cols - (FLEET / cols - 1) / 2.0) * cell * 1.3;
            out.add(new Spot(x, y, 0, i % 2 == 0 ? WHITE : BLUE));
        }
        return out;
    }

    private List<Spot> football() {
        List<Spot> out = new ArrayList<>();
        double a = cell * 11, b = cell * 6;
        int rim = 64;
        for (int i = 0; i < rim; i++) {
            double th = Math.PI * 2 * i / rim;
            out.add(new Spot(Math.cos(th) * a, HEIGHT + Math.sin(th) * b, 0, BROWN));
        }
        // the laces: a long stitch with short crossings, and the two stripes
        for (int i = -5; i <= 5; i++) out.add(new Spot(i * cell * 0.9, HEIGHT + cell * 2.2, 0, WHITE));
        for (int i = -2; i <= 2; i++) {
            out.add(new Spot(i * cell * 1.8, HEIGHT + cell * 3.2, 0, WHITE));
            out.add(new Spot(i * cell * 1.8, HEIGHT + cell * 1.2, 0, WHITE));
        }
        for (double y = -0.8; y <= 0.8; y += 0.8) {
            out.add(new Spot(-a * 0.68, HEIGHT + y * b, 0, WHITE));
            out.add(new Spot(a * 0.68, HEIGHT + y * b, 0, WHITE));
        }
        return out;
    }

    private List<Spot> teams() {
        List<Spot> out = new ArrayList<>();
        double s = cell * 1.5;
        // W on the left, C on the right, a small "VS" between
        for (Glyphs.Px p : Glyphs.doubled(Glyphs.text("W"))) out.add(new Spot(-cell * 9 + p.x() * s, HEIGHT + p.y() * s, 0, team(Team.WHIZZERS)));
        for (Glyphs.Px p : Glyphs.doubled(Glyphs.text("C"))) out.add(new Spot(cell * 9 + p.x() * s, HEIGHT + p.y() * s, 0, team(Team.CLAUDES)));
        out.addAll(words("VS", cell * 0.7, HEIGHT - cell, ch -> WHITE));
        return out;
    }

    private List<Spot> score() {
        int w = c.score().get(Team.WHIZZERS), k = c.score().get(Team.CLAUDES);
        String text = w + "-" + k;
        int dash = String.valueOf(w).length();
        return words(text, cell * 1.6, HEIGHT, ch -> ch < dash ? team(Team.WHIZZERS) : ch == dash ? WHITE : team(Team.CLAUDES));
    }

    private List<Spot> lettuce() {
        List<Spot> out = words("LETTUCE", cell * 1.1, HEIGHT + cell * 3.5, ch -> LETTUCE);
        out.addAll(words("MC", cell * 1.1, HEIGHT - cell * 3.5, ch -> GOLD));
        return out;
    }

    /** Points on a ball, turned by "spin", Whizzers on one half and Claudes on the other. */
    private List<Spot> globe(double spin) {
        List<Spot> out = new ArrayList<>();
        double r = cell * 8, golden = Math.PI * (3 - Math.sqrt(5));
        for (int i = 0; i < FLEET; i++) {
            double y = 1 - 2 * (i + 0.5) / FLEET, ring = Math.sqrt(1 - y * y), th = golden * i;
            double x = Math.cos(th) * ring, z = Math.sin(th) * ring;
            double rx = x * Math.cos(spin) - z * Math.sin(spin), rz = x * Math.sin(spin) + z * Math.cos(spin);
            out.add(new Spot(rx * r, HEIGHT + y * r, rz * r, x < 0 ? team(Team.WHIZZERS) : team(Team.CLAUDES)));
        }
        return out;
    }

    @Override
    void tick(int t) {
        this.t = t;
        if (t == 20) {
            sound("block.beacon.activate", 1f, 1.4f);
            fly(grid(), 50);
        }
        if (t == cues[1]) cue(football());
        if (t == cues[2]) cue(teams());
        if (t >= cues[3] && t < cues[4] && (t - cues[3]) % 4 == 0) {
            double spin = (t - cues[3]) * 0.04;
            if (t == cues[3]) cue(globe(spin));
            else fly(globe(spin), 4);
        }
        if (t == cues[4]) cue(score());
        if (t == cues[5]) cue(lettuce());
        if (t == cues[6]) finale();
        if (burst != null && t == cues[6] + 35) land();
        // a slow twinkle while holding a picture
        if (t % 6 == 0 && !fleet.isEmpty() && t > 20) {
            ItemDisplay d = fleet.get(random.nextInt(fleet.size()));
            if (d.isValid()) c.world().spawnParticle(Particle.END_ROD, d.getLocation(), 1, 0.1, 0.1, 0.1, 0.01);
        }
    }

    private void cue(List<Spot> picture) {
        fly(picture, 40);
        sound("block.beacon.power_select", 0.7f, 1.6f);
        if (t > cues[1]) cheer();
    }

    private void finale() {
        burst = new Vector[FLEET];
        for (int i = 0; i < FLEET; i++) {
            ItemDisplay d = fleet.get(i);
            if (!d.isValid()) continue;
            Vector v = new Vector(random.nextGaussian(), random.nextGaussian() * 0.6 + 0.4, random.nextGaussian()).normalize();
            burst[i] = v;
            d.setTeleportDuration(30);
            d.teleport(d.getLocation().add(v.clone().multiply(cell * 10)));
            paint(i, i % 3 == 0 ? GOLD : i % 3 == 1 ? team(Team.WHIZZERS) : team(Team.CLAUDES));
        }
        Location mid = at(0, 0, 0);
        c.fx().fireworks(mid, Team.WHIZZERS, 10);
        c.fx().fireworks(mid, Team.CLAUDES, 10);
        sound("entity.firework_rocket.large_blast", 1f, 0.8f);
        cheer();
    }

    /** Everyone floats back down to the pads. */
    private void land() {
        int cols = 12;
        for (int i = 0; i < FLEET; i++) {
            ItemDisplay d = fleet.get(i);
            if (!d.isValid()) continue;
            double x = (i % cols - (cols - 1) / 2.0) * 2;
            double far = (i / cols - (FLEET / cols - 1) / 2.0) * 2;
            d.setTeleportDuration(59);
            d.teleport(at(x, 0.3, far));
            paint(i, WHITE);
        }
    }
}
