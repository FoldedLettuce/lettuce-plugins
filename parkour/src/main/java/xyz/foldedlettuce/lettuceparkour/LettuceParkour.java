package xyz.foldedlettuce.lettuceparkour;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityToggleGlideEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRiptideEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerToggleFlightEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffectType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Lobby parkour that plays like Hypixel's. */
public final class LettuceParkour extends JavaPlugin implements Listener {
    /** hotbar slots for checkpoint, reset and cancel */
    private static final int FIRST_SLOT = 3;
    private static final String[] ACTIONS = {"checkpoint", "reset", "cancel"};
    private static final List<PotionEffectType> BANNED = List.of(PotionEffectType.SPEED, PotionEffectType.JUMP_BOOST,
            PotionEffectType.LEVITATION, PotionEffectType.SLOW_FALLING, PotionEffectType.DOLPHINS_GRACE);

    private static final String RUNNING = "lettuce-parkour";

    private Courses courses;
    private Holograms holograms;
    private NamespacedKey itemKey;
    private final Map<UUID, Run> runs = new HashMap<>();
    /** players we're teleporting ourselves right now */
    private final Set<UUID> moving = new HashSet<>();

    @Override
    public void onEnable() {
        getDataFolder().mkdirs();
        courses = new Courses(this);
        holograms = new Holograms(this, courses);
        itemKey = new NamespacedKey(this, "item");
        getServer().getPluginManager().registerEvents(this, this);
        Bukkit.getScheduler().runTaskTimer(this, this::watch, 2L, 2L);
        Bukkit.getScheduler().runTaskTimer(this, holograms::refresh, 20L, 20L);
    }

