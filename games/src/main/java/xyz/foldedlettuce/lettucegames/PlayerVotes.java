package xyz.foldedlettuce.lettucegames;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Player votes: sit someone out as AFK (/voteafk) or lock their game settings until they disconnect (/votelock). */
public class PlayerVotes implements CommandExecutor, Listener {
    private enum Type { AFK, LOCK }

    private record Key(Type type, UUID target) {}

    private final LettuceGames plugin;
    private final Map<Key, Set<UUID>> votes = new HashMap<>();

    public PlayerVotes(LettuceGames plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] args) {
        if (!(s instanceof Player p)) {
            s.sendMessage("Players only.");
            return true;
        }
        Type type = cmd.getName().equalsIgnoreCase("votelock") ? Type.LOCK : Type.AFK;
        String command = type == Type.LOCK ? "/votelock " : "/voteafk ";
        if (args.length != 1) {
            say(p, "§cUsage: " + command + "<player>");
            return true;
        }
        Player t = Bukkit.getPlayerExact(args[0]);
        if (t == null) {
            say(p, "§cThat player isn't online.");
            return true;
        }
        UUID target = t.getUniqueId();
        if (t.equals(p)) say(p, "§cYou can't vote on yourself.");
        else if (AdminMenu.isAdmin(t)) say(p, "§cYou can't vote on an admin.");
        else if (Party.AFK.contains(p.getUniqueId())) say(p, "§cAFK players can't vote.");
        else if (type == Type.AFK && Party.sittingOut(target)) say(p, "§c" + t.getName() + " is already sitting out.");
        else if (type == Type.LOCK && Party.settingsLocked(target)) say(p, "§c" + t.getName() + " is already locked out of settings.");
        else vote(p, t, type, command + t.getName());
        return true;
    }

    private void vote(Player p, Player t, Type type, String command) {
        Key key = new Key(type, t.getUniqueId());
        List<? extends Player> voters = Bukkit.getOnlinePlayers().stream()
                .filter(v -> !v.equals(t) && !Party.AFK.contains(v.getUniqueId())).toList();
        int min = Math.max(1, plugin.getConfig().getInt("votes.min-yes", 2));
        if (voters.size() < min) {
            say(p, "§cNot enough players to vote, it takes at least " + min + " besides " + t.getName() + ".");
            return;
        }
        int need = Math.max(min, voters.size() / 2 + 1);

        boolean started = !votes.containsKey(key);
        Set<UUID> yes = votes.computeIfAbsent(key, k -> new HashSet<>());
        if (!yes.add(p.getUniqueId())) {
            say(p, "§7You already voted.");
            return;
        }
        if (started) {
            long ticks = 20L * Math.max(10, plugin.getConfig().getInt("votes.expire-seconds", 60));
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                // only expire this vote, not a newer one on the same player
                if (votes.remove(key, yes)) announce("§7The vote on " + t.getName() + " ran out.");
            }, ticks);
        }
        int count = (int) voters.stream().filter(v -> yes.contains(v.getUniqueId())).count();
        String what = type == Type.AFK ? "sit out §f" + t.getName() + " §7as AFK"
                : "lock §f" + t.getName() + " §7out of game settings";
        announce("§e" + p.getName() + " §7voted to " + what + " §8(§f" + count + "§7/" + need + "§8)");
        if (count < need) {
            for (Player v : voters) {
                if (!yes.contains(v.getUniqueId())) {
                    Msg.tellraw(v, "[" + Msg.button("[Vote yes]", "green", command, command) + "]");
                }
            }
            return;
        }
        votes.remove(key);
        if (type == Type.LOCK) {
            Party.VOTE_LOCKED.add(t.getUniqueId());
            t.closeInventory();
            announce("§eVote passed. §f" + t.getName() + " §7can't change game settings until they reconnect.");
            return;
        }
        Match m = plugin.matchFor(t.getWorld());
        if (m != null && m.alive.contains(t.getUniqueId())) {
            if (m.loading) {
                announce("§cThe game's still loading, vote again in a moment.");
                return;
            }
            m.benchPlayer(t, "was voted AFK");
        }
        plugin.parties().markAfk(t);
        t.sendTitle("§e§lAFK", "§7You were voted AFK. Move to come back.", 5, 80, 20);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        Party.VOTE_LOCKED.remove(id);
        votes.keySet().removeIf(k -> k.target().equals(id));
        votes.values().forEach(v -> v.remove(id));
    }

    private void announce(String text) {
        for (Player p : Bukkit.getOnlinePlayers()) say(p, text);
    }

    private void say(Player p, String text) {
        Msg.send(p, Msg.SYS, text);
    }
}
