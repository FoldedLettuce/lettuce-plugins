package xyz.foldedlettuce.lettucecore;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FireworkEffect;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.Statistic;
import org.bukkit.TreeType;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.block.Sign;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Animals;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.Boat;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.Fireball;
import org.bukkit.entity.Item;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Minecart;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Monster;
import org.bukkit.entity.Painting;
import org.bukkit.entity.Player;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

/** The admin and fun commands from EssentialsX. Only switches on when Essentials isn't installed. */
final class Admin implements Listener {
    private static final String NICK = "lettuce-nick", VANISHED = "lettuce-vanished";
    private static final List<String> MODES = List.of("survival", "creative", "adventure", "spectator");
    private static final List<String> REMOVABLE = List.of("drops", "arrows", "mobs", "monsters", "animals",
            "boats", "minecarts", "xp", "paintings", "itemframes", "all");

    private final LettuceCore plugin;
    private final Map<String, Cmd> commands = new LinkedHashMap<>();
    /** category -> command names, for /help */
    private final Map<String, List<String>> groups = new LinkedHashMap<>();
    private final Set<UUID> flying = new HashSet<>(), gods = new HashSet<>(), vanished = new HashSet<>();
    private final Set<UUID> noConfirm = new HashSet<>();
    private final Map<UUID, Long> clearAsked = new java.util.HashMap<>();
    private final Set<Inventory> readOnly = new HashSet<>();
    private final Set<UUID> harmless = new HashSet<>();
    private String group;
    private boolean on;

    private final Network network;

    Admin(LettuceCore plugin, Network network) {
        this.plugin = plugin;
        this.network = network;
    }

    /** Thrown to stop a command with a message for the sender. */
    private static final class Stop extends RuntimeException {
        Stop(String message) {
            super(message, null, false, false);
        }
    }

    private final class Cmd extends Command {
        private final String permission;
        private final BiConsumer<CommandSender, String[]> run;
        private final BiFunction<CommandSender, String[], List<String>> options;

        Cmd(String name, String permission, BiConsumer<CommandSender, String[]> run,
            BiFunction<CommandSender, String[], List<String>> options) {
            super(name, "", "/" + name, List.of());
            this.permission = permission;
            this.run = run;
            this.options = options;
        }

        @Override
        public boolean execute(CommandSender s, String label, String[] args) {
            if (!s.hasPermission(permission)) {
                say(s, "&cYou don't have permission for that.");
                return true;
            }
            try {
                if (!forwarded(s, getName(), permission, args)) run.accept(s, args);
            } catch (Stop stop) {
                say(s, stop.getMessage());
            }
            return true;
        }

        @Override
        public List<String> tabComplete(CommandSender s, String alias, String[] args) {
            if (!s.hasPermission(permission) || args.length == 0) return List.of();
            String typed = args[args.length - 1].toLowerCase(Locale.ROOT);
            return options.apply(s, args).stream().filter(o -> o.toLowerCase(Locale.ROOT).startsWith(typed))
                    .limit(100).toList();
        }
    }

    /** Which argument names the player, for the commands that work on someone on another server. */
    private static int targetArg(String name, String[] a) {
        return switch (name) {
            case "gamemode", "gm", "exp", "nick" -> 1;
            case "speed" -> a.length > 1 && (a[0].equalsIgnoreCase("walk") || a[0].equalsIgnoreCase("fly")) ? 2 : 1;
            case "gms", "gmc", "gma", "gmsp", "fly", "god", "heal", "feed", "ext", "rest", "give", "whois",
                    "playtime", "getpos", "kill", "clearinventory", "ci", "vanish", "v" -> 0;
            default -> -1;
        };
    }

    /** If the player named is on another server, sends the command there. Permissions are checked here first. */
    private boolean forwarded(CommandSender s, String name, String permission, String[] a) {
        int i = targetArg(name, a);
        if (i < 0 || a.length <= i) return false;
        String who = network.elsewhere(s, a[i]);
        if (who == null) return false;
        if (!List.of("give", "whois", "kill").contains(name) && !s.hasPermission(permission + ".others")) {
            throw new Stop("&cYou can't do that to other players.");
        }
        if (permission.equals("essentials.gamemode")) {
            String mode = name.equals("gamemode") || name.equals("gm") ? a[0].toLowerCase(Locale.ROOT) : name;
            mode = switch (mode) {
                case "survival", "s", "0", "gms" -> "survival";
                case "creative", "c", "1", "gmc" -> "creative";
                case "adventure", "a", "2", "gma" -> "adventure";
                case "spectator", "sp", "3", "gmsp" -> "spectator";
                default -> throw new Stop("&cUnknown game mode.");
            };
            if (!s.hasPermission(permission + "." + mode)) throw new Stop("&cYou can't use " + mode + " mode.");
        }
        if (name.equals("exp") && !a[0].equalsIgnoreCase("show") && !s.hasPermission("essentials.exp." + a[0].toLowerCase(Locale.ROOT))) {
            throw new Stop("&cYou can't do that.");
        }
        Player me = (Player) s;
        if ((name.equals("clearinventory") || name.equals("ci")) && !noConfirm.contains(me.getUniqueId())) {
            Long asked = clearAsked.put(me.getUniqueId(), System.currentTimeMillis());
            if (asked == null || System.currentTimeMillis() - asked > 15_000) {
                throw new Stop("&eRun it again to clear " + who + "'s inventory.");
            }
            clearAsked.remove(me.getUniqueId());
        }
        List<String> fields = new ArrayList<>(List.of("run", who, name));
        fields.addAll(Arrays.asList(a));
        fields.set(3 + i, who);
        network.send(me, fields.toArray(String[]::new));
        return true;
    }