    @Override
    public void onDisable() {
        for (UUID id : new ArrayList<>(runs.keySet())) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) stop(p, true);
        }
        holograms.clear();
    }

    // ------------------------------------------------------------------ runs

    private static boolean playable(Player p) {
        return p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE;
    }

    private void begin(Player p, Course c) {
        Run old = runs.get(p.getUniqueId());
        if (old != null && old.course == c) {
            old.started = System.nanoTime();
            old.reached = 0;
            p.sendMessage("§a§lReset your timer to 00:00! Get to the finish line!");
            ding(p, 1f);
            return;
        }
        if (old != null) stop(p, true);
        if (!playable(p) || p.isInsideVehicle()) {
            p.sendActionBar("§cYou can't start parkour in this game mode or while riding something.");
            return;
        }
        Run r = new Run(c);
        r.couldFly = p.getAllowFlight();
        r.walkSpeed = p.getWalkSpeed();
        p.setFlying(false);
        p.setAllowFlight(false);
        p.setGliding(false);
        p.setWalkSpeed(0.2f);
        BANNED.forEach(p::removePotionEffect);
        for (int i = 0; i < 3; i++) {
            ItemStack there = p.getInventory().getItem(FIRST_SLOT + i);
            r.saved[i] = there == null || action(there) != null ? null : there.clone();
            p.getInventory().setItem(FIRST_SLOT + i, item(i));
        }
        runs.put(p.getUniqueId(), r);
        // LettuceGames sits runners out while this is set
        p.setMetadata(RUNNING, new org.bukkit.metadata.FixedMetadataValue(this, true));
        p.sendMessage("§a§lParkour challenge started!");
        p.sendMessage("§7Use §e/parkour checkpoint§7, §e/parkour reset§7 or §e/parkour cancel§7, or the items in your hotbar.");
        ding(p, 1f);
    }

    /** Ends a run and hands back the hotbar. Slots something else has since cleared or filled are left alone. */
    private void stop(Player p, boolean giveFlightBack) {
        Run r = runs.remove(p.getUniqueId());
        if (r == null) return;
        p.removeMetadata(RUNNING, this);
        for (int i = 0; i < 3; i++) {
            if (action(p.getInventory().getItem(FIRST_SLOT + i)) != null) p.getInventory().setItem(FIRST_SLOT + i, r.saved[i]);
        }
        p.setWalkSpeed(r.walkSpeed);
        if (giveFlightBack && r.couldFly) p.setAllowFlight(true);
    }

    private void fail(Player p, String why) {
        if (!runs.containsKey(p.getUniqueId())) return;
        stop(p, true);
        p.sendMessage("§c§lParkour challenge failed! " + why);
        p.playSound(p.getLocation(), "minecraft:block.note_block.bass", 1f, 0.7f);
    }

    /** Failing because something moved them: whatever it sent them to decides if they can fly. */
    private void leftBehind(Player p, String why) {
        Run r = runs.get(p.getUniqueId());
        if (r != null) r.couldFly = false;
        fail(p, why);
    }

    private void reach(Player p, Run r, int index) {
        if (index < r.reached) return;
        if (index > r.reached) {
            fail(p, "You skipped a checkpoint!");
            return;
        }
        r.reached++;
        p.sendMessage("§a§lYou reached §e§lCheckpoint #" + r.reached + "§a§l after §e§l" + Courses.format(r.millis()) + "§a§l.");
        ding(p, 1.4f);
    }

    private void finish(Player p, Run r) {
        if (r.reached < r.course.checkpoints.size()) {
            fail(p, "You skipped a checkpoint!");
            return;
        }
        long time = r.millis();
        stop(p, true);
        p.sendMessage("§a§lCongratulations on completing the parkour! You finished in §e§l" + Courses.format(time) + "§a§l!");
        if (courses.submit(r.course.name, p.getUniqueId(), p.getName(), time)) {
            p.sendMessage("§a§lThat's a new record!");
        } else {
            p.sendMessage("§7Your best is §e" + Courses.format(courses.best(r.course.name, p.getUniqueId())) + "§7.");
        }
        p.playSound(p.getLocation(), "minecraft:entity.player.levelup", 1f, 1f);
        holograms.refresh();
    }

    private static void ding(Player p, float pitch) {
        p.playSound(p.getLocation(), "minecraft:block.note_block.pling", 1f, pitch);
    }

    private void send(Player p, Course.Point to) {
        Location l = to.location();
        if (l == null) return;
        moving.add(p.getUniqueId());
        try {
            p.setFallDistance(0f);
            p.setVelocity(new org.bukkit.util.Vector(0, 0, 0));
            p.teleport(l);
        } finally {
            moving.remove(p.getUniqueId());
        }
    }

    private void toCheckpoint(Player p) {
        Run r = runs.get(p.getUniqueId());
        if (r == null) {
            p.sendMessage("§cYou're not doing a parkour challenge.");
            return;
        }
        send(p, r.reached == 0 ? back(r.course) : r.course.checkpoints.get(r.reached - 1));
    }

    /** The respawn point if one is set and its world is loaded, otherwise the start plate. */
    private static Course.Point back(Course c) {
        return c.respawn != null && c.respawn.location() != null ? c.respawn : c.start;
    }

    /** Back to the start with a fresh timer. With a respawn point, stepping on the plate is what resets it. */
    private void restart(Player p, Course c) {
        Course.Point to = back(c);
        send(p, to);
        if (to == c.start) {
            begin(p, c);
            return;
        }
        Run r = runs.get(p.getUniqueId());
        if (r != null && r.course == c) {
            // checkpoints are forgotten now, the clock restarts on the plate
            r.reached = 0;
            r.started = System.nanoTime();
        } else if (r != null) {
            stop(p, true);
        }
    }

    private void cancel(Player p) {
        if (!runs.containsKey(p.getUniqueId())) {
            p.sendMessage("§cYou're not doing a parkour challenge.");
            return;
        }
        stop(p, true);
        p.sendMessage("§c§lParkour challenge cancelled!");
    }

    /** Catches anything switched on mid run by commands or other plugins. */
    private void watch() {
        for (UUID id : new ArrayList<>(runs.keySet())) {
            Player p = Bukkit.getPlayer(id);
            Run r = runs.get(id);
            if (p == null || r == null) continue;
            if (p.getAllowFlight() || p.isFlying()) {
                r.couldFly = false;
                fail(p, "Do not fly!");
            } else if (BANNED.stream().anyMatch(p::hasPotionEffect)) {
                fail(p, "Potion effects aren't allowed!");
            } else if (p.getWalkSpeed() > 0.2001f) {
                fail(p, "Speed boosts aren't allowed!");
            } else if (p.isInsideVehicle()) {
                fail(p, "No riding!");
            } else {
                // another plugin refreshing the hotbar shouldn't take the parkour items away
                for (int i = 0; i < 3; i++) {
                    ItemStack there = p.getInventory().getItem(FIRST_SLOT + i);
                    if (action(there) != null) continue;
                    if (there != null) r.saved[i] = there.clone();
                    p.getInventory().setItem(FIRST_SLOT + i, item(i));
                }
            }
        }
    }

    // ------------------------------------------------------------------ items

    private ItemStack item(int i) {
        Material m = switch (i) {
            case 0 -> Material.HEAVY_WEIGHTED_PRESSURE_PLATE;
            case 1 -> Material.OAK_DOOR;
            default -> Material.RED_BED;
        };
        String name = switch (i) {
            case 0 -> "§aTeleport to Last Checkpoint";
            case 1 -> "§cReset";
            default -> "§cCancel";
        };
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.setDisplayName(name + " §7(Right Click)");
        meta.getPersistentDataContainer().set(itemKey, PersistentDataType.STRING, ACTIONS[i]);
        it.setItemMeta(meta);
        return it;
    }

    private String action(ItemStack it) {
        if (it == null || !it.hasItemMeta()) return null;
        return it.getItemMeta().getPersistentDataContainer().get(itemKey, PersistentDataType.STRING);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onUse(PlayerInteractEvent e) {
        String a = action(e.getItem());
        if (a == null) return;
        e.setCancelled(true);
        if (e.getAction() == Action.PHYSICAL) return;
        Player p = e.getPlayer();
        Run r = runs.get(p.getUniqueId());
        if (r == null) {
            // a leftover item with no run behind it
            e.getItem().setAmount(0);
            return;
        }
        if (System.currentTimeMillis() - r.lastItemUse < 300) return;
        r.lastItemUse = System.currentTimeMillis();
        switch (a) {
            case "checkpoint" -> toCheckpoint(p);
            case "reset" -> restart(p, r.course);
            // next tick, so this same click can't also use the item that comes back into the slot
            default -> Bukkit.getScheduler().runTask(this, () -> {
                if (runs.get(p.getUniqueId()) == r) cancel(p);
            });
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player p) || !runs.containsKey(p.getUniqueId())) return;
        int key = e.getHotbarButton();
        if (action(e.getCurrentItem()) != null || (key >= 0 && action(p.getInventory().getItem(key)) != null)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onDrop(PlayerDropItemEvent e) {
        if (action(e.getItemDrop().getItemStack()) != null) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onSwap(PlayerSwapHandItemsEvent e) {
        if (action(e.getMainHandItem()) != null || action(e.getOffHandItem()) != null) e.setCancelled(true);
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        e.getDrops().removeIf(it -> action(it) != null);
        fail(e.getEntity(), "You died!");
    }

    // ------------------------------------------------------------------ plates and rules

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        if (e instanceof PlayerTeleportEvent) return;
        Location from = e.getFrom(), to = e.getTo();
        if (to == null) return;
        Player p = e.getPlayer();
        Run r = runs.get(p.getUniqueId());
        for (Course c : courses.all.values()) {
            if (c.ready() && c.start.touches(to) && !c.start.touches(from)) {
                if (playable(p)) begin(p, c);
                return;
            }
        }
        if (r == null) return;
        for (int i = 0; i < r.course.checkpoints.size(); i++) {
            Course.Point cp = r.course.checkpoints.get(i);
            if (cp.touches(to) && !cp.touches(from)) {
                reach(p, r, i);
                return;
            }
        }
        if (r.course.end != null && r.course.end.touches(to) && !r.course.end.touches(from)) finish(p, r);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent e) {
        Player p = e.getPlayer();
        if (!runs.containsKey(p.getUniqueId()) || moving.contains(p.getUniqueId())) return;
        String cause = e.getCause().name();
        // the server's own position corrections aren't the player teleporting
        if (cause.equals("UNKNOWN") || cause.equals("DISMOUNT") || cause.equals("EXIT_BED")) return;
        Location to = e.getTo();
        if (to != null && to.getWorld().equals(e.getFrom().getWorld()) && to.distanceSquared(e.getFrom()) < 1) return;
        leftBehind(p, "Do not teleport!");
    }

    @EventHandler
    public void onWorld(PlayerChangedWorldEvent e) {
        if (moving.contains(e.getPlayer().getUniqueId())) return;
        leftBehind(e.getPlayer(), "You left the world!");
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMode(PlayerGameModeChangeEvent e) {
        if (e.getNewGameMode() == GameMode.CREATIVE || e.getNewGameMode() == GameMode.SPECTATOR) {
            fail(e.getPlayer(), "You changed game mode!");
        }
    }

    @EventHandler
    public void onFlight(PlayerToggleFlightEvent e) {
        if (!e.isFlying() || !runs.containsKey(e.getPlayer().getUniqueId())) return;
        e.setCancelled(true);
        fail(e.getPlayer(), "Do not fly!");
    }

    @EventHandler
    public void onGlide(EntityToggleGlideEvent e) {
        if (e.isGliding() && e.getEntity() instanceof Player p && runs.containsKey(p.getUniqueId())) {
            e.setCancelled(true);
            fail(p, "No elytra!");
        }
    }

    @EventHandler
    public void onRiptide(PlayerRiptideEvent e) {
        fail(e.getPlayer(), "No riptide!");
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onDamage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p) || !runs.containsKey(p.getUniqueId())) return;
        String cause = e.getCause().name();
        if (cause.equals("FALL")) e.setCancelled(true);
        else if (cause.equals("VOID")) {
            e.setCancelled(true);
            toCheckpoint(p);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        stop(e.getPlayer(), true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (e.getPlayer().hasPermission("lettuceparkour.admin")) return;
        Course.Point at = Course.Point.of(e.getBlock().getLocation());
        for (Course c : courses.all.values()) {
            if (at.sameBlock(c.start) || at.sameBlock(c.end) || c.checkpoints.stream().anyMatch(at::sameBlock)) e.setCancelled(true);
        }
    }

    // ------------------------------------------------------------------ commands

    private static final List<String> PLAYER_SUBS = List.of("start", "reset", "checkpoint", "cancel", "top", "list", "help");
    private static final List<String> ADMIN_SUBS = List.of("create", "setstart", "addcheckpoint", "removecheckpoint",
            "setend", "setrespawn", "removerespawn", "sethologram", "removehologram", "cleartimes", "delete");

    private void help(CommandSender s) {
        s.sendMessage("§a§lLettuceParkour");
        s.sendMessage("§f/parkour start [course] §7- go to a course's start");
        s.sendMessage("§f/parkour reset §7- back to the start, timer reset");
        s.sendMessage("§f/parkour checkpoint §7- back to your last checkpoint");
        s.sendMessage("§f/parkour cancel §7- stop your run");
        s.sendMessage("§f/parkour top [course] §7- best times");
        s.sendMessage("§f/parkour list §7- every course");
        if (!s.hasPermission("lettuceparkour.admin")) return;
        s.sendMessage("§e§lSetup §7(stand where the plate goes)");
        s.sendMessage("§f/parkour create <course> §7- new course");
        s.sendMessage("§f/parkour setstart <course> §7- place the start plate");
        s.sendMessage("§f/parkour addcheckpoint <course> §7- place the next checkpoint");
        s.sendMessage("§f/parkour removecheckpoint <course> §7- remove the last checkpoint");
        s.sendMessage("§f/parkour setend <course> §7- place the end plate");
        s.sendMessage("§f/parkour setrespawn <course> §7- where reset puts you, facing the way you face");
        s.sendMessage("§f/parkour removerespawn <course> §7- reset goes to the start plate again");
        s.sendMessage("§f/parkour sethologram <course> §7- put a top times board here");
        s.sendMessage("§f/parkour removehologram <course> §7- remove that board");
        s.sendMessage("§f/parkour cleartimes <course> §7- wipe its times");
        s.sendMessage("§f/parkour delete <course> §7- delete the course");
    }

    /** The named course, or the one being run, or the only one there is. */
    private Course pick(CommandSender s, String[] args) {
        Course c = null;
        if (args.length > 1) c = courses.all.get(args[1].toLowerCase(Locale.ROOT));
        else if (s instanceof Player p && runs.containsKey(p.getUniqueId())) c = runs.get(p.getUniqueId()).course;
        else if (courses.all.size() == 1) c = courses.all.values().iterator().next();
        if (c == null) s.sendMessage("§cWhich course? §7/parkour list");
        return c;
    }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] args) {
        String sub = args.length == 0 ? "help" : args[0].toLowerCase(Locale.ROOT);
        if (ADMIN_SUBS.contains(sub)) {
            if (!s.hasPermission("lettuceparkour.admin")) s.sendMessage("§cNo permission.");
            else admin(s, sub, args);
            return true;
        }
        if (sub.equals("list")) {
            if (courses.all.isEmpty()) s.sendMessage("§7No courses yet.");
            for (Course c : courses.all.values()) {
                s.sendMessage("§f" + c.name + " §7checkpoints: §f" + c.checkpoints.size() + (c.ready() ? " §aready" : " §eneeds a start and end"));
            }
            return true;
        }
        if (sub.equals("top")) {
            Course c = pick(s, args);
            if (c == null) return true;
            s.sendMessage("§e§lBest times on " + c.name);
            List<Courses.Time> top = courses.top(c.name, 10);
            if (top.isEmpty()) s.sendMessage("§7No times yet.");
            for (int i = 0; i < top.size(); i++) {
                s.sendMessage("§e" + (i + 1) + ". §f" + top.get(i).name() + " §7- §a" + Courses.format(top.get(i).millis()));
            }
            return true;
        }
        if (!(s instanceof Player p) || !(sub.equals("start") || sub.equals("reset") || sub.equals("checkpoint") || sub.equals("cancel"))) {
            help(s);
            return true;
        }
        if (sub.equals("checkpoint")) toCheckpoint(p);
        else if (sub.equals("cancel")) cancel(p);
        else {
            Course c = pick(p, args);
            if (c == null) return true;
            if (!c.ready() || c.start.location() == null) p.sendMessage("§cThat course isn't ready.");
            else if (!playable(p)) p.sendMessage("§cSwitch to survival or adventure first.");
            else restart(p, c);
        }
        return true;
    }

    private void admin(CommandSender s, String sub, String[] args) {
        if (args.length < 2) {
            s.sendMessage("§c/parkour " + sub + " <course>");
            return;
        }
        String name = args[1].toLowerCase(Locale.ROOT);
        if (sub.equals("create")) {
            if (!name.matches("[a-z0-9_\\-]+")) s.sendMessage("§cUse letters, numbers, _ or - for the name.");
            else if (courses.all.containsKey(name)) s.sendMessage("§cThat course already exists.");
            else {
                courses.all.put(name, new Course(name));
                courses.saveCourses();
                s.sendMessage("§aCreated " + name + ". Now §f/parkour setstart " + name);
            }
            return;
        }
        Course c = courses.all.get(name);
        if (c == null) {
            s.sendMessage("§cNo course called " + name + ".");
            return;
        }
        if (sub.equals("cleartimes")) {
            courses.clearTimes(name);
            s.sendMessage("§eTimes wiped for " + name + ".");
        } else if (!(s instanceof Player p)) {
            s.sendMessage("Run this in game.");
            return;
        } else {
            // runs on this course would be left pointing at plates that moved
            for (UUID id : new ArrayList<>(runs.keySet())) {
                Player o = Bukkit.getPlayer(id);
                if (o != null && runs.get(id).course == c) fail(o, "The course was edited.");
            }
            Course.Point here = Course.Point.of(p.getLocation());
            switch (sub) {
                case "setstart" -> {
                    clearPlate(c.start);
                    c.start = here;
                    place(p, Material.LIGHT_WEIGHTED_PRESSURE_PLATE);
                    p.sendMessage("§aStart set.");
                }
                case "addcheckpoint" -> {
                    c.checkpoints.add(here);
                    place(p, Material.HEAVY_WEIGHTED_PRESSURE_PLATE);
                    p.sendMessage("§aCheckpoint #" + c.checkpoints.size() + " added.");
                }
                case "removecheckpoint" -> {
                    if (!c.checkpoints.isEmpty()) clearPlate(c.checkpoints.remove(c.checkpoints.size() - 1));
                    p.sendMessage("§e" + c.checkpoints.size() + " checkpoints left.");
                }
                case "setend" -> {
                    clearPlate(c.end);
                    c.end = here;
                    place(p, Material.LIGHT_WEIGHTED_PRESSURE_PLATE);
                    p.sendMessage("§aEnd set.");
                }
                case "setrespawn" -> {
                    if (here.sameBlock(c.start)) {
                        p.sendMessage("§cStand off the start plate, a bit behind it.");
                    } else {
                        c.respawn = here;
                        p.sendMessage("§aRespawn point set.");
                    }
                }
                case "removerespawn" -> {
                    c.respawn = null;
                    p.sendMessage("§eRespawn point removed.");
                }
                case "sethologram" -> {
                    c.board = here;
                    p.sendMessage("§aBoard placed.");
                }
                case "removehologram" -> {
                    c.board = null;
                    p.sendMessage("§eBoard removed.");
                }
                case "delete" -> {
                    clearPlate(c.start);
                    clearPlate(c.end);
                    c.checkpoints.forEach(this::clearPlate);
                    courses.all.remove(name);
                    courses.clearTimes(name);
                    p.sendMessage("§eDeleted " + name + ".");
                }
                default -> {
                }
            }
        }
        courses.saveCourses();
        holograms.refresh();
    }

    private static void place(Player p, Material plate) {
        p.getLocation().getBlock().setType(plate, false);
    }

    private void clearPlate(Course.Point at) {
        if (at == null || at.location() == null) return;
        var block = at.location().getBlock();
        if (block.getType().name().endsWith("_WEIGHTED_PRESSURE_PLATE")) block.setType(Material.AIR, false);
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        boolean admin = s.hasPermission("lettuceparkour.admin");
        if (args.length == 1) {
            out.addAll(PLAYER_SUBS);
            if (admin) out.addAll(ADMIN_SUBS);
        } else if (args.length == 2) {
            String sub = args[0].toLowerCase(Locale.ROOT);
            if (sub.equals("start") || sub.equals("reset") || sub.equals("top") || (admin && ADMIN_SUBS.contains(sub) && !sub.equals("create"))) {
                out.addAll(courses.all.keySet());
            }
        }
        String typed = args[args.length - 1].toLowerCase(Locale.ROOT);
        out.removeIf(o -> !o.startsWith(typed));
        return out;
    }
}
