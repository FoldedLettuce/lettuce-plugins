package xyz.foldedlettuce.lettucecore;

import com.google.gson.stream.JsonReader;
import java.io.IOException;
import java.io.Reader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.profile.PlayerTextures;

/**
 * /heads: browse, search and spawn the decorative heads from the public domain TheSilentPro/heads database.
 * The list is about 15 MB, so it's downloaded and read the first time someone asks for it, then kept on disk.
 */
final class Heads implements Listener, TabExecutor {
    private static final String PERM = "lettucecore.heads";
    private static final String SOURCE = "https://raw.githubusercontent.com/TheSilentPro/heads/HEAD/heads.json";
    private static final List<String> SUBS = List.of("browse", "search", "give", "update", "help");
    private static final int PAGE = 45;

    private record Head(int id, String name, String texture, String category, List<String> tags, String text) {}

    private record Data(List<Head> all, Map<Integer, Head> byId, Map<String, List<Head>> categories, TreeSet<String> tags) {}

    /** The category list when heads is null, otherwise one page of a list of heads. */
    private static final class Holder implements InventoryHolder {
        final List<Head> heads;
        final String title;
        final int page;
        final Map<Integer, String> categories = new HashMap<>();
        Inventory inventory;

        Holder(List<Head> heads, String title, int page) {
            this.heads = heads;
            this.title = title;
            this.page = page;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private final JavaPlugin plugin;
    private Data data;
    private boolean loading;
    private final List<Consumer<Data>> waiting = new ArrayList<>();
    private final List<CommandSender> askers = new ArrayList<>();

    private final Network network;

    Heads(JavaPlugin plugin, Network network) {
        this.plugin = plugin;
        this.network = network;
    }

    /** /heads give for a player on this server, asked for on another one and already allowed there. */
    void remote(CommandSender reply, Player target, String[] args) {
        giveCommand(reply, new String[]{"give", args[0], args[1], target.getName()});
    }

    /** Runs the action on the main thread once the list is in memory. fresh = download it again first. */
    private void withData(CommandSender who, boolean fresh, Consumer<Data> action) {
        if (data != null && !fresh) {
            action.accept(data);
            return;
        }
        waiting.add(action);
        askers.add(who);
        if (loading) {
            who.sendMessage("§7Still loading the head list...");
            return;
        }
        loading = true;
        who.sendMessage("§7Loading the head list, one moment...");
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            Data loaded = null;
            String error = "";
            try {
                loaded = load(fresh);
            } catch (Exception e) {
                error = String.valueOf(e.getMessage());
                plugin.getLogger().warning("Couldn't load the head database: " + e);
            }
            Data result = loaded;
            String why = error;
            Bukkit.getScheduler().runTask(plugin, () -> {
                loading = false;
                if (result != null) data = result;
                List<Consumer<Data>> run = List.copyOf(waiting);
                List<CommandSender> told = List.copyOf(askers);
                waiting.clear();
                askers.clear();
                if (result == null) told.forEach(s -> s.sendMessage("§cCouldn't load the head list: " + why));
                else run.forEach(r -> r.accept(result));
            });
        });
    }

