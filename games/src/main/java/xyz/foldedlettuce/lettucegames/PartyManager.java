package xyz.foldedlettuce.lettucegames;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Parties: /p and /pc. */
public class PartyManager implements CommandExecutor, TabCompleter {
    private final LettuceGames plugin;
    private final Map<UUID, Party> byPlayer = new HashMap<>();
    private final long inviteMillis;

    public PartyManager(LettuceGames plugin) {
        this.plugin = plugin;
        this.inviteMillis = plugin.getConfig().getInt("party.invite-expire-seconds", 60) * 1000L;
    }

    /** When off, everyone on the Games server is in one shared group. Switched from the admin menu. */
    public boolean enabled() {
        return plugin.getConfig().getBoolean("parties-enabled", false);
    }

    /** Switches parties on or off without a restart. Only call with no games running. */
    public void setEnabled(boolean on) {
        for (Party party : all()) cancelCountdown(party, null);
        byPlayer.clear();
        global = null;
        plugin.getConfig().set("parties-enabled", on);
        plugin.saveConfig();
        Msg.setup(on);
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getOpenInventory().getTopInventory().getHolder() instanceof Menus.Menu) p.closeInventory();
            if (on) autoParty(p, false);
            else onJoin(p);
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            plugin.lobbyItems(p);
            Msg.send(p, Msg.SYS, on ? "§aParties are on! §7Everyone starts in one public party. Use the §dnether star §7or §e/p help§7."
                    : "§eParties are off. §7Everyone here plays together.");
        }
    }

    private Party global;

    public void onJoin(Player p) {
        if (enabled()) {
            autoParty(p, true);
            return;
        }
        if (global == null) {
            global = new Party(p.getUniqueId());
            global.everyone = true;
        } else {
            if (global.members.isEmpty()) global.leader = p.getUniqueId();
            global.members.add(p.getUniqueId());
        }
        byPlayer.put(p.getUniqueId(), global);
        if (global.inGame()) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (p.isOnline()) Msg.tellraw(p, "[" + Msg.plain("A game is running. ", "gray") + ","
                        + Msg.button("[Spectate]", "aqua", "/spec", "Watch the current game") + "]");
            }, 20L);
        }
    }

    /**
     * Parties on: someone arriving on the Games server joins the oldest public party, or starts one (and leads it) if there
     * isn't one. Invite only parties are never auto-joined. Off with party.auto-join: false.
     */
    private void autoParty(Player p, boolean announce) {
        if (get(p) != null) return;
        if (!plugin.getConfig().getBoolean("party.auto-join", true)) return;
        Party target = null;
        for (Party party : all()) {
            if (!party.open || party.members.isEmpty()) continue;
            if (target == null || party.created < target.created) target = party;
        }
        if (target == null) {
            create(p);
            return;
        }
        join(p, target, announce);
        Party joined = target;
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline() && get(p) == joined) Msg.send(p, Msg.PARTY, "You're in §e" + joined.leaderName()
                    + "§7's public party. Want your own? §e/p leave §7then §e/p create§7.");
        }, 20L);
    }

    /** The shared group everyone is in while parties are off, or null (parties on, or nobody has joined yet). */
    public Party global() {
        return enabled() ? null : global;
    }

    public Party get(Player p) {
        return byPlayer.get(p.getUniqueId());
    }

    public Party get(UUID id) {
        return byPlayer.get(id);
    }

    public Collection<Party> all() {
        return new LinkedHashSet<>(byPlayer.values());
    }

    // ------------------------------------------------------------------ actions

    public Party create(Player p) {
        Party existing = get(p);
        if (existing != null) return existing;
        if (!enabled()) {
            onJoin(p);
            return get(p);
        }
        Party party = new Party(p.getUniqueId());
        byPlayer.put(p.getUniqueId(), party);
        Msg.send(p, Msg.PARTY, "Party created! Invite friends with §e/p invite <name>§7.");
        plugin.lobbyItems(p);
        return party;
    }

    public void invite(Player from, String targetName) {
        Party party = get(from);
        if (party == null) party = create(from);
        if (!party.isLeader(from.getUniqueId())) {
            Msg.send(from, Msg.PARTY, "§cOnly the party leader can invite.");
            return;
        }
        Player to = Bukkit.getPlayerExact(targetName);
        if (to == null) {
            Msg.send(from, Msg.PARTY, "§c" + targetName + " isn't on the Games server right now.");
            return;
        }
        if (to.equals(from)) {
            Msg.send(from, Msg.PARTY, "§cYou can't invite yourself.");
            return;
        }
        if (party.members.contains(to.getUniqueId())) {
            Msg.send(from, Msg.PARTY, "§c" + to.getName() + " is already in your party.");
            return;
        }
        party.invites.put(to.getUniqueId(), System.currentTimeMillis() + inviteMillis);
        party.broadcast("§e" + from.getName() + " §7invited §e" + to.getName() + "§7 to the party.");
        String leader = from.getName();
        Msg.tellraw(to, "[" + Msg.plain("", "gray") + ","
                + "{\"text\":\"Party \",\"color\":\"light_purple\",\"bold\":true},"
                + Msg.plain("» ", "dark_gray") + ","
                + Msg.plain(leader + " invited you to their party! ", "yellow") + ","
                + Msg.button("[Accept]", "green", "/p accept " + leader, "Join " + leader + "'s party") + ","
                + Msg.plain(" ", "gray") + ","
                + Msg.button("[Deny]", "red", "/p deny " + leader, "Ignore this invite") + "]");
        to.playSound(to.getLocation(), "minecraft:entity.experience_orb.pickup", 1f, 1.2f);
    }

    public void accept(Player p, String leaderName) {
        Party target = findInvite(p, leaderName);
        if (target == null) {
            Msg.send(p, Msg.PARTY, "§cYou don't have an invite" + (leaderName == null ? "" : " from " + leaderName) + " (or it expired).");
            return;
        }
        join(p, target);
    }

    public void deny(Player p, String leaderName) {
        Party target = findInvite(p, leaderName);
        if (target == null) {
            Msg.send(p, Msg.PARTY, "§cNo invite to deny.");
            return;
        }
        target.invites.remove(p.getUniqueId());
        Msg.send(p, Msg.PARTY, "Invite denied.");
        Player l = Bukkit.getPlayer(target.leader);
        if (l != null) Msg.send(l, Msg.PARTY, "§e" + p.getName() + " §7denied your invite.");
    }

    private Party findInvite(Player p, String leaderName) {
        long now = System.currentTimeMillis();
        for (Party party : all()) {
            Long exp = party.invites.get(p.getUniqueId());
            if (exp == null) continue;
            if (exp < now) { party.invites.remove(p.getUniqueId()); continue; }
            if (leaderName == null || party.leaderName().equalsIgnoreCase(leaderName)) return party;
        }
        return null;
    }

    public void joinOpen(Player p, String leaderName) {
        Player l = Bukkit.getPlayerExact(leaderName);
        Party party = l == null ? null : get(l);
        if (party == null) {
            Msg.send(p, Msg.PARTY, "§cCouldn't find a party led by " + leaderName + ".");
            return;
        }
        if (!party.open && findInvite(p, null) != party) {
            Msg.send(p, Msg.PARTY, "§cThat party is invite only.");
            return;
        }
        join(p, party);
    }

    private void join(Player p, Party party) {
        join(p, party, true);
    }

    private void join(Player p, Party party, boolean announce) {
        Party old = get(p);
        if (old == party) {
            Msg.send(p, Msg.PARTY, "You're already in that party.");
            return;
        }
        if (old != null) leave(p, false);
        party.invites.remove(p.getUniqueId());
        party.members.add(p.getUniqueId());
        byPlayer.put(p.getUniqueId(), party);
        if (announce) party.broadcast("§a" + p.getName() + " joined the party! §7(" + party.members.size() + " members)");
        cancelCountdown(party, null);
        plugin.lobbyItems(p);
        if (party.inGame()) {
            Msg.tellraw(p, "[" + Msg.plain("A game is running. ", "gray") + ","
                    + Msg.button("[Spectate]", "aqua", "/spec", "Watch the current game") + "]");
        }
    }

    /** @param quit true when the player is logging off */
    public void leave(Player p, boolean quit) {
        if (!enabled() && !quit) {
            Msg.send(p, Msg.SYS, "§cParties are off right now, everyone here plays together.");
            return;
        }
        Party party = get(p);
        if (party == null) {
            if (!quit) Msg.send(p, Msg.PARTY, "§cYou're not in a party.");
            return;
        }
        UUID id = p.getUniqueId();
        if (party.match != null) party.match.removePlayer(p, quit);
        party.members.remove(id);
        party.ready.remove(id);
        party.teams.remove(id);
        party.roles.remove(id);
        byPlayer.remove(id);
        if (!quit) {
            Msg.send(p, Msg.PARTY, "You left the party.");
            if (plugin.matchFor(p.getWorld()) != null) plugin.sendToLobby(p);
            else plugin.lobbyItems(p);
        }
        if (party.members.isEmpty()) {
            cancelCountdown(party, null);
            return;
        }
        if (!party.everyone) party.broadcast("§e" + p.getName() + " §7" + (quit ? "disconnected and left" : "left") + " the party.");
        if (party.activeCount() < plugin.minPlayers() && !plugin.testStart(party)) cancelCountdown(party, "§cStart cancelled, not enough players.");
        if (party.leader.equals(id)) {
            party.leader = party.members.iterator().next();
            if (!party.everyone) party.broadcast("§e" + party.leaderName() + " §7is the new party leader.");
            for (Player m : party.online()) plugin.lobbyItems(m);
        }
        checkReady(party);
    }

    public void kick(Player by, String name) {
        Party party = get(by);
        if (!leaderCheck(by, party)) return;
        UUID target = null;
        for (UUID id : party.members) {
            Player m = Bukkit.getPlayer(id);
            if (m != null && m.getName().equalsIgnoreCase(name)) target = id;
        }
        if (target == null || target.equals(by.getUniqueId())) {
            Msg.send(by, Msg.PARTY, "§c" + name + " isn't in your party.");
            return;
        }
        Player t = Bukkit.getPlayer(target);
        if (t != null) {
            leave(t, false);
            Msg.send(t, Msg.PARTY, "§cYou were kicked from the party.");
        }
    }

    public void promote(Player by, String name) {
        Party party = get(by);
        if (!leaderCheck(by, party)) return;
        for (UUID id : party.members) {
            Player m = Bukkit.getPlayer(id);
            if (m != null && m.getName().equalsIgnoreCase(name) && !id.equals(by.getUniqueId())) {
                party.leader = id;
                party.broadcast("§e" + m.getName() + " §7is the new party leader.");
                for (Player x : party.online()) plugin.lobbyItems(x);
                return;
            }
        }
        Msg.send(by, Msg.PARTY, "§c" + name + " isn't in your party.");
    }

    public void disband(Player by) {
        Party party = get(by);
        if (!leaderCheck(by, party)) return;
        if (party.match != null) party.match.end(null, "The party was disbanded.");
        party.broadcast("§cThe party was disbanded.");
        cancelCountdown(party, null);
        for (UUID id : new ArrayList<>(party.members)) {
            byPlayer.remove(id);
            Player m = Bukkit.getPlayer(id);
            if (m != null) plugin.lobbyItems(m);
        }
        party.members.clear();
    }

    public void setOpen(Player by, boolean open) {
        Party party = get(by);
        if (party == null) party = create(by);
        if (!leaderCheck(by, party)) return;
        party.open = open;
        party.broadcast(open ? "§aThe party is now public. §7Anyone can join with §e/p join " + party.leaderName()
                : "§eThe party is now invite only.");
    }

    public void list(Player p) {
        Party party = get(p);
        if (party != null) {
            p.sendMessage("§d§lYour Party §7(" + party.members.size() + ")" + (party.open ? " §a[Public]" : " §7[Invite only]"));
            for (UUID id : party.members) {
                Player m = Bukkit.getPlayer(id);
                String n = m == null ? "?" : m.getName();
                String star = party.isLeader(id) ? "§6★ " : "§7- ";
                String ready = party.ready.contains(id) ? " §a✔ Ready" : " §c✖ Not ready";
                TeamColor t = party.mode.isHunt() || party.mode == Mode.ZOMBIES || party.mode == Mode.FOOTBALL || party.mode == Mode.PARTYGAMES
                        || party.mode == Mode.BASEBALL ? null : TeamColor.picked(party, id);
                p.sendMessage("  " + star + "§f" + n + ready + (t == null ? "" : " " + t.code + "[" + t.label(party.mode) + "]"));
            }
        }
        List<Party> openParties = new ArrayList<>();
        for (Party o : all()) if (o.open && o != party) openParties.add(o);
        if (!openParties.isEmpty()) {
            p.sendMessage("§d§lPublic Parties:");
            for (Party o : openParties) {
                Msg.tellraw(p, "[" + Msg.plain("  " + o.leaderName() + "'s party (" + o.members.size() + ") ", "white") + ","
                        + Msg.button("[Join]", "green", "/p join " + o.leaderName(), "Join this party") + "]");
            }
        } else if (party == null) {
            Msg.send(p, Msg.PARTY, "You're not in a party and there are no public parties. §e/p create");
        }
    }

    private boolean leaderCheck(Player p, Party party) {
        if (party == null) {
            Msg.send(p, Msg.PARTY, "§cYou're not in a party.");
            return false;
        }
        if (!party.isLeader(p.getUniqueId())) {
            Msg.send(p, Msg.PARTY, "§cOnly the party leader can do that.");
            return false;
        }
        return true;
    }

    // ------------------------------------------------------------------ ready / start

    /** Quietly takes someone out of the ready list. */
    public void unready(Player p) {
        Party party = get(p);
        if (party == null || !party.ready.remove(p.getUniqueId())) return;
        for (Player m : party.online()) plugin.lobbyItems(m);
        plugin.menus().refreshParty(party);
    }

    public void toggleReady(Player p) {
        if (plugin.football().busy(p)) {
            Msg.send(p, Msg.PARTY, "§cYou're in a Football game. §e/leave §cfirst.");
            return;
        }
        if (plugin.baseball().busy(p)) {
            Msg.send(p, Msg.PARTY, "§cYou're in a Baseball game. §e/leave §cfirst.");
            return;
        }
        if (plugin.zombies().busy(p)) {
            Msg.send(p, Msg.PARTY, "§cYou're in a Zombies game. §e/leave §cfirst.");
            return;
        }
        if (plugin.partyGames().busy(p)) {
            Msg.send(p, Msg.PARTY, "§cYou're in a Party Games game. §e/leave §cfirst.");
            return;
        }
        if (plugin.sg().inEditMap(p) || plugin.zombies().inEditMap(p) || plugin.football().inEditMap(p)
                || plugin.baseball().inEditMap(p)) {
            Msg.send(p, Msg.PARTY, "§cYou're editing a map. §e/leave §cfirst.");
            return;
        }
        Party party = get(p);
        if (party == null) party = create(p);
        if (party.inGame()) {
            Msg.send(p, Msg.PARTY, "§cA game is already running. §e/spec §cto watch.");
            return;
        }
        UUID id = p.getUniqueId();
        if (Party.sittingOut(id)) {
            Msg.send(p, Msg.PARTY, "§cYou're sitting out. §7Stop sitting out first to ready up. §e/p sitout");
            return;
        }
        boolean nowReady = !party.ready.remove(id);
        if (nowReady) party.ready.add(id);
        p.playSound(p.getLocation(), "minecraft:ui.button.click", 0.6f, nowReady ? 1.6f : 0.8f);

        party.broadcast((nowReady ? "§a" + p.getName() + " is ready!" : "§c" + p.getName() + " is no longer ready.")
                + " §7(" + party.ready.size() + "/" + party.activeCount() + ")");

        if (party.everyone) {
            // parties off: the first ready starts a countdown, whoever's ready when it hits 0 plays
            for (Player m : party.online()) plugin.lobbyItems(m);
            plugin.menus().refreshParty(party);
            if (!nowReady) {
                if (party.ready.isEmpty()) cancelCountdown(party, "§cCountdown stopped, nobody's ready.");
                return;
            }
            if (party.countdown == null) {
                int secs = plugin.getConfig().getInt("ready-countdown-seconds", 60);
                party.broadcast("§a§lGame starts in " + secs + "s! §7Right-click the §adye §7to join in.");
                startCountdown(party, secs);
            } else if (party.allReady() && party.countdownLeft > 5) {
                party.countdownLeft = 5;
                party.broadcast("§aEveryone's ready, starting in 5!");
            }
            return;
        }

        if (!nowReady) cancelCountdown(party, "§cStart cancelled, " + p.getName() + " unreadied.");
        for (Player m : party.online()) plugin.lobbyItems(m);
        plugin.menus().refreshParty(party);

        if (nowReady && party.allReady() && party.activeCount() < plugin.minPlayers() && !plugin.testStart(party)) {
            Msg.tellraw(p, "[" + Msg.plain("You need at least " + plugin.minPlayers() + " players to start. ", "red") + ","
                    + Msg.suggest("[Invite someone]", "yellow", "/p invite ", "Fills in /p invite") + "]");
            return;
        }
        checkReady(party);
    }

    public void checkReady(Party party) {
        if (party.everyone) {
            if (party.countdown != null && party.ready.isEmpty()) cancelCountdown(party, "§cCountdown stopped, nobody's ready.");
            return;
        }
        if (party.inGame() || party.countdown != null) return;
        if (party.allReady() && (party.activeCount() >= plugin.minPlayers() || plugin.testStart(party))) startCountdown(party);
    }

    /** Sit out of games (you join as a spectator when everyone readies up) until you toggle it off. Sticks across games. */
    public void toggleSitOut(Player p) {
        UUID id = p.getUniqueId();
        if (Party.FORCED.contains(id)) {
            Msg.send(p, Msg.SYS, "§cAn admin sat you out. Only an admin can put you back in.");
            return;
        }
        Party.AFK.remove(id);
        Party.PARKOUR.remove(id);
        boolean nowOut = !Party.sittingOut(id);
        setSitOut(p, nowOut, nowOut
                ? "§e" + p.getName() + " is sitting out. §7They'll spectate until they stop sitting out."
                : "§a" + p.getName() + " stopped sitting out, ready up to play!");
    }

    /** Auto AFK: sit them out until they move again. */
    public void markAfk(Player p) {
        UUID id = p.getUniqueId();
        if (Party.sittingOut(id)) return;
        Party.AFK.add(id);
        setSitOut(p, true, "§e" + p.getName() + " is AFK and sitting out.");
    }

    /** They moved again: undo an automatic sit out (never a manual or admin one). */
    public void returnFromAfk(Player p) {
        if (!Party.AFK.remove(p.getUniqueId())) return;
        setSitOut(p, false, "§a" + p.getName() + " is back, ready up to play!");
    }

    /** Players with a parkour run going, so only starting and ending one changes anything. */
    private final java.util.Set<UUID> running = new java.util.HashSet<>();

    /** LettuceParkour marks runners: they sit out until the run is over. */
    public void watchParkour() {
        running.removeIf(id -> {
            if (Bukkit.getPlayer(id) != null) return false;
            if (Party.PARKOUR.remove(id)) Party.SIT_OUT.remove(id);
            return true;
        });
        for (Player p : Bukkit.getOnlinePlayers()) {
            UUID id = p.getUniqueId();
            if (p.hasMetadata("lettuce-parkour")) {
                if (!running.add(id) || Party.sittingOut(id)) continue;
                Party.PARKOUR.add(id);
                setSitOut(p, true, "§e" + p.getName() + " is doing parkour and sitting out.");
            } else if (running.remove(id)) {
                if (Party.PARKOUR.remove(id)) setSitOut(p, false, "§a" + p.getName() + " is done with parkour, ready up to play!");
                else plugin.lobbyItems(p);
            }
        }
    }

    /** Admin toggle. @return true if the player is now forced to sit out */
    public boolean toggleForcedSitOut(Player p) {
        UUID id = p.getUniqueId();
        Party.AFK.remove(id);
        Party.PARKOUR.remove(id);
        boolean force = !Party.FORCED.remove(id);
        if (force) Party.FORCED.add(id);
        setSitOut(p, force, force
                ? "§e" + p.getName() + " was sat out by an admin."
                : "§a" + p.getName() + " was put back in by an admin, ready up to play!");
        // someone who was already sitting out, or not in a party, may not see the broadcast
        Msg.send(p, Msg.SYS, force ? "§eAn admin sat you out. §7You'll spectate until an admin puts you back in."
                : "§aAn admin put you back in.");
        return force;
    }

    private void setSitOut(Player p, boolean nowOut, String announcement) {
        Party party = get(p);
        UUID id = p.getUniqueId();
        if (nowOut) Party.SIT_OUT.add(id);
        else Party.SIT_OUT.remove(id);
        p.playSound(p.getLocation(), "minecraft:ui.button.click", 0.6f, nowOut ? 0.8f : 1.6f);
        if (party == null) {
            // not in a party: nobody else to tell, and no reason to make one
            Msg.send(p, Msg.SYS, nowOut ? "§eYou're sitting out." : "§aYou're no longer sitting out.");
            plugin.lobbyItems(p);
            return;
        }

        if (nowOut) {
            party.ready.remove(id);
            party.broadcast(announcement);
            if (party.inGame()) Msg.send(p, Msg.PARTY, "§7A game is running, use §e/spec §7to watch it.");
        } else {
            party.broadcast(announcement);
        }
        for (Player m : party.online()) plugin.lobbyItems(m);
        plugin.menus().refreshParty(party);

        if (party.inGame()) return;
        if (party.everyone) {
            if (party.countdown != null && party.ready.isEmpty()) cancelCountdown(party, "§cCountdown stopped, nobody's ready.");
            else if (party.countdown != null && party.allReady() && party.countdownLeft > 5) {
                party.countdownLeft = 5;
                party.broadcast("§aEveryone's ready, starting in 5!");
            }
            return;
        }
        if (nowOut) {
            if (party.countdown != null && party.activeCount() < plugin.minPlayers() && !plugin.testStart(party)) {
                cancelCountdown(party, "§cStart cancelled, not enough players.");
            } else {
                checkReady(party);
            }
        } else {
            cancelCountdown(party, "§cStart cancelled, " + p.getName() + " is back in and needs to ready up.");
        }
    }

    public void forceStart(Player p) {
        Party party = get(p);
        if (party == null) party = create(p);
        if (!leaderCheck(p, party)) return;
        if (party.inGame()) {
            Msg.send(p, Msg.PARTY, "§cA game is already running.");
            return;
        }
        if (party.everyone) {
            if (Party.sittingOut(p.getUniqueId())) {
                Msg.send(p, Msg.PARTY, "§cYou're sitting out. §7Stop sitting out first. §e/p sitout");
                return;
            }
            party.ready.add(p.getUniqueId());
            if (party.ready.size() < plugin.minPlayers() && !plugin.canTest(p)) {
                Msg.send(p, Msg.SYS, "§cAt least " + plugin.minPlayers() + " people need to be ready.");
                return;
            }
            party.forced = party.ready.size() < plugin.minPlayers();
            party.broadcast("§e" + p.getName() + " §7skipped the countdown.");
            if (party.countdown != null) party.countdownLeft = Math.min(party.countdownLeft, 3);
            else startCountdown(party, 3);
            return;
        }
        if (party.countdown != null) return;
        if (party.activeCount() < plugin.minPlayers() && !plugin.canTest(p)) {
            Msg.send(p, Msg.PARTY, "§cYou need at least " + plugin.minPlayers() + " players to start.");
            return;
        }
        party.broadcast("§e" + p.getName() + " §7force-started the game.");
        startCountdown(party);
    }

    /** Admin menu: ready up everyone who isn't sitting out and start in 3. @return false if nobody can play */
    public boolean adminStart(Party party) {
        for (Player m : party.online()) if (!Party.sittingOut(m.getUniqueId()) && !plugin.sg().inEditMap(m)
                && !plugin.zombies().inEditMap(m) && !plugin.zombies().busy(m)
                && !plugin.football().inEditMap(m) && !plugin.football().busy(m)
                && !plugin.baseball().inEditMap(m) && !plugin.baseball().busy(m)
                && !plugin.partyGames().busy(m)) party.ready.add(m.getUniqueId());
        if (party.ready.isEmpty()) return false;
        party.forced = party.ready.size() < plugin.minPlayers();
        party.broadcast("§eAn admin started the game.");
        if (party.countdown != null) party.countdownLeft = Math.min(party.countdownLeft, 3);
        else startCountdown(party, 3);
        for (Player m : party.online()) plugin.lobbyItems(m);
        plugin.menus().refreshParty(party);
        return true;
    }

    /** Admin menu: stop the countdown and unready everyone. */
    public void adminCancel(Party party) {
        cancelCountdown(party, "§cAn admin stopped the countdown.");
        party.ready.clear();
        for (Player m : party.online()) plugin.lobbyItems(m);
        plugin.menus().refreshParty(party);
    }

    private void startCountdown(Party party) {
        party.broadcast("§aGame starting...");
        startCountdown(party, plugin.getConfig().getInt("start-countdown-seconds", 5));
    }

    private void startCountdown(Party party, int seconds) {
        if (!plugin.canStartMatch()) {
            party.broadcast("§cThere are already " + plugin.activeMatches() + " games running, wait for one to finish.");
            return;
        }
        party.countdownLeft = seconds;
        party.countdown = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (party.members.isEmpty()) { cancelCountdown(party, null); return; }
            if (party.countdownLeft <= 0) {
                if (party.everyone && party.ready.size() < plugin.minPlayers() && !party.forced && !plugin.testStart(party)) {
                    cancelCountdown(party, "§cNot enough people ready (need " + plugin.minPlayers()
                            + "). Ready up again to restart the countdown.");
                    party.ready.clear();
                    for (Player m : party.online()) plugin.lobbyItems(m);
                    return;
                }
                party.countdown.cancel();
                party.countdown = null;
                party.forced = false;
                rollShuffle(party);
                plugin.startMatch(party);
                return;
            }
            // everyone's ready (however that happened): no reason to sit through the long countdown
            if (party.everyone && party.countdownLeft > 5 && party.allReady() && (party.ready.size() >= plugin.minPlayers() || plugin.testStart(party))) {
                party.countdownLeft = 5;
                party.broadcast("§aEveryone's ready, starting in 5!");
            }
            int left = party.countdownLeft;
            for (Player m : party.online()) {
                if (plugin.zombies().busy(m) || plugin.football().busy(m) || plugin.baseball().busy(m)) continue;
                if (plugin.partyGames().busy(m)) continue;
                boolean in = !party.everyone || party.ready.contains(m.getUniqueId());
                // AFK players keep their AFK title instead of the countdown
                if (left <= 10 && !Party.AFK.contains(m.getUniqueId())) {
                    m.sendTitle("§c§l" + left, in ? "§7" + (party.shuffle ? "A random game" : party.mode.display) + " starting..." : "§7Right-click the dye to join!", 0, 25, 5);
                    m.playSound(m.getLocation(), "minecraft:block.note_block.pling", 1f, 1f);
                }
                if (party.everyone) {
                    m.sendActionBar("§eGame starts in §f" + Msg.time(left) + " §8• §a" + party.ready.size() + " ready"
                            + (in ? " §8• §aYou're in!" : " §8• §7Right-click the dye to join"));
                }
            }
            if (party.everyone && (left == 30 || left == 15)) party.broadcast("§eGame starts in " + left + "s! §7" + party.ready.size() + " ready.");
            party.countdownLeft--;
        }, 0L, 20L);
    }

    /** Game Shuffle on: swap the party to a random game (never the one it just played) right before it starts. */
    private void rollShuffle(Party party) {
        if (!party.shuffle) return;
        List<String> skip = plugin.getConfig().getStringList("shuffle-excluded-modes");
        List<Mode> pool = new ArrayList<>();
        for (Mode m : Mode.values()) {
            if (m.hidden() || skip.stream().anyMatch(m.key::equalsIgnoreCase)) continue;
            pool.add(m);
        }
        if (pool.size() > 1) pool.remove(party.mode);
        if (pool.isEmpty()) return;
        Mode pick = pool.get(java.util.concurrent.ThreadLocalRandom.current().nextInt(pool.size()));
        party.setMode(pick);
        // team and role picks were for the old game
        party.teams.clear();
        party.roles.clear();
        plugin.stats().updateHologramTexts();
        party.broadcast("§d§l✦ Shuffle §7rolled §b§l" + pick.display + "§7!");
        for (Player x : party.online()) {
            x.sendTitle("§d§lSHUFFLE", "§f" + pick.display, 5, 40, 10);
            plugin.lobbyItems(x);
        }
        plugin.menus().refreshParty(party);
    }

    /** Game Shuffle: turn it on or off (null flips it). Leader only, not while a game is starting or running. */
    public void toggleShuffle(Player p, Boolean on) {
        Party party = get(p);
        if (party == null) {
            Msg.send(p, Msg.PARTY, "§cYou're not in a party.");
            return;
        }
        if (!party.isLeader(p.getUniqueId())) {
            Msg.send(p, party.everyone ? Msg.SYS : Msg.PARTY, "§cOnly the party leader (§e" + party.leaderName() + "§c) can change that.");
            return;
        }
        if (party.inGame() || party.countdown != null) {
            Msg.send(p, Msg.PARTY, "§cCan't change Shuffle while a game is starting or running.");
            return;
        }
        party.shuffle = on == null ? !party.shuffle : on;
        party.broadcast("§e" + p.getName() + " §7turned §d§lGame Shuffle " + (party.shuffle ? "§aon§7. A random game is picked every time you start."
                : "§coff§7. Back to the game you picked."));
        plugin.menus().refreshParty(party);
    }

    public void cancelCountdown(Party party, String why) {
        party.forced = false;
        if (party.countdown != null) {
            party.countdown.cancel();
            party.countdown = null;
            if (why != null) party.broadcast(why);
        }
    }

    // ------------------------------------------------------------------ commands

    private void help(Player p) {
        p.sendMessage("§d§lPARTIES §7- Play with friends!");
        p.sendMessage("§f/p create §7: Create a party");
        p.sendMessage("§f/p invite <name> §7: Invite players");
        p.sendMessage("§f/p accept §7/ §f/p deny §7: Answer an invite");
        p.sendMessage("§f/p join <leader> §7: Join a public party");
        p.sendMessage("§f/p open §7/ §f/p close §7: Public or invite only");
        p.sendMessage("§f/p list §7: Members and public parties");
        p.sendMessage("§f/p leave §7: Leave your party");
        p.sendMessage("§f/p kick <name> §7: Kick someone §8(leader)");
        p.sendMessage("§f/p lead <name> §7: Hand off leader §8(leader)");
        p.sendMessage("§f/p disband §7: Kill the party §8(leader)");
        p.sendMessage("§f/p ready §7: Ready up, game starts when everyone's ready");
        p.sendMessage("§f/p sitout §7: Sit out, you spectate every game until you toggle it off");
        p.sendMessage("§f/p start §7: Force start §8(leader)");
        p.sendMessage("§f/p shuffle [on|off] §7: Game Shuffle, a random game every time you start §8(leader)");
        p.sendMessage("§f/p menu §7/ §f/p settings §7: Party menu or game settings");
        p.sendMessage("§f/p chat <message> §7(or §f/pc§7): Party chat");
        p.sendMessage("§f/pc <msg> §7: Party chat");
        p.sendMessage("§7Nether Star = party menu, Comparator = game settings (leader changes them).");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            sender.sendMessage("Players only.");
            return true;
        }
        if (!enabled()) {
            if (cmd.getName().equalsIgnoreCase("pc")) {
                Msg.send(p, Msg.SYS, "§cParty chat is off while parties are off. Just use normal chat.");
                return true;
            }
            String sub0 = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
            switch (sub0) {
                case "ready" -> toggleReady(p);
                case "sitout", "sit", "spectate" -> toggleSitOut(p);
                case "start" -> forceStart(p);
                case "shuffle" -> toggleShuffle(p, shuffleArg(args));
                case "menu", "settings" -> plugin.menus().openMain(p);
                case "help" -> {
                    p.sendMessage("§a§lGames §7(parties are off, everyone plays together)");
                    p.sendMessage("§f/p shuffle [on|off] §7: Game Shuffle, a random game every time");
                    p.sendMessage("§f/p ready §7: Ready up or unready");
                    p.sendMessage("§f/p sitout §7: Sit out until you toggle it off");
                    p.sendMessage("§f/p start §7: Force start");
                    p.sendMessage("§f/p settings §7: Game mode and settings");
                }
                default -> Msg.send(p, Msg.SYS, "Parties are off right now, everyone on the Games server plays together. "
                        + "Right-click the §edye §7to ready up, the §ecomparator §7for settings. §e/p start §7force starts.");
            }
            return true;
        }
        if (cmd.getName().equalsIgnoreCase("pc")) {
            partyChat(p, String.join(" ", args));
            return true;
        }
        if (args.length == 0) {
            help(p);
            return true;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        String arg = args.length > 1 ? args[1] : null;
        switch (sub) {
            case "create" -> create(p);
            case "invite", "inv", "add" -> {
                if (arg == null) Msg.send(p, Msg.PARTY, "§cUsage: /p invite <name>");
                else for (int i = 1; i < args.length; i++) invite(p, args[i]);
            }
            case "accept" -> accept(p, arg);
            case "deny", "decline" -> deny(p, arg);
            case "join" -> {
                if (arg == null) accept(p, null);
                else joinOpen(p, arg);
            }
            case "open", "public" -> setOpen(p, true);
            case "close", "private" -> setOpen(p, false);
            case "list", "info" -> list(p);
            case "leave", "quit" -> leave(p, false);
            case "kick", "remove" -> {
                if (arg == null) Msg.send(p, Msg.PARTY, "§cUsage: /p kick <name>");
                else kick(p, arg);
            }
            case "lead", "leader", "promote", "transfer" -> {
                if (arg == null) Msg.send(p, Msg.PARTY, "§cUsage: /p lead <name>");
                else promote(p, arg);
            }
            case "disband" -> disband(p);
            case "help" -> help(p);
            case "ready" -> toggleReady(p);
            case "sitout", "sit" -> toggleSitOut(p);
            case "start" -> forceStart(p);
            case "shuffle" -> toggleShuffle(p, shuffleArg(args));
            case "menu" -> plugin.menus().openParty(p);
            case "settings" -> plugin.menus().openMain(p);
            case "chat" -> partyChat(p, String.join(" ", java.util.Arrays.copyOfRange(args, 1, args.length)));
            default -> {
                // "/p Steve" invites like most servers
                if (args.length == 1) invite(p, args[0]);
                else help(p);
            }
        }
        return true;
    }

    private static Boolean shuffleArg(String[] args) {
        if (args.length < 2) return null;
        return switch (args[1].toLowerCase(Locale.ROOT)) {
            case "on", "true", "yes" -> true;
            case "off", "false", "no" -> false;
            default -> null;
        };
    }

    private void partyChat(Player p, String msg) {
        Party party = get(p);
        if (party == null) {
            Msg.send(p, Msg.PARTY, "§cYou're not in a party.");
            return;
        }
        if (msg.isBlank()) {
            Msg.send(p, Msg.PARTY, "§cUsage: /pc <message>");
            return;
        }
        String star = party.isLeader(p.getUniqueId()) ? "§6★" : "";
        for (Player m : party.online()) m.sendMessage("§d§lParty §8» " + star + "§f" + p.getName() + "§7: §f" + msg);
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (cmd.getName().equalsIgnoreCase("pc")) return out;
        if (args.length == 1) {
            String[] subs = enabled() ? new String[]{"create", "invite", "accept", "deny", "join", "open", "close", "list",
                    "leave", "kick", "lead", "disband", "ready", "sitout", "start", "shuffle", "menu", "settings", "chat", "help"}
                    : new String[]{"ready", "sitout", "start", "shuffle", "settings", "help"};
            for (String s : subs) {
                if (s.startsWith(args[0].toLowerCase(Locale.ROOT))) out.add(s);
            }
        } else if (args.length == 2 && args[0].equalsIgnoreCase("shuffle")) {
            for (String o : new String[]{"on", "off"}) if (o.startsWith(args[1].toLowerCase(Locale.ROOT))) out.add(o);
        } else if (enabled() && (args.length == 2 && List.of("invite", "accept", "deny", "join", "kick", "lead")
                .contains(args[0].toLowerCase(Locale.ROOT)) || args.length > 2 && args[0].equalsIgnoreCase("invite"))) {
            for (Player o : Bukkit.getOnlinePlayers()) {
                if (o.getName().toLowerCase(Locale.ROOT).startsWith(args[args.length - 1].toLowerCase(Locale.ROOT))) out.add(o.getName());
            }
        }
        return out;
    }
}
