package xyz.foldedlettuce.lettucecore;

import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.ItemStack;

/**
 * Balances, /pay, /sell and /worth (replaces EssentialsX's economy). Money is per server, as before.
 * Only switches on when Essentials isn't installed. Other plugins reach it through Vault (see VaultEconomy).
 */
final class Money implements Listener {
    private final LettuceCore plugin;
    private final Map<String, Cmd> commands = new LinkedHashMap<>();
    private final Map<UUID, Double> balances = new HashMap<>();
    private final Map<UUID, String> names = new HashMap<>();
    private final Map<UUID, Boolean> noPay = new HashMap<>(), confirm = new HashMap<>();
    private final Map<UUID, String> pending = new HashMap<>();
    private final Map<Material, Double> worth = new HashMap<>();
    private File file, worthFile;
    private boolean on, dirty;

    Money(LettuceCore plugin) {
        this.plugin = plugin;
    }

    private static final class Cmd extends Command {
        private final String permission;
        private final BiConsumer<CommandSender, String[]> run;
        private final BiFunction<CommandSender, String[], List<String>> options;

        Cmd(String name, String description, String usage, String permission, BiConsumer<CommandSender, String[]> run,
            BiFunction<CommandSender, String[], List<String>> options) {
            super(name, description, usage, List.of());
            this.permission = permission;
            this.run = run;
            this.options = options;
        }

