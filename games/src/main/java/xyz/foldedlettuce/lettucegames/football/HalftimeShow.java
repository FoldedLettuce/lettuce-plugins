package xyz.foldedlettuce.lettucegames.football;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.EulerAngle;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Supplier;

/**
 * The halftime show: each team's marching band comes out of its end zone behind a drumline, meets at midfield, spins in
 * two rings while the music kicks in and fireworks go off, lines up for the first-half leaders, then marches off under a
 * fireworks finale. Purely for looks, nothing in it touches the game.
 *
 * The timeline stretches to fit however long halftime is set to.
 */
class HalftimeShow {
    private static final int PER_BAND = 8;
    private static final double MAX_STEP = 0.45;

    private final FootballShow show;
    private final Field field;
    private final World world;
    private final Supplier<List<Player>> viewers;
    private final int length;
    private final String music;
    private final Runnable recap;
    private final List<ArmorStand> whizzers = new ArrayList<>(), claudes = new ArrayList<>();
    private final long marchEnd, ringEnd, lineEnd, finale;
    private int t;
    private boolean musicOn, done;

    /**
     * @param length how long halftime lasts, in ticks
     * @param armor  makes a team's uniform piece
     * @param recap  posts the first-half leaders, called once when the bands line up
     */
    HalftimeShow(FootballShow show, Field field, World world, Supplier<List<Player>> viewers, int length, String music,
                 BiFunction<Material, Team, ItemStack> armor, Runnable recap) {
        this.show = show;
        this.field = field;
        this.world = world;
        this.viewers = viewers;
        this.length = length;
        this.music = music == null || music.isBlank() ? "" : (music.contains(":") ? music : "minecraft:" + music);
        this.recap = recap;
        marchEnd = Math.round(length * 0.28);
        ringEnd = Math.round(length * 0.62);
        lineEnd = Math.round(length * 0.84);
        finale = lineEnd;
        for (int i = 0; i < PER_BAND; i++) {
            whizzers.add(member(Team.WHIZZERS, i, armor, start(Team.WHIZZERS, i)));
            claudes.add(member(Team.CLAUDES, i, armor, start(Team.CLAUDES, i)));
        }
    }

    // ------------------------------------------------------------------ setup

    /** Bands start at the back of their own end zone: Whizzers on side 1, Claudes on side 2. */
    private Location start(Team team, int i) {
        return march(team, i, team == Team.WHIZZERS ? -6 : 106);
    }

    /** Two columns of four, the front of the column at yard "front". */
    private Location march(Team team, int i, double front) {
        int row = i / 4, col = i % 4;
        double across = -0.6 + col * 0.4;
        int dir = team == Team.WHIZZERS ? 1 : -1;
        return field.at(world, front - dir * row * 4, across, dir);
    }

    private ArmorStand member(Team team, int i, BiFunction<Material, Team, ItemStack> armor, Location at) {
        return world.spawn(at, ArmorStand.class, s -> {
            s.setPersistent(false);
            s.setMarker(true);
            s.setInvulnerable(true);
            s.setGravity(false);
            s.setArms(true);
            s.setBasePlate(false);
            s.setSilent(true);
            s.setCustomNameVisible(false);
            s.getEquipment().setHelmet(armor.apply(Material.LEATHER_HELMET, team));
            s.getEquipment().setChestplate(armor.apply(Material.LEATHER_CHESTPLATE, team));
            s.getEquipment().setLeggings(armor.apply(Material.LEATHER_LEGGINGS, team));
            s.getEquipment().setBoots(armor.apply(Material.LEATHER_BOOTS, team));
            s.getEquipment().setItemInMainHand(new ItemStack(instrument(team, i)));
            for (EquipmentSlot slot : EquipmentSlot.values()) {
                for (ArmorStand.LockType lock : ArmorStand.LockType.values()) {
                    try {
                        s.addEquipmentLock(slot, lock);
                    } catch (IllegalArgumentException ignored) {
                        // body and saddle slots don't exist on armor stands
                    }
                }
            }
        });
    }

    /** Front two carry the team flag, then horns, drums and bells. */
    private Material instrument(Team team, int i) {
        if (i == 1 || i == 2) return team == Team.WHIZZERS ? Material.GREEN_BANNER : Material.ORANGE_BANNER;
        return switch (i % 4) {
            case 0 -> Material.GOAT_HORN;
            case 3 -> Material.BELL;
            default -> Material.NOTE_BLOCK;
        };
    }

    // ------------------------------------------------------------------ running

    boolean done() {
        return done;
    }

    /** One tick of the show. */
    void tick() {
        if (done) return;
        t++;
        if (t == 40) {
            for (Player p : viewers.get()) p.sendTitle("§d§lHALFTIME SHOW", "§7The bands are taking the field", 5, 50, 10);
        }
        if (t < marchEnd) marchIn();
        else if (t < ringEnd) rings();
        else if (t < lineEnd) lineUp();
        else marchOff();

        if (t == marchEnd) {
            startMusic();
            show.fireworks(field.at(world, 0, 0, 1), Team.WHIZZERS, 3);
            show.fireworks(field.at(world, 100, 0, 1), Team.CLAUDES, 3);
            sound("entity.firework_rocket.large_blast", 1f, 0.8f);
        }
        if (t > marchEnd && t < ringEnd && (t - marchEnd) % 50 == 0) {
            boolean w = (t - marchEnd) / 50 % 2 == 0;
            show.fireworks(field.at(world, w ? 0 : 100, 0, 1), w ? Team.WHIZZERS : Team.CLAUDES, 2);
        }
        if (t == ringEnd) recap.run();
        if (t == finale) {
            show.fireworks(field.at(world, 50, 0, 1), Team.WHIZZERS, 8);
            show.fireworks(field.at(world, 50, 0, 1), Team.CLAUDES, 8);
            show.fireworks(field.at(world, 0, 0, 1), Team.WHIZZERS, 4);
            show.fireworks(field.at(world, 100, 0, 1), Team.CLAUDES, 4);
            sound("entity.villager.celebrate", 1f, 1f);
            sound("entity.player.levelup", 0.8f, 0.8f);
        }
        if (t >= length - 10) stop();
    }

