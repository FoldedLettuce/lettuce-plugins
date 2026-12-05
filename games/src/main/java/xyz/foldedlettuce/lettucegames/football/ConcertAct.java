package xyz.foldedlettuce.lettucegames.football;

import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.util.EulerAngle;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A stadium concert: a stage goes up at midfield with a big screen, speaker stacks and a lighting rig, and the players
 * themselves (well, look-alikes in their uniforms) perform. Lights sweep, flames and fireworks go off on the beat.
 * The pack's track runs at 120 BPM, a beat every 10 ticks, so the effects land with it.
 */
class ConcertAct extends HalftimeAct {
    private static final int BEAT = 10;
    /** stage front edge, how deep, how wide */
    private static final double FRONT = -2, DEPTH = 10, DECK = 1.2;

    private record Beam(BlockDisplay display, float phase, int index) {
    }

    private final List<Beam> beams = new ArrayList<>();
    private final List<ArmorStand> band = new ArrayList<>();
    private final List<Location> homes = new ArrayList<>();
    private final double width;
    private TextDisplay screen;
    private int t;

    ConcertAct(Ctx c, int length) {
        super(c, length);
        width = Math.min(26, Math.max(16, c.field().halfWidth() * 0.9));
    }

    @Override
    String key() {
        return "concert";
    }

    @Override
    String title() {
        return "§6§lHALFTIME CONCERT";
    }

    @Override
    String music() {
        return "minecraft:music_disc.otherside";
    }

    // ------------------------------------------------------------------ the stage

    private Location spot(double x, double y, double far) {
        Location l = at(x, y, far);
        l.setYaw(facingViewers());
        return l;
    }

    private void part(double x, double y, double far, Material m, float w, float h, float d, boolean glow) {
        BlockDisplay b = blockDisplay(spot(x, y, far), m.createBlockData(), box(w, h, d, 0, 0));
        if (glow) b.setBrightness(new Display.Brightness(15, 15));
    }

