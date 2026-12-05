package xyz.foldedlettuce.lettucegames.football;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.entity.ArmorStand;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.EulerAngle;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;

/**
 * Marching bands: each team's band comes out of its end zone, the two spin in rings at midfield, spell out their team
 * letters on the turf for the people up top, line up facing each other for the leaders, then march off.
 */
class BandAct extends HalftimeAct {
    private static final int PER_BAND = 12;
    private static final double MAX_STEP = 0.5;

    private final List<ArmorStand> whizzers = new ArrayList<>(), claudes = new ArrayList<>();
    private final long marchEnd, ringEnd, letterEnd, lineEnd;
    private List<Glyphs.Px> wLetter, cLetter;
    private int t;

    BandAct(Ctx c, int length) {
        super(c, length);
        marchEnd = Math.round(length * 0.2);
        ringEnd = Math.round(length * 0.42);
        letterEnd = Math.round(length * 0.62);
        lineEnd = Math.round(length * 0.84);
    }

    @Override
    String key() {
        return "bands";
    }

    @Override
    String title() {
        return "§d§lTHE MARCHING BANDS";
    }

    @Override
    String music() {
        return "minecraft:music_disc.pigstep";
    }

    @Override
    double recapAt() {
        return 0.64;
    }

    @Override
    void start() {
        wLetter = Glyphs.spread(Glyphs.text("W"), PER_BAND);
        cLetter = Glyphs.spread(Glyphs.text("C"), PER_BAND);
        for (int i = 0; i < PER_BAND; i++) {
            whizzers.add(member(Team.WHIZZERS, i, march(Team.WHIZZERS, i, -8)));
            claudes.add(member(Team.CLAUDES, i, march(Team.CLAUDES, i, 108)));
        }
    }

    /** Screen x of a yard line. Yard 0 (side 1) is on the viewers' right. */
    private double x(double yard) {
        return -(yard - 50) * c.field().blocksPerYard();
    }

    /** Three rows of four, the front of the column at yard "front". Whizzers come from side 1, Claudes from side 2. */
    private Location march(Team team, int i, double front) {
        int row = i / 4, col = i % 4;
        int dir = team == Team.WHIZZERS ? 1 : -1;
        Location l = at(x(front - dir * row * 4), 0, (-0.6 + col * 0.4) * halfWidth() * 0.7);
        l.setDirection(c.field().axis().multiply(dir));
        return l;
    }

    private ArmorStand member(Team team, int i, Location at) {
        return keep(c.world().spawn(at, ArmorStand.class, s -> {
            s.setMarker(true);
            s.setInvulnerable(true);
            s.setGravity(false);
            s.setArms(true);
            s.setBasePlate(false);
            s.setSilent(true);
            s.getEquipment().setHelmet(c.armor().apply(Material.LEATHER_HELMET, team));
            s.getEquipment().setChestplate(c.armor().apply(Material.LEATHER_CHESTPLATE, team));
            s.getEquipment().setLeggings(c.armor().apply(Material.LEATHER_LEGGINGS, team));
            s.getEquipment().setBoots(c.armor().apply(Material.LEATHER_BOOTS, team));
            s.getEquipment().setItemInMainHand(instrument(team, i));
            for (EquipmentSlot slot : EquipmentSlot.values()) {
                for (ArmorStand.LockType lock : ArmorStand.LockType.values()) {
                    try {
                        s.addEquipmentLock(slot, lock);
                    } catch (IllegalArgumentException ignored) {
                        // slots armor stands don't have
                    }
                }
            }
        }));
    }

    /** Front row: flag, horns. Then drums, then tubas at the back. */
    private ItemStack instrument(Team team, int i) {
        if (i == 1 || i == 2) {
            return item(team == Team.WHIZZERS ? Material.GREEN_BANNER : Material.ORANGE_BANNER, "flag_" + team.key);
        }
        return switch (i / 4) {
            case 0 -> item(Material.GOAT_HORN, "trumpet");
            case 1 -> item(Material.NOTE_BLOCK, "snare");
            default -> item(Material.BELL, "tuba");
        };
    }

    @Override
    void tick(int t) {
        this.t = t;
        if (t < marchEnd) marchIn();
        else if (t < ringEnd) rings();
        else if (t < letterEnd) letters();
        else if (t < lineEnd) lineUp();
        else marchOff();

        if (t == marchEnd) {
            c.fx().fireworks(at(x(0), 0, 0), Team.WHIZZERS, 3);
            c.fx().fireworks(at(x(100), 0, 0), Team.CLAUDES, 3);
            cheer();
        }
        if (t > marchEnd && t < ringEnd && (t - marchEnd) % 50 == 0) {
            boolean w = (t - marchEnd) / 50 % 2 == 0;
            c.fx().fireworks(at(x(w ? 0 : 100), 0, 0), w ? Team.WHIZZERS : Team.CLAUDES, 2);
        }
        if (t == ringEnd + 40) {
            cheer();
            sound("entity.player.levelup", 0.6f, 1.2f);
        }
        if (t == lineEnd) {
            c.fx().fireworks(at(0, 0, 0), Team.WHIZZERS, 8);
            c.fx().fireworks(at(0, 0, 0), Team.CLAUDES, 8);
            cheer();
        }
        // drumline when there's no pack music carrying the beat
        if (!c.dressed() && t < marchEnd) {
            if (t % 10 == 0) sound("block.note_block.basedrum", 1f, 0.8f);
            if (t % 10 == 5) sound("block.note_block.snare", 0.8f, 1f);
        }
    }

