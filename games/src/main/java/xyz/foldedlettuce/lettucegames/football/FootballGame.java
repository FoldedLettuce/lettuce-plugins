package xyz.foldedlettuce.lettucegames.football;

import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.entity.Snowball;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.util.Vector;
import xyz.foldedlettuce.lettucegames.LettuceGames;
import xyz.foldedlettuce.lettucegames.Msg;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * One running football game. Spots are kept as "progress": yards from the offense's own goal line, so 100 is the
 * goal line they're attacking.
 */
class FootballGame {
    static final String TAG = "§a§lFOOTBALL §8» §7";
    private static final int STEP = 1;

    enum Phase { KICKOFF, SET, LIVE, DEAD, OVER }

    enum Call { PASS, PUNT, FIELD_GOAL }

    private final LettuceGames plugin;
    private final FootballManager manager;
    final String map;
    final int halfSeconds;
    World world;
    private Field field;
    final Map<UUID, Team> players = new LinkedHashMap<>();
    private final Map<Team, Integer> score = new EnumMap<>(Team.class);
    private final Map<Team, Integer> timeouts = new EnumMap<>(Team.class);
    private final Map<Team, Integer> returns = new EnumMap<>(Team.class);
    private BukkitTask task;

    Phase phase = Phase.DEAD;
    private long tick;
    /** half 3 is overtime */
    private int half = 1;
    private int clock;
    private boolean clockRunning, twoMinuteDone, twoMinuteStop, untimedDown;
    private Team offense = Team.WHIZZERS, openingReceiver;
    private int down = 1;
    private double los = 10, firstDown = 20;
    private int otPossessions;

    private long phaseEnds;
    private Runnable next;
    private long snapAllowedAt;

    private UUID quarterback, carrier;
    private Call call = Call.PASS;
    private boolean kickReturn, intercepted, caught, thrown;
    private long graceEnds;
    private double lastInBounds;
    private Snowball ball;
    private Vector ballWas;
    private boolean roughing;
    /** progress of the spot of a pass interference foul, or -1000 */
    private double interference = -1000;

    FootballGame(LettuceGames plugin, FootballManager manager, String map, int halfSeconds) {
        this.plugin = plugin;
        this.manager = manager;
        this.map = map;
        this.halfSeconds = halfSeconds;
        for (Team t : Team.values()) score.put(t, 0);
    }

    private int num(String key, int def) {
        return plugin.getConfig().getInt("football." + key, def);
    }

    boolean ended() {
        return phase == Phase.OVER;
    }

    // ------------------------------------------------------------------ players