    private Data load(boolean fresh) throws IOException, InterruptedException {
        Path file = plugin.getDataFolder().toPath().resolve("heads.json");
        if (!fresh && Files.exists(file)) {
            try {
                return read(file);
            } catch (IOException | RuntimeException e) {
                plugin.getLogger().warning("Saved head list is broken, downloading it again: " + e);
            }
        }
        Files.createDirectories(file.getParent());
        Path part = file.resolveSibling("heads.json.part");
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15))
                .followRedirects(HttpClient.Redirect.NORMAL).build();
        try (client) {
            HttpRequest request = HttpRequest.newBuilder(URI.create(SOURCE)).timeout(Duration.ofMinutes(2)).build();
            HttpResponse<Path> response = client.send(request, HttpResponse.BodyHandlers.ofFile(part));
            if (response.statusCode() != 200) throw new IOException("download failed, HTTP " + response.statusCode());
            Data downloaded = read(part); // only replace the saved copy with one that reads properly
            Files.move(part, file, StandardCopyOption.REPLACE_EXISTING);
            return downloaded;
        } finally {
            Files.deleteIfExists(part);
        }
    }

    private static Data read(Path file) throws IOException {
        List<Head> all = new ArrayList<>();
        Map<Integer, Head> byId = new HashMap<>();
        Map<String, List<Head>> categories = new java.util.TreeMap<>();
        TreeSet<String> tags = new TreeSet<>();
        try (Reader in = Files.newBufferedReader(file, StandardCharsets.UTF_8); JsonReader json = new JsonReader(in)) {
            json.beginArray();
            while (json.hasNext()) {
                int id = 0;
                String name = "", texture = "", category = "Miscellaneous";
                List<String> own = new ArrayList<>();
                json.beginObject();
                while (json.hasNext()) {
                    switch (json.nextName()) {
                        case "id" -> id = json.nextInt();
                        case "name" -> name = json.nextString();
                        case "texture" -> texture = json.nextString();
                        case "category" -> category = json.nextString().intern();
                        case "tags" -> {
                            json.beginArray();
                            while (json.hasNext()) own.add(json.nextString().intern());
                            json.endArray();
                        }
                        default -> json.skipValue();
                    }
                }
                json.endObject();
                // the hash goes into a URL, so anything that isn't plain hex is skipped
                if (!texture.matches("[0-9a-fA-F]{20,80}")) continue;
                String text = (name + " " + category + " " + String.join(" ", own)).toLowerCase(Locale.ROOT);
                Head head = new Head(id, name, texture, category, own, text);
                all.add(head);
                byId.put(id, head);
                categories.computeIfAbsent(key(category), k -> new ArrayList<>()).add(head);
                for (String tag : own) tags.add(key(tag));
            }
            json.endArray();
        }
        if (all.isEmpty()) throw new IOException("the head list is empty");
        return new Data(all, byId, categories, tags);
    }

    /** Category and tag names as typed in a command: lower case, no spaces. */
    private static String key(String name) {
        return name.toLowerCase(Locale.ROOT).replace(' ', '_');
    }

    private static Component line(String text, NamedTextColor color) {
        return Component.text(text, color).decoration(TextDecoration.ITALIC, false);
    }

    private static ItemStack stack(Head head, int amount) {
        ItemStack stack = new ItemStack(Material.PLAYER_HEAD, amount);
        SkullMeta meta = (SkullMeta) stack.getItemMeta();
        // the same head always gets the same id, so copies stack
        var profile = Bukkit.createProfile(UUID.nameUUIDFromBytes(head.texture().getBytes(StandardCharsets.UTF_8)));
        PlayerTextures textures = profile.getTextures();
        try {
            textures.setSkin(URI.create("http://textures.minecraft.net/texture/" + head.texture()).toURL());
        } catch (java.net.MalformedURLException e) {
            throw new IllegalStateException(e);
        }
        profile.setTextures(textures);
        meta.setPlayerProfile(profile);
        meta.itemName(line(head.name(), NamedTextColor.YELLOW));
        stack.setItemMeta(meta);
        return stack;
    }

    private static ItemStack button(Material material, String name, String hint) {
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        meta.displayName(line(name, NamedTextColor.GREEN));
        meta.lore(List.of(line(hint, NamedTextColor.GRAY)));
        stack.setItemMeta(meta);
        return stack;
    }

    private void openCategories(Player p, Data d) {
        Holder holder = new Holder(null, "Heads", 0);
        holder.inventory = Bukkit.createInventory(holder, Math.min(54, ((d.categories().size() + 8) / 9) * 9),
                Component.text("Heads"));
        int slot = 0;
        for (var entry : d.categories().entrySet()) {
            if (slot >= holder.inventory.getSize()) break;
            Head first = entry.getValue().get(0);
            ItemStack icon = stack(first, 1);
            ItemMeta meta = icon.getItemMeta();
            meta.itemName(line(first.category(), NamedTextColor.GREEN));
            meta.lore(List.of(line(entry.getValue().size() + " heads", NamedTextColor.GRAY)));
            icon.setItemMeta(meta);
            holder.categories.put(slot, entry.getKey());
            holder.inventory.setItem(slot++, icon);
        }
        p.openInventory(holder.inventory);
    }

    private void openPage(Player p, List<Head> heads, String title, int page) {
        int pages = Math.max(1, (heads.size() + PAGE - 1) / PAGE);
        Holder holder = new Holder(heads, title, Math.max(0, Math.min(page, pages - 1)));
        holder.inventory = Bukkit.createInventory(holder, 54,
                Component.text(title + " " + (holder.page + 1) + "/" + pages));
        for (int i = 0; i < PAGE && holder.page * PAGE + i < heads.size(); i++) {
            Head head = heads.get(holder.page * PAGE + i);
            ItemStack icon = stack(head, 1);
            ItemMeta meta = icon.getItemMeta();
            meta.lore(List.of(line("#" + head.id(), NamedTextColor.DARK_GRAY),
                    line("Click for 1, shift click for 64", NamedTextColor.GRAY)));
            icon.setItemMeta(meta);
            holder.inventory.setItem(i, icon);
        }
        if (holder.page > 0) holder.inventory.setItem(45, button(Material.ARROW, "Previous page", "Right click jumps 10"));
        holder.inventory.setItem(49, button(Material.BOOK, "Categories", "/heads search <words> to search"));
        if (holder.page < pages - 1) holder.inventory.setItem(53, button(Material.ARROW, "Next page", "Right click jumps 10"));
        p.openInventory(holder.inventory);
    }

    private static void give(Player p, Head head, int amount) {
        // whatever doesn't fit lands at their feet
        p.getInventory().addItem(stack(head, amount)).values().forEach(left -> p.getWorld().dropItem(p.getLocation(), left));
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!(event.getInventory().getHolder() instanceof Holder holder)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player p) || !p.hasPermission(PERM) || data == null) return;
        int slot = event.getRawSlot();
        if (slot < 0 || slot >= holder.inventory.getSize()) return;
        boolean shift = event.isShiftClick();
        int jump = event.isRightClick() ? 10 : 1;
        if (holder.heads != null && slot < PAGE) {
            int index = holder.page * PAGE + slot;
            if (index < holder.heads.size()) give(p, holder.heads.get(index), shift ? 64 : 1);
            return;
        }
        // next tick, changing inventories inside a click event isn't safe
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (holder.heads == null) {
                String category = holder.categories.get(slot);
                List<Head> heads = category == null ? null : data.categories().get(category);
                if (heads != null) openPage(p, heads, heads.get(0).category(), 0);
            } else if (slot == 49) {
                openCategories(p, data);
            } else if ((slot == 45 || slot == 53) && holder.inventory.getItem(slot) != null) {
                openPage(p, holder.heads, holder.title, holder.page + (slot == 45 ? -jump : jump));
            }
        });
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (event.getInventory().getHolder() instanceof Holder) event.setCancelled(true);
    }

    private void search(Player p, List<String> words) {
        String[] wanted = String.join(" ", words).toLowerCase(Locale.ROOT).replace('_', ' ').trim().split("\\s+");
        withData(p, false, d -> {
            List<Head> found = d.all().stream()
                    .filter(h -> java.util.Arrays.stream(wanted).allMatch(h.text()::contains)).toList();
            if (found.isEmpty()) p.sendMessage("§cNo heads match " + String.join(" ", wanted));
            else openPage(p, found, "Search", 0);
        });
    }

    private static void help(CommandSender to) {
        to.sendMessage("§f/heads §7- pick a category (also /hdb)");
        to.sendMessage("§f/heads <words> §7- search, like /heads pumpkin");
        to.sendMessage("§f/heads search <words> §7- same, for words like give or help");
        to.sendMessage("§f/heads browse <category> §7- open one category");
        to.sendMessage("§f/heads give <id> [amount] [player] §7- the id is on each head in the menu");
        to.sendMessage("§f/heads update §7- download the newest head list");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!sender.hasPermission(PERM)) {
            sender.sendMessage("§cNo permission.");
            return true;
        }
        String sub = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        if (sub.equals("help")) {
            help(sender);
            return true;
        }
        if (sub.equals("update")) {
            withData(sender, true, d -> sender.sendMessage("§aHead list updated, " + d.all().size() + " heads."));
            return true;
        }
        if (sub.equals("give")) {
            giveCommand(sender, args);
            return true;
        }
        if (!(sender instanceof Player p)) {
            sender.sendMessage("Only players can open the menu. Try /heads help");
            return true;
        }
        if (sub.isEmpty()) {
            withData(p, false, d -> openCategories(p, d));
        } else if (sub.equals("browse")) {
            withData(p, false, d -> {
                List<Head> heads = args.length < 2 ? null : d.categories().get(key(args[1]));
                if (heads == null) openCategories(p, d);
                else openPage(p, heads, heads.get(0).category(), 0);
            });
        } else if (sub.equals("search")) {
            if (args.length < 2) p.sendMessage("§c/heads search <words>");
            else search(p, List.of(args).subList(1, args.length));
        } else {
            search(p, List.of(args));
        }
        return true;
    }

    private void giveCommand(CommandSender sender, String[] args) {
        int id;
        int amount;
        try {
            id = Integer.parseInt(args[1].replace("#", ""));
            amount = args.length < 3 ? 1 : Math.max(1, Math.min(64, Integer.parseInt(args[2])));
        } catch (ArrayIndexOutOfBoundsException | NumberFormatException e) {
            sender.sendMessage("§c/heads give <id> [amount] [player]");
            return;
        }
        String away = args.length < 4 ? null : network.elsewhere(sender, args[3]);
        if (away != null) {
            network.send((Player) sender, "run", away, "heads", String.valueOf(id), String.valueOf(amount), away);
            return;
        }
        Player target = args.length < 4 ? (sender instanceof Player p ? p : null) : Bukkit.getPlayerExact(args[3]);
        if (target == null) {
            sender.sendMessage("§cThat player isn't on this server.");
            return;
        }
        withData(sender, false, d -> {
            Head head = d.byId().get(id);
            if (head == null) {
                sender.sendMessage("§cThere's no head #" + id);
                return;
            }
            give(target, head, amount);
            sender.sendMessage("§aGave " + target.getName() + " " + amount + " x " + head.name());
        });
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        if (!sender.hasPermission(PERM)) return List.of();
        String typed = args[args.length - 1].toLowerCase(Locale.ROOT);
        if (args.length == 1) return matching(SUBS, typed);
        String sub = args[0].toLowerCase(Locale.ROOT);
        if (sub.equals("browse") && args.length == 2 && data != null) return matching(data.categories().keySet(), typed);
        if (sub.equals("search") && data != null) return matching(data.tags(), typed);
        if (sub.equals("give")) {
            if (args.length == 2 && data != null) return matching(data.all().stream().map(h -> String.valueOf(h.id())).toList(), typed);
            if (args.length == 3) return matching(List.of("1", "16", "64"), typed);
            if (args.length == 4) return matching(network.names(sender), typed);
        }
        return List.of();
    }

    private static List<String> matching(java.util.Collection<String> options, String typed) {
        return options.stream().filter(o -> o.toLowerCase(Locale.ROOT).startsWith(typed)).limit(100).toList();
    }
}