    @Override
    int musicStart() {
        // with the pack the march has its own drumline, without it the vanilla disc kicks in at midfield
        return c.dressed() ? 1 : (int) marchEnd;
    }

    private void marchIn() {
        double f = (double) t / marchEnd;
        for (int i = 0; i < PER_BAND; i++) {
            step(whizzers.get(i), march(Team.WHIZZERS, i, -8 + f * 46), true);
            step(claudes.get(i), march(Team.CLAUDES, i, 108 - f * 46), true);
        }
    }

    private void rings() {
        double inner = halfWidth() * 0.32, outer = halfWidth() * 0.62;
        double spin = (t - marchEnd) * 0.05;
        for (int i = 0; i < PER_BAND; i++) {
            double a = Math.PI * 2 * i / PER_BAND;
            step(whizzers.get(i), ring(inner, a + spin, 1), true);
            step(claudes.get(i), ring(outer, a - spin, -1), true);
        }
        if (t % 10 == 0) {
            for (ArmorStand s : all()) c.world().spawnParticle(Particle.NOTE, s.getLocation().add(0, 2.3, 0), 1, 0.2, 0.1, 0.2, 1);
        }
    }

    private Location ring(double radius, double angle, int way) {
        Location l = at(Math.cos(angle) * radius, 0, Math.sin(angle) * radius);
        Vector tangent = right().multiply(-Math.sin(angle) * way).add(far().multiply(Math.cos(angle) * way));
        l.setDirection(tangent);
        return l;
    }

    /** Big team letters on the turf, readable from the viewing box: W on the left, C on the right. */
    private void letters() {
        double cell = Math.max(2.5, halfWidth() * 0.16);
        for (int i = 0; i < PER_BAND; i++) {
            Glyphs.Px w = wLetter.get(i), k = cLetter.get(i);
            step(whizzers.get(i), face(at(-cell * 4 + w.x() * cell, 0, w.y() * cell)), false);
            step(claudes.get(i), face(at(cell * 4 + k.x() * cell, 0, k.y() * cell)), false);
        }
        if (t % 20 == 0) {
            for (ArmorStand s : all()) c.world().spawnParticle(Particle.END_ROD, s.getLocation().add(0, 0.2, 0), 6, 0.4, 0.05, 0.4, 0.01);
        }
    }

    private Location face(Location l) {
        l.setYaw(facingViewers());
        return l;
    }

    /** Both bands across the field near the 45s, facing each other, instruments up. */
    private void lineUp() {
        for (int i = 0; i < PER_BAND; i++) {
            double across = (-0.85 + i * (1.7 / (PER_BAND - 1))) * halfWidth() * 0.8;
            Location w = at(x(56), 0, across), k = at(x(44), 0, across);
            w.setDirection(c.field().axis().multiply(-1));
            k.setDirection(c.field().axis());
            step(whizzers.get(i), w, false);
            step(claudes.get(i), k, false);
        }
        if (t % 30 == 0) {
            for (ArmorStand s : all()) c.world().spawnParticle(Particle.HAPPY_VILLAGER, s.getLocation().add(0, 2.2, 0), 3, 0.3, 0.2, 0.3, 0);
        }
    }

    private void marchOff() {
        double f = Math.min(1, (double) (t - lineEnd) / Math.max(1, length - 10 - lineEnd));
        for (int i = 0; i < PER_BAND; i++) {
            Location w = march(Team.WHIZZERS, i, 46 - f * 56), k = march(Team.CLAUDES, i, 54 + f * 56);
            w.setDirection(c.field().axis().multiply(-1));
            k.setDirection(c.field().axis());
            step(whizzers.get(i), w, true);
            step(claudes.get(i), k, true);
        }
    }

    /** Moves a band member toward its spot, bouncing and swinging while marching, instrument up when standing. */
    private void step(ArmorStand s, Location target, boolean marching) {
        if (!s.isValid()) return;
        Location now = s.getLocation();
        Vector move = target.toVector().subtract(now.toVector()).setY(0);
        double len = move.length();
        if (len > MAX_STEP) move.multiply(MAX_STEP / len);
        boolean walking = marching || len > 0.1;
        Location next = now.clone().add(move);
        next.setY(target.getY() + (walking ? Math.abs(Math.sin(t * 0.3)) * 0.12 : 0));
        if (len > 0.1) next.setDirection(move.clone().normalize());
        else next.setYaw(target.getYaw());
        next.setPitch(0);
        s.teleport(next);
        if (walking) {
            double swing = Math.sin(t * 0.3) * 0.5;
            s.setRightArmPose(new EulerAngle(-0.9 + swing * 0.3, 0, 0));
            s.setLeftArmPose(new EulerAngle(swing, 0, 0));
            s.setLeftLegPose(new EulerAngle(-swing, 0, 0));
            s.setRightLegPose(new EulerAngle(swing, 0, 0));
        } else {
            double wave = Math.sin(t * 0.25) * 0.2;
            s.setRightArmPose(new EulerAngle(-2.6 + wave, 0, 0.1));
            s.setLeftArmPose(new EulerAngle(-2.6 - wave, 0, -0.1));
            s.setLeftLegPose(EulerAngle.ZERO);
            s.setRightLegPose(EulerAngle.ZERO);
        }
    }

    private List<ArmorStand> all() {
        List<ArmorStand> out = new ArrayList<>(whizzers);
        out.addAll(claudes);
        return out;
    }

    @Override
    void stop() {
        super.stop();
        whizzers.clear();
        claudes.clear();
    }
}
