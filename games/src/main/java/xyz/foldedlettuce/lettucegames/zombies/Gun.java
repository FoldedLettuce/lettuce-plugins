package xyz.foldedlettuce.lettucegames.zombies;

import org.bukkit.Material;
import org.bukkit.configuration.file.FileConfiguration;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The guns, a Black Ops 3 style roster. Every number can be overridden under zombies.guns.<id> in config.yml
 * (price, damage, clip, reserve, fire-ticks, reload-ticks). Damage is per bullet, or per pellet for shotguns.
 * The look and sounds live in the Zombies resource pack (resourcepack/modes.py), keyed by the gun's id.
 */
enum Gun {
    // pistols
    MR6("MR6", Kind.PISTOL, Spec.of().snd("pistol").price(0).dmg(55).clip(12).reserve(96).fire(6).reload(32).spread(0.008)),
    RK5("RK5", Kind.PISTOL, Spec.of().snd("pistol_light").price(500).dmg(42).clip(18).reserve(144).fire(8).reload(34).spread(0.012).burst(3)),
    LCAR9("L-CAR 9", Kind.PISTOL, Spec.of().snd("pistol_light").price(750).dmg(40).clip(16).reserve(128).fire(3).reload(30).spread(0.025).auto()),

    // submachine guns
    KUDA("Kuda", Kind.SMG, Spec.of().snd("smg").price(1000).dmg(34).clip(30).reserve(240).fire(3).reload(36).spread(0.03).auto()),
    VMP("VMP", Kind.SMG, Spec.of().snd("smg").price(1000).dmg(36).clip(32).reserve(256).fire(3).reload(36).spread(0.028).auto()),
    WEEVIL("Weevil", Kind.SMG, Spec.of().snd("smg_light").price(1000).dmg(27).clip(36).reserve(288).fire(2).reload(38).spread(0.035).auto()),
    VESPER("Vesper", Kind.SMG, Spec.of().snd("smg_light").price(1000).dmg(25).clip(32).reserve(256).fire(2).reload(34).spread(0.03).auto()),
    PHARO("Pharo", Kind.SMG, Spec.of().snd("smg").price(1250).dmg(32).clip(30).reserve(240).fire(3).reload(36).spread(0.026).auto()),
    RAZORBACK("Razorback", Kind.SMG, Spec.of().snd("smg_heavy").price(1250).dmg(44).clip(24).reserve(192).fire(4).reload(38).spread(0.03).auto()),
    MP40("MP40", Kind.SMG, Spec.of().snd("smg_heavy").price(1000).dmg(35).clip(32).reserve(256).fire(3).reload(38).spread(0.035).auto()),

    // assault rifles
    KN44("KN-44", Kind.AR, Spec.of().snd("ar").price(1500).dmg(44).clip(30).reserve(270).fire(3).reload(42).spread(0.018).auto()),
    XR2("XR-2", Kind.AR, Spec.of().snd("ar").price(1500).dmg(40).clip(40).reserve(280).fire(2).reload(44).spread(0.022).auto()),
    HVK30("HVK-30", Kind.AR, Spec.of().snd("ar_burst").price(1500).dmg(58).clip(30).reserve(240).fire(7).reload(42).spread(0.014).burst(3)),
    ICR1("ICR-1", Kind.AR, Spec.of().snd("ar").price(1500).dmg(46).clip(30).reserve(270).fire(3).reload(42).spread(0.016).auto()),
    MANOWAR("Man-O-War", Kind.AR, Spec.of().snd("ar_heavy").price(1800).dmg(72).clip(30).reserve(180).fire(5).reload(48).spread(0.02).auto()),
    SHEIVA("Sheiva", Kind.AR, Spec.of().snd("ar_burst").price(1500).dmg(62).clip(30).reserve(210).fire(7).reload(44).spread(0.014).burst(3)),
    M8A7("M8A7", Kind.AR, Spec.of().snd("ar").price(1500).dmg(52).clip(30).reserve(240).fire(4).reload(44).spread(0.012).auto()),
    GALIL("Galil", Kind.AR, Spec.of().snd("ar_heavy").price(1500).dmg(48).clip(35).reserve(280).fire(3).reload(44).spread(0.018).auto()),

    // shotguns
    KRM262("KRM-262", Kind.SHOTGUN, Spec.of().snd("shotgun_pump").price(1500).dmg(60).clip(6).reserve(54).fire(16).reload(50).pellets(8).spread(0.11)),
    BRECCI("205 Brecci", Kind.SHOTGUN, Spec.of().snd("shotgun_semi").price(1500).dmg(42).clip(8).reserve(64).fire(9).reload(54).pellets(8).spread(0.1)),
    HAYMAKER("Haymaker 12", Kind.SHOTGUN, Spec.of().snd("shotgun_auto").price(1750).dmg(36).clip(12).reserve(84).fire(6).reload(60).pellets(7).spread(0.12).auto()),
    ARGUS("Argus", Kind.SHOTGUN, Spec.of().snd("shotgun_auto").price(1750).dmg(32).clip(15).reserve(90).fire(5).reload(60).pellets(6).spread(0.12).auto()),
    OLYMPIA("Olympia", Kind.SHOTGUN, Spec.of().snd("shotgun_double").price(500).dmg(55).clip(2).reserve(38).fire(8).reload(40).pellets(8).spread(0.12)),

