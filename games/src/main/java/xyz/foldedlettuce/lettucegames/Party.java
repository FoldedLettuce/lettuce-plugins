package xyz.foldedlettuce.lettucegames;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class Party {
    public UUID leader;
    public final Set<UUID> members = new LinkedHashSet<>();
    public final Map<UUID, Long> invites = new HashMap<>();
    public final Set<UUID> ready = new LinkedHashSet<>();
    public final Map<UUID, TeamColor> teams = new HashMap<>();
    /** Manhunt / Hitman role picks (no pick = filled in at the start) */
    public final Map<UUID, Role> roles = new HashMap<>();
    /** each mode keeps its own settings, "settings" points at the current mode's */
    public final java.util.Map<Mode, GameSettings> allSettings = new java.util.EnumMap<>(Mode.class);
    public Mode mode = Mode.first();
    public GameSettings settings;

    {
        for (Mode m : Mode.values()) allSettings.put(m, new GameSettings(m));
        settings = allSettings.get(mode);
    }

    public void setMode(Mode m) {
        mode = m;
        settings = allSettings.get(m);
    }
    /** Game Shuffle: every time a game starts, a random game is picked instead of the one selected. */
    public boolean shuffle = false;
    public boolean open = true;
    /** When this party was made, so new arrivals can pick the oldest public one. */
    public final long created = System.currentTimeMillis();
    public boolean teamsLocked = false;
    public Match match;
    public BukkitTask countdown;
    public int countdownLeft;

    public Party(UUID leader) {
        this.leader = leader;
        members.add(leader);
    }

    /** Parties off: everyone on the server is in one group and anyone can change settings. */
    public boolean everyone = false;
    /** admin force-started with fewer than min players (testing) */
    public boolean forced = false;

    public boolean isLeader(UUID id) {
        if (AdminMenu.isAdmin(Bukkit.getPlayer(id))) return true;
        if (settingsLocked(id)) return false;
        return everyone || leader.equals(id);
    }

    /** Locked out of game settings by an admin. Saved to locks.yml, only an admin can undo it. */
    public static final Set<UUID> ADMIN_LOCKED = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** Locked out of game settings by a player vote. Cleared when they disconnect or on restart. */
    public static final Set<UUID> VOTE_LOCKED = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public static boolean settingsLocked(UUID id) {
        return ADMIN_LOCKED.contains(id) || VOTE_LOCKED.contains(id);
    }

    public String leaderName() {
        Player p = Bukkit.getPlayer(leader);
        return p == null ? "?" : p.getName();
    }

    public List<Player> online() {
        List<Player> out = new ArrayList<>();
        for (UUID id : members) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) out.add(p);
        }
        return out;
    }

    public void broadcast(String text) {
        String prefix = everyone ? Msg.SYS : Msg.PARTY;
        for (Player p : online()) p.sendMessage(prefix + text);
    }

    /**
     * Players sitting out. They don't need to ready up, don't count toward the minimum, and join every game as a
     * spectator until they stop sitting out. Shared across parties and games, only cleared by toggling it off
     * (or a server restart).
     */
    public static final Set<UUID> SIT_OUT = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** Put in SIT_OUT automatically for being AFK, undone as soon as they move again. */
    public static final Set<UUID> AFK = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** Put in SIT_OUT by an admin, only an admin can undo it. */
    public static final Set<UUID> FORCED = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** Put in SIT_OUT for running a parkour, undone when the run ends. */
    public static final Set<UUID> PARKOUR = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public static boolean sittingOut(UUID id) {
        return SIT_OUT.contains(id);
    }

    /** Members who'll actually play (everyone except people sitting out). */
    public int activeCount() {
        int n = 0;
        for (UUID id : members) if (!SIT_OUT.contains(id)) n++;
        return n;
    }

    public boolean allReady() {
        int active = 0;
        for (UUID id : members) {
            if (SIT_OUT.contains(id)) continue;
            if (!ready.contains(id)) return false;
            active++;
        }
        return active > 0;
    }

    public boolean inGame() {
        return match != null;
    }
}