        @Override
        public boolean execute(CommandSender s, String label, String[] args) {
            if (!s.hasPermission(permission)) say(s, "&cYou don't have permission for that.");
            else run.accept(s, args);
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

    private void add(String name, String usage, String description, String permission,
                     BiConsumer<CommandSender, String[]> run, BiFunction<CommandSender, String[], List<String>> options,
                     String... aliases) {
        commands.put(name, new Cmd(name, description, usage, permission, run, options));
        for (String alias : aliases) commands.put(alias, new Cmd(alias, description, usage, permission, run, options));
    }

    void start() {
        on = plugin.getServer().getPluginManager().getPlugin("Essentials") == null;
        if (!on) return;
        load();

        add("balance", "/balance [player]", "your money", "essentials.balance", this::balance,
                (s, a) -> a.length == 1 ? online(s) : List.of(), "bal", "money");
        add("balancetop", "/balancetop [page]", "who has the most", "essentials.balancetop", this::top,
                (s, a) -> a.length == 1 ? List.of("1", "2") : List.of(), "baltop");
        add("pay", "/pay <player> <amount>", "send money", "essentials.pay", this::pay,
                (s, a) -> a.length == 1 ? online(s) : a.length == 2 ? List.of("10", "100") : List.of());
        add("paytoggle", "/paytoggle", "stop or allow payments to you", "essentials.paytoggle", (s, a) -> {
            if (s instanceof Player p) say(s, flip(noPay, p) ? "&7Nobody can /pay you now." : "&7People can /pay you again.");
        }, (s, a) -> List.of());
        add("payconfirmtoggle", "/payconfirmtoggle", "ask before you pay", "essentials.payconfirmtoggle", (s, a) -> {
            if (s instanceof Player p) say(s, flip(confirm, p) ? "&7/pay will ask you to repeat it." : "&7/pay won't ask first.");
        }, (s, a) -> List.of());
        add("sell", "/sell <hand|all|item> [amount]", "sell items", "essentials.sell", this::sell,
                (s, a) -> a.length == 1 ? sellOptions() : a.length == 2 ? List.of("1", "64") : List.of());
        add("worth", "/worth [item]", "what an item sells for", "essentials.worth", this::worth,
                (s, a) -> a.length == 1 ? sellOptions() : List.of());
        add("setworth", "/setworth [item] <price>", "set a sell price", "essentials.setworth", this::setWorth,
                (s, a) -> a.length == 1 ? items() : List.of());
        add("eco", "/eco <give|take|set|reset> <player> <amount>", "manage money", "essentials.eco", this::eco,
                (s, a) -> a.length == 1 ? List.of("give", "take", "set", "reset") : a.length == 2 ? online(s) : List.of(),
                "economy");

        var map = plugin.getServer().getCommandMap();
        commands.forEach((name, cmd) -> {
            map.register("lettucecore", cmd);
            map.getKnownCommands().put(name, cmd);
        });
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        Bukkit.getScheduler().runTaskTimer(plugin, this::save, 100L, 100L);

        if (plugin.getServer().getPluginManager().getPlugin("Vault") != null) {
            VaultEconomy.register(plugin, this);
            plugin.getLogger().info("Economy on, " + balances.size() + " balance(s), " + worth.size() + " sell price(s)");
        } else {
            plugin.getLogger().info("Vault isn't installed, so other plugins can't use the economy here");
        }
    }

    List<String> help(Player p) {
        List<String> out = new ArrayList<>();
        if (!on) return out;
        for (String name : List.of("balance", "balancetop", "pay", "paytoggle", "payconfirmtoggle", "sell", "worth",
                "setworth", "eco")) {
            Cmd c = commands.get(name);
            if (p.hasPermission(c.permission)) out.add("§f" + c.getUsage() + " §7- " + c.getDescription());
        }
        return out;
    }

    // ---------- balances (also used by Vault, possibly off the main thread) ----------

    synchronized boolean has(UUID id) {
        return balances.containsKey(id);
    }

    synchronized double get(UUID id) {
        return balances.getOrDefault(id, 0.0);
    }

    synchronized void set(UUID id, double amount) {
        balances.put(id, round(Math.max(0, amount)));
        dirty = true;
    }

    /** Adds (or with a negative amount takes) money. False if they can't afford it. */
    synchronized boolean change(UUID id, double amount) {
        double next = round(get(id) + amount);
        if (!Double.isFinite(next) || next < 0) return false;
        set(id, next);
        return true;
    }

    synchronized void remember(UUID id, String name) {
        if (name != null && !name.equals(names.put(id, name))) dirty = true;
    }

    synchronized UUID byName(String name) {
        for (var e : names.entrySet()) if (e.getValue().equalsIgnoreCase(name)) return e.getKey();
        var cached = Bukkit.getOfflinePlayerIfCached(name);
        return cached == null ? null : cached.getUniqueId();
    }

    static double round(double amount) {
        return Double.isFinite(amount) ? BigDecimal.valueOf(amount).setScale(2, RoundingMode.HALF_UP).doubleValue() : 0;
    }

    static String format(double amount) {
        String pattern = amount == Math.floor(amount) ? "#,##0" : "#,##0.00";
        return "$" + new DecimalFormat(pattern, DecimalFormatSymbols.getInstance(Locale.US)).format(amount);
    }

    /** A positive amount like 5, 2.50 or 1,000. -1 if it isn't one. */
    private static double amount(String text) {
        try {
            double value = Double.parseDouble(text.replace(",", "").replace("$", ""));
            return Double.isFinite(value) && value > 0 && value <= 1e12 ? round(value) : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    // ---------- commands ----------

    private void balance(CommandSender s, String[] a) {
        if (a.length == 0) {
            if (s instanceof Player p) say(s, "&7Balance: &a" + format(get(p.getUniqueId())));
            return;
        }
        UUID id = byName(a[0]);
        if (!s.hasPermission("essentials.balance.others")) say(s, "&cYou can only check your own.");
        else if (id == null) say(s, "&cNobody called " + a[0] + " has played here.");
        else say(s, "&7" + a[0] + "'s balance: &a" + format(get(id)));
    }

    private synchronized void top(CommandSender s, String[] a) {
        var sorted = balances.entrySet().stream().filter(e -> e.getValue() > 0)
                .sorted(Map.Entry.<UUID, Double>comparingByValue().reversed()).toList();
        int pages = Math.max(1, (sorted.size() + 9) / 10);
        int page = 1;
        if (a.length > 0 && a[0].matches("[0-9]{1,4}")) page = Math.max(1, Math.min(pages, Integer.parseInt(a[0])));
        say(s, "&6Top balances &7(page " + page + "/" + pages + ")");
        for (int i = (page - 1) * 10; i < Math.min(sorted.size(), page * 10); i++) {
            var e = sorted.get(i);
            say(s, "&7" + (i + 1) + ". &f" + names.getOrDefault(e.getKey(), "?") + " &a" + format(e.getValue()));
        }
        if (sorted.isEmpty()) say(s, "&7Nobody has any money yet.");
    }

    private void pay(CommandSender s, String[] a) {
        if (!(s instanceof Player p)) return;
        double value = a.length < 2 ? -1 : amount(a[1]);
        if (value <= 0) {
            say(s, "&cUsage: /pay <player> <amount>");
            return;
        }
        Player online = Bukkit.getPlayerExact(a[0]);
        if (online != null && !p.canSee(online)) online = null;
        UUID to = online != null ? online.getUniqueId() : byName(a[0]);
        if (to == null) say(s, "&cNobody called " + a[0] + " has played here.");
        else if (to.equals(p.getUniqueId())) say(s, "&cYou can't pay yourself.");
        else if (noPay.getOrDefault(to, false)) say(s, "&cThey aren't taking payments.");
        else if (get(p.getUniqueId()) < value) say(s, "&cYou don't have " + format(value) + ".");
        else {
            String key = to + " " + value;
            if (confirm.getOrDefault(p.getUniqueId(), false) && !key.equals(pending.put(p.getUniqueId(), key))) {
                say(s, "&eRun it again to send " + format(value) + " to " + a[0] + ".");
                return;
            }
            pending.remove(p.getUniqueId());
            if (!change(p.getUniqueId(), -value)) return;
            change(to, value);
            say(s, "&aSent " + format(value) + " to " + a[0] + ".");
            if (online != null) say(online, "&a" + p.getName() + " sent you " + format(value) + ".");
        }
    }

    /** Only plain items are sold, so nothing enchanted, renamed, damaged or filled goes by accident. */
    private static boolean sellable(ItemStack item) {
        return item != null && !item.getType().isAir() && !item.hasItemMeta();
    }

    private void sell(CommandSender s, String[] a) {
        if (!(s instanceof Player p)) return;
        if (a.length == 0) {
            say(s, "&cUsage: /sell <hand|all|item> [amount]");
            return;
        }
        String what = a[0].toLowerCase(Locale.ROOT);
        boolean all = what.equals("all") || what.equals("inventory");
        Material wanted = null;
        if (what.equals("hand")) {
            ItemStack hand = p.getInventory().getItemInMainHand();
            if (!sellable(hand)) {
                say(s, "&cHold a plain item (not enchanted, renamed or damaged).");
                return;
            }
            wanted = hand.getType();
        } else if (!all) {
            wanted = Material.matchMaterial(what);
            if (wanted == null) {
                say(s, "&cNo item called " + what + ".");
                return;
            }
        }
        if (wanted != null && !worth.containsKey(wanted)) {
            say(s, "&cThat can't be sold.");
            return;
        }
        int limit = Integer.MAX_VALUE;
        if (a.length > 1) {
            double n = amount(a[1]);
            if (n < 1) {
                say(s, "&cThat isn't an amount.");
                return;
            }
            limit = (int) Math.min(n, Integer.MAX_VALUE);
        }
        int sold = 0;
        double total = 0;
        ItemStack[] slots = p.getInventory().getStorageContents();
        for (int i = 0; i < slots.length && sold < limit; i++) {
            ItemStack item = slots[i];
            if (!sellable(item) || wanted != null && item.getType() != wanted) continue;
            Double price = worth.get(item.getType());
            if (price == null) continue;
            int take = Math.min(item.getAmount(), limit - sold);
            sold += take;
            total += take * price;
            if (take == item.getAmount()) slots[i] = null;
            else item.setAmount(item.getAmount() - take);
        }
        if (sold == 0) {
            say(s, "&cNothing to sell.");
            return;
        }
        p.getInventory().setStorageContents(slots);
        change(p.getUniqueId(), total);
        say(s, "&aSold " + sold + " item(s) for " + format(round(total)) + ".");
        plugin.getLogger().info(p.getName() + " sold " + sold + " item(s) for " + format(round(total)));
    }

    private Material named(CommandSender s, String[] a) {
        if (a.length > 0 && !a[0].equalsIgnoreCase("hand")) return Material.matchMaterial(a[0]);
        return s instanceof Player p ? p.getInventory().getItemInMainHand().getType() : null;
    }

    private void worth(CommandSender s, String[] a) {
        Material m = named(s, a);
        if (m == null || m.isAir()) say(s, "&cUsage: /worth [item], or hold one");
        else if (!worth.containsKey(m)) say(s, "&7" + m.getKey().getKey() + " can't be sold.");
        else say(s, "&7" + m.getKey().getKey() + " sells for &a" + format(worth.get(m)) + " &7each.");
    }

    private void setWorth(CommandSender s, String[] a) {
        Material m = a.length >= 2 ? Material.matchMaterial(a[0]) : named(s, new String[0]);
        String text = a.length == 0 ? "" : a[a.length >= 2 ? 1 : 0];
        double price = text.equals("0") ? 0 : amount(text);
        if (m == null || m.isAir() || price < 0) {
            say(s, "&cUsage: /setworth [item] <price, 0 removes it>");
            return;
        }
        if (price == 0) worth.remove(m);
        else worth.put(m, price);
        YamlConfiguration yaml = new YamlConfiguration();
        worth.forEach((item, value) -> yaml.set(item.getKey().getKey(), value));
        write(yaml, worthFile);
        say(s, price == 0 ? "&a" + m.getKey().getKey() + " can't be sold now."
                : "&a" + m.getKey().getKey() + " sells for " + format(price) + ".");
    }

    private void eco(CommandSender s, String[] a) {
        String sub = a.length > 0 ? a[0].toLowerCase(Locale.ROOT) : "";
        boolean reset = sub.equals("reset");
        double value = reset ? 0 : a.length < 3 ? -1 : a[2].equals("0") ? 0 : amount(a[2]);
        if (!List.of("give", "take", "set", "reset").contains(sub) || a.length < 2 || value < 0) {
            say(s, "&cUsage: /eco <give|take|set|reset> <player> <amount>");
            return;
        }
        UUID id = byName(a[1]);
        if (id == null) {
            say(s, "&cNobody called " + a[1] + " has played here.");
            return;
        }
        if (sub.equals("give")) change(id, value);
        else if (sub.equals("take")) set(id, get(id) - value);
        else set(id, value);
        say(s, "&a" + a[1] + " now has " + format(get(id)) + ".");
    }

    // ---------- files ----------

    private boolean flip(Map<UUID, Boolean> map, Player p) {
        boolean now = !map.getOrDefault(p.getUniqueId(), false);
        map.put(p.getUniqueId(), now);
        synchronized (this) {
            dirty = true;
        }
        return now;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        remember(event.getPlayer().getUniqueId(), event.getPlayer().getName());
    }

    private void load() {
        plugin.getDataFolder().mkdirs();
        file = new File(plugin.getDataFolder(), "balances.yml");
        worthFile = new File(plugin.getDataFolder(), "worth.yml");
        File essentials = new File(plugin.getDataFolder().getAbsoluteFile().getParentFile(), "Essentials");
        if (file.exists()) {
            YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
            for (String key : yaml.getKeys(false)) {
                UUID id = UUID.fromString(key);
                balances.put(id, yaml.getDouble(key + ".money"));
                String name = yaml.getString(key + ".name");
                if (name != null) names.put(id, name);
                if (yaml.getBoolean(key + ".nopay")) noPay.put(id, true);
                if (yaml.getBoolean(key + ".confirm")) confirm.put(id, true);
            }
        } else {
            importBalances(new File(essentials, "userdata"));
        }
        if (worthFile.exists()) {
            YamlConfiguration yaml = YamlConfiguration.loadConfiguration(worthFile);
            for (String key : yaml.getKeys(false)) {
                Material m = Material.matchMaterial(key);
                if (m != null) worth.put(m, yaml.getDouble(key));
            }
        } else {
            importWorth(new File(essentials, "worth.yml"));
        }
    }

    private void importBalances(File folder) {
        File[] users = folder.listFiles((dir, name) -> name.endsWith(".yml"));
        if (users == null) return;
        for (File user : users) {
            try {
                UUID id = UUID.fromString(user.getName().replace(".yml", ""));
                YamlConfiguration yaml = YamlConfiguration.loadConfiguration(user);
                String money = yaml.getString("money");
                if (money == null || yaml.getBoolean("npc")) continue;
                balances.put(id, round(Double.parseDouble(money)));
                String name = yaml.getString("last-account-name");
                if (name != null) names.put(id, name);
            } catch (IllegalArgumentException e) {
                plugin.getLogger().warning("Skipped " + user.getName() + " when importing money: " + e.getMessage());
            }
        }
        dirty = true;
        plugin.getLogger().info("Imported " + balances.size() + " balance(s) from Essentials");
        save();
    }

    private void importWorth(File old) {
        if (!old.exists()) return;
        var section = YamlConfiguration.loadConfiguration(old).getConfigurationSection("worth");
        if (section == null) return;
        // Essentials writes item names without underscores, so match them that way
        Map<String, Material> plain = new HashMap<>();
        for (Material m : Material.values()) {
            if (!m.name().startsWith("LEGACY_")) plain.put(m.name().replace("_", "").toLowerCase(Locale.ROOT), m);
        }
        YamlConfiguration yaml = new YamlConfiguration();
        for (String key : section.getKeys(false)) {
            Material m = plain.get(key.replace("_", "").toLowerCase(Locale.ROOT));
            var perData = section.getConfigurationSection(key);
            double price = perData == null ? section.getDouble(key) : perData.getDouble("0", perData.getDouble("*"));
            if (m == null || price <= 0) continue;
            worth.put(m, price);
            yaml.set(m.getKey().getKey(), price);
        }
        write(yaml, worthFile);
        plugin.getLogger().info("Imported " + worth.size() + " sell price(s) from Essentials");
    }

    synchronized void save() {
        if (!dirty) return;
        YamlConfiguration yaml = new YamlConfiguration();
        balances.forEach((id, money) -> yaml.set(id + ".money", money));
        names.forEach((id, name) -> yaml.set(id + ".name", name));
        noPay.forEach((id, value) -> yaml.set(id + ".nopay", value));
        confirm.forEach((id, value) -> yaml.set(id + ".confirm", value));
        if (write(yaml, file)) dirty = false;
    }

    private boolean write(YamlConfiguration yaml, File to) {
        try {
            File temp = new File(to.getPath() + ".tmp");
            yaml.save(temp);
            Files.move(temp.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch (IOException e) {
            plugin.getLogger().warning("Couldn't save " + to.getName() + ": " + e.getMessage());
            return false;
        }
    }

    // ---------- small helpers ----------

    private static List<String> online(CommandSender s) {
        return Bukkit.getOnlinePlayers().stream().filter(p -> !(s instanceof Player me) || me.canSee(p))
                .map(Player::getName).toList();
    }

    private List<String> sellOptions() {
        List<String> out = new ArrayList<>(List.of("hand", "all"));
        worth.keySet().stream().map(m -> m.getKey().getKey()).sorted().forEach(out::add);
        return out;
    }

    private static List<String> items() {
        return Arrays.stream(Material.values()).filter(m -> !m.name().startsWith("LEGACY_") && m.isItem() && !m.isAir())
                .map(m -> m.getKey().getKey()).toList();
    }

    private static void say(CommandSender to, String text) {
        to.sendMessage(text.replace('&', '§'));
    }
}