    @Override
    void start() {
        double mid = FRONT + DEPTH / 2, back = FRONT + DEPTH;
        float w = (float) width;
        // deck with a lit front edge
        part(0, 0, mid, Material.BLACK_CONCRETE, w, (float) DECK, (float) DEPTH, false);
        part(0, DECK, FRONT + 0.1, Material.SEA_LANTERN, w, 0.15f, 0.2f, true);
        part(0, 0, FRONT - 0.6, Material.SMOOTH_QUARTZ_SLAB, w * 0.5f, 0.5f, 1.2f, false);
        // back wall and the big screen
        part(0, DECK, back - 0.3, Material.BLACK_CONCRETE, w, 11, 0.5f, false);
        part(0, DECK + 10.6, back - 0.6, Material.SEA_LANTERN, w, 0.3f, 0.2f, true);
        if (c.dressed()) {
            float size = (float) Math.min(10, width * 0.45);
            // item displays face the other way from text, so turn it half way round or the picture is mirrored
            itemDisplay(spot(0, DECK + 7.2, back - 0.7), item(Material.PAPER, "halftime_screen"), size)
                    .setTransformation(new Transformation(new Vector3f(), new Quaternionf().rotateY((float) Math.PI),
                            new Vector3f(size, size, size), new Quaternionf()));
        }
        screen = text(spot(0, c.dressed() ? DECK + 1.2 : DECK + 3, back - 0.7), screenText(), c.dressed() ? 2.6f : 4.5f, Color.fromARGB(220, 10, 10, 14));
        // speaker stacks either side
        for (int side : new int[]{-1, 1}) {
            double x = side * (width / 2 + 1.8);
            part(x, 0, FRONT + 2.5, Material.NOTE_BLOCK, 3, 2.5f, 3, false);
            part(x, 2.5, FRONT + 2.5, Material.NOTE_BLOCK, 2.6f, 2.5f, 2.6f, false);
            part(x, 5, FRONT + 2.5, Material.JUKEBOX, 2.2f, 2, 2.2f, false);
        }
        // truss: four towers and a beam across the front and back
        double tx = width / 2 + 0.4, top = 14;
        for (double x : new double[]{-tx, tx}) {
            for (double far : new double[]{FRONT + 0.4, back - 0.4}) part(x, 0, far, Material.IRON_BLOCK, 0.4f, (float) top, 0.4f, false);
        }
        for (double far : new double[]{FRONT + 0.4, back - 0.4}) part(0, top, far, Material.IRON_BLOCK, (float) (tx * 2 + 0.4), 0.4f, 0.4f, false);
        // lights hanging off the front truss
        int lights = 6;
        for (int i = 0; i < lights; i++) {
            double x = -width / 2 + 2 + i * (width - 4) / (lights - 1);
            Material glass = i % 2 == 0 ? Material.LIME_STAINED_GLASS : Material.ORANGE_STAINED_GLASS;
            BlockDisplay b = blockDisplay(spot(x, top, FRONT + 0.4), glass.createBlockData(), beam(0, 0, 0));
            b.setBrightness(new Display.Brightness(15, 15));
            b.setGlowing(true);
            b.setGlowColorOverride(Color.fromRGB(i % 2 == 0 ? 0x2FBF6A : 0xF08A5D));
            beams.add(new Beam(b, i * 0.9f, i));
            part(x, top - 0.6, FRONT + 0.4, Material.BLACK_CONCRETE, 0.7f, 0.6f, 0.7f, false);
        }
        performers();
        c.world().spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, at(0, DECK + 0.5, FRONT + 1), 80, width / 3, 0.3, 0.5, 0.01);
    }

    /** A light shaft hanging from its top, swung by pitch (toward the viewers) and roll (sideways), in degrees. */
    private static Transformation beam(float pitch, float roll, float length) {
        float w = 0.45f;
        Quaternionf turn = new Quaternionf().rotateZ((float) Math.toRadians(roll)).rotateX((float) Math.toRadians(pitch));
        Vector3f shift = new Vector3f(-w / 2, -length, -w / 2);
        turn.transform(shift);
        return new Transformation(shift, turn, new Vector3f(w, length, w), new Quaternionf());
    }

    private String screenText() {
        int w = c.score().get(Team.WHIZZERS), k = c.score().get(Team.CLAUDES);
        return "§d§lHALFTIME\n" + Team.WHIZZERS.color + "§lWHIZZERS §f§l" + w + " §7- §f§l" + k + " " + Team.CLAUDES.color + "§lCLAUDES";
    }

    /** One performer per player (up to six), in their uniform and wearing their head. */
    private void performers() {
        List<Map.Entry<UUID, Team>> who = new ArrayList<>(c.teams().entrySet());
        if (who.size() > 6) who = who.subList(0, 6);
        int n = Math.max(3, who.size());
        for (int i = 0; i < n; i++) {
            UUID id = i < who.size() ? who.get(i).getKey() : null;
            Team team = i < who.size() ? who.get(i).getValue() : (i % 2 == 0 ? Team.WHIZZERS : Team.CLAUDES);
            double x = -width / 2 + 3 + i * (width - 6) / Math.max(1, n - 1);
            if (n == 1) x = 0;
            Location home = spot(x, DECK, FRONT + 3 + (i % 2) * 1.5);
            homes.add(home);
            int part = i;
            band.add(keep(c.world().spawn(home, ArmorStand.class, s -> {
                s.setMarker(true);
                s.setInvulnerable(true);
                s.setGravity(false);
                s.setArms(true);
                s.setBasePlate(false);
                s.setSilent(true);
                s.getEquipment().setHelmet(head(id, team));
                s.getEquipment().setChestplate(c.armor().apply(Material.LEATHER_CHESTPLATE, team));
                s.getEquipment().setLeggings(c.armor().apply(Material.LEATHER_LEGGINGS, team));
                s.getEquipment().setBoots(c.armor().apply(Material.LEATHER_BOOTS, team));
                s.getEquipment().setItemInMainHand(instrument(part));
                for (EquipmentSlot slot : EquipmentSlot.values()) {
                    for (ArmorStand.LockType lock : ArmorStand.LockType.values()) {
                        try {
                            s.addEquipmentLock(slot, lock);
                        } catch (IllegalArgumentException ignored) {
                            // slots armor stands don't have
                        }
                    }
                }
                if (id != null) {
                    s.setCustomName(team.color + Bukkit.getOfflinePlayer(id).getName());
                    s.setCustomNameVisible(true);
                }
            })));
        }
    }

    private ItemStack head(UUID id, Team team) {
        if (id == null) return c.armor().apply(Material.LEATHER_HELMET, team);
        ItemStack it = new ItemStack(Material.PLAYER_HEAD);
        SkullMeta meta = (SkullMeta) it.getItemMeta();
        meta.setOwningPlayer(Bukkit.getOfflinePlayer(id));
        it.setItemMeta(meta);
        return it;
    }

    private ItemStack instrument(int i) {
        return switch (i % 5) {
            case 0 -> item(Material.LIGHTNING_ROD, "mic");
            case 1 -> item(Material.STICK, "guitar");
            case 2 -> item(Material.NOTE_BLOCK, "snare");
            case 3 -> item(Material.GOAT_HORN, "trumpet");
            default -> item(Material.BELL, "tuba");
        };
    }

    // ------------------------------------------------------------------ the show

    @Override
    void tick(int t) {
        this.t = t;
        boolean beat = t % BEAT == 0;
        int bar = t / (BEAT * 4);
        double end = length - 40;

        // lights come on one at a time, then sweep with the music
        if (t % 5 == 0) {
            for (Beam b : beams) {
                if (!b.display().isValid()) continue;
                float len = t < 20 + b.index() * 8 ? 0 : 24;
                float swing = (float) Math.sin(t * 0.04 + b.phase());
                float pitch = 25 + 20 * (float) Math.cos(t * 0.03 + b.phase());
                b.display().setInterpolationDelay(0);
                b.display().setInterpolationDuration(5);
                b.display().setTransformation(beam(-pitch, swing * 35, len));
            }
        }
        if (t == 20) sound("block.beacon.activate", 1f, 0.8f);
        if (t == 20 + beams.size() * 8) cheer();

        // performers bounce on the beat
        for (int i = 0; i < band.size(); i++) {
            ArmorStand s = band.get(i);
            if (!s.isValid()) continue;
            double phase = (t % BEAT) / (double) BEAT;
            Location l = homes.get(i).clone().add(0, Math.sin(phase * Math.PI) * (bar % 4 == 3 ? 0.5 : 0.25), 0);
            s.teleport(l);
            double arm = Math.sin(t * Math.PI / BEAT);
            if (i == 0 && bar % 2 == 1) s.setLeftArmPose(new EulerAngle(-2.8, 0, -0.3));
            else s.setLeftArmPose(new EulerAngle(-0.4 + arm * 0.3, 0, 0));
            s.setRightArmPose(new EulerAngle(-1.2 + arm * 0.35, 0.2, 0));
            s.setHeadPose(new EulerAngle(arm * 0.15, 0, 0));
        }

        if (beat && t > 30 && t < end) {
            for (ArmorStand s : band) c.world().spawnParticle(Particle.NOTE, s.getLocation().add(0, 2.4, 0), 1, 0.3, 0.1, 0.3, 1);
            if (!c.dressed()) sound("block.note_block.basedrum", 0.8f, 0.8f);
        }
        // flames off the front corners every bar, fireworks every four
        if (beat && t > 60 && t < end && t % (BEAT * 4) == 0) {
            for (int side : new int[]{-1, 1}) {
                Location corner = at(side * (width / 2 - 0.5), DECK, FRONT + 0.5);
                c.world().spawnParticle(Particle.FLAME, corner, 40, 0.15, 0.2, 0.15, 0.12);
                c.world().spawnParticle(Particle.LAVA, corner, 4, 0.1, 0.1, 0.1, 0);
            }
            sound("item.firecharge.use", 0.5f, 0.8f);
        }
        if (beat && t > 60 && t < end && t % (BEAT * 16) == 0) {
            c.fx().fireworks(at(-width / 2, DECK, FRONT + 2), Team.WHIZZERS, 2);
            c.fx().fireworks(at(width / 2, DECK, FRONT + 2), Team.CLAUDES, 2);
        }
        if (t % 40 == 0 && screen != null && screen.isValid()) screen.setText(screenText());

        // finale: confetti and a big volley
        if (t == (int) end) {
            Location mid = at(0, DECK, FRONT + 3);
            c.fx().fireworks(mid, Team.WHIZZERS, 8);
            c.fx().fireworks(mid, Team.CLAUDES, 8);
            cheer();
        }
        if (t > end && t % 3 == 0) {
            for (Color col : new Color[]{Color.fromRGB(0x2FBF6A), Color.fromRGB(0xF08A5D), Color.fromRGB(0xFFC20E), Color.WHITE}) {
                c.world().spawnParticle(Particle.DUST, at(0, DECK + 8, FRONT + 3), 8, width / 3, 2, 2, 0, new Particle.DustOptions(col, 1.4f));
            }
        }
    }

    @Override
    void stop() {
        super.stop();
        beams.clear();
        band.clear();
    }
}