    /** A command that arrived from another server, already allowed there. */
    void remote(CommandSender reply, Player target, String name, String[] args) {
        Cmd cmd = commands.get(name);
        if (cmd == null || targetArg(name, args) < 0) return;
        if (name.equals("kill") && target.hasPermission("essentials.kill.exempt")) {
            say(reply, "&cYou can't kill them.");
            return;
        }
        try {
            cmd.run.accept(reply, args);
        } catch (Stop stop) {
            say(reply, stop.getMessage());
        }
    }

    private void add(String name, String permission, BiConsumer<CommandSender, String[]> run,
                     BiFunction<CommandSender, String[], List<String>> options, String... aliases) {
        commands.put(name, new Cmd(name, permission, run, options));
        for (String alias : aliases) commands.put(alias, new Cmd(alias, permission, run, options));
        groups.computeIfAbsent(group, k -> new ArrayList<>()).add(name);
    }

    void start() {
        on = plugin.getServer().getPluginManager().getPlugin("Essentials") == null;
        if (!on) return;

        group = "Player";
        add("gamemode", "essentials.gamemode", (s, a) -> gamemode(s, arg(a, 0, "/gamemode <mode> [player]"), a, 1),
                (s, a) -> a.length == 1 ? MODES : a.length == 2 ? names(s) : List.of(), "gm");
        Map.of("gms", "survival", "gmc", "creative", "gma", "adventure", "gmsp", "spectator").forEach((name, mode) ->
                add(name, "essentials.gamemode", (s, a) -> gamemode(s, mode, a, 0), this::firstName));
        add("fly", "essentials.fly", (s, a) -> {
            Player p = target(s, a, 0, "essentials.fly.others");
            boolean now = toggle(flying, p);
            boolean allowed = now || p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR;
            p.setAllowFlight(allowed);
            if (!allowed) p.setFlying(false);
            tellBoth(s, p, "Flying " + (now ? "on" : "off"));
        }, this::firstName);
        add("god", "essentials.god", (s, a) -> {
            Player p = target(s, a, 0, "essentials.god.others");
            tellBoth(s, p, "God mode " + (toggle(gods, p) ? "on" : "off"));
        }, this::firstName);
        add("speed", "essentials.speed", this::speed,
                (s, a) -> a.length == 1 ? List.of("walk", "fly", "1", "2", "5", "10") : a.length == 3 ? names(s) : List.of());
        add("heal", "essentials.heal", (s, a) -> {
            Player p = target(s, a, 0, "essentials.heal.others");
            var max = p.getAttribute(Attribute.MAX_HEALTH);
            p.setHealth(max == null ? 20 : max.getValue());
            p.setFoodLevel(20);
            p.setFireTicks(0);
            p.getActivePotionEffects().forEach(e -> p.removePotionEffect(e.getType()));
            tellBoth(s, p, "Healed");
        }, this::firstName);
        add("feed", "essentials.feed", (s, a) -> {
            Player p = target(s, a, 0, "essentials.feed.others");
            p.setFoodLevel(20);
            p.setSaturation(10);
            tellBoth(s, p, "Fed");
        }, this::firstName);
        add("ext", "essentials.ext", (s, a) -> {
            Player p = target(s, a, 0, "essentials.ext.others");
            p.setFireTicks(0);
            tellBoth(s, p, "Extinguished");
        }, this::firstName);
        add("rest", "essentials.rest", (s, a) -> {
            Player p = target(s, a, 0, "essentials.rest.others");
            p.setStatistic(Statistic.TIME_SINCE_REST, 0);
            tellBoth(s, p, "Rested");
        }, this::firstName);
        add("exp", "essentials.exp", this::exp, (s, a) -> a.length == 1 ? List.of("show", "set", "give")
                : a.length == 2 ? names(s) : a.length == 3 ? List.of("100", "30L") : List.of());
        add("hat", "essentials.hat", (s, a) -> {
            Player p = self(s);
            ItemStack hand = p.getInventory().getItemInMainHand(), head = p.getInventory().getHelmet();
            if (a.length > 0 && a[0].equalsIgnoreCase("remove")) hand = new ItemStack(Material.AIR);
            else if (hand.getType().isAir()) throw new Stop("&cHold something first, or use /hat remove.");
            if (hand.getType().isAir() && !p.getInventory().getItemInMainHand().getType().isAir()) {
                throw new Stop("&cEmpty your hand first.");
            }
            p.getInventory().setHelmet(hand);
            p.getInventory().setItemInMainHand(head);
        }, (s, a) -> a.length == 1 ? List.of("remove") : List.of());
        add("nick", "essentials.nick", this::nick,
                (s, a) -> a.length == 1 ? List.of("off") : a.length == 2 ? names(s) : List.of());
        add("realname", "essentials.realname", (s, a) -> {
            String wanted = arg(a, 0, "/realname <nickname>").toLowerCase(Locale.ROOT);
            int found = 0;
            for (Player p : Bukkit.getOnlinePlayers()) {
                String nick = meta(p, NICK);
                if (nick == null || !nick.toLowerCase(Locale.ROOT).contains(wanted)) continue;
                say(s, "&7" + nick + " is &f" + p.getName());
                found++;
            }
            if (found == 0) say(s, "&7Nobody on this server has that nickname.");
        }, (s, a) -> a.length == 1 ? Bukkit.getOnlinePlayers().stream().map(p -> meta(p, NICK))
                .filter(java.util.Objects::nonNull).toList() : List.of());

        group = "Items";
        add("give", "essentials.give", (s, a) -> {
            Player p = find(s, arg(a, 0, "/give <player> <item> [amount]"));
            give(s, p, arg(a, 1, "/give <player> <item> [amount]"), a.length > 2 ? number(a[2]) : 1);
        }, (s, a) -> a.length == 1 ? names(s) : a.length == 2 ? items() : a.length == 3 ? List.of("1", "64") : List.of());
        add("item", "essentials.item", (s, a) -> give(s, self(s), arg(a, 0, "/item <item> [amount]"),
                        a.length > 1 ? number(a[1]) : 1),
                (s, a) -> a.length == 1 ? items() : a.length == 2 ? List.of("1", "64") : List.of(), "i");
        add("itemdb", "essentials.itemdb", (s, a) -> {
            Material m = a.length > 0 ? material(a[0]) : held(self(s)).getType();
            say(s, "&7Item: &f" + m.getKey());
        }, (s, a) -> a.length == 1 ? items() : List.of());
        add("itemname", "essentials.itemname", (s, a) -> {
            ItemStack item = held(self(s));
            ItemMeta meta = item.getItemMeta();
            meta.setDisplayName(a.length == 0 ? null : color(String.join(" ", a)));
            item.setItemMeta(meta);
            say(s, a.length == 0 ? "&aName cleared." : "&aRenamed.");
        }, (s, a) -> List.of());
        add("enchant", "essentials.enchant", this::enchant, (s, a) -> a.length == 1
                ? Registry.ENCHANTMENT.stream().map(e -> e.getKey().getKey()).toList()
                : a.length == 2 ? List.of("1", "5", "10", "0") : List.of());
        add("repair", "essentials.repair", (s, a) -> {
            Player p = self(s);
            boolean all = a.length > 0 && a[0].equalsIgnoreCase("all");
            ItemStack[] items = all ? p.getInventory().getContents() : new ItemStack[]{held(p)};
            int fixed = 0;
            for (ItemStack item : items) {
                if (item == null || !(item.getItemMeta() instanceof Damageable meta) || !meta.hasDamage()) continue;
                meta.setDamage(0);
                item.setItemMeta(meta);
                fixed++;
            }
            say(s, "&aRepaired " + fixed + " item(s).");
        }, (s, a) -> a.length == 1 ? List.of("hand", "all") : List.of());
        add("skull", "essentials.skull", (s, a) -> {
            Player p = self(s);
            ItemStack skull = new ItemStack(Material.PLAYER_HEAD);
            SkullMeta meta = (SkullMeta) skull.getItemMeta();
            String owner = a.length > 0 ? a[0] : p.getName();
            if (!owner.matches("[A-Za-z0-9_]{1,16}")) throw new Stop("&cThat isn't a player name.");
            meta.setPlayerProfile(Bukkit.createProfile(owner));
            skull.setItemMeta(meta);
            p.getInventory().addItem(skull);
        }, this::firstName);
        add("potion", "essentials.potion", this::potion, (s, a) -> a.length == 1
                ? join(Registry.EFFECT.stream().map(e -> e.getKey().getKey()).toList(), "clear")
                : a.length == 2 ? List.of("30", "180") : a.length == 3 ? List.of("1", "2") : List.of());
        add("firework", "essentials.firework", this::firework, (s, a) -> a.length == 1 ? List.copyOf(COLORS.keySet())
                : a.length == 2 ? Arrays.stream(FireworkEffect.Type.values()).map(t -> t.name().toLowerCase(Locale.ROOT)).toList()
                : a.length == 3 ? List.of("1", "2", "3") : List.of());
        add("editsign", "essentials.editsign", (s, a) -> {
            Player p = self(s);
            Block b = p.getTargetBlockExact(6);
            if (b == null || !(b.getState() instanceof Sign sign)) throw new Stop("&cLook at a sign.");
            p.openSign(sign, sign.getInteractableSideFor(p));
        }, (s, a) -> List.of());

        group = "Menus";
        add("invsee", "essentials.invsee", (s, a) -> {
            Player p = self(s), other = find(s, arg(a, 0, "/invsee <player>"));
            if (!p.hasPermission("essentials.invsee.modify")) readOnly.add(other.getInventory());
            p.openInventory(other.getInventory());
        }, this::hereName);
        add("enderchest", "essentials.enderchest", (s, a) -> {
            Player p = self(s), other = target(s, a, 0, "essentials.enderchest.others");
            if (p != other && !p.hasPermission("essentials.enderchest.modify")) readOnly.add(other.getEnderChest());
            p.openInventory(other.getEnderChest());
        }, this::hereName, "ec");
        add("disposal", "essentials.disposal",
                (s, a) -> self(s).openInventory(Bukkit.createInventory(null, 54, "Disposal")), (s, a) -> List.of(), "trash");
        add("anvil", "essentials.anvil", (s, a) -> self(s).openAnvil(null, true), (s, a) -> List.of());
        add("clearinventory", "essentials.clearinventory", (s, a) -> {
            Player p = target(s, a, 0, "essentials.clearinventory.others");
            if (s instanceof Player me && !noConfirm.contains(me.getUniqueId())) {
                Long asked = clearAsked.put(me.getUniqueId(), System.currentTimeMillis());
                if (asked == null || System.currentTimeMillis() - asked > 15_000) {
                    throw new Stop("&eRun it again to clear " + p.getName() + "'s inventory.");
                }
                clearAsked.remove(me.getUniqueId());
            }
            p.getInventory().clear();
            tellBoth(s, p, "Inventory cleared");
        }, this::firstName, "ci");
        add("clearinventoryconfirmtoggle", "essentials.clearinventory", (s, a) -> say(s,
                toggle(noConfirm, self(s)) ? "&7/clearinventory won't ask first." : "&7/clearinventory will ask first."),
                (s, a) -> List.of());

        group = "Staff";
        add("vanish", "essentials.vanish", (s, a) -> {
            Player p = target(s, a, 0, "essentials.vanish.others");
            boolean now = !vanished.contains(p.getUniqueId());
            setVanished(p, now);
            setMeta(p, VANISHED, now ? "true" : null);
            tellBoth(s, p, now ? "You're vanished" : "You're visible again");
        }, this::firstName, "v");
        add("sudo", "essentials.sudo", (s, a) -> {
            Player p = find(s, arg(a, 0, "/sudo <player> <command, or c:message>"));
            if (a.length < 2) throw new Stop("&cUsage: /sudo <player> <command, or c:message>");
            if (p.hasPermission("essentials.sudo.exempt") && s instanceof Player) throw new Stop("&cYou can't sudo them.");
            String what = String.join(" ", Arrays.copyOfRange(a, 1, a.length));
            if (what.startsWith("c:")) p.chat(what.substring(2));
            else p.performCommand(what.startsWith("/") ? what.substring(1) : what);
            say(s, "&aMade " + p.getName() + " run: " + what);
        }, this::firstName);
        add("broadcast", "essentials.broadcast", (s, a) -> {
            arg(a, 0, "/broadcast <message>");
            Bukkit.broadcastMessage(color("&6[Broadcast] &f" + String.join(" ", a)));
        }, (s, a) -> List.of(), "bc");
        add("whois", "essentials.whois", this::whois, this::firstName);
        add("playtime", "essentials.playtime", (s, a) -> {
            Player p = target(s, a, 0, "essentials.playtime.others");
            say(s, "&7" + p.getName() + " has played &f" + played(p) + " &7on this server.");
        }, this::firstName);
        add("getpos", "essentials.getpos", (s, a) -> {
            Player p = target(s, a, 0, "essentials.getpos.others");
            Location l = p.getLocation();
            say(s, "&7" + p.getName() + ": &f" + l.getWorld().getName() + " " + l.getBlockX() + " " + l.getBlockY()
                    + " " + l.getBlockZ());
        }, this::firstName);
        add("kill", "essentials.kill", (s, a) -> {
            Player p = find(s, arg(a, 0, "/kill <player>"));
            if (p.hasPermission("essentials.kill.exempt") && s != p && s instanceof Player) throw new Stop("&cYou can't kill them.");
            gods.remove(p.getUniqueId());
            p.setHealth(0);
            say(s, "&aKilled " + p.getName() + ".");
        }, this::firstName);

        group = "World";
        add("time", "essentials.time", (s, a) -> {
            World w = world(s);
            if (a.length == 0) throw new Stop("&7Time here is &f" + w.getTime());
            if (!s.hasPermission("essentials.time.set")) throw new Stop("&cYou can't change the time.");
            String text = a[a.length > 1 && a[0].equalsIgnoreCase("set") ? 1 : 0].toLowerCase(Locale.ROOT);
            long ticks = switch (text) {
                case "sunrise" -> 23000;
                case "day" -> 1000;
                case "noon" -> 6000;
                case "sunset" -> 12000;
                case "night" -> 13000;
                case "midnight" -> 18000;
                default -> number(text);
            };
            w.setTime(ticks);
            say(s, "&aTime set to " + text + ".");
        }, (s, a) -> a.length == 1 ? List.of("day", "noon", "sunset", "night", "midnight", "sunrise") : List.of());
        add("weather", "essentials.weather", (s, a) -> {
            String kind = arg(a, 0, "/weather <sun|storm> [seconds]").toLowerCase(Locale.ROOT);
            if (!List.of("sun", "clear", "storm", "rain").contains(kind)) throw new Stop("&cUse sun or storm.");
            boolean storm = kind.equals("storm") || kind.equals("rain");
            World w = world(s);
            w.setStorm(storm);
            if (!storm) w.setThundering(false);
            if (a.length > 1) w.setWeatherDuration(number(a[1]) * 20);
            say(s, "&aWeather set to " + (storm ? "storm" : "sun") + ".");
        }, (s, a) -> a.length == 1 ? List.of("sun", "storm") : List.of());
        add("thunder", "essentials.thunder", (s, a) -> {
            World w = world(s);
            boolean now = a.length > 0 ? a[0].equalsIgnoreCase("true") || a[0].equalsIgnoreCase("on") : !w.isThundering();
            if (now) w.setStorm(true);
            w.setThundering(now);
            say(s, "&aThunder " + (now ? "on" : "off") + ".");
        }, (s, a) -> a.length == 1 ? List.of("on", "off") : List.of());
        add("tree", "essentials.tree", (s, a) -> tree(s, arg(a, 0, "/tree <type>"), false),
                (s, a) -> a.length == 1 ? List.of("tree", "birch", "redwood", "jungle", "acacia", "swamp", "cherry") : List.of());
        add("bigtree", "essentials.bigtree", (s, a) -> tree(s, arg(a, 0, "/bigtree <type>"), true),
                (s, a) -> a.length == 1 ? List.of("tree", "redwood", "jungle", "darkoak") : List.of());
        add("spawnmob", "essentials.spawnmob", (s, a) -> {
            EntityType type = EntityType.fromName(arg(a, 0, "/spawnmob <mob> [amount]").toLowerCase(Locale.ROOT));
            if (type == null || !type.isSpawnable() || !type.isAlive()) throw new Stop("&cThat isn't a mob.");
            int amount = a.length > 1 ? Math.max(1, Math.min(50, number(a[1]))) : 1;
            Player p = self(s);
            Location at = looking(p);
            for (int i = 0; i < amount; i++) p.getWorld().spawnEntity(at, type);
            say(s, "&aSpawned " + amount + ".");
        }, (s, a) -> a.length == 1 ? mobs() : a.length == 2 ? List.of("1", "10") : List.of(), "mob");
        add("remove", "essentials.remove", this::remove,
                (s, a) -> a.length == 1 ? REMOVABLE : a.length == 2 ? List.of("20", "50", "100") : List.of());
        add("break", "essentials.break", (s, a) -> {
            Block b = self(s).getTargetBlockExact(10);
            if (b == null) throw new Stop("&cLook at a block.");
            if (b.getType() == Material.BEDROCK && !s.hasPermission("essentials.break.bedrock")) {
                throw new Stop("&cYou can't break bedrock.");
            }
            b.setType(Material.AIR);
        }, (s, a) -> List.of());

        group = "Fun";
        add("burn", "essentials.burn", (s, a) -> {
            Player p = find(s, arg(a, 0, "/burn <player> [seconds]"));
            p.setFireTicks(Math.max(1, Math.min(600, a.length > 1 ? number(a[1]) : 5)) * 20);
            say(s, "&aSet " + p.getName() + " on fire.");
        }, (s, a) -> a.length == 1 ? names(s) : a.length == 2 ? List.of("5", "10") : List.of());
        add("ice", "essentials.ice", (s, a) -> {
            Player p = target(s, a, 0, "essentials.ice.others");
            p.setFreezeTicks(p.getMaxFreezeTicks() + 200);
            tellBoth(s, p, "Frozen");
        }, this::firstName);
        add("lightning", "essentials.lightning", (s, a) -> {
            if (a.length > 0) {
                Player p = find(s, a[0]);
                p.getWorld().strikeLightning(p.getLocation());
            } else {
                Player p = self(s);
                p.getWorld().strikeLightning(looking(p));
            }
        }, this::firstName);
        add("nuke", "essentials.nuke", (s, a) -> {
            Player p = a.length > 0 ? find(s, a[0]) : self(s);
            for (int x = -10; x <= 10; x += 5) {
                for (int z = -10; z <= 10; z += 5) {
                    TNTPrimed tnt = p.getWorld().spawn(p.getLocation().add(x, 20, z), TNTPrimed.class);
                    tnt.setFuseTicks(60);
                    harmless.add(tnt.getUniqueId());
                }
            }
            say(s, "&aNuke away. It hurts but doesn't break blocks.");
        }, this::firstName);
        add("fireball", "essentials.fireball", (s, a) -> {
            Player p = self(s);
            Fireball ball = p.launchProjectile(Fireball.class);
            ball.setIsIncendiary(false);
            harmless.add(ball.getUniqueId());
        }, (s, a) -> List.of());
        add("kittycannon", "essentials.kittycannon", (s, a) -> cannon(self(s), EntityType.CAT, Sound.ENTITY_CAT_AMBIENT),
                (s, a) -> List.of());
        add("beezooka", "essentials.beezooka", (s, a) -> cannon(self(s), EntityType.BEE, Sound.ENTITY_BEE_HURT),
                (s, a) -> List.of());

        var map = plugin.getServer().getCommandMap();
        // the proxy answers these, they're here so the client doesn't use vanilla's signed versions
        for (String name : new String[]{"kick", "kickall", "banip", "tempbanip", "unbanip", "seen"}) {
            commands.put(name, new Cmd(name, "essentials." + name,
                    (s, a) -> say(s, "&7Not ready yet, try again in a second."), (s, a) -> List.of()));
        }
        commands.forEach((name, cmd) -> {
            map.register("lettucecore", cmd);
            map.getKnownCommands().put(name, cmd);
        });
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    /** Lines for /help: one per category, listing only what the player can run. */
    List<String> help(Player p) {
        List<String> out = new ArrayList<>();
        if (!on) return out;
        groups.forEach((name, list) -> {
            String mine = String.join(" ", list.stream().filter(c -> p.hasPermission(commands.get(c).permission))
                    .map(c -> "/" + c).toList());
            if (!mine.isEmpty()) out.add("§6" + name + ": §f" + mine);
        });
        String net = String.join(" ", java.util.stream.Stream.of("kick", "kickall", "banip", "tempbanip", "unbanip", "seen")
                .filter(c -> p.hasPermission("essentials." + c)).map(c -> "/" + c).toList());
        if (!net.isEmpty()) out.add("§6Network: §f" + net);
        return out;
    }

    // ---------- command bodies ----------

    private void gamemode(CommandSender s, String text, String[] a, int who) {
        GameMode mode = switch (text.toLowerCase(Locale.ROOT)) {
            case "survival", "s", "0" -> GameMode.SURVIVAL;
            case "creative", "c", "1" -> GameMode.CREATIVE;
            case "adventure", "a", "2" -> GameMode.ADVENTURE;
            case "spectator", "sp", "3" -> GameMode.SPECTATOR;
            default -> throw new Stop("&cUnknown game mode.");
        };
        String name = mode.name().toLowerCase(Locale.ROOT);
        if (!s.hasPermission("essentials.gamemode." + name)) throw new Stop("&cYou can't use " + name + " mode.");
        Player p = target(s, a, who, "essentials.gamemode.others");
        p.setGameMode(mode);
        tellBoth(s, p, "Game mode set to " + name);
    }

    private void speed(CommandSender s, String[] a) {
        String usage = "/speed [walk|fly] <1-10> [player]";
        boolean typed = a.length > 1 && (a[0].equalsIgnoreCase("walk") || a[0].equalsIgnoreCase("fly"));
        int i = typed ? 1 : 0;
        int value = Math.max(0, Math.min(10, number(arg(a, i, usage))));
        Player p = target(s, a, i + 1, "essentials.speed.others");
        boolean fly = typed ? a[0].equalsIgnoreCase("fly") : p.isFlying();
        // 1 is normal speed: 0.2 walking, 0.1 flying
        float normal = fly ? 0.1f : 0.2f;
        float speed = value <= 1 ? normal * value : normal + (value - 1) * (1 - normal) / 9;
        if (fly) p.setFlySpeed(speed);
        else p.setWalkSpeed(speed);
        tellBoth(s, p, (fly ? "Fly" : "Walk") + " speed set to " + value);
    }

    private void exp(CommandSender s, String[] a) {
        String sub = a.length == 0 ? "show" : a[0].toLowerCase(Locale.ROOT);
        Player p = target(s, a, 1, "essentials.exp.others");
        if (sub.equals("show")) {
            throw new Stop("&7" + p.getName() + " is level &f" + p.getLevel() + " &7(" + p.getTotalExperience() + " exp)");
        }
        if (!sub.equals("set") && !sub.equals("give") || !s.hasPermission("essentials.exp." + sub)) {
            throw new Stop("&cUsage: /exp show|set|give [player] <amount, or levels like 30L>");
        }
        String text = arg(a, 2, "/exp " + sub + " <player> <amount, or levels like 30L>").toLowerCase(Locale.ROOT);
        boolean levels = text.endsWith("l");
        int amount = Math.max(0, number(levels ? text.substring(0, text.length() - 1) : text));
        if (sub.equals("set")) {
            p.setLevel(0);
            p.setExp(0);
            p.setTotalExperience(0);
        }
        if (levels) p.giveExpLevels(amount);
        else p.giveExp(amount);
        tellBoth(s, p, "Experience updated");
    }

    private void nick(CommandSender s, String[] a) {
        String text = arg(a, 0, "/nick <nickname|off> [player]");
        Player p = target(s, a, 1, "essentials.nick.others");
        boolean off = text.equalsIgnoreCase("off");
        if (!off) {
            if (!text.matches("[A-Za-z0-9_]{3,16}")) throw new Stop("&cNicknames are 3-16 letters, numbers or _.");
            if (!text.equalsIgnoreCase(p.getName()) && Bukkit.getOfflinePlayerIfCached(text) != null) {
                throw new Stop("&cThat's someone's username.");
            }
        }
        setMeta(p, NICK, off ? null : text);
        applyNick(p, off ? null : text);
        tellBoth(s, p, off ? "Nickname removed" : "Nickname set to " + text);
    }

    private void give(CommandSender s, Player p, String name, int amount) {
        Material m = material(name);
        int left = Math.max(1, Math.min(2304, amount));
        say(s, "&aGave " + p.getName() + " " + left + " " + m.getKey().getKey() + ".");
        while (left > 0) {
            int stack = Math.min(left, m.getMaxStackSize());
            p.getInventory().addItem(new ItemStack(m, stack)).values()
                    .forEach(over -> p.getWorld().dropItem(p.getLocation(), over));
            left -= stack;
        }
    }

    private void enchant(CommandSender s, String[] a) {
        ItemStack item = held(self(s));
        String name = arg(a, 0, "/enchant <enchantment> [level, 0 removes]").toLowerCase(Locale.ROOT);
        Enchantment e = Registry.ENCHANTMENT.get(NamespacedKey.minecraft(name.replace("minecraft:", "")));
        if (e == null) throw new Stop("&cNo enchantment called " + name + ".");
        int level = a.length > 1 ? number(a[1]) : 1;
        if (level <= 0) {
            item.removeEnchantment(e);
            say(s, "&aRemoved " + name + ".");
            return;
        }
        if (level > e.getMaxLevel() && !s.hasPermission("essentials.enchantments.allowunsafe")) level = e.getMaxLevel();
        item.addUnsafeEnchantment(e, Math.min(255, level));
        say(s, "&aEnchanted with " + name + " " + level + ".");
    }

    private void potion(CommandSender s, String[] a) {
        ItemStack item = held(self(s));
        if (!(item.getItemMeta() instanceof PotionMeta meta)) throw new Stop("&cHold a potion.");
        String name = arg(a, 0, "/potion <effect> [seconds] [level], or /potion clear").toLowerCase(Locale.ROOT);
        if (name.equals("clear")) meta.clearCustomEffects();
        else {
            PotionEffectType type = Registry.EFFECT.get(NamespacedKey.minecraft(name.replace("minecraft:", "")));
            if (type == null) throw new Stop("&cNo effect called " + name + ".");
            int seconds = a.length > 1 ? number(a[1]) : 30, level = a.length > 2 ? number(a[2]) : 1;
            meta.addCustomEffect(new PotionEffect(type, Math.max(1, seconds) * 20,
                    Math.max(0, Math.min(255, level - 1))), true);
        }
        item.setItemMeta(meta);
        say(s, "&aPotion updated.");
    }

    private static final Map<String, Color> COLORS = Map.of("red", Color.RED, "orange", Color.ORANGE,
            "yellow", Color.YELLOW, "green", Color.GREEN, "aqua", Color.AQUA, "blue", Color.BLUE,
            "purple", Color.PURPLE, "pink", Color.FUCHSIA, "white", Color.WHITE, "black", Color.BLACK);

    private void firework(CommandSender s, String[] a) {
        ItemStack item = held(self(s));
        if (!(item.getItemMeta() instanceof FireworkMeta meta)) throw new Stop("&cHold a firework rocket.");
        Color c = COLORS.get(arg(a, 0, "/firework <color> [shape] [power]").toLowerCase(Locale.ROOT));
        if (c == null) throw new Stop("&cColors: " + String.join(", ", COLORS.keySet()));
        FireworkEffect.Type shape = FireworkEffect.Type.BALL;
        if (a.length > 1) {
            try {
                shape = FireworkEffect.Type.valueOf(a[1].toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw new Stop("&cUnknown shape.");
            }
        }
        meta.addEffect(FireworkEffect.builder().withColor(c).with(shape).build());
        if (a.length > 2) meta.setPower(Math.max(1, Math.min(3, number(a[2]))));
        item.setItemMeta(meta);
        say(s, "&aFirework updated.");
    }

    private void whois(CommandSender s, String[] a) {
        Player p = find(s, arg(a, 0, "/whois <player>"));
        Location l = p.getLocation();
        String nick = meta(p, NICK);
        say(s, "&6" + p.getName() + (nick == null ? "" : " &7(" + nick + ")"));
        say(s, "&7UUID: &f" + p.getUniqueId());
        say(s, "&7Health: &f" + Math.round(p.getHealth()) + " &7Food: &f" + p.getFoodLevel() + " &7Level: &f" + p.getLevel());
        say(s, "&7Mode: &f" + p.getGameMode().name().toLowerCase(Locale.ROOT) + " &7Flying: &f" + p.getAllowFlight()
                + " &7God: &f" + gods.contains(p.getUniqueId()) + " &7Vanished: &f" + vanished.contains(p.getUniqueId()));
        say(s, "&7At: &f" + l.getWorld().getName() + " " + l.getBlockX() + " " + l.getBlockY() + " " + l.getBlockZ());
        say(s, "&7Played here: &f" + played(p));
    }

    private static String played(Player p) {
        long minutes = p.getStatistic(Statistic.PLAY_ONE_MINUTE) / 1200; // the statistic is in ticks
        return minutes / 60 + "h " + minutes % 60 + "m";
    }

    private void tree(CommandSender s, String name, boolean big) {
        TreeType type = switch (name.toLowerCase(Locale.ROOT)) {
            case "tree", "oak" -> big ? TreeType.BIG_TREE : TreeType.TREE;
            case "redwood", "spruce" -> big ? TreeType.MEGA_REDWOOD : TreeType.REDWOOD;
            case "jungle" -> big ? TreeType.JUNGLE : TreeType.SMALL_JUNGLE;
            case "darkoak" -> TreeType.DARK_OAK;
            case "birch" -> TreeType.BIRCH;
            case "acacia" -> TreeType.ACACIA;
            case "swamp" -> TreeType.SWAMP;
            case "cherry" -> TreeType.CHERRY;
            default -> throw new Stop("&cUnknown tree type.");
        };
        Player p = self(s);
        Block b = p.getTargetBlockExact(50);
        if (b == null || !p.getWorld().generateTree(b.getLocation().add(0, 1, 0), type)) {
            throw new Stop("&cCan't grow that there. Look at dirt or grass with room above.");
        }
    }

    private void remove(CommandSender s, String[] a) {
        String type = arg(a, 0, "/remove <type> [radius]").toLowerCase(Locale.ROOT);
        if (!REMOVABLE.contains(type)) throw new Stop("&cTypes: " + String.join(", ", REMOVABLE));
        double radius = a.length > 1 ? number(a[1]) : 100;
        Player p = self(s);
        int n = 0;
        for (Entity e : p.getNearbyEntities(radius, radius, radius)) {
            if (e instanceof Player) continue;
            boolean match = switch (type) {
                case "drops" -> e instanceof Item;
                case "arrows" -> e instanceof Arrow;
                case "mobs" -> e instanceof Mob;
                case "monsters" -> e instanceof Monster;
                case "animals" -> e instanceof Animals;
                case "boats" -> e instanceof Boat;
                case "minecarts" -> e instanceof Minecart;
                case "xp" -> e instanceof ExperienceOrb;
                case "paintings" -> e instanceof Painting;
                case "itemframes" -> e instanceof ItemFrame;
                // "all" leaves builds alone: no paintings, frames, armor stands or displays
                default -> e instanceof Item || e instanceof Arrow || e instanceof Mob || e instanceof ExperienceOrb;
            };
            if (!match || e.getCustomName() != null && type.equals("all")) continue;
            e.remove();
            n++;
        }
        say(s, "&aRemoved " + n + ".");
    }

    private void cannon(Player p, EntityType type, Sound sound) {
        Entity e = p.getWorld().spawnEntity(p.getEyeLocation(), type);
        e.setVelocity(p.getEyeLocation().getDirection().multiply(2));
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            e.getWorld().spawnParticle(Particle.EXPLOSION, e.getLocation(), 1);
            e.getWorld().playSound(e.getLocation(), sound, 1f, 1f);
            e.remove();
        }, 20L);
    }

