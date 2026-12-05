package xyz.foldedlettuce.lettucegames;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Switch;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Hanging;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.bukkit.event.block.LeavesDecayEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.hanging.HangingBreakEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.permissions.PermissionAttachment;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;
import java.util.stream.Stream;

/** Saved maps for every arena mode: setup commands, per-game copies, protection and Survival Games loot. */
public class SurvivalGames implements Listener {
    /** seconds everyone is held on their spot at the start */
    public static final int COUNTDOWN = 10;

    private final LettuceGames plugin;
    private final File file;
    private YamlConfiguration data;

    public SurvivalGames(LettuceGames plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "survivalgames.yml");
        this.data = YamlConfiguration.loadConfiguration(file);
        migrate();
        refreshMenu();
        // catches going on or off /duty while standing in the map
        Bukkit.getScheduler().runTaskTimer(plugin, () -> Bukkit.getOnlinePlayers().forEach(this::syncEditPerms), 40L, 40L);
    }

    // ------------------------------------------------------------------ WorldEdit while editing

    /** non-admins an admin has let in to help, until they're uninvited, disconnect or the map is saved */
    private final Set<UUID> invited = new HashSet<>();

    private static boolean admin(Player p) {
        return p.hasPermission("lettucegames.admin") || AdminMenu.isAdmin(p);
    }

    /** Standing in the open map with the right to work on it. */
    public boolean isEditor(Player p) {
        World w = editing();
        return w != null && p.getWorld().equals(w) && (admin(p) || invited.contains(p.getUniqueId()));
    }

    public boolean inEditMap(Player p) {
        World w = editing();
        return w != null && p.getWorld().equals(w);
    }

    /** temporary WorldEdit grants, only held while an editor is inside the map being edited */
    private final Map<UUID, PermissionAttachment> editPerms = new HashMap<>();

    private void syncEditPerms(Player p) {
        boolean should = isEditor(p);
        PermissionAttachment held = editPerms.get(p.getUniqueId());
        if (should == (held != null)) return;
        if (should) {
            PermissionAttachment a = p.addAttachment(plugin);
            a.setPermission("worldedit.*", true);
            editPerms.put(p.getUniqueId(), a);
            p.sendMessage("§7WorldEdit enabled while you're in this map.");
        } else {
            dropEditPerms(p);
        }
        p.updateCommands();
    }

    private void dropEditPerms(Player p) {
        PermissionAttachment a = editPerms.remove(p.getUniqueId());
        if (a != null) p.removeAttachment(a);
    }

    @EventHandler
    public void onEditorWorldChange(PlayerChangedWorldEvent e) {
        syncEditPerms(e.getPlayer());
    }

    @EventHandler
    public void onEditorJoin(PlayerJoinEvent e) {
        syncEditPerms(e.getPlayer());
    }

    @EventHandler
    public void onEditorQuit(PlayerQuitEvent e) {
        invited.remove(e.getPlayer().getUniqueId());
        dropEditPerms(e.getPlayer());
    }

    // ------------------------------------------------------------------ arenas

    /** most maps the settings menu can list */
    private static final int MAX_MAPS = 32;

    /** Every map that's been set up or opened, by folder name. */
    public List<String> names() {
        ConfigurationSection sec = data.getConfigurationSection("maps");
        return sec == null ? new ArrayList<>() : new ArrayList<>(sec.getKeys(false));
    }

    private static String key(String map, String what) {
        return "maps." + map + "." + what;
    }

    /** The world folder a map is played in. Several maps can be areas of the same world. */
    private String worldOf(String map) {
        return data.getString(key(map, "world"), map);
    }

    private List<String> areasIn(String world) {
        List<String> out = new ArrayList<>(names());
        out.removeIf(n -> !worldOf(n).equals(world));
        return out;
    }

    /** The map the setup commands currently apply to, or "" if nothing is open. */
    private String target() {
        String world = data.getString("editing", "");
        String t = data.getString("target", "");
        if (!t.isEmpty() && names().contains(t) && worldOf(t).equals(world)) return t;
        List<String> areas = areasIn(world);
        return areas.isEmpty() || areas.contains(world) ? world : areas.get(0);
    }

    /** The mode a map belongs to. Every map is for exactly one. */
    private Mode typeOf(String map) {
        String saved = data.getString(key(map, "type"), "");
        if (!saved.isEmpty()) return Mode.valueOf(saved);
        // maps set up before types were stored
        if (data.getBoolean(key(map, "oitc")) || map.startsWith("oitc_")) return Mode.ONEINTHECHAMBER;
        if (map.startsWith("hs_")) return Mode.HIDEANDSEEK;
        if (!data.getStringList(key(map, "cops")).isEmpty() || !data.getStringList(key(map, "escape")).isEmpty()
                || map.startsWith("cr_")) return Mode.COPSANDROBBERS;
        return Mode.SURVIVALGAMES;
    }

    /** Which mode's maps a command works on, from the word after /lg. */
    private static Mode commandType(String root) {
        return switch (root.toLowerCase(Locale.ROOT)) {
            case "cr" -> Mode.COPSANDROBBERS;
            case "oitc" -> Mode.ONEINTHECHAMBER;
            case "hs" -> Mode.HIDEANDSEEK;
            default -> Mode.SURVIVALGAMES;
        };
    }

    private static String commandFor(Mode type) {
        return switch (type) {
            case COPSANDROBBERS -> "cr";
            case ONEINTHECHAMBER -> "oitc";
            case HIDEANDSEEK -> "hs";
            default -> "sg";
        };
    }

    /** The command for a mode's maps. Never type it into a message, the build rejects that. */
    private static String cmd(Mode type) {
        return "/lg " + commandFor(type);
    }

    private List<String> namesOf(Mode type) {
        List<String> out = new ArrayList<>(names());
        out.removeIf(n -> typeOf(n) != type);
        return out;
    }

    /** Says so and returns true if the map belongs to a different mode than the command. */
    private boolean wrongType(CommandSender s, String map, Mode type) {
        Mode actual = typeOf(map);
        if (actual == type) return false;
        s.sendMessage("§c" + map + " is a " + actual.display + " map. Use §f" + cmd(actual) + "§c.");
        return true;
    }

    /** Hide and Seek: where seekers wait out the hiding time. Empty means the middle. */
    public List<Location> seekerSpots(String map, World w) {
        List<Location> out = new ArrayList<>();
        for (String s : data.getStringList(key(map, "seekers"))) out.add(read(w, s));
        return out;
    }

    /** Hide and Seek: the blocks hiders can pick on this map. Empty means the default set. */
    public List<Material> disguises(String map) {
        List<Material> out = new ArrayList<>();
        for (String n : data.getStringList(key(map, "blocks"))) {
            Material m = Material.matchMaterial(n);
            if (m != null && HideAndSeek.usable(m) && !out.contains(m)) out.add(m);
        }
        return out;
    }

    public List<Location> copSpots(String map, World w) {
        List<Location> out = new ArrayList<>();
        for (String s : data.getStringList(key(map, "cops"))) out.add(read(w, s));
        return out;
    }

    /** How close a robber has to get to an escape point, in blocks. */
    public double escapeRadius(String map) {
        return data.getDouble(key(map, "escape-radius"), 2.5);
    }

    /** True when the map's walls are marked (3+ corners, walked in order) and this spot is not inside them. */
    public boolean outsideWalls(String map, Location l) {
        List<String> saved = data.getStringList(key(map, "walls"));
        if (saved.size() < 3) return false;
        boolean inside = false;
        Location b = read(l.getWorld(), saved.get(saved.size() - 1));
        for (String s : saved) {
            Location a = read(l.getWorld(), s);
            if ((a.getZ() > l.getZ()) != (b.getZ() > l.getZ())
                    && l.getX() < (b.getX() - a.getX()) * (l.getZ() - a.getZ()) / (b.getZ() - a.getZ()) + a.getX()) inside = !inside;
            b = a;
        }
        return !inside;
    }

    /** A spot that sends whoever steps on it somewhere else. */
    public record Pad(Location from, Location to, boolean staffOnly, boolean copsOnly, boolean keepFacing) {}

    /** Saved as "fromX,fromY,fromZ>toX,toY,toZ[,yaw]>all|staff|cops". */
    public List<Pad> pads(String map, World w) {
        List<Pad> out = new ArrayList<>();
        for (String s : data.getStringList(key(map, "pads"))) {
            String[] parts = s.split(">");
            if (parts.length < 3) continue;
            try {
                Location to = read(w, parts[1]);
                String[] t = parts[1].split(",");
                boolean facing = t.length > 3;
                if (facing) to.setYaw(Float.parseFloat(t[3]));
                out.add(new Pad(read(w, parts[0]), to, parts[2].equals("staff"), parts[2].equals("cops"), facing));
            } catch (RuntimeException ignored) {
                // a hand-edited line that doesn't parse
            }
        }
        return out;
    }

    public List<Location> clearanceSpots(String map, World w) {
        List<Location> out = new ArrayList<>();
        for (String s : data.getStringList(key(map, "clearance"))) out.add(read(w, s));
        return out;
    }

    public List<Location> alarmSpots(String map, World w) {
        List<Location> out = new ArrayList<>();
        for (String s : data.getStringList(key(map, "alarm"))) out.add(read(w, s));
        return out;
    }

    private static List<Block> blocks(World w, List<String> saved) {
        List<Block> out = new ArrayList<>();
        for (String s : saved) {
            String[] a = s.split(",");
            out.add(w.getBlockAt(Integer.parseInt(a[0]), Integer.parseInt(a[1]), Integer.parseInt(a[2])));
        }
        return out;
    }

    public List<Block> secretButtons(String map, World w) {
        return blocks(w, data.getStringList(key(map, "secret-buttons")));
    }

    public List<Block> secretOpen(String map, World w) {
        return blocks(w, data.getStringList(key(map, "secret-open")));
    }

    private boolean atEscape(String map, Location l) {
        for (String s : data.getStringList(key(map, "escape"))) {
            Location e = read(l.getWorld(), s);
            double r = escapeRadius(map);
            if (Math.abs(l.getY() - e.getY()) <= Math.max(3, r) && Math.hypot(l.getX() - e.getX(), l.getZ() - e.getZ()) <= r) return true;
        }
        return false;
    }

    /** What's still missing before this map can be played, or null if it's ready. */
    public String problem(String map) {
        if (map == null) return "no map is ready.";
        String lg = cmd(typeOf(map));
        if (editing() != null && worldOf(map).equals(editing().getName())) return map + " is open for editing (" + lg + " save).";
        String folder = data.getString(key(map, "folder"), "");
        if (folder.isEmpty() || !new File(folder).isDirectory()) return map + " isn't saved (" + lg + " save).";
        if (typeOf(map) == Mode.COPSANDROBBERS) {
            if (data.getStringList(key(map, "spawns")).isEmpty()) return map + " needs at least 1 cell (" + lg + " spawn).";
            if (data.getStringList(key(map, "cops")).isEmpty()) return map + " needs a cop spot (" + lg + " cop).";
            if (data.getStringList(key(map, "escape")).isEmpty()) return map + " needs an escape point (" + lg + " escape).";
        } else if (typeOf(map) == Mode.HIDEANDSEEK) {
            if (data.getStringList(key(map, "spawns")).isEmpty()) return map + " needs at least 1 hider spawn (" + lg + " spawn).";
        } else if (data.getStringList(key(map, "spawns")).size() < 2) {
            return map + " needs at least 2 spawn spots (" + lg + " spawn).";
        }
        if (!data.contains(key(map, "middle"))) return map + " has no middle (" + lg + " middle).";
        return null;
    }

    /** The map for a new game: the one asked for if it's ready, otherwise any ready one. Null if none are. */
    public String pick(String wanted, Mode mode) {
        List<String> ready = new ArrayList<>(names());
        ready.removeIf(n -> typeOf(n) != mode || problem(n) != null);
        if (ready.isEmpty()) return null;
        String chosen = byTitle(wanted);
        if (ready.contains(chosen)) return chosen;
        return ready.get(ThreadLocalRandom.current().nextInt(ready.size()));
    }

    public int radius(String map) {
        return Math.max(15, data.getInt(key(map, "size"), 600) / 2);
    }

    /** The name players see. The map's id (folder or area name) unless one was set. */
    public String title(String map) {
        return map == null ? "" : data.getString(key(map, "title"), map);
    }

    /** The map shown under this name, or the name itself if none is. */
    private String byTitle(String shown) {
        for (String n : names()) if (title(n).equals(shown)) return n;
        return shown;
    }

    private void rename(Player p, String map, String[] args) {
        String name = String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length)).replace("§", "").trim();
        if (name.isEmpty()) {
            p.sendMessage("§c" + cmd(typeOf(map)) + " name <display name> §7(or §fclear§7). " + map + " shows as: §f" + title(map));
            return;
        }
        if (name.equalsIgnoreCase("clear")) {
            data.set(key(map, "title"), null);
        } else {
            if (name.length() > 32 || name.equalsIgnoreCase("random")
                    || names().stream().anyMatch(n -> !n.equals(map) && (n.equalsIgnoreCase(name) || title(n).equalsIgnoreCase(name)))) {
                p.sendMessage("§cPick a name up to 32 characters that no other map uses.");
                return;
            }
            data.set(key(map, "title"), name);
        }
        persist();
        refreshMenu();
        p.sendMessage("§a" + map + " now shows as §f" + title(map) + "§a.");
    }

    /** Puts the map names into the Map setting. */
    private void refreshMenu() {
        options(Setting.SG_MAP, Mode.SURVIVALGAMES);
        options(Setting.CR_MAP, Mode.COPSANDROBBERS);
        options(Setting.OITC_MAP, Mode.ONEINTHECHAMBER);
        options(Setting.HS_MAP, Mode.HIDEANDSEEK);
    }

    private void options(Setting setting, Mode type) {
        List<String> labels = new ArrayList<>(List.of("Random"));
        for (String n : namesOf(type)) labels.add(title(n));
        setting.options(labels.toArray(new String[0]));
    }

    /** The old single-map layout becomes the first map in the list. */
    private void migrate() {
        if (!data.contains("folder") && !data.contains("spawns") && !data.contains("middle")) return;
        String folder = data.getString("folder", "");
        String name = !folder.isEmpty() ? new File(folder).getName() : data.getString("editing", "sg_original");
        for (String k : new String[]{"folder", "middle", "spawns", "size", "lever"}) {
            if (data.contains(k)) data.set(key(name, k), data.get(k));
            data.set(k, null);
        }
        persist();
        plugin.getLogger().info("Survival Games: moved your map setup to the map list as " + name);
    }

    private static Location read(World w, String s) {
        String[] a = s.split(",");
        return new Location(w, Double.parseDouble(a[0]), Double.parseDouble(a[1]), Double.parseDouble(a[2]));
    }

    private static String write(Location l) {
        return (l.getBlockX() + 0.5) + "," + l.getY() + "," + (l.getBlockZ() + 0.5);
    }

    public Location middle(String map, World w) {
        return read(w, data.getString(key(map, "middle"), "0.5,70,0.5"));
    }

    public List<Location> spawns(String map, World w) {
        List<Location> out = new ArrayList<>();
        for (String s : data.getStringList(key(map, "spawns"))) out.add(read(w, s));
        return out;
    }

    /** Copies the saved arena next to itself under the game's world name, off the main thread. */
    public void copyArena(String map, String name, Consumer<Boolean> done) {
        Path from = new File(data.getString(key(map, "folder"), "")).toPath().toAbsolutePath();
        Path to = from.resolveSibling(name);
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            boolean ok = true;
            try (Stream<Path> walk = Files.walk(from)) {
                for (Path p : (Iterable<Path>) walk::iterator) {
                    Path rel = from.relativize(p);
                    String r = rel.toString().replace('\\', '/');
                    // identity files must not be copied or the server thinks it's the same world twice
                    if (r.equals("uid.dat") || r.equals("session.lock") || r.equals("data/paper/metadata.dat")) continue;
                    Path target = to.resolve(rel);
                    if (Files.isDirectory(p)) Files.createDirectories(target);
                    else Files.copy(p, target, StandardCopyOption.REPLACE_EXISTING);
                }
            } catch (IOException e) {
                plugin.getLogger().warning("Couldn't copy the " + typeOf(map).display + " map: " + e);
                ok = false;
            }
            boolean result = ok;
            Bukkit.getScheduler().runTask(plugin, () -> done.accept(result));
        });
    }

    /** Throws away a copy that never got loaded. */
    public void discard(String map, String name) {
        File from = new File(data.getString(key(map, "folder"), "")).getAbsoluteFile();
        plugin.deleteFolder(new File(from.getParentFile(), name));
    }

    // ------------------------------------------------------------------ lift

    private Block lever(String map, World w) {
        String s = data.getString(key(map, "lever"), "");
        if (s.isEmpty()) return null;
        Location l = read(w, s);
        return w.getBlockAt(l.getBlockX(), l.getBlockY(), l.getBlockZ());
    }

    /** Flips the map's own lift lever, same as a host pushing it. */
    public void fireLift(String map, World w) {
        Block b = lever(map, w);
        if (b == null) return;
        if (!(b.getBlockData() instanceof Switch sw)) {
            plugin.getLogger().warning(typeOf(map).display + ": no lever where " + cmd(typeOf(map)) + " lever was set.");
            return;
        }
        sw.setPowered(!sw.isPowered());
        b.setBlockData(sw, true);
        // the wiring hangs off the block the lever sits on, so that block's neighbors need an update too
        BlockFace toSupport = switch (sw.getAttachedFace()) {
            case FLOOR -> BlockFace.DOWN;
            case CEILING -> BlockFace.UP;
            case WALL -> sw.getFacing().getOppositeFace();
        };
        Block support = b.getRelative(toSupport);
        if (support.getState() instanceof org.bukkit.block.TileState) return;
        BlockData original = support.getBlockData();
        support.setType(Material.AIR, false);
        support.setBlockData(original, true);
    }

    /** A pad spot, moved up out of any floor the lift has since raised into it. */
    public static Location clearOf(Location pad) {
        Location l = pad.clone();
        for (int i = 0; i < 8; i++) {
            if (l.getBlock().isPassable() && l.clone().add(0, 1, 0).getBlock().isPassable()) return l;
            l.add(0, 1, 0);
        }
        return pad;
    }

    // ------------------------------------------------------------------ setup commands

    private World editing() {
        String n = data.getString("editing", "");
        return n.isEmpty() ? null : Bukkit.getWorld(n);
    }

    private void persist() {
        try {
            data.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("Couldn't save survivalgames.yml: " + e.getMessage());
        }
    }

    /** Help for one mode's maps, with only the commands that mode uses. */
    private static void help(CommandSender s, Mode type) {
        String c = "§f" + cmd(type) + " ";
        List<String> out = new ArrayList<>(List.of(
                "§a§l" + type.display + " maps",
                c + "list §7- every map and whether it's ready",
                c + "edit <map> §7- open a map (a new folder name adds a map)",
                c + "remove <map> §7- take a map off the list",
                c + "join §7- join the map that's open",
                c + "area <name> §7- add or switch to a smaller map inside the open world",
                c + "invite <player> §7- bring someone in to help edit",
                c + "uninvite <player> §7- remove a helper",
                "§7While standing in the open map:",
                c + "name <display name> §7- what players see (clear to reset)",
                c + "middle §7- set the middle where you stand",
                c + "spawn §7- add a " + spotLabel(type) + " where you stand",
                c + "spawn list §7- numbered spots, click one to teleport",
                c + "spawn tp <#> §7- teleport to that spot",
                c + "spawn delete <#> §7- delete that spot",
                c + "undo §7- remove the last one",
                c + "clear §7- remove all of them"));
        if (type == Mode.COPSANDROBBERS) {
            out.add(c + "cop [list|tp <#>|delete <#>|undo|clear] §7- cop spawns (no word adds one here)");
            out.add(c + "escape [list|tp <#>|delete <#>|undo|clear] §7- escape points (no word adds one here)");
            out.add(c + "escape radius <blocks> §7- how close robbers have to get (default 2.5)");
            out.add(c + "wall [list|tp <#>|delete <#>|undo|clear] §7- prison wall corners, walk around in order (for Death Outside Walls)");
            out.add(c + "pad from §7- stand on a teleport pad's trigger");
            out.add(c + "pad to [staff|cops|all] §7- finish it with the destination where you stand (staff = cops + clearance, gold block pads are always cops only)");
            out.add(c + "pad [list|tp <#>|delete <#>|undo|clear] §7- teleport pads");
            out.add(c + "clearance [list|tp <#>|delete <#>|undo|clear] §7- spots that give robbers staff clearance");
            out.add(c + "alarm [list|tp <#>|delete <#>|undo|clear] §7- spots that alert cops when a robber steps on them");
            out.add(c + "secret <button|open> [x y z] §7- secret passage: every button pressed turns the open blocks to air");
            out.add(c + "secret [list|clear] §7- show or reset the secret passage");
            out.add(c + "import [radius] §7- read a Podcrash map's markers and set all of this up");
        }
        if (type == Mode.HIDEANDSEEK) {
            out.add(c + "seeker [list|tp <#>|delete <#>|undo|clear] §7- where seekers wait (no word adds one here, none = the middle)");
            out.add(c + "block §7- let hiders be the block you're looking at");
            out.add(c + "block [list|delete <#>|undo|clear] §7- the blocks hiders pick from (none = a default set)");
        }
        if (type == Mode.SURVIVALGAMES) out.add(c + "lever §7- set the lift lever you're looking at");
        out.add(c + "size <blocks> §7- border width");
        out.add(c + "save §7- save and close the map");
        out.forEach(s::sendMessage);
    }

    /** What to set up on a fresh map of this mode. */
    private static String steps(Mode type) {
        String first = "§f" + cmd(type) + " middle§a, §fspawn§a";
        return switch (type) {
            case COPSANDROBBERS -> first + " (cells), §fcop§a, §fescape§a and §fsize";
            case ONEINTHECHAMBER -> first + " and §fsize";
            case HIDEANDSEEK -> first + " (hiders), §fseeker§a, §fblock§a and §fsize";
            default -> first + ", §fsize§a (and §flever§a if it has a lift)";
        };
    }

    /** Tab completion for the map commands, args as typed after /lg. */
    public List<String> complete(String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length > 3 && args[1].equalsIgnoreCase("name")) return out;
        if (args.length == 2) {
            out.addAll(List.of("list", "edit", "join", "area", "invite", "uninvite", "remove", "name", "middle", "spawn", "undo", "clear", "size", "save", "help"));
            if (commandType(args[0]) == Mode.COPSANDROBBERS) out.addAll(List.of("cop", "escape", "wall", "pad", "clearance", "alarm", "secret", "import"));
            if (commandType(args[0]) == Mode.SURVIVALGAMES) out.add("lever");
            if (commandType(args[0]) == Mode.HIDEANDSEEK) out.addAll(HS_ONLY);
        } else if (args.length == 3) {
            switch (args[1].toLowerCase(Locale.ROOT)) {
                case "edit" -> {
                    Mode type = commandType(args[0]);
                    out.addAll(namesOf(type));
                    // world folders that could be added as new maps
                    for (String n : plugin.worldFolders(commandFor(type) + "_")) if (!names().contains(n)) out.add(n);
                }
                case "invite" -> Bukkit.getOnlinePlayers().forEach(o -> {
                    if (!isEditor(o)) out.add(o.getName());
                });
                case "uninvite" -> Bukkit.getOnlinePlayers().forEach(o -> {
                    if (invited.contains(o.getUniqueId())) out.add(o.getName());
                });
                case "area" -> {
                    if (editing() != null) {
                        for (String n : areasIn(editing().getName())) if (typeOf(n) == commandType(args[0])) out.add(n);
                    }
                }
                case "name" -> out.add("clear");
                case "spawn" -> out.addAll(List.of("list", "tp", "delete"));
                case "cop", "wall", "clearance", "alarm", "seeker" -> out.addAll(List.of("list", "tp", "delete", "undo", "clear"));
                case "block" -> out.addAll(List.of("list", "delete", "undo", "clear"));
                case "escape" -> out.addAll(List.of("list", "tp", "delete", "undo", "clear", "radius"));
                case "pad" -> out.addAll(List.of("from", "to", "list", "tp", "delete", "undo", "clear"));
                case "secret" -> out.addAll(List.of("button", "open", "list", "clear"));
                case "import" -> out.addAll(List.of("128", "256", "320", "480"));
                case "remove" -> out.addAll(namesOf(commandType(args[0])));
                case "size" -> out.addAll(List.of("60", "100", "150", "300", "400", "600", "800"));
                default -> {
                }
            }
        }
        if (args.length == 4 && (args[2].equalsIgnoreCase("tp") && !args[1].equalsIgnoreCase("block") || args[2].equalsIgnoreCase("delete"))
                && listFor(args[1]) != null && editing() != null) {
            int count = data.getStringList(key(target(), listFor(args[1]))).size();
            for (int i = 1; i <= count; i++) out.add(String.valueOf(i));
        }
        if (args.length == 4 && args[1].equalsIgnoreCase("pad") && args[2].equalsIgnoreCase("to")) out.addAll(List.of("staff", "cops", "all"));
        if (args.length == 4 && args[1].equalsIgnoreCase("escape") && args[2].equalsIgnoreCase("radius")) out.addAll(List.of("2.5", "5", "8", "11"));
        if (args.length >= 4 && args.length <= 6 && args[1].equalsIgnoreCase("secret")
                && (args[2].equalsIgnoreCase("button") || args[2].equalsIgnoreCase("open"))) {
            Player looker = null;
            for (Player o : Bukkit.getOnlinePlayers()) if (isEditor(o)) looker = o;
            Block b = looker == null ? null : looker.getTargetBlockExact(6);
            if (b != null) out.add(String.valueOf(args.length == 4 ? b.getX() : args.length == 5 ? b.getY() : b.getZ()));
        }
        String typed = args[args.length - 1].toLowerCase(Locale.ROOT);
        out.removeIf(o -> !o.toLowerCase(Locale.ROOT).startsWith(typed));
        return out;
    }

    public void command(CommandSender s, String[] args) {
        String sub = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
        Mode type = commandType(args[0]);
        if (sub.equals("info") || sub.equals("list")) {
            if (namesOf(type).isEmpty()) s.sendMessage("§eNo " + type.display + " maps yet. " + cmd(type) + " edit <folder>");
            for (String n : namesOf(type)) {
                String problem = problem(n);
                s.sendMessage("§f" + n + (title(n).equals(n) ? "" : " §7\"§f" + title(n) + "§7\"") + (worldOf(n).equals(n) ? "" : " §8(in " + worldOf(n) + ")") + " §7spawns: §f" + data.getStringList(key(n, "spawns")).size()
                        + (type == Mode.COPSANDROBBERS ? " §7cops: §f" + data.getStringList(key(n, "cops")).size() + " §7escapes: §f" + data.getStringList(key(n, "escape")).size()
                        + " §7pads: §f" + data.getStringList(key(n, "pads")).size()
                        + " §7wall corners: §f" + data.getStringList(key(n, "walls")).size()
                        + (data.getStringList(key(n, "secret-buttons")).isEmpty() ? "" : " §7secret: §f" + data.getStringList(key(n, "secret-buttons")).size() + " buttons") : "")
                        + (type == Mode.HIDEANDSEEK ? " §7seeker spots: §f" + data.getStringList(key(n, "seekers")).size()
                        + " §7blocks: §f" + (disguises(n).isEmpty() ? "default" : String.valueOf(disguises(n).size())) : "")
                        + " §7size: §f" + radius(n) * 2
                        + (type == Mode.SURVIVALGAMES ? " §7lift: §f" + (data.contains(key(n, "lever")) ? "set" : "none") : "")
                        + (problem == null ? " §aready" : " §enot ready: " + problem));
            }
            return;
        }
        if (sub.equals("remove")) {
            String n = args.length > 2 ? args[2] : "";
            if (!names().contains(n) || (editing() != null && n.equals(target()))) {
                s.sendMessage("§c" + cmd(type) + " remove <map> §7(see " + cmd(type) + " list, you can't remove the one being set up)");
                return;
            }
            if (wrongType(s, n, type)) return;
            data.set("maps." + n, null);
            persist();
            refreshMenu();
            s.sendMessage("§eRemoved " + n + " from the list. Its world folder is still on the server.");
            return;
        }
        if (sub.isEmpty() || sub.equals("help")) {
            help(s, type);
            return;
        }
        if (sub.equals("invite") || sub.equals("uninvite")) {
            Player t = args.length > 2 ? Bukkit.getPlayerExact(args[2]) : null;
            if (t == null) {
                s.sendMessage("§c" + cmd(type) + " " + sub + " <player> §7(they need to be on this server)");
            } else if (sub.equals("invite")) {
                invite(s, t, type);
            } else {
                uninvite(s, t);
            }
            return;
        }
        if (!(s instanceof Player p)) {
            s.sendMessage("Run this in game (or use " + cmd(type) + " list).");
            return;
        }
        if (sub.equals("edit")) {
            edit(p, args.length > 2 ? args[2] : null, type);
            return;
        }
        if (sub.equals("join")) {
            join(p, type);
            return;
        }
        World w = editing();
        if (w == null || !p.getWorld().equals(w)) {
            p.sendMessage("§e" + cmd(type) + " edit <map> §7- open a map (a new folder name adds a map)");
            help(p, type);
            return;
        }
        if (sub.equals("area")) {
            area(p, w, args.length > 2 ? args[2] : null, type);
            return;
        }
        String map = target();
        if (!sub.equals("save") && wrongType(p, map, type)) return;
        if ((CR_ONLY.contains(sub) && type != Mode.COPSANDROBBERS) || (HS_ONLY.contains(sub) && type != Mode.HIDEANDSEEK)
                || (sub.equals("lever") && type != Mode.SURVIVALGAMES)) {
            help(p, type);
            return;
        }
        List<String> spawns = new ArrayList<>(data.getStringList(key(map, "spawns")));
        switch (sub) {
            case "name" -> rename(p, map, args);
            case "middle" -> {
                data.set(key(map, "middle"), write(p.getLocation()));
                w.setSpawnLocation(p.getLocation());
                p.sendMessage("§aMiddle set for " + map + ".");
            }
            case "block" -> {
                if (!disguiseBlocks(p, map, type, args)) return;
            }
            case "spawn", "cop", "escape", "wall", "clearance", "alarm", "seeker" -> {
                if (!spots(p, w, map, type, sub, args)) return;
            }
            case "pad" -> {
                if (!pads(p, w, map, type, args)) return;
            }
            case "secret" -> {
                if (!secret(p, w, map, type, args)) return;
            }
            case "import" -> {
                importMarkers(p, w, map, type, args);
                return;
            }
            case "lever" -> {
                Block b = p.getTargetBlockExact(6);
                if (b == null || b.getType() != Material.LEVER) {
                    p.sendMessage("§cLook right at the lift lever and run it again.");
                    return;
                }
                data.set(key(map, "lever"), b.getX() + "," + b.getY() + "," + b.getZ());
                p.sendMessage("§aLift lever set for " + map + ". Leave it in the lowered position when you save.");
            }
            case "undo" -> {
                if (!spawns.isEmpty()) spawns.remove(spawns.size() - 1);
                data.set(key(map, "spawns"), spawns);
                p.sendMessage("§e" + spawns.size() + " spots left in " + map + ".");
            }
            case "clear" -> {
                data.set(key(map, "spawns"), new ArrayList<String>());
                p.sendMessage("§eAll spots cleared in " + map + ".");
            }
            case "size" -> {
                try {
                    data.set(key(map, "size"), Math.max(30, Integer.parseInt(args[2])));
                    p.sendMessage("§aBorder size for " + map + " is " + radius(map) * 2 + " blocks across.");
                } catch (RuntimeException e) {
                    p.sendMessage("§c" + cmd(type) + " size <blocks across>");
                }
            }
            case "save" -> {
                if (saving) {
                    p.sendMessage("§eAlready saving, hang on.");
                    return;
                }
                if (areasIn(w.getName()).stream().noneMatch(n -> data.contains(key(n, "middle")))) {
                    p.sendMessage("§cSet a middle first (" + cmd(type) + " middle).");
                    return;
                }
                pregenThenSave(p, w);
                return;
            }
            default -> help(p, type);
        }
        persist();
        refreshMenu();
    }

    /** The saved list a spot command works on, or null if it isn't one. */
    private static String listFor(String sub) {
        return switch (sub.toLowerCase(Locale.ROOT)) {
            case "spawn" -> "spawns";
            case "cop" -> "cops";
            case "escape" -> "escape";
            case "clearance" -> "clearance";
            case "alarm" -> "alarm";
            case "wall" -> "walls";
            case "seeker" -> "seekers";
            case "block" -> "blocks";
            case "pad" -> "pads";
            default -> null;
        };
    }

    /** /lg cr spawn|cop|escape [list|tp #|delete #|undo|clear]. No word adds one. @return true if the list changed */
    private boolean spots(Player p, World w, String map, Mode type, String sub, String[] args) {
        String what = listFor(sub);
        String label = switch (sub) {
            case "cop" -> "cop spot";
            case "escape" -> "escape point";
            case "clearance" -> "clearance spot";
            case "alarm" -> "alarm spot";
            case "wall" -> "wall corner";
            case "seeker" -> "seeker spot";
            default -> type == Mode.COPSANDROBBERS ? "cell" : type == Mode.HIDEANDSEEK ? "hider spawn" : "spawn";
        };
        String base = cmd(type) + " " + sub;
        String action = args.length > 2 ? args[2].toLowerCase(Locale.ROOT) : "";
        List<String> list = new ArrayList<>(data.getStringList(key(map, what)));
        if (sub.equals("escape") && action.equals("radius")) {
            try {
                double r = Double.parseDouble(args[3]);
                if (r < 1 || r > 30) throw new NumberFormatException();
                data.set(key(map, "escape-radius"), r);
                p.sendMessage("§aRobbers escape within §f" + r + " §ablocks of an escape point in " + map + ".");
                return true;
            } catch (RuntimeException e) {
                p.sendMessage("§c" + base + " radius <1-30> §7(now " + escapeRadius(map) + ")");
                return false;
            }
        }
        switch (action) {
            case "" -> {
                list.add(write(p.getLocation()));
                p.sendMessage("§aAdded " + label + " #" + list.size() + " to " + map + ".");
            }
            case "list" -> {
                if (list.isEmpty()) p.sendMessage("§e" + map + " has no " + label + "s.");
                for (int i = 0; i < list.size(); i++) {
                    Location l = read(w, list.get(i));
                    String run = base + " tp " + (i + 1);
                    Msg.tellraw(p, "[" + Msg.button("#" + (i + 1) + " ", "green", run, "Teleport there") + ","
                            + Msg.plain(l.getBlockX() + ", " + l.getBlockY() + ", " + l.getBlockZ(), "gray") + "]");
                }
                return false;
            }
            case "tp", "delete" -> {
                int n;
                try {
                    n = Integer.parseInt(args.length > 3 ? args[3] : "");
                } catch (NumberFormatException e) {
                    n = 0;
                }
                if (n < 1 || n > list.size()) {
                    p.sendMessage("§c" + base + " " + action + " <1-" + list.size() + "> §7(see " + base + " list)");
                    return false;
                }
                if (action.equals("tp")) {
                    p.teleport(read(w, list.get(n - 1)));
                    p.sendMessage("§aAt " + label + " #" + n + ". §7Delete it with §f" + base + " delete " + n);
                    return false;
                }
                list.remove(n - 1);
                p.sendMessage("§eDeleted " + label + " #" + n + ". " + list.size() + " left"
                        + (n <= list.size() ? ", the ones after it moved down a number." : "."));
            }
            case "undo", "clear" -> {
                if (action.equals("clear")) list.clear();
                else if (!list.isEmpty()) list.remove(list.size() - 1);
                p.sendMessage("§e" + map + " now has " + list.size() + " " + label + "(s).");
            }
            default -> {
                p.sendMessage("§c" + base + " [list|tp <#>|delete <#>" + (sub.equals("escape") ? "|radius <blocks>" : "") + "]");
                return false;
            }
        }
        data.set(key(map, what), list);
        return true;
    }

    /** What the spawn command adds on this mode's maps. */
    private static String spotLabel(Mode type) {
        return switch (type) {
            case COPSANDROBBERS -> "cell";
            case HIDEANDSEEK -> "hider spawn";
            default -> "spawn spot";
        };
    }

    /** setup words only Hide and Seek maps have */
    private static final List<String> HS_ONLY = List.of("seeker", "block");

    /** /lg hs block [list|delete #|undo|clear]. No word adds the block being looked at. @return true if the list changed */
    private boolean disguiseBlocks(Player p, String map, Mode type, String[] args) {
        String base = cmd(type) + " block";
        String action = args.length > 2 ? args[2].toLowerCase(Locale.ROOT) : "";
        List<String> list = new ArrayList<>(data.getStringList(key(map, "blocks")));
        switch (action) {
            case "" -> {
                Block b = p.getTargetBlockExact(6);
                if (b == null || !HideAndSeek.usable(b.getType())) {
                    p.sendMessage("§cLook at a block hiders could be (something with an item form) and run it again.");
                    return false;
                }
                String n = b.getType().name();
                if (list.contains(n)) {
                    p.sendMessage("§e" + Msg.pretty(b.getType()) + " is already on " + map + "'s list.");
                    return false;
                }
                list.add(n);
                p.sendMessage("§aAdded block #" + list.size() + ": §f" + Msg.pretty(b.getType()) + "§a. Hiders on " + map + " now pick from " + list.size() + ".");
            }
            case "list" -> {
                if (list.isEmpty()) p.sendMessage("§e" + map + " uses the default blocks. §7Look at a block and run " + base + " to start a list.");
                for (int i = 0; i < list.size(); i++) {
                    Material m = Material.matchMaterial(list.get(i));
                    p.sendMessage("§a#" + (i + 1) + " §f" + (m == null ? list.get(i) + " §c(unknown)" : Msg.pretty(m)));
                }
                return false;
            }
            case "delete" -> {
                int n;
                try {
                    n = Integer.parseInt(args.length > 3 ? args[3] : "");
                } catch (NumberFormatException e) {
                    n = 0;
                }
                if (n < 1 || n > list.size()) {
                    p.sendMessage("§c" + base + " delete <1-" + list.size() + "> §7(see " + base + " list)");
                    return false;
                }
                list.remove(n - 1);
                p.sendMessage("§eDeleted block #" + n + ". " + list.size() + " left" + (list.isEmpty() ? ", so the default blocks are back." : "."));
            }
            case "undo", "clear" -> {
                if (action.equals("clear")) list.clear();
                else if (!list.isEmpty()) list.remove(list.size() - 1);
                p.sendMessage("§e" + map + " now has " + list.size() + " block(s)" + (list.isEmpty() ? " (the default blocks)." : "."));
            }
            default -> {
                p.sendMessage("§c" + base + " [list|delete <#>|undo|clear]");
                return false;
            }
        }
        data.set(key(map, "blocks"), list);
        return true;
    }

    /** setup words only Cops and Robbers maps have */
    private static final Set<String> CR_ONLY = Set.of("cop", "escape", "wall", "pad", "clearance", "alarm", "secret", "import");

    /** where each editor started a pad with pad from */
    private final Map<UUID, String> padStart = new HashMap<>();

    private static String blockKey(Block b) {
        return b.getX() + "," + b.getY() + "," + b.getZ();
    }

    /** /lg cr pad from | to [staff|all] | list | tp # | delete # | undo | clear. @return true if the list changed */
    private boolean pads(Player p, World w, String map, Mode type, String[] args) {
        String base = cmd(type) + " pad";
        String action = args.length > 2 ? args[2].toLowerCase(Locale.ROOT) : "";
        List<String> list = new ArrayList<>(data.getStringList(key(map, "pads")));
        switch (action) {
            case "from" -> {
                padStart.put(p.getUniqueId(), write(p.getLocation()));
                p.sendMessage("§aPad trigger marked. Go to where it should send people and run §f" + base + " to [staff|all]§a.");
                return false;
            }
            case "to" -> {
                String from = padStart.remove(p.getUniqueId());
                if (from == null) {
                    p.sendMessage("§cStand on the trigger and run §f" + base + " from §cfirst.");
                    return false;
                }
                String who = args.length > 3 && args[3].equalsIgnoreCase("all") ? "all"
                        : args.length > 3 && args[3].equalsIgnoreCase("cops") ? "cops" : "staff";
                Location l = p.getLocation();
                list.add(from + ">" + write(l) + "," + Math.round(l.getYaw()) + ">" + who);
                p.sendMessage("§aAdded pad #" + list.size() + " to " + map + " §7(" + (who.equals("all") ? "anyone" : who.equals("cops") ? "cops only" : "cops and robbers with clearance") + ").");
            }
            case "", "list" -> {
                if (list.isEmpty()) p.sendMessage("§e" + map + " has no pads. §7" + base + " from, then " + base + " to");
                for (int i = 0; i < list.size(); i++) {
                    String[] parts = list.get(i).split(">");
                    Location f = read(w, parts[0]), t = read(w, parts[1]);
                    Msg.tellraw(p, "[" + Msg.button("#" + (i + 1) + " ", "green", base + " tp " + (i + 1), "Teleport to the trigger") + ","
                            + Msg.plain(f.getBlockX() + ", " + f.getBlockY() + ", " + f.getBlockZ() + " → " + t.getBlockX() + ", " + t.getBlockY() + ", " + t.getBlockZ()
                            + (parts.length > 2 && parts[2].equals("all") ? " (anyone)" : parts.length > 2 && parts[2].equals("cops") ? " (cops)" : " (staff)"), "gray") + "]");
                }
                return false;
            }
            case "tp", "delete" -> {
                int n;
                try {
                    n = Integer.parseInt(args.length > 3 ? args[3] : "");
                } catch (NumberFormatException e) {
                    n = 0;
                }
                if (n < 1 || n > list.size()) {
                    p.sendMessage("§c" + base + " " + action + " <1-" + list.size() + "> §7(see " + base + " list)");
                    return false;
                }
                if (action.equals("tp")) {
                    p.teleport(read(w, list.get(n - 1).split(">")[0]));
                    p.sendMessage("§aAt the trigger of pad #" + n + ". §7Delete it with §f" + base + " delete " + n);
                    return false;
                }
                list.remove(n - 1);
                p.sendMessage("§eDeleted pad #" + n + ". " + list.size() + " left.");
            }
            case "undo", "clear" -> {
                if (action.equals("clear")) list.clear();
                else if (!list.isEmpty()) list.remove(list.size() - 1);
                p.sendMessage("§e" + map + " now has " + list.size() + " pad(s).");
            }
            default -> {
                p.sendMessage("§c" + base + " <from|to [staff|cops|all]|list|tp <#>|delete <#>|undo|clear>");
                return false;
            }
        }
        data.set(key(map, "pads"), list);
        return true;
    }

    /** /lg cr secret button|open [x y z] (or the block you look at) | list | clear. @return true if it changed */
    private boolean secret(Player p, World w, String map, Mode type, String[] args) {
        String base = cmd(type) + " secret";
        String action = args.length > 2 ? args[2].toLowerCase(Locale.ROOT) : "";
        List<String> buttons = new ArrayList<>(data.getStringList(key(map, "secret-buttons")));
        List<String> open = new ArrayList<>(data.getStringList(key(map, "secret-open")));
        switch (action) {
            case "button", "open" -> {
                Block b;
                if (args.length >= 6) {
                    try {
                        b = w.getBlockAt(Integer.parseInt(args[3]), Integer.parseInt(args[4]), Integer.parseInt(args[5]));
                    } catch (NumberFormatException e) {
                        p.sendMessage("§c" + base + " " + action + " [x y z]");
                        return false;
                    }
                } else {
                    b = p.getTargetBlockExact(6);
                }
                if (b == null) {
                    p.sendMessage("§cLook at the block (or give x y z) and run it again.");
                    return false;
                }
                List<String> list = action.equals("button") ? buttons : open;
                String k = blockKey(b);
                if (list.contains(k)) {
                    list.remove(k);
                    p.sendMessage("§eRemoved " + b.getType().name().toLowerCase(Locale.ROOT) + " at " + k + " from the secret " + action + "s.");
                } else {
                    list.add(k);
                    p.sendMessage("§aAdded " + b.getType().name().toLowerCase(Locale.ROOT) + " at " + k + " as a secret " + action
                            + ". §7Buttons: §f" + buttons.size() + " §7open blocks: §f" + open.size());
                }
            }
            case "", "list" -> {
                p.sendMessage("§7Secret passage in " + map + ": every button pressed turns the open blocks to air.");
                p.sendMessage("§7Buttons: §f" + (buttons.isEmpty() ? "none" : String.join("  ", buttons)));
                p.sendMessage("§7Open blocks: §f" + (open.isEmpty() ? "none" : String.join("  ", open)));
                return false;
            }
            case "clear" -> {
                buttons.clear();
                open.clear();
                p.sendMessage("§eSecret passage cleared in " + map + ".");
            }
            default -> {
                p.sendMessage("§c" + base + " <button|open> [x y z] §7or §c" + base + " <list|clear>");
                return false;
            }
        }
        data.set(key(map, "secret-buttons"), buttons);
        data.set(key(map, "secret-open"), open);
        return true;
    }

    /**
     * Podcrash's Cops and Robbers maps (CrimeCore) mark everything with invisible armor stands tagged crime_marker_*.
     * Loads the chunks around the editor, reads those and fills in cells, cop spot, escape, pads, clearance and alarm.
     * Also reads crime_marker_secret_button / crime_marker_secret_open, which Lettuce MC's copies of those maps add.
     */
    private void importMarkers(Player p, World w, String map, Mode type, String[] args) {
        int blocks;
        try {
            blocks = args.length > 2 ? Integer.parseInt(args[2]) : 320;
        } catch (NumberFormatException e) {
            p.sendMessage("§c" + cmd(type) + " import [radius in blocks]");
            return;
        }
        int r = Math.max(2, Math.min(40, (blocks + 15) / 16));
        List<int[]> chunks = ChunkWork.square(p.getLocation(), r);
        p.sendMessage("§eLooking for map markers within " + r * 16 + " blocks, hang on...");
        ChunkWork.load(plugin, w, chunks, 8, () -> {
            if (Bukkit.getWorld(w.getUID()) != w) return;
            Map<String, List<org.bukkit.entity.Entity>> byTag = new HashMap<>();
            for (int[] c : chunks) {
                for (org.bukkit.entity.Entity e : w.getChunkAt(c[0], c[1]).getEntities()) {
                    if (!(e instanceof org.bukkit.entity.ArmorStand)) continue;
                    for (String t : e.getScoreboardTags()) {
                        if (t.startsWith("crime_marker_")) byTag.computeIfAbsent(t.substring("crime_marker_".length()), k -> new ArrayList<>()).add(e);
                    }
                }
            }
            if (byTag.isEmpty()) {
                p.sendMessage("§cNo crime_marker armor stands found. This map has to be set up by hand (" + cmd(type) + " help).");
                return;
            }
            java.util.function.Function<String, List<String>> spotsOf = t -> {
                List<String> out = new ArrayList<>();
                for (org.bukkit.entity.Entity e : byTag.getOrDefault(t, List.of())) {
                    String s = write(e.getLocation());
                    if (!out.contains(s)) out.add(s);
                }
                return out;
            };
            List<String> cells = new ArrayList<>(spotsOf.apply("cell"));
            for (String s : spotsOf.apply("spawn_prisoners")) if (!cells.contains(s)) cells.add(s);
            List<String> cops = spotsOf.apply("spawn_wardens");
            List<String> escape = spotsOf.apply("escape");
            List<String> pads = new ArrayList<>();
            for (String t : byTag.keySet()) {
                String dest = byTag.containsKey(t + "_loc") ? t + "_loc"
                        : t.endsWith("_trigger") && byTag.containsKey(t.substring(0, t.length() - "_trigger".length()))
                        ? t.substring(0, t.length() - "_trigger".length()) : null;
                if (dest == null) continue;
                Location to = byTag.get(dest).get(0).getLocation();
                String who = t.equals("returntotop") ? "all" : "staff";
                for (String from : spotsOf.apply(t)) pads.add(from + ">" + write(to) + "," + Math.round(to.getYaw()) + ">" + who);
            }
            List<String> buttons = new ArrayList<>(), open = new ArrayList<>();
            for (org.bukkit.entity.Entity e : byTag.getOrDefault("secret_button", List.of())) buttons.add(blockKey(e.getLocation().getBlock()));
            for (org.bukkit.entity.Entity e : byTag.getOrDefault("secret_open", List.of())) open.add(blockKey(e.getLocation().getBlock()));

            if (!cells.isEmpty()) data.set(key(map, "spawns"), cells);
            if (!cops.isEmpty()) data.set(key(map, "cops"), cops);
            if (!escape.isEmpty()) {
                data.set(key(map, "escape"), escape);
                // CrimeCore counted anyone within 11 blocks of the escape marker as out
                data.set(key(map, "escape-radius"), 11.0);
            }
            data.set(key(map, "pads"), pads);
            data.set(key(map, "clearance"), spotsOf.apply("access"));
            data.set(key(map, "alarm"), spotsOf.apply("alarm"));
            if (!buttons.isEmpty() && !open.isEmpty()) {
                data.set(key(map, "secret-buttons"), buttons);
                data.set(key(map, "secret-open"), open);
            }
            boolean setMiddle = !data.contains(key(map, "middle"));
            if (setMiddle) {
                List<Location> all = new ArrayList<>();
                for (String s : cells) all.add(read(w, s));
                for (String s : cops) all.add(read(w, s));
                for (String s : escape) all.add(read(w, s));
                double minX = all.stream().mapToDouble(Location::getX).min().orElse(0), maxX = all.stream().mapToDouble(Location::getX).max().orElse(0);
                double minZ = all.stream().mapToDouble(Location::getZ).min().orElse(0), maxZ = all.stream().mapToDouble(Location::getZ).max().orElse(0);
                double y = cops.isEmpty() ? (all.isEmpty() ? 70 : all.get(0).getY()) : read(w, cops.get(0)).getY();
                Location mid = new Location(w, Math.floor((minX + maxX) / 2) + 0.5, y, Math.floor((minZ + maxZ) / 2) + 0.5);
                data.set(key(map, "middle"), write(mid));
                w.setSpawnLocation(mid);
                data.set(key(map, "size"), (int) Math.max(maxX - minX, maxZ - minZ) + 100);
            }
            persist();
            refreshMenu();
            p.sendMessage("§aImported " + map + ": §f" + cells.size() + " §acells, §f" + cops.size() + " §acop spot(s), §f" + escape.size()
                    + " §aescape(s) (radius 11), §f" + pads.size() + " §apads, §f" + spotsOf.apply("access").size() + " §aclearance, §f"
                    + spotsOf.apply("alarm").size() + " §aalarm" + (buttons.isEmpty() ? "" : ", secret passage with §f" + buttons.size() + " §abuttons") + ".");
            if (setMiddle) p.sendMessage("§7Middle and size worked out from the markers (" + radius(map) * 2 + " across). Change them if you like.");
            p.sendMessage("§7Check with " + cmd(type) + " list, then " + cmd(type) + " save.");
        });
    }

    private boolean saving = false;

    /** Loads every play area in the world once (converting old chunks and filling in scenery), then saves it. */
    private void pregenThenSave(Player p, World w) {
        saving = true;
        String map = w.getName();
        Map<Long, int[]> chunks = new LinkedHashMap<>();
        for (String n : areasIn(map)) {
            if (!data.contains(key(n, "middle"))) continue;
            int r = (radius(n) + Math.max(0, plugin.getConfig().getInt("pregen.margin-blocks", 64)) + 15) / 16;
            for (int[] c : ChunkWork.square(middle(n, w), Math.min(r, 80))) {
                chunks.putIfAbsent(((long) c[0] << 32) ^ (c[1] & 0xffffffffL), c);
            }
        }
        p.sendMessage("§ePreparing the whole map before saving, this can take a few minutes. Don't restart.");
        ChunkWork.Job job = ChunkWork.load(plugin, w, new ArrayList<>(chunks.values()), 4, () -> {
            saving = false;
            finishSave(p, w);
        });
        new org.bukkit.scheduler.BukkitRunnable() {
            @Override
            public void run() {
                if (job.finished || Bukkit.getWorld(w.getName()) != w) {
                    saving = false;
                    cancel();
                    return;
                }
                p.sendActionBar("§ePreparing " + map + "... §f" + job.percent() + "%");
            }
        }.runTaskTimer(plugin, 20L, 20L);
    }

    private void finishSave(Player p, World w) {
        w.save();
        String map = w.getName();
        for (String n : areasIn(map)) data.set(key(n, "folder"), w.getWorldFolder().getAbsolutePath());
        data.set("editing", null);
        invited.clear();
        for (Player other : new ArrayList<>(w.getPlayers())) plugin.sendToLobby(other);
        boolean unloaded = Bukkit.unloadWorld(w, true);
        if (!unloaded) data.set("editing", map);
        else data.set("target", null);
        p.sendMessage(unloaded ? "§aSaved " + map + "." : "§cCouldn't unload the map, try save again.");
        persist();
        refreshMenu();
    }

    private void edit(Player p, String name, Mode type) {
        if (name == null && namesOf(type).size() == 1) name = namesOf(type).get(0);
        if (name == null) {
            p.sendMessage("§c" + cmd(type) + " edit <map> §7Maps: " + String.join(", ", namesOf(type)));
            return;
        }
        if (names().contains(name) && wrongType(p, name, type)) return;
        String world = worldOf(name);
        if (editing() != null && !editing().getName().equals(world)) {
            p.sendMessage("§cSave " + editing().getName() + " first (stand in it, " + cmd(type) + " save).");
            return;
        }
        if (!validName(name)) {
            p.sendMessage("§cUse a lowercase folder name that doesn't start with " + plugin.worldPrefix());
            return;
        }
        if (!names().contains(name) && names().size() >= MAX_MAPS) {
            p.sendMessage("§cThat's the most maps the menu holds. Remove one first.");
            return;
        }
        String saved = data.getString(key(name, "folder"), "");
        boolean known = Bukkit.getWorld(world) != null || plugin.hasWorldFolder(world)
                || (!saved.isEmpty() && new File(saved).isDirectory());
        if (!known) {
            p.sendMessage("§cNo world folder called " + world + ".");
            return;
        }
        World w = Bukkit.createWorld(new WorldCreator(world));
        if (w == null) {
            p.sendMessage("§cCouldn't load it. Check the console.");
            return;
        }
        w.setAutoSave(true);
        data.set("editing", world);
        data.set("target", name);
        if (!names().contains(name)) {
            data.set(key(name, "size"), 600);
            data.set(key(name, "type"), type.name());
        }
        persist();
        refreshMenu();
        boolean alreadyHere = p.getWorld().equals(w);
        enter(p, w);
        if (alreadyHere && data.contains(key(name, "middle"))) p.teleport(middle(name, w));
        p.sendMessage("§aEditing " + name + (world.equals(name) ? "" : " in " + world) + ". Set " + steps(type) + "§a, then §fsave§a.");
    }

    private boolean validName(String name) {
        return name.matches("[a-z0-9_\\-]+") && !name.startsWith(plugin.worldPrefix()) && !name.equals("random");
    }

    /** Adds a new play area inside the open world, or switches setup to one that's already there. */
    private void area(Player p, World w, String name, Mode type) {
        if (name == null) {
            p.sendMessage("§c" + cmd(type) + " area <name> §7Setting up: " + target() + ". In this world: " + String.join(", ", areasIn(w.getName())));
            return;
        }
        boolean exists = names().contains(name);
        if (exists && !worldOf(name).equals(w.getName())) {
            p.sendMessage("§c" + name + " is already a map in another world.");
            return;
        }
        if (exists && wrongType(p, name, type)) return;
        if (!exists) {
            if (!validName(name) || plugin.hasWorldFolder(name)) {
                p.sendMessage("§cUse a new lowercase name that isn't a world folder and doesn't start with " + plugin.worldPrefix());
                return;
            }
            if (names().size() >= MAX_MAPS) {
                p.sendMessage("§cThat's the most maps the menu holds. Remove one first.");
                return;
            }
            data.set(key(name, "world"), w.getName());
            data.set(key(name, "size"), 150);
            data.set(key(name, "type"), type.name());
        }
        data.set("target", name);
        persist();
        refreshMenu();
        if (exists && data.contains(key(name, "middle"))) p.teleport(middle(name, w));
        for (Player other : w.getPlayers()) {
            other.sendMessage("§aNow setting up " + name + (exists ? "." : " (new). Set " + steps(type) + "§a."));
        }
    }

    // ------------------------------------------------------------------ editing together

    /** Moves someone into the open map in creative, from the waiting area or from where they already stand in it. */
    private void enter(Player p, World w) {
        String map = target();
        boolean arriving = !p.getWorld().equals(w);
        // so a game starting in the waiting area doesn't pull them out
        plugin.parties().unready(p);
        // empties the waiting area hotbar items
        if (arriving) plugin.resetPlayer(p, GameMode.CREATIVE);
        else p.setGameMode(GameMode.CREATIVE);
        if (arriving) p.teleport(data.contains(key(map, "middle")) ? middle(map, w) : w.getSpawnLocation());
        syncEditPerms(p); // covers already standing in the map
    }

    private void join(Player p, Mode type) {
        World w = editing();
        if (w == null) {
            p.sendMessage("§cNo map is open. §7" + cmd(type) + " edit <map>");
            return;
        }
        if (plugin.matchFor(p.getWorld()) != null) {
            p.sendMessage("§cLeave your game first (/leave).");
            return;
        }
        if (p.getWorld().equals(w)) {
            p.sendMessage("§eYou're already in " + w.getName() + ".");
            return;
        }
        for (Player other : w.getPlayers()) other.sendMessage("§e" + p.getName() + " §7joined the edit.");
        enter(p, w);
        p.sendMessage("§aEditing " + w.getName() + ". §f/leave §ato head back.");
    }

    private void invite(CommandSender s, Player t, Mode type) {
        World w = editing();
        if (w == null) {
            s.sendMessage("§cOpen a map first. §7" + cmd(type) + " edit <map>");
            return;
        }
        if (isEditor(t)) {
            s.sendMessage("§e" + t.getName() + " is already editing.");
            return;
        }
        if (plugin.matchFor(t.getWorld()) != null) {
            s.sendMessage("§c" + t.getName() + " is in a game. They need to /leave first.");
            return;
        }
        invited.add(t.getUniqueId());
        enter(t, w);
        t.sendMessage("§a" + s.getName() + " invited you to edit " + w.getName() + ". WorldEdit is on, §f/leave §ato head back.");
        s.sendMessage("§aBrought " + t.getName() + " in to edit " + w.getName() + ".");
    }

    private void uninvite(CommandSender s, Player t) {
        if (!invited.remove(t.getUniqueId())) {
            s.sendMessage("§e" + t.getName() + " isn't an invited helper.");
            return;
        }
        if (inEditMap(t) && !admin(t)) {
            plugin.sendToLobby(t);
            t.sendMessage("§eYou're no longer editing the map.");
        }
        syncEditPerms(t);
        s.sendMessage("§eRemoved " + t.getName() + " from the edit.");
    }

    // ------------------------------------------------------------------ loot

    private record Loot(Material type, int min, int max, int weight) {}

    private static Loot loot(Material m, int min, int max, int weight) {
        return new Loot(m, min, max, weight);
    }

    private static final List<Loot> OUTER = List.of(
            loot(Material.APPLE, 1, 3, 10), loot(Material.BREAD, 1, 2, 8), loot(Material.CARROT, 1, 3, 6),
            loot(Material.MELON_SLICE, 2, 4, 6), loot(Material.COOKIE, 2, 4, 4), loot(Material.PORKCHOP, 1, 2, 5),
            loot(Material.WHEAT, 1, 3, 4), loot(Material.WOODEN_SWORD, 1, 1, 5), loot(Material.WOODEN_AXE, 1, 1, 6),
            loot(Material.STONE_AXE, 1, 1, 3), loot(Material.LEATHER_HELMET, 1, 1, 4), loot(Material.LEATHER_CHESTPLATE, 1, 1, 3),
            loot(Material.LEATHER_LEGGINGS, 1, 1, 3), loot(Material.LEATHER_BOOTS, 1, 1, 4), loot(Material.GOLDEN_HELMET, 1, 1, 2),
            loot(Material.GOLDEN_BOOTS, 1, 1, 2), loot(Material.STICK, 1, 2, 5), loot(Material.FLINT, 1, 2, 3),
            loot(Material.FEATHER, 1, 2, 3), loot(Material.FISHING_ROD, 1, 1, 3), loot(Material.GOLD_INGOT, 1, 2, 2),
            loot(Material.BOW, 1, 1, 2), loot(Material.ARROW, 2, 4, 3));

    private static final List<Loot> MIDDLE = List.of(
            loot(Material.COOKED_PORKCHOP, 1, 2, 6), loot(Material.BREAD, 1, 3, 6), loot(Material.STONE_SWORD, 1, 1, 5),
            loot(Material.STONE_AXE, 1, 1, 5), loot(Material.CHAINMAIL_HELMET, 1, 1, 4), loot(Material.CHAINMAIL_CHESTPLATE, 1, 1, 2),
            loot(Material.CHAINMAIL_LEGGINGS, 1, 1, 3), loot(Material.CHAINMAIL_BOOTS, 1, 1, 4), loot(Material.GOLDEN_CHESTPLATE, 1, 1, 3),
            loot(Material.IRON_HELMET, 1, 1, 2), loot(Material.IRON_BOOTS, 1, 1, 2), loot(Material.IRON_INGOT, 1, 1, 4),
            loot(Material.STICK, 1, 2, 4), loot(Material.BOW, 1, 1, 4), loot(Material.ARROW, 3, 6, 3),
            loot(Material.FLINT_AND_STEEL, 1, 1, 2), loot(Material.GOLDEN_APPLE, 1, 1, 1));

    private void fill(Inventory inv, boolean middle) {
        inv.clear();
        ThreadLocalRandom r = ThreadLocalRandom.current();
        List<Loot> table = middle ? MIDDLE : OUTER;
        int total = 0;
        for (Loot l : table) total += l.weight();
        int count = middle ? r.nextInt(3, 6) : r.nextInt(2, 5);
        for (int i = 0; i < count; i++) {
            int pick = r.nextInt(total);
            for (Loot l : table) {
                pick -= l.weight();
                if (pick >= 0) continue;
                ItemStack it = new ItemStack(l.type(), r.nextInt(l.min(), l.max() + 1));
                // flint and steel only gets a few uses
                if (l.type() == Material.FLINT_AND_STEEL
                        && it.getItemMeta() instanceof org.bukkit.inventory.meta.Damageable d) {
                    d.setDamage(l.type().getMaxDurability() - 4);
                    it.setItemMeta(d);
                }
                place(inv, it);
                // a bow always brings some arrows
                if (l.type() == Material.BOW) place(inv, new ItemStack(Material.ARROW, r.nextInt(3, 6)));
                break;
            }
        }
    }

    private static void place(Inventory inv, ItemStack it) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        for (int tries = 0; tries < 20; tries++) {
            int slot = r.nextInt(inv.getSize());
            if (inv.getItem(slot) == null) {
                inv.setItem(slot, it);
                return;
            }
        }
        inv.addItem(it);
    }

    // ------------------------------------------------------------------ events

    private Match match(World w) {
        Match m = plugin.matchFor(w);
        return m != null && m.mode.isArena() ? m : null;
    }

    @EventHandler(ignoreCancelled = true)
    public void onOpen(InventoryOpenEvent e) {
        if (!(e.getPlayer() instanceof Player p)) return;
        Match m = match(p.getWorld());
        if (m == null || m.mode != Mode.SURVIVALGAMES || !m.alive.contains(p.getUniqueId())) return;
        Location l = e.getInventory().getLocation();
        if (l == null || l.getWorld() == null) return;
        Material t = l.getBlock().getType();
        if (t != Material.CHEST && t != Material.TRAPPED_CHEST) return;
        if (!m.filledChests.add(Match.blockKey(l.getBlock()))) return;
        Location c = m.middle();
        double reach = plugin.getConfig().getDouble("survivalgames.middle-radius", 20);
        fill(e.getInventory(), Math.hypot(l.getX() - c.getX(), l.getZ() - c.getZ()) <= reach);
    }

    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        Player p = e.getPlayer();
        Match m = match(p.getWorld());
        if (m == null || m.loading || m.ended || !m.alive.contains(p.getUniqueId())) return;
        if (m.elapsed >= COUNTDOWN) {
            if (m.mode == Mode.COPSANDROBBERS && !m.isCop(p.getUniqueId()) && !m.respawning.contains(p.getUniqueId())
                    && e.getTo() != null && atEscape(m.arena, e.getTo())) m.escaped(p);
            return;
        }
        Location from = e.getFrom(), to = e.getTo();
        if (from.getX() == to.getX() && from.getZ() == to.getZ()) return;
        Location back = from.clone();
        back.setYaw(to.getYaw());
        back.setPitch(to.getPitch());
        e.setTo(back);
    }

    private boolean chamber(World w) {
        Match m = match(w);
        return m != null && m.mode == Mode.ONEINTHECHAMBER;
    }

    /** One in the Chamber: a sword hit kills too. The sweep around it does nothing. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onChamberSword(EntityDamageByEntityEvent e) {
        if (!chamber(e.getEntity().getWorld()) || !(e.getEntity() instanceof Player)
                || !(e.getDamager() instanceof Player attacker)) return;
        if (e.getCause().name().equals("ENTITY_SWEEP_ATTACK")) e.setCancelled(true);
        else if (attacker.getInventory().getItemInMainHand().getType() == Material.WOODEN_SWORD) e.setDamage(1000);
    }

    /** One in the Chamber: any arrow from another player kills. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onChamberArrow(EntityDamageByEntityEvent e) {
        if (!chamber(e.getEntity().getWorld()) || !(e.getEntity() instanceof Player victim)) return;
        if (e.getDamager() instanceof org.bukkit.entity.AbstractArrow a && a.getShooter() instanceof Player shooter
                && !shooter.equals(victim)) {
            e.setDamage(1000);
            a.remove();
        }
    }

    /** no wasting arrows during the countdown, and fired ones can't be picked back up */
    @EventHandler(ignoreCancelled = true)
    public void onShoot(org.bukkit.event.entity.EntityShootBowEvent e) {
        Match m = match(e.getEntity().getWorld());
        if (m == null) return;
        if (m.elapsed < COUNTDOWN) e.setCancelled(true);
        else if (m.mode == Mode.ONEINTHECHAMBER && e.getProjectile() instanceof org.bukkit.entity.AbstractArrow a) {
            a.setPickupStatus(org.bukkit.entity.AbstractArrow.PickupStatus.DISALLOWED);
        }
    }

    /** arrows that miss disappear instead of littering the arena */
    @EventHandler
    public void onArrowLand(org.bukkit.event.entity.ProjectileHitEvent e) {
        if (e.getHitBlock() != null && e.getEntity() instanceof org.bukkit.entity.AbstractArrow a && chamber(a.getWorld())) a.remove();
    }

    @EventHandler(ignoreCancelled = true)
    public void onChamberDrop(org.bukkit.event.player.PlayerDropItemEvent e) {
        if (chamber(e.getPlayer().getWorld())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onChamberOpen(InventoryOpenEvent e) {
        if (e.getPlayer() instanceof Player p && chamber(p.getWorld()) && e.getInventory().getLocation() != null
                && match(p.getWorld()).alive.contains(p.getUniqueId())) e.setCancelled(true);
    }

    /** no hitting or shooting during the countdown */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        Match m = match(e.getEntity().getWorld());
        if (m == null) return;
        if (e.getEntity() instanceof Hanging || m.elapsed < COUNTDOWN) e.setCancelled(true);
    }

    /** The only things that can be broken: plants, leaves, mushrooms, webs, cake and fire. */
    private static boolean breakable(Material t) {
        String n = t.name();
        return n.endsWith("_LEAVES") || n.endsWith("_MUSHROOM") || n.equals("SHORT_GRASS") || n.equals("TALL_GRASS")
                || n.equals("FERN") || n.equals("LARGE_FERN") || n.equals("DEAD_BUSH") || n.equals("POPPY")
                || n.equals("DANDELION") || n.equals("COBWEB") || n.equals("CAKE") || n.equals("FIRE");
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Match m = match(e.getBlock().getWorld());
        if (m == null) return;
        // nothing at all breaks in Cops and Robbers or Hide and Seek
        if (m.mode == Mode.COPSANDROBBERS || m.mode == Mode.HIDEANDSEEK || m.elapsed < COUNTDOWN || !breakable(e.getBlock().getType())) {
            e.setCancelled(true);
            return;
        }
        if (!e.getBlock().getType().name().endsWith("_MUSHROOM")) e.setDropItems(false);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (match(e.getBlock().getWorld()) == null) return;
        Material t = e.getBlockPlaced().getType();
        if (t != Material.CAKE && t != Material.FIRE) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent e) {
        if (match(e.getPlayer().getWorld()) != null) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent e) {
        if (match(e.getPlayer().getWorld()) != null) e.setCancelled(true);
    }

    /** only the game pulls the lift lever */
    @EventHandler(priority = EventPriority.LOW)
    public void onLever(PlayerInteractEvent e) {
        Block b = e.getClickedBlock();
        if (b == null || e.getAction() != Action.RIGHT_CLICK_BLOCK || match(b.getWorld()) == null) return;
        if (b.equals(lever(match(b.getWorld()).arena, b.getWorld()))) e.setCancelled(true);
    }

    @EventHandler
    public void onTrample(PlayerInteractEvent e) {
        Block b = e.getClickedBlock();
        if (b == null || match(b.getWorld()) == null) return;
        if (e.getAction() == Action.PHYSICAL && b.getType() == Material.FARMLAND) e.setCancelled(true);
        if (e.getAction() == Action.RIGHT_CLICK_BLOCK && b.getType().name().startsWith("POTTED_")) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onFrame(PlayerInteractEntityEvent e) {
        if (e.getRightClicked() instanceof Hanging && match(e.getPlayer().getWorld()) != null) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onHanging(HangingBreakEvent e) {
        if (match(e.getEntity().getWorld()) != null) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) {
        if (match(e.getEntity().getWorld()) != null) e.blockList().clear();
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockExplode(org.bukkit.event.block.BlockExplodeEvent e) {
        if (match(e.getBlock().getWorld()) != null) e.blockList().clear();
    }

    @EventHandler(ignoreCancelled = true)
    public void onBurn(BlockBurnEvent e) {
        if (match(e.getBlock().getWorld()) != null) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onSpread(BlockSpreadEvent e) {
        if (match(e.getBlock().getWorld()) != null) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onDecay(LeavesDecayEvent e) {
        if (match(e.getBlock().getWorld()) != null) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onEntityChange(EntityChangeBlockEvent e) {
        if (!(e.getEntity() instanceof org.bukkit.entity.FallingBlock) && match(e.getBlock().getWorld()) != null) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onSpawn(CreatureSpawnEvent e) {
        if (match(e.getLocation().getWorld()) == null) return;
        String why = e.getSpawnReason().name();
        if (why.equals("NATURAL") || why.equals("CHUNK_GEN")) e.setCancelled(true);
    }
}