    // light machine guns
    BRM("BRM", Kind.LMG, Spec.of().snd("lmg").price(2000).dmg(38).clip(80).reserve(320).fire(3).reload(90).spread(0.026).auto()),
    DINGO("Dingo", Kind.LMG, Spec.of().snd("lmg").price(2000).dmg(42).clip(100).reserve(400).fire(3).reload(96).spread(0.03).auto()),
    GORGON("Gorgon", Kind.LMG, Spec.of().snd("lmg").price(2250).dmg(34).clip(150).reserve(450).fire(2).reload(110).spread(0.034).auto()),
    DREDGE("48 Dredge", Kind.LMG, Spec.of().snd("lmg_heavy").price(2250).dmg(58).clip(60).reserve(300).fire(4).reload(100).spread(0.022).auto()),

    // sniper rifles (they punch through a couple of zombies)
    DRAKON("Drakon", Kind.SNIPER, Spec.of().snd("dmr").price(2250).dmg(220).clip(10).reserve(70).fire(10).reload(50).spread(0.002).pierce(2)),
    LOCUS("Locus", Kind.SNIPER, Spec.of().snd("sniper").price(2500).dmg(520).clip(5).reserve(30).fire(26).reload(56).spread(0).pierce(3)),
    P06("P-06", Kind.SNIPER, Spec.of().snd("sniper").price(2500).dmg(480).clip(5).reserve(30).fire(24).reload(56).spread(0).pierce(3)),
    SVG100("SVG-100", Kind.SNIPER, Spec.of().snd("sniper_heavy").price(2500).dmg(380).clip(8).reserve(48).fire(18).reload(54).spread(0.001).pierce(2)),
    M14("M14", Kind.SNIPER, Spec.of().snd("dmr").price(500).dmg(105).clip(8).reserve(72).fire(6).reload(42).spread(0.006)),

    // launchers (explode where they hit)
    XM53("XM-53", Kind.LAUNCHER, Spec.of().snd("launcher").price(3000).dmg(900).clip(3).reserve(15).fire(20).reload(70).spread(0.004).radius(5)),
    BLACKCELL("BlackCell", Kind.LAUNCHER, Spec.of().snd("launcher_light").price(3000).dmg(650).clip(4).reserve(20).fire(12).reload(60).spread(0.004).radius(4));

    enum Kind {
        PISTOL, SMG, AR, SHOTGUN, LMG, SNIPER, LAUNCHER;

        String key() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** Builder so the table above reads as numbers, not a wall of positional arguments. */
    static final class Spec {
        String snd = "pistol";
        int price, dmg = 40, clip = 10, reserve = 80, fire = 6, reload = 30, pellets = 1, burst = 1, pierce = 1;
        double spread, radius;
        boolean auto;

        static Spec of() { return new Spec(); }
        Spec snd(String s) { snd = s; return this; }
        Spec price(int v) { price = v; return this; }
        Spec dmg(int v) { dmg = v; return this; }
        Spec clip(int v) { clip = v; return this; }
        Spec reserve(int v) { reserve = v; return this; }
        Spec fire(int v) { fire = v; return this; }
        Spec reload(int v) { reload = v; return this; }
        Spec pellets(int v) { pellets = v; return this; }
        Spec spread(double v) { spread = v; return this; }
        Spec burst(int v) { burst = v; return this; }
        Spec pierce(int v) { pierce = v; return this; }
        Spec radius(double v) { radius = v; return this; }
        Spec auto() { auto = true; return this; }
    }

    /** Every gun is a wooden hoe with a custom model, so the pack decides how it looks. Without the pack it's just a hoe. */
    static final Material ITEM = Material.WOODEN_HOE;

    final String display;
    final Kind kind;
    private final Spec s;

    Gun(String display, Kind kind, Spec s) {
        this.display = display;
        this.kind = kind;
        this.s = s;
    }

    String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** the sound set in the pack, lettuce:zm.shot.<this> */
    String shotSound() {
        return "lettuce:zm.shot." + s.snd;
    }

    String reloadSound() {
        return "lettuce:zm.reload." + kind.key();
    }

    /** The gun everyone spawns with. */
    static Gun starter() {
        return MR6;
    }

    /** What the mystery box hands out: everything but the starting pistol. */
    static List<Gun> boxPool() {
        List<Gun> out = new ArrayList<>(List.of(values()));
        out.remove(MR6);
        return out;
    }

    static Gun byId(String id) {
        if (id == null) return null;
        String t = id.toLowerCase(Locale.ROOT).replace("-", "").replace(" ", "");
        // names from before the BO3 roster, so maps that were set up with them keep working
        switch (t) {
            case "pistol" -> { return MR6; }
            case "smg" -> { return MP40; }
            case "shotgun" -> { return OLYMPIA; }
            case "rifle" -> { return GALIL; }
            default -> { }
        }
        for (Gun g : values()) {
            if (g.id().equals(t) || g.display.toLowerCase(Locale.ROOT).replace("-", "").replace(" ", "").equals(t)) return g;
        }
        return null;
    }

    private int num(FileConfiguration c, String key, int def) {
        return c.getInt("zombies.guns." + id() + "." + key, def);
    }

    int price(FileConfiguration c) { return Math.max(0, num(c, "price", s.price)); }
    int damage(FileConfiguration c) { return Math.max(1, num(c, "damage", s.dmg)); }
    int clip(FileConfiguration c) { return Math.max(1, num(c, "clip", s.clip)); }
    int reserve(FileConfiguration c) { return Math.max(0, num(c, "reserve", s.reserve)); }
    int fireTicks(FileConfiguration c) { return Math.max(1, num(c, "fire-ticks", s.fire)); }
    int reloadTicks(FileConfiguration c) { return Math.max(1, num(c, "reload-ticks", s.reload)); }
    int pellets() { return s.pellets; }
    int burst() { return s.burst; }
    int pierce() { return s.pierce; }
    double spread() { return s.spread; }
    double radius() { return s.radius; }
    boolean auto() { return s.auto; }
}