    List<Player> online() {
        List<Player> out = new ArrayList<>();
        for (UUID id : players.keySet()) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) out.add(p);
        }
        return out;
    }

    private List<Player> team(Team t) {
        List<Player> out = online();
        out.removeIf(p -> players.get(p.getUniqueId()) != t);
        return out;
    }

    void broadcast(String text) {
        online().forEach(p -> p.sendMessage(TAG + text));
    }

    private void title(String big, String small) {
        online().forEach(p -> p.sendTitle(big, small, 3, 35, 8));
    }

    private void whistle() {
        online().forEach(p -> p.playSound(p.getLocation(), "minecraft:block.note_block.flute", 1f, 1.8f));
    }

    private static String name(UUID id) {
        Player p = id == null ? null : Bukkit.getPlayer(id);
        return p == null ? "?" : p.getName();
    }

    private ItemStack named(Material m, String title, String action) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.setDisplayName(title);
        if (action != null) meta.getPersistentDataContainer().set(manager.actionKey, PersistentDataType.STRING, action);
        it.setItemMeta(meta);
        return it;
    }

    private ItemStack armor(Material m, Team t) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.setUnbreakable(true);
        if (meta instanceof LeatherArmorMeta leather) {
            int rgb = t.dye;
            String set = plugin.getConfig().getString("football." + t.key + "-color", "");
            try {
                if (!set.isEmpty()) rgb = Integer.parseInt(set.replace("#", ""), 16) & 0xFFFFFF;
            } catch (NumberFormatException ignored) {
            }
            leather.setColor(Color.fromRGB(rgb));
        }
        it.setItemMeta(meta);
        return it;
    }

    private void suit(Player p) {
        Team t = players.get(p.getUniqueId());
        p.getInventory().setHelmet(armor(Material.IRON_HELMET, t));
        p.getInventory().setChestplate(armor(Material.LEATHER_CHESTPLATE, t));
        p.getInventory().setLeggings(armor(Material.LEATHER_LEGGINGS, t));
        p.getInventory().setBoots(armor(Material.IRON_BOOTS, t));
    }

    /** The hotbar follows what's going on: ball in slot 1, play calls in 2 to 5, timeout in 9. */
    private void items(Player p) {
        UUID id = p.getUniqueId();
        Team t = players.get(id);
        for (int i = 0; i < 9; i++) p.getInventory().setItem(i, null);
        if (id.equals(carrier) || phase == Phase.SET && id.equals(quarterback)) {
            p.getInventory().setItem(0, named(Material.SNOWBALL, "§f§lFootball", "ball"));
        }
        if (phase == Phase.SET && t == offense) {
            if (!id.equals(quarterback)) {
                p.getInventory().setItem(1, named(Material.GOLDEN_HELMET, "§e§lBe Quarterback §7(Right-click)", "qb"));
            } else {
                p.getInventory().setItem(2, named(Material.BOW, pick(Call.PASS) + "Passing Play", "pass"));
                p.getInventory().setItem(3, named(Material.LEATHER_BOOTS, pick(Call.PUNT) + "Punt", "punt"));
                p.getInventory().setItem(4, named(Material.END_ROD, pick(Call.FIELD_GOAL) + "Field Goal", "fg"));
            }
        }
        int left = timeouts.getOrDefault(t, 0);
        if (left > 0) {
            ItemStack to = named(Material.CLOCK, "§c§lTimeout §7(" + left + " left)", "timeout");
            to.setAmount(left);
            p.getInventory().setItem(8, to);
        }
        p.setGlowing(id.equals(carrier));
    }

    private String pick(Call c) {
        return call == c ? "§a§l▶ " : "§f§l";
    }

    private void allItems() {
        online().forEach(this::items);
    }

    // ------------------------------------------------------------------ flow

    void begin(Field f, List<Player> joining) {
        field = f;
        for (Player p : joining) {
            plugin.resetPlayer(p, GameMode.ADVENTURE);
            suit(p);
            p.sendMessage(TAG + "You're on the " + players.get(p.getUniqueId()).tag() + ". §e/football help §7for how to play.");
        }
        openingReceiver = Math.random() < 0.5 ? Team.WHIZZERS : Team.CLAUDES;
        broadcast("The " + openingReceiver.tag() + " win the coin toss and receive.");
        startHalf(1, openingReceiver);
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::run, STEP, STEP);
    }

    private void startHalf(int number, Team receiver) {
        half = number;
        clock = halfSeconds;
        clockRunning = false;
        twoMinuteDone = halfSeconds <= 120;
        twoMinuteStop = false;
        untimedDown = false;
        for (Team t : Team.values()) timeouts.put(t, number == 3 ? 2 : num("timeouts-per-half", 3));
        kickoff(receiver);
    }

    /** +1 if the team is attacking toward side 2. Teams swap ends at half time. */
    private int dir(Team t) {
        return (t == Team.WHIZZERS) == (half != 2) ? 1 : -1;
    }

    private double yardOf(double progress) {
        return dir(offense) > 0 ? progress : 100 - progress;
    }

    private double progress(Location l) {
        double y = field.yard(l);
        return dir(offense) > 0 ? y : 100 - y;
    }

    private void place(Team t, double progress, UUID front) {
        List<Player> list = team(t);
        int i = 0;
        for (Player p : list) {
            double across = list.size() == 1 ? 0 : -0.8 + 1.6 * i / (list.size() - 1);
            if (p.getUniqueId().equals(front)) across = 0;
            i++;
            p.setVelocity(new Vector());
            p.teleport(field.at(world, yardOf(progress), across, dir(t)));
        }
    }

    private void takePossession(Team t) {
        if (half == 3 && offense != null) otPossessions++;
        offense = t;
    }

    /** In overtime both teams get the ball once, after that any lead wins. */
    private boolean overtimeDecided() {
        return half == 3 && otPossessions >= 2 && !score.get(Team.WHIZZERS).equals(score.get(Team.CLAUDES));
    }

    private void kickoff(Team receiver) {
        takePossession(receiver);
        if (overtimeDecided()) {
            finish();
            return;
        }
        clearPlay();
        clockRunning = false;
        kickReturn = true;
        List<Player> list = team(receiver);
        if (list.isEmpty()) return;
        int turn = returns.merge(receiver, 1, Integer::sum);
        Player returner = list.get(turn % list.size());
        phase = Phase.KICKOFF;
        phaseEnds = tick + 100;
        place(receiver, 10, returner.getUniqueId());
        place(receiver.other(), 50, null);
        allItems();
        title("§e§lKickoff", receiver.tag() + " receive. §f" + returner.getName() + " §7returns");
        carrier = returner.getUniqueId();
        next = () -> {
            phase = Phase.LIVE;
            clockRunning = true;
            lastInBounds = 10;
            allItems();
            whistle();
            title("§a§lGO!", "");
        };
    }

    private void clearPlay() {
        if (ball != null) ball.remove();
        ball = null;
        quarterback = null;
        carrier = null;
        call = Call.PASS;
        kickReturn = intercepted = caught = thrown = false;
        roughing = false;
        interference = -1000;
    }

    private void firstAndTen(double spot) {
        los = Math.max(1, Math.min(99, spot));
        down = 1;
        firstDown = Math.min(100, los + 10);
    }

    private String situation() {
        String[] n = {"1st", "2nd", "3rd", "4th"};
        String to = firstDown >= 100 ? "Goal" : String.valueOf(Math.max(1, Math.round(firstDown - los)));
        long l = Math.round(los);
        String where = l == 50 ? "the 50" : l < 50 ? "own " + Math.max(1, l) : "opp " + Math.max(1, 100 - l);
        return n[Math.min(down, 4) - 1] + " & " + to + " at " + where;
    }

    /** Lines everyone up and starts the play clock. */
    private void set() {
        if (checkClockExpired()) return;
        clearPlay();
        phase = Phase.SET;
        phaseEnds = tick + num("play-clock-seconds", 10) * 20L;
        snapAllowedAt = tick + 20;
        place(offense, los - 3, null);
        place(offense.other(), los + 3, null);
        allItems();
        broadcast(offense.tag() + " ball, §f" + situation() + "§7. Pick a quarterback, §fsneak §7to snap.");
    }

    private void deadBall(String big, String small, int ticks, Runnable then) {
        phase = Phase.DEAD;
        if (twoMinuteStop) {
            twoMinuteStop = false;
            clockRunning = false;
        }
        if (ball != null) ball.remove();
        ball = null;
        carrier = null;
        allItems();
        title(big, small);
        broadcast(big + " §7" + small);
        whistle();
        phaseEnds = tick + ticks;
        next = then;
    }

    private boolean checkClockExpired() {
        if (clock > 0 || untimedDown) return false;
        endHalf();
        return true;
    }

    private void endHalf() {
        if (half == 1) {
            Team second = openingReceiver.other();
            deadBall("§e§lHalftime", scoreLine(), num("halftime-seconds", 30) * 20, () -> startHalf(2, second));
        } else if (half == 2 && score.get(Team.WHIZZERS).equals(score.get(Team.CLAUDES))) {
            Team first = Math.random() < 0.5 ? Team.WHIZZERS : Team.CLAUDES;
            deadBall("§6§lOvertime", "Both teams get the ball once", 100, () -> {
                offense = null;
                otPossessions = 0;
                half = 3;
                startHalf(3, first);
            });
        } else {
            finish();
        }
    }

    private String scoreLine() {
        return Team.WHIZZERS.tag() + " §f" + score.get(Team.WHIZZERS) + " §8- §f" + score.get(Team.CLAUDES) + " " + Team.CLAUDES.tag();
    }

    private void finish() {
        if (phase == Phase.OVER) return;
        phase = Phase.OVER;
        if (task != null) task.cancel();
        if (ball != null) ball.remove();
        int w = score.get(Team.WHIZZERS), c = score.get(Team.CLAUDES);
        String result = w == c ? "§e§lTie game" : (w > c ? "§a§lWhizzers win" : "§6§lClaudes win");
        title(result, scoreLine());
        broadcast(result + " §7" + scoreLine());
        if (plugin.isEnabled()) Bukkit.getScheduler().runTaskLater(plugin, () -> manager.close(this), 160L);
    }

    // ------------------------------------------------------------------ loop

    private void run() {
        if (phase == Phase.OVER) return;
        tick += STEP;
        if (clockRunning && tick % 20 == 0 && clock > 0) {
            clock--;
            if (!twoMinuteDone && clock <= 120) {
                twoMinuteDone = true;
                // during a play the clock stops once the play is over
                if (phase == Phase.LIVE) twoMinuteStop = true;
                else clockRunning = false;
                broadcast("§e§lTwo minute warning.");
            }
        }
        switch (phase) {
            case KICKOFF, DEAD -> {
                if (tick >= phaseEnds) next.run();
            }
            case SET -> {
                if (clock <= 0 && !untimedDown) endHalf();
                else setTick();
            }
            case LIVE -> liveTick();
            default -> {
            }
        }
        if (tick % 10 == 0 && phase != Phase.OVER) hud();
    }

    private void setTick() {
        if (tick >= snapAllowedAt) {
            for (Player p : team(offense)) {
                if (progress(p.getLocation()) > los + 0.5) {
                    penalty(offense, 5, "False start", p.getName());
                    return;
                }
            }
        }
        if (tick >= phaseEnds) penalty(offense, 5, "Delay of game", offense.display);
    }

    /** A foul before the play: walk off the yards (never more than half the distance) and replay the down. */
    private void penalty(Team guilty, int yards, String what, String who) {
        clockRunning = false;
        untimedDown = false;
        if (guilty == offense) {
            los -= Math.min(yards, los / 2);
        } else {
            los += Math.min(yards, (100 - los) / 2);
            if (los >= firstDown) firstAndTen(los);
            if (clock <= 0) untimedDown = true;
        }
        deadBall("§e§l" + what, who + ", " + yards + " yards", 60, this::set);
    }

    void snap(Player p) {
        if (phase != Phase.SET || !p.getUniqueId().equals(quarterback) || tick < snapAllowedAt) return;
        for (Player o : team(offense.other())) {
            if (progress(o.getLocation()) < los - 0.5) {
                penalty(offense.other(), 5, "Offside", o.getName());
                return;
            }
        }
        untimedDown = false;
        if (call == Call.PUNT) {
            clockRunning = false;
            Team to = offense.other();
            deadBall("§e§lPunt", to.tag() + " take over at their 30", 60, () -> {
                takePossession(to);
                if (overtimeDecided()) {
                    finish();
                    return;
                }
                firstAndTen(30);
                set();
            });
            return;
        }
        phase = Phase.LIVE;
        clockRunning = true;
        carrier = quarterback;
        graceEnds = tick + num("sack-grace-seconds", 10) * 20L;
        lastInBounds = progress(p.getLocation());
        allItems();
        p.getInventory().setHeldItemSlot(0);
        whistle();
        if (call == Call.FIELD_GOAL) broadcast("§f" + p.getName() + " §7is kicking. Throw the ball through the posts!");
    }

    private void liveTick() {
        if (ball != null) {
            flightTick();
            return;
        }
        Player p = carrier == null ? null : Bukkit.getPlayer(carrier);
        if (p == null) {
            endAt(lastInBounds, false);
            return;
        }
        double at = progress(p.getLocation());
        if (!field.inBounds(p.getLocation())) {
            broadcast("§f" + p.getName() + " §7stepped out of bounds.");
            endAt(lastInBounds, true);
            return;
        }
        int target = dir(offense) > 0 ? 2 : 1;
        if (at >= 100 || field.inEndzone(target, p.getLocation())) {
            touchdown(p);
            return;
        }
        lastInBounds = at;
    }

    // ------------------------------------------------------------------ throwing

    private boolean graceOn() {
        return !kickReturn && !intercepted && quarterback != null && tick < graceEnds;
    }

    void throwBall(Player p) {
        if (phase != Phase.LIVE || ball != null || !p.getUniqueId().equals(carrier)) return;
        if (kickReturn || intercepted || caught || thrown || !p.getUniqueId().equals(quarterback)) {
            p.sendActionBar("§7Only the quarterback's one forward pass. Run it!");
            return;
        }
        if (progress(p.getLocation()) > los + 0.5) {
            p.sendActionBar("§cYou're past the line of scrimmage, you can't throw.");
            return;
        }
        double power = plugin.getConfig().getDouble(call == Call.FIELD_GOAL ? "football.kick-power" : "football.pass-power",
                call == Call.FIELD_GOAL ? 2.0 : 1.6);
        thrown = true;
        carrier = null;
        ball = p.launchProjectile(Snowball.class, p.getEyeLocation().getDirection().multiply(power));
        ballWas = ball.getLocation().toVector();
        items(p);
    }

    private void flightTick() {
        if (call == Call.FIELD_GOAL && throughPosts(ball.getLocation().toVector())) {
            fieldGoalGood();
            return;
        }
        if (!ball.isValid()) {
            incomplete();
            return;
        }
        ballWas = ball.getLocation().toVector();
    }

    private boolean throughPosts(Vector now) {
        org.bukkit.util.BoundingBox goal = dir(offense) > 0 ? field.goal2 : field.goal1;
        if (goal.contains(now)) return true;
        Vector step = now.clone().subtract(ballWas);
        double length = step.length();
        return length > 0.001 && goal.rayTrace(ballWas, step.multiply(1 / length), length) != null;
    }

    /** The snowball hit a player, a block or something else. */
    void ballHit(Snowball s, Player hit, Location where) {
        if (ball == null || !ball.equals(s) || phase != Phase.LIVE) return;
        if (hit != null && hit.getUniqueId().equals(quarterback)) return;
        if (call == Call.FIELD_GOAL) {
            // your own line can't block your kick
            if (hit != null && players.get(hit.getUniqueId()) == offense) return;
            if (throughPosts(where.toVector())) fieldGoalGood();
            else fieldGoalMissed(hit == null ? "No good" : "Blocked by " + hit.getName());
            return;
        }
        Team t = hit == null ? null : players.get(hit.getUniqueId());
        if (t == null || !field.inBounds(hit.getLocation())) {
            incomplete();
            return;
        }
        ball.remove();
        ball = null;
        // a foul by the defense wipes out an interception
        if (t != offense && flagged(los, false)) return;
        carrier = hit.getUniqueId();
        if (t == offense) {
            caught = true;
            lastInBounds = progress(hit.getLocation());
            allItems();
            title("§a§lCaught!", "§f" + hit.getName());
        } else {
            // interception: the other team is now going the other way
            intercepted = true;
            clockRunning = false;
            takePossession(t);
            lastInBounds = progress(hit.getLocation());
            allItems();
            title("§c§lIntercepted!", "§f" + hit.getName() + " §7for the " + t.tag());
            broadcast("§c§lIntercepted §7by §f" + hit.getName() + "§7!");
            clockRunning = true;
        }
        liveTick();
    }

    private void incomplete() {
        if (call == Call.FIELD_GOAL) {
            fieldGoalMissed("No good");
            return;
        }
        ball.remove();
        ball = null;
        clockRunning = false;
        if (flagged(los, false)) return;
        loseDown(los, "§7§lIncomplete");
    }

    private void fieldGoalGood() {
        ball.remove();
        ball = null;
        clockRunning = false;
        Team scorer = offense;
        score.merge(scorer, 3, Integer::sum);
        deadBall("§a§lField goal is good!", scoreLine(), 100, () -> afterScore(scorer.other()));
    }

    private void fieldGoalMissed(String why) {
        ball.remove();
        ball = null;
        clockRunning = false;
        if (flagged(los, false)) return;
        Team to = offense.other();
        // the other team gets it where the kick was from, no closer to their goal line than their 20
        double spot = Math.max(20, 100 - los);
        deadBall("§c§l" + why, to.tag() + " ball", 60, () -> {
            takePossession(to);
            if (overtimeDecided()) {
                finish();
                return;
            }
            firstAndTen(spot);
            set();
        });
    }

    // ------------------------------------------------------------------ contact

    /** One player hitting another. The hit itself never does damage. */
    void contact(Player from, Player to) {
        if (phase != Phase.LIVE) return;
        Team a = players.get(from.getUniqueId()), b = players.get(to.getUniqueId());
        if (a == null || b == null || a == b) return;
        boolean ballCarrier = to.getUniqueId().equals(carrier);
        boolean onQuarterback = !intercepted && !kickReturn && to.getUniqueId().equals(quarterback);
        if (onQuarterback && graceOn() && progress(to.getLocation()) <= los + 0.5) {
            if (!roughing) {
                roughing = true;
                broadcast("§e§lFLAG: §7Roughing the " + (call == Call.FIELD_GOAL ? "kicker" : "passer") + ", " + from.getName() + ".");
            }
            return;
        }
        if (ballCarrier) {
            broadcast("§f" + to.getName() + " §7is down by contact (§f" + from.getName() + "§7).");
            double at = field.inBounds(to.getLocation()) ? progress(to.getLocation()) : lastInBounds;
            endAt(at, false);
            return;
        }
        // a receiver hit before the catch. once the quarterback runs past the line it's a running play
        boolean passing = !kickReturn && !intercepted && !caught && call == Call.PASS && b == offense && !onQuarterback;
        if (passing && carrier != null) {
            Player holder = Bukkit.getPlayer(carrier);
            if (holder != null && progress(holder.getLocation()) > los + 0.5) passing = false;
        }
        if (passing && interference < -999) {
            interference = progress(to.getLocation());
            broadcast("§e§lFLAG: §7Pass interference, " + from.getName() + ".");
        }
    }

    // ------------------------------------------------------------------ results

    /**
     * Enforces any flag against the defense. The offense gets whichever is better, the penalty or the play.
     *
     * @param result where the play ended
     * @param gained whether the offense actually has the ball there
     * @return true if the penalty replaced the normal result
     */
    private boolean flagged(double result, boolean gained) {
        boolean pi = interference > -999;
        if (!roughing && !pi) return false;
        double spot = los;
        if (pi) spot = Math.max(los, Math.min(99, interference));
        if (roughing) {
            double from = gained ? Math.max(los, result) : los;
            spot = Math.max(spot, from + Math.min(15, (100 - from) / 2));
        }
        if (gained && result >= spot && result >= firstDown) return false;
        spot = Math.max(spot, gained ? result : los);
        String what = roughing ? "Roughing the " + (call == Call.FIELD_GOAL ? "kicker" : "passer") : "Pass interference";
        clockRunning = false;
        firstAndTen(spot);
        if (clock <= 0) untimedDown = true;
        deadBall("§e§l" + what, "Automatic first down", 70, this::set);
        return true;
    }

    private void endAt(double at, boolean outOfBounds) {
        if (outOfBounds) clockRunning = false;
        if (kickReturn || intercepted) {
            if (intercepted && at > 0 && overtimeDecided()) {
                finish();
                return;
            }
            if (at <= 0) {
                if (intercepted) {
                    clockRunning = false;
                    firstAndTen(20);
                    deadBall("§7§lTouchback", offense.tag() + " ball at their 20", 60, this::set);
                } else {
                    safety();
                }
                return;
            }
            if (intercepted) clockRunning = false;
            firstAndTen(at);
            deadBall("§f§lDown", offense.tag() + " ball, " + situation(), 50, this::set);
            return;
        }
        if (flagged(at, true)) return;
        if (at <= 0) {
            safety();
            return;
        }
        if (at >= firstDown) {
            firstAndTen(at);
            deadBall("§a§lFirst down!", situation(), 50, this::set);
            return;
        }
        boolean sack = !caught && at < los;
        loseDown(at, sack ? "§c§lSack!" : "§f§lDown");
    }

    private void loseDown(double spot, String what) {
        if (down >= 4) {
            clockRunning = false;
            Team to = offense.other();
            deadBall("§c§lTurnover on downs", to.tag() + " ball", 70, () -> {
                takePossession(to);
                if (overtimeDecided()) {
                    finish();
                    return;
                }
                firstAndTen(100 - spot);
                set();
            });
            return;
        }
        down++;
        los = Math.max(1, Math.min(99, spot));
        deadBall(what, situation(), 50, this::set);
    }

    private void touchdown(Player p) {
        clockRunning = false;
        Team scorer = offense;
        score.merge(scorer, 7, Integer::sum);
        deadBall("§a§lTOUCHDOWN!", "§f" + p.getName() + " §8• " + scoreLine(), 100, () -> afterScore(scorer.other()));
    }

    private void safety() {
        clockRunning = false;
        Team scorer = offense.other();
        score.merge(scorer, 2, Integer::sum);
        deadBall("§c§lSafety!", scoreLine(), 100, () -> {
            // a safety in overtime always ends it
            if (half == 3) finish();
            else afterScore(scorer);
        });
    }

    private void afterScore(Team receiver) {
        if (clock <= 0) {
            endHalf();
            return;
        }
        kickoff(receiver);
    }

    // ------------------------------------------------------------------ hotbar

    void use(Player p, String action) {
        UUID id = p.getUniqueId();
        Team t = players.get(id);
        if (t == null) return;
        if (action.equals("ball")) {
            throwBall(p);
            return;
        }
        if (action.equals("timeout")) {
            timeout(p, t);
            return;
        }
        if (phase != Phase.SET || t != offense) return;
        if (action.equals("qb")) {
            if (quarterback != null && !quarterback.equals(id)) {
                p.sendActionBar("§7" + name(quarterback) + " is already quarterback. They can step down with the drop key.");
                return;
            }
            quarterback = id;
            call = Call.PASS;
            broadcast("§f" + p.getName() + " §7is at quarterback.");
            allItems();
            p.getInventory().setHeldItemSlot(0);
            return;
        }
        if (!id.equals(quarterback)) return;
        call = action.equals("punt") ? Call.PUNT : action.equals("fg") ? Call.FIELD_GOAL : Call.PASS;
        p.sendActionBar("§a" + (call == Call.PUNT ? "Punt" : call == Call.FIELD_GOAL ? "Field goal" : "Passing play")
                + " called. §7Sneak to snap.");
        items(p);
    }

    /** The drop key while quarterback hands the job back before the snap. */
    void stepDown(Player p) {
        if (phase != Phase.SET || !p.getUniqueId().equals(quarterback)) return;
        quarterback = null;
        call = Call.PASS;
        broadcast("§f" + p.getName() + " §7is no longer quarterback.");
        allItems();
    }

    private void timeout(Player p, Team t) {
        boolean dead = phase == Phase.SET || phase == Phase.DEAD;
        if (!dead || !clockRunning) {
            p.sendActionBar(phase == Phase.LIVE ? "§cYou can't call timeout during a play." : "§7The clock is already stopped.");
            return;
        }
        if (timeouts.get(t) <= 0) return;
        timeouts.merge(t, -1, Integer::sum);
        clockRunning = false;
        broadcast("§eTimeout, " + t.tag() + " §7(" + p.getName() + "). " + timeouts.get(t) + " left.");
        deadBall("§e§lTimeout", t.tag(), num("timeout-seconds", 30) * 20, this::set);
    }

    // ------------------------------------------------------------------ leaving

    boolean frozen() {
        return phase == Phase.KICKOFF;
    }

    String status() {
        return scoreLine() + " §8• §f" + (half == 3 ? "OT" : "Half " + half) + " " + Msg.time(clock) + " §8• §7" + offense.tag() + " " + situation();
    }

    /** Takes someone out of the game. Putting them back in the waiting area is up to the caller. */
    void remove(Player p) {
        UUID id = p.getUniqueId();
        Team t = players.remove(id);
        if (t == null) return;
        p.setGlowing(false);
        broadcast("§f" + p.getName() + " §7left the " + t.tag() + ".");
        if (phase == Phase.OVER) return;
        if (team(t).isEmpty()) {
            broadcast("§cThe " + t.display + " have nobody left.");
            score.put(t.other(), Math.max(score.get(t.other()), score.get(t) + 1));
            finish();
            return;
        }
        if (phase == Phase.KICKOFF && id.equals(carrier)) {
            carrier = team(offense).get(0).getUniqueId();
            allItems();
        } else if (phase == Phase.LIVE && id.equals(carrier)) {
            carrier = null;
            endAt(lastInBounds, false);
        }
        if (id.equals(quarterback)) {
            quarterback = null;
            if (phase == Phase.SET) allItems();
        }
    }

    void release(Player p) {
        players.remove(p.getUniqueId());
        p.setGlowing(false);
    }

    void stop() {
        phase = Phase.OVER;
        if (task != null) task.cancel();
        if (ball != null) ball.remove();
    }

    void end(String why) {
        if (phase == Phase.OVER) return;
        broadcast("§c" + why);
        finish();
    }

    // ------------------------------------------------------------------ display

    private void hud() {
        long playClock = Math.max(0, (phaseEnds - tick + 19) / 20);
        for (Player p : online()) {
            if (phase == Phase.SET) {
                boolean qb = p.getUniqueId().equals(quarterback);
                p.sendActionBar("§ePlay clock §f" + playClock + (qb ? " §8• §aSneak to snap" : ""));
            } else if (phase == Phase.KICKOFF) {
                p.sendActionBar("§eKickoff in §f" + playClock);
            } else if (phase == Phase.LIVE && p.getUniqueId().equals(carrier) && graceOn()) {
                p.sendActionBar("§aSack protection §f" + (graceEnds - tick + 19) / 20 + "s");
            }
            Scoreboard b = Bukkit.getScoreboardManager().getNewScoreboard();
            Objective o = b.registerNewObjective("fb", org.bukkit.scoreboard.Criteria.DUMMY, "§a§lFOOTBALL");
            o.setDisplaySlot(DisplaySlot.SIDEBAR);
            int line = 10;
            for (Team t : Team.values()) o.getScore(t.color + t.display + "§7: §f" + score.get(t) + " §8(TO " + timeouts.get(t) + ")").setScore(line--);
            o.getScore(" ").setScore(line--);
            o.getScore("§f" + (half == 3 ? "Overtime" : "Half " + half) + " §e" + Msg.time(clock) + (clockRunning ? "" : " §8(stopped)")).setScore(line--);
            o.getScore("§7Ball: " + offense.tag()).setScore(line--);
            o.getScore("§f" + situation()).setScore(line--);
            o.getScore("§7You: " + players.get(p.getUniqueId()).tag()).setScore(line--);
            p.setScoreboard(b);
        }
    }
}