    /** Drumline: bass on the beat, snare in between, a cymbal-ish crash every bar. */
    private void drums() {
        if (t % 10 == 0) sound("block.note_block.basedrum", 1f, 0.8f);
        if (t % 10 == 5) sound("block.note_block.snare", 0.8f, 1f);
        if (t % 40 == 0) sound("block.note_block.hat", 1f, 0.6f);
    }

    private void marchIn() {
        drums();
        double f = (double) t / marchEnd;
        for (int i = 0; i < PER_BAND; i++) {
            step(whizzers.get(i), march(Team.WHIZZERS, i, -6 + f * 46), true);
            step(claudes.get(i), march(Team.CLAUDES, i, 106 - f * 46), true);
        }
    }

    /** Whizzers in an inner ring and Claudes in an outer one, spinning opposite ways around midfield. */
    private void rings() {
        Location mid = field.at(world, 50, 0, 1);
        double inner = field.at(world, 50, 0.35, 1).distance(mid);
        double outer = field.at(world, 50, 0.8, 1).distance(mid);
        double spin = (t - marchEnd) * 0.05;
        for (int i = 0; i < PER_BAND; i++) {
            double a = Math.PI * 2 * i / PER_BAND;
            step(whizzers.get(i), ring(mid, inner, a + spin, 1), true);
            step(claudes.get(i), ring(mid, outer, a - spin, -1), true);
        }
        if (t % 10 == 0) {
            for (ArmorStand s : all()) {
                world.spawnParticle(Particle.NOTE, s.getLocation().add(0, 2.3, 0), 1, 0.2, 0.1, 0.2, 1);
            }
        }
        if (t % 20 == 0) world.spawnParticle(Particle.FIREWORK, mid.clone().add(0, 1, 0), 30, outer * 0.6, 0.5, outer * 0.6, 0.05);
    }

    private Location ring(Location mid, double radius, double angle, int way) {
        Location l = mid.clone().add(Math.cos(angle) * radius, 0, Math.sin(angle) * radius);
        // face along the circle
        l.setDirection(new Vector(-Math.sin(angle) * way, 0, Math.cos(angle) * way));
        return l;
    }

    /** Both bands across the field at the 40s, facing midfield, instruments up. */
    private void lineUp() {
        for (int i = 0; i < PER_BAND; i++) {
            double across = -0.85 + i * (1.7 / (PER_BAND - 1));
            step(whizzers.get(i), field.at(world, 42, across, 1), false);
            step(claudes.get(i), field.at(world, 58, across, -1), false);
        }
        if (t % 30 == 0) {
            for (ArmorStand s : all()) {
                world.spawnParticle(Particle.HAPPY_VILLAGER, s.getLocation().add(0, 2.2, 0), 3, 0.3, 0.2, 0.3, 0);
            }
        }
    }

    private void marchOff() {
        double f = Math.min(1, (double) (t - lineEnd) / Math.max(1, length - 10 - lineEnd));
        for (int i = 0; i < PER_BAND; i++) {
            step(whizzers.get(i), march(Team.WHIZZERS, i, 40 - f * 46), true);
            step(claudes.get(i), march(Team.CLAUDES, i, 60 + f * 46), true);
        }
    }

    /** Moves a band member toward its spot, with a little bounce and arm swing while marching. */
    private void step(ArmorStand s, Location target, boolean marching) {
        if (!s.isValid()) return;
        Location at = s.getLocation();
        Vector move = target.toVector().subtract(at.toVector()).setY(0);
        double len = move.length();
        if (len > MAX_STEP) move.multiply(MAX_STEP / len);
        Location next = at.clone().add(move);
        next.setY(target.getY() + (marching ? Math.abs(Math.sin(t * 0.3)) * 0.12 : 0));
        if (len > 0.05 && marching) next.setDirection(move.clone().normalize());
        else next.setYaw(target.getYaw());
        next.setPitch(0);
        s.teleport(next);
        if (marching) {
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

    private void sound(String key, float volume, float pitch) {
        for (Player p : viewers.get()) p.playSound(p.getLocation(), "minecraft:" + key, volume, pitch);
    }

    private void startMusic() {
        if (music.isEmpty()) return;
        musicOn = true;
        // attached to each player so it doesn't fade as they walk around the field
        for (Player p : viewers.get()) p.playSound(p, music, SoundCategory.RECORDS, 1f, 1f);
    }

    /** Clears the bands and cuts the music. Safe to call more than once. */
    void stop() {
        if (done) return;
        done = true;
        all().forEach(ArmorStand::remove);
        whizzers.clear();
        claudes.clear();
        if (musicOn) for (Player p : viewers.get()) p.stopSound(music, SoundCategory.RECORDS);
    }
}