    // ---------- vanish, nicknames, keeping toggles on ----------

    private void setVanished(Player p, boolean hide) {
        if (hide) vanished.add(p.getUniqueId());
        else vanished.remove(p.getUniqueId());
        p.setSleepingIgnored(hide);
        p.setCanPickupItems(!hide);
        for (Player other : Bukkit.getOnlinePlayers()) {
            if (other == p) continue;
            if (hide && !other.hasPermission("essentials.vanish.see")) other.hidePlayer(plugin, p);
            else other.showPlayer(plugin, p);
        }
    }

    private static void applyNick(Player p, String nick) {
        p.setDisplayName(nick == null ? p.getName() : nick);
    }

    // nicknames and vanish live in LuckPerms so every server and the proxy see the same thing
    private static String meta(Player p, String key) {
        try {
            var user = net.luckperms.api.LuckPermsProvider.get().getUserManager().getUser(p.getUniqueId());
            return user == null ? null : user.getCachedData().getMetaData().getMetaValue(key);
        } catch (Throwable t) {
            return null;
        }
    }

    private void setMeta(Player p, String key, String value) {
        try {
            var lp = net.luckperms.api.LuckPermsProvider.get();
            var user = lp.getUserManager().getUser(p.getUniqueId());
            if (user == null) return;
            user.data().clear(n -> n instanceof net.luckperms.api.node.types.MetaNode m && m.getMetaKey().equals(key));
            if (value != null) user.data().add(net.luckperms.api.node.types.MetaNode.builder(key, value).build());
            lp.getUserManager().saveUser(user)
                    .thenRun(() -> lp.getMessagingService().ifPresent(m -> m.pushUserUpdate(user)));
        } catch (Throwable t) {
            plugin.getLogger().warning("Couldn't save " + key + " for " + p.getName() + ": " + t);
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        String nick = meta(p, NICK);
        if (nick != null) applyNick(p, nick);
        if (!p.hasPermission("essentials.vanish.see")) {
            for (Player other : Bukkit.getOnlinePlayers()) {
                if (vanished.contains(other.getUniqueId())) p.hidePlayer(plugin, other);
            }
        }
        if ("true".equals(meta(p, VANISHED)) && p.hasPermission("essentials.vanish")) {
            setVanished(p, true);
            event.setJoinMessage(null);
            say(p, "&7You're still vanished.");
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        Player p = event.getPlayer();
        if (vanished.remove(p.getUniqueId())) event.setQuitMessage(null);
        flying.remove(p.getUniqueId());
        gods.remove(p.getUniqueId());
        readOnly.remove(p.getInventory());
    }

    @EventHandler
    public void onWorld(PlayerChangedWorldEvent event) {
        if (flying.contains(event.getPlayer().getUniqueId())) event.getPlayer().setAllowFlight(true);
    }

    @EventHandler
    public void onMode(PlayerGameModeChangeEvent event) {
        Player p = event.getPlayer();
        if (flying.contains(p.getUniqueId())) Bukkit.getScheduler().runTask(plugin, () -> p.setAllowFlight(true));
    }

    @EventHandler(ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (gods.contains(event.getEntity().getUniqueId())) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onTarget(EntityTargetLivingEntityEvent event) {
        if (event.getTarget() == null) return;
        UUID id = event.getTarget().getUniqueId();
        if (vanished.contains(id) || gods.contains(id)) event.setCancelled(true);
    }

    @EventHandler
    public void onExplode(EntityExplodeEvent event) {
        if (harmless.remove(event.getEntity().getUniqueId())) event.blockList().clear();
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (readOnly.contains(event.getView().getTopInventory())) event.setCancelled(true);
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (readOnly.contains(event.getView().getTopInventory())) event.setCancelled(true);
    }

    @EventHandler
    public void onClose(InventoryCloseEvent event) {
        if (event.getInventory().getViewers().size() <= 1) readOnly.remove(event.getInventory());
    }

    // ---------- small helpers ----------

    private static Player self(CommandSender s) {
        if (s instanceof Player p) return p;
        throw new Stop("&cOnly players can do that.");
    }

    private static Player find(CommandSender s, String name) {
        Player p = Bukkit.getPlayer(name);
        if (p == null || s instanceof Player me && !me.canSee(p)) throw new Stop("&cThat player isn't on this server.");
        return p;
    }

    /** The named player if there is one (needs the others permission), otherwise yourself. */
    private static Player target(CommandSender s, String[] a, int index, String others) {
        if (a.length <= index) return self(s);
        Player p = find(s, a[index]);
        if (p != s && !s.hasPermission(others)) throw new Stop("&cYou can't do that to other players.");
        return p;
    }

    private static String arg(String[] a, int index, String usage) {
        if (a.length <= index) throw new Stop("&cUsage: " + usage);
        return a[index];
    }

    private static int number(String text) {
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException e) {
            throw new Stop("&c" + text + " isn't a number.");
        }
    }

    private static Material material(String name) {
        Material m = Material.matchMaterial(name);
        if (m == null || !m.isItem() || m.isAir()) throw new Stop("&cNo item called " + name + ".");
        return m;
    }

    private static ItemStack held(Player p) {
        ItemStack item = p.getInventory().getItemInMainHand();
        if (item.getType().isAir()) throw new Stop("&cHold an item first.");
        return item;
    }

    private static World world(CommandSender s) {
        return s instanceof Player p ? p.getWorld() : Bukkit.getWorlds().get(0);
    }

    private static Location looking(Player p) {
        Block b = p.getTargetBlockExact(80);
        return b == null ? p.getLocation() : b.getLocation().add(0.5, 1, 0.5);
    }

    private static boolean toggle(Set<UUID> set, Player p) {
        if (set.remove(p.getUniqueId())) return false;
        set.add(p.getUniqueId());
        return true;
    }

    private List<String> names(CommandSender s) {
        return network.names(s);
    }

    /** For commands that only work on someone on this server. */
    private List<String> hereName(CommandSender s, String[] a) {
        return a.length != 1 ? List.of() : Bukkit.getOnlinePlayers().stream()
                .filter(p -> !(s instanceof Player me) || me.canSee(p)).map(Player::getName).toList();
    }

    private List<String> firstName(CommandSender s, String[] a) {
        return a.length == 1 ? names(s) : List.of();
    }

    private static List<String> items() {
        return Arrays.stream(Material.values()).filter(m -> !m.name().startsWith("LEGACY_") && m.isItem() && !m.isAir())
                .map(m -> m.getKey().getKey()).toList();
    }

    private static List<String> mobs() {
        return Arrays.stream(EntityType.values()).filter(t -> t != EntityType.UNKNOWN && t.isSpawnable() && t.isAlive())
                .map(t -> t.getKey().getKey()).toList();
    }

    private static List<String> join(List<String> list, String extra) {
        List<String> out = new ArrayList<>(list);
        out.add(extra);
        return out;
    }

    private static void tellBoth(CommandSender s, Player p, String what) {
        say(p, "&a" + what + ".");
        if (s != p) say(s, "&a" + what + " &7(" + p.getName() + ")");
    }

    private static String color(String text) {
        return text.replace('&', '§');
    }

    private static void say(CommandSender to, String text) {
        to.sendMessage(color(text));
    }
}
