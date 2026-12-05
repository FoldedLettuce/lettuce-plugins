package xyz.foldedlettuce.lettucegames.zombies;

import xyz.foldedlettuce.lettucegames.Mode;
import xyz.foldedlettuce.lettucegames.Stats.Stat;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.FluidCollisionMode;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Pose;
import org.bukkit.entity.Zombie;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import xyz.foldedlettuce.lettucegames.LettuceGames;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/** One running game of Zombies in its own copy of a map. */
class ZombieGame {
    static final String TAG = "§2§lZOMBIES §8» §7";
    private static final int MAX_BOARDS = 6;
    /** the game loop runs every this many ticks */
    private static final int STEP = 2;

    static class Data {
        int points, kills, headshots, downs, deaths, revives, repairPoints;
        boolean down, dead;
        long bleedUntil, reviveTicks, lastHurt, nextShot, reloadDone;
        Gun reloading;
        final Map<Gun, int[]> ammo = new HashMap<>();
    }

    private static class Window {
        Location at, inside, outside;
        String zone;
        int boards = MAX_BOARDS;
        long nextTear, nextRepair;
    }

    private static class Door {
        int[] box;
        int price;
        String zone;
        boolean open;
    }

    private static class Mob {
        int health;
        Window window;
        long lastUseful;
    }

    private final LettuceGames plugin;
    private final ZombieManager manager;
    final String map;
    World world;
    final Map<UUID, Data> players = new LinkedHashMap<>();
    private final Map<UUID, Mob> mobs = new HashMap<>();
    private final List<Location> spawns = new ArrayList<>();
    private final List<Location> spawners = new ArrayList<>();
    private final List<String> spawnerZones = new ArrayList<>();
    private final List<Window> windows = new ArrayList<>();
    private final List<Door> doors = new ArrayList<>();
    private final Map<String, Gun> wallbuys = new HashMap<>();
    private final Set<String> zones = new HashSet<>();
    private final NamespacedKey gunKey;
    private BukkitTask task;
    private long tick;
    int round;
    private int toSpawn;
    private long nextSpawn, roundStartsAt;
    private boolean betweenRounds = true;
    boolean ended;
    /** a round was skipped for testing, so nothing goes into /stats */
    boolean testing;

    ZombieGame(LettuceGames plugin, ZombieManager manager, String map) {
        this.plugin = plugin;
        this.manager = manager;
        this.map = map;
        this.gunKey = new NamespacedKey(plugin, "zm_gun");
    }

    private FileConfiguration cfg() {
        return plugin.getConfig();
    }

    private int num(String key, int def) {
        return cfg().getInt("zombies." + key, def);
    }

    private static String blockKey(int x, int y, int z) {
        return x + "," + y + "," + z;
    }

    // ------------------------------------------------------------------ setup

    private void load(ZombieMaps maps) {
        for (String s : maps.list(map, "spawns")) spawns.add(ZombieMaps.read(world, s));
        for (String s : maps.list(map, "spawners")) {
            String[] a = s.split(";");
            spawners.add(ZombieMaps.read(world, a[0]));
            spawnerZones.add(a[1]);
        }
        for (String s : maps.list(map, "windows")) {
            String[] a = s.split(";");
            String[] dir = a[1].split(",");
            Window w = new Window();
            w.at = ZombieMaps.read(world, a[0]);
            Vector out = new Vector(Integer.parseInt(dir[0]), 0, Integer.parseInt(dir[1]));
            w.outside = w.at.clone().add(out);
            w.inside = w.at.clone().subtract(out);
            w.zone = a[2];
            windows.add(w);
            drawBoards(w);
        }
        for (String s : maps.list(map, "doors")) {
            String[] a = s.split(";");
            Door d = new Door();
            String[] n = a[0].split(",");
            d.box = new int[6];
            for (int i = 0; i < 6; i++) d.box[i] = Integer.parseInt(n[i]);
            d.price = Integer.parseInt(a[1]);
            d.zone = a[2];
            doors.add(d);
        }
        for (String s : maps.list(map, "wallbuys")) {
            String[] a = s.split(";");
            Gun g = Gun.byId(a[1]);
            if (g != null) wallbuys.put(a[0], g);
        }
        zones.add(ZombieMaps.START);
    }

    void begin(ZombieMaps maps, List<Player> joining) {
        load(maps);
        int i = 0;
        for (Player p : joining) {
            Data d = new Data();
            d.points = num("start-points", 500);
            players.put(p.getUniqueId(), d);
            plugin.resetPlayer(p, GameMode.ADVENTURE);
            p.teleport(spawns.get(i++ % spawns.size()));
            kit(p, d);
            p.sendMessage(TAG + "Right-click to shoot, drop key to reload, sneak to revive or repair. §e/leave §7to quit.");
        }
        roundStartsAt = 100;
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::run, STEP, STEP);
    }

    private void kit(Player p, Data d) {
        p.getInventory().clear();
        d.ammo.clear();
        d.reloading = null;
        ItemStack knife = new ItemStack(Material.IRON_SWORD);
        ItemMeta m = knife.getItemMeta();
        m.setDisplayName("§fKnife");
        m.setUnbreakable(true);
        knife.setItemMeta(m);
        giveGun(p, d, Gun.PISTOL, 1);
        p.getInventory().setItem(0, knife);
        p.getInventory().setHeldItemSlot(1);
    }

    private void giveGun(Player p, Data d, Gun g, int slot) {
        ItemStack it = new ItemStack(g.item);
        ItemMeta m = it.getItemMeta();
        m.setDisplayName("§e" + g.display);
        m.setUnbreakable(true);
        m.getPersistentDataContainer().set(gunKey, PersistentDataType.STRING, g.id());
        it.setItemMeta(m);
        p.getInventory().setItem(slot, it);
        d.ammo.put(g, new int[]{g.clip(cfg()), g.reserve(cfg())});
    }

    Gun gunIn(ItemStack it) {
        if (it == null || !it.hasItemMeta()) return null;
        String id = it.getItemMeta().getPersistentDataContainer().get(gunKey, PersistentDataType.STRING);
        return id == null ? null : Gun.byId(id);
    }

    List<Player> online() {
        List<Player> out = new ArrayList<>();
        for (UUID id : players.keySet()) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) out.add(p);
        }
        return out;
    }

    void broadcast(String text) {
        online().forEach(p -> p.sendMessage(TAG + text));
    }

    private static boolean standing(Data d) {
        return d != null && !d.down && !d.dead;
    }

    private void title(String big, String small) {
        online().forEach(p -> p.sendTitle(big, small, 5, 50, 10));
    }

    // ------------------------------------------------------------------ loop

    private void run() {
        if (ended) return;
        tick += STEP;
        if (betweenRounds) {
            if (tick >= roundStartsAt) startRound(round + 1);
        } else {
            spawnTick();
            if (toSpawn <= 0 && mobs.isEmpty()) {
                betweenRounds = true;
                roundStartsAt = tick + num("break-seconds", 10) * 20L;
                broadcast("§aRound " + round + " cleared.");
            }
        }
        mobTick();
        playerTick();
        if (tick % 20 == 0) players.keySet().forEach(this::board);
    }

    void startRound(int next) {
        round = next;
        betweenRounds = false;
        int base = num("zombies-base", 6) + (round - 1) * num("zombies-per-round", 2);
        double extra = cfg().getDouble("zombies.per-extra-player", 0.5);
        toSpawn = (int) Math.round(base * (1 + extra * Math.max(0, players.size() - 1)));
        for (Map.Entry<UUID, Data> e : players.entrySet()) {
            Data d = e.getValue();
            d.repairPoints = 0;
            Player p = Bukkit.getPlayer(e.getKey());
            if (d.dead && p != null) {
                d.dead = false;
                plugin.resetPlayer(p, GameMode.ADVENTURE);
                p.teleport(spawns.get(ThreadLocalRandom.current().nextInt(spawns.size())));
                kit(p, d);
            }
        }
        title("§4§lRound " + round, "");
        online().forEach(p -> p.playSound(p.getLocation(), "minecraft:entity.wither.spawn", 0.3f, 1.4f));
    }

    private int healthFor(int r) {
        double h = num("health-base", 150) + (Math.min(r, 9) - 1) * num("health-per-round", 100);
        if (r > 9) h *= Math.pow(cfg().getDouble("zombies.health-growth", 1.1), r - 9);
        return (int) Math.min(h, 1_000_000_000d);
    }

    private void spawnTick() {
        if (toSpawn <= 0 || tick < nextSpawn || mobs.size() >= num("max-alive", 24)) return;
        List<Location> open = new ArrayList<>();
        for (int i = 0; i < spawners.size(); i++) if (zones.contains(spawnerZones.get(i))) open.add(spawners.get(i));
        List<Window> ws = new ArrayList<>(windows);
        ws.removeIf(w -> !zones.contains(w.zone));
        // zones with windows send zombies through them, from whichever spawner is closest
        Window win = ws.isEmpty() ? null : ws.get(ThreadLocalRandom.current().nextInt(ws.size()));
        Location at = null;
        if (win != null) {
            for (Location l : spawners) {
                if (at == null || l.distanceSquared(win.outside) < at.distanceSquared(win.outside)) at = l;
            }
        } else if (!open.isEmpty()) {
            at = open.get(ThreadLocalRandom.current().nextInt(open.size()));
        }
        if (at == null) return;
        double speed = Math.min(cfg().getDouble("zombies.max-speed", 0.32),
                cfg().getDouble("zombies.base-speed", 0.2) + round * 0.008);
        Zombie z = world.spawn(at, Zombie.class, e -> {
            e.setAdult();
            e.setShouldBurnInDay(false);
            e.setPersistent(false);
            e.setRemoveWhenFarAway(false);
            e.setCanPickupItems(false);
            e.getEquipment().clear();
            set(e, Attribute.MOVEMENT_SPEED, speed);
            set(e, Attribute.FOLLOW_RANGE, 128);
            set(e, Attribute.SPAWN_REINFORCEMENTS, 0);
        });
        Mob m = new Mob();
        m.health = healthFor(round);
        m.window = win;
        m.lastUseful = tick;
        mobs.put(z.getUniqueId(), m);
        toSpawn--;
        nextSpawn = tick + Math.max(8, 40 - round * 2);
    }

    private static void set(Zombie z, Attribute a, double value) {
        AttributeInstance i = z.getAttribute(a);
        if (i != null) i.setBaseValue(value);
    }

    private Player nearestTarget(Location from) {
        Player best = null;
        for (Player p : online()) {
            if (!standing(players.get(p.getUniqueId())) || !p.getWorld().equals(from.getWorld())) continue;
            if (best == null || p.getLocation().distanceSquared(from) < best.getLocation().distanceSquared(from)) best = p;
        }
        return best;
    }

    /** True while a zombie is still working on a window, so it shouldn't go for players. */
    boolean outside(Entity e) {
        Mob m = mobs.get(e.getUniqueId());
        return m != null && m.window != null;
    }

    private void mobTick() {
        if (tick % 10 != 0) return;
        for (UUID id : new ArrayList<>(mobs.keySet())) {
            Mob m = mobs.get(id);
            if (!(Bukkit.getEntity(id) instanceof Zombie z) || !z.isValid()) {
                // gone without being killed (void, unloaded chunk): send another in its place
                mobs.remove(id);
                toSpawn++;
                continue;
            }
            if (m.window != null) {
                Window w = m.window;
                z.setTarget(null);
                if (z.getLocation().distanceSquared(w.outside) <= 3.5) {
                    m.lastUseful = tick;
                    if (w.boards > 0) {
                        if (tick >= w.nextTear) {
                            w.nextTear = tick + num("tear-ticks", 30);
                            w.boards--;
                            drawBoards(w);
                            world.playSound(w.at, "minecraft:entity.zombie.attack_wooden_door", 0.8f, 1f);
                        }
                    } else {
                        z.teleport(w.inside);
                        m.window = null;
                    }
                } else {
                    z.getPathfinder().moveTo(w.outside, 1.0);
                }
            } else {
                Player t = nearestTarget(z.getLocation());
                if (t != null) {
                    z.setTarget(t);
                    if (t.getLocation().distanceSquared(z.getLocation()) < 144) m.lastUseful = tick;
                }
            }
            // stuck somewhere for too long
            if (tick - m.lastUseful > num("stuck-seconds", 45) * 20L) {
                z.remove();
                mobs.remove(id);
                toSpawn++;
            }
        }
    }

    private void drawBoards(Window w) {
        Block low = w.at.getBlock();
        Block high = low.getRelative(0, 1, 0);
        low.setType(w.boards > 0 ? Material.OAK_FENCE : Material.AIR, true);
        high.setType(w.boards > MAX_BOARDS / 2 ? Material.OAK_FENCE : Material.AIR, true);
    }

    private boolean isWindowBlock(Block b) {
        for (Window w : windows) {
            if (b.getX() == w.at.getBlockX() && b.getZ() == w.at.getBlockZ()
                    && (b.getY() == w.at.getBlockY() || b.getY() == w.at.getBlockY() + 1)) return true;
        }
        return false;
    }

    private void playerTick() {
        long regenAfter = num("regen-seconds", 5) * 20L;
        for (Player p : online()) {
            Data d = players.get(p.getUniqueId());
            if (d.dead) continue;
            if (d.down) {
                p.setPose(Pose.SWIMMING, true);
                long left = (d.bleedUntil - tick) / 20;
                Player helper = null;
                for (Player o : online()) {
                    if (o != p && o.isSneaking() && standing(players.get(o.getUniqueId()))
                            && o.getLocation().distanceSquared(p.getLocation()) <= 6.25) helper = o;
                }
                if (helper == null) {
                    d.reviveTicks = 0;
                    p.sendActionBar("§cYou're down! Bleeding out in " + left + "s");
                    if (tick >= d.bleedUntil) die(p, d);
                } else {
                    // bleeding pauses while someone is helping
                    d.bleedUntil += STEP;
                    d.reviveTicks += STEP;
                    long need = num("revive-seconds", 5) * 20L;
                    String bar = "§e" + (d.reviveTicks * 100 / Math.max(1, need)) + "%";
                    p.sendActionBar("§a" + helper.getName() + " is reviving you " + bar);
                    helper.sendActionBar("§aReviving " + p.getName() + " " + bar);
                    if (d.reviveTicks >= need) revive(p, d, helper);
                }
                continue;
            }
            if (tick % 10 == 0 && p.getHealth() < 20 && tick - d.lastHurt >= regenAfter) {
                p.setHealth(Math.min(20, p.getHealth() + 4));
            }
            if (d.reloading != null && tick >= d.reloadDone) finishReload(d);
            if (p.isSneaking()) repair(p, d);
            Gun g = gunIn(p.getInventory().getItemInMainHand());
            if (g != null && !p.isSneaking()) {
                int[] a = d.ammo.get(g);
                if (a != null) p.sendActionBar(d.reloading == g ? "§eReloading..." : "§f" + g.display + " §e" + a[0] + " §7/ " + a[1]);
            }
        }
    }

    private void repair(Player p, Data d) {
        for (Window w : windows) {
            if (w.boards >= MAX_BOARDS || p.getLocation().distanceSquared(w.inside) > 3) continue;
            // no repairing through a zombie
            if (tick < w.nextTear) {
                p.sendActionBar("§cA zombie is tearing at this window!");
                return;
            }
            if (tick >= w.nextRepair) {
                w.nextRepair = tick + 20;
                w.boards++;
                drawBoards(w);
                world.playSound(w.at, "minecraft:block.wood.place", 1f, 1f);
                int pay = num("points.repair", 10);
                if (d.repairPoints < num("points.repair-cap-per-round", 100)) {
                    d.repairPoints += pay;
                    d.points += pay;
                }
            }
            p.sendActionBar("§eRepairing " + w.boards + "/" + MAX_BOARDS);
            return;
        }
    }

    // ------------------------------------------------------------------ guns

    void shoot(Player p) {
        Data d = players.get(p.getUniqueId());
        if (d == null || d.dead || ended) return;
        Gun g = gunIn(p.getInventory().getItemInMainHand());
        if (g == null || d.reloading == g || tick < d.nextShot) return;
        int[] a = d.ammo.get(g);
        if (a == null) return;
        if (a[0] <= 0) {
            reload(p);
            return;
        }
        a[0]--;
        d.nextShot = tick + g.fireTicks(cfg());
        Location eye = p.getEyeLocation();
        world.playSound(eye, "minecraft:entity.firework_rocket.blast", 0.8f, g == Gun.SHOTGUN ? 0.8f : 1.5f);
        ThreadLocalRandom r = ThreadLocalRandom.current();
        for (int i = 0; i < g.pellets(); i++) {
            Vector dir = eye.getDirection().add(new Vector(r.nextGaussian(), r.nextGaussian(), r.nextGaussian())
                    .multiply(g.spread() / 2)).normalize();
            RayTraceResult wall = world.rayTraceBlocks(eye, dir, 64, FluidCollisionMode.NEVER, true, b -> !isWindowBlock(b));
            double max = wall == null ? 64 : wall.getHitPosition().distance(eye.toVector());
            if (max <= 0) continue;
            RayTraceResult hit = world.rayTraceEntities(eye, dir, max, 0.2, e -> mobs.containsKey(e.getUniqueId()));
            if (hit == null || !(hit.getHitEntity() instanceof Zombie z)) continue;
            boolean head = hit.getHitPosition().getY() >= z.getEyeLocation().getY() - 0.25;
            int damage = g.damage(cfg()) * (head ? 2 : 1);
            damage(p, z, damage, head ? num("points.headshot-kill", 100) : num("points.kill", 60), head);
        }
    }

    void knife(Player p, Entity target) {
        Data d = players.get(p.getUniqueId());
        if (!standing(d) || tick < d.nextShot || !(target instanceof Zombie z)) return;
        if (p.getInventory().getItemInMainHand().getType() != Material.IRON_SWORD) return;
        d.nextShot = tick + 12;
        damage(p, z, num("knife-damage", 150), num("points.melee-kill", 130), false);
    }

    private void damage(Player p, Zombie z, int amount, int killPoints, boolean head) {
        Mob m = mobs.get(z.getUniqueId());
        Data d = players.get(p.getUniqueId());
        if (m == null || d == null) return;
        m.health -= amount;
        m.lastUseful = tick;
        z.playHurtAnimation(0);
        if (m.health > 0) {
            d.points += num("points.hit", 10);
            return;
        }
        d.points += killPoints;
        d.kills++;
        if (head) {
            d.headshots++;
            p.playSound(p.getLocation(), "minecraft:entity.arrow.hit_player", 0.7f, 1.4f);
        }
        mobs.remove(z.getUniqueId());
        z.setHealth(0);
    }

    void reload(Player p) {
        Data d = players.get(p.getUniqueId());
        if (d == null || d.dead) return;
        Gun g = gunIn(p.getInventory().getItemInMainHand());
        if (g == null || d.reloading == g) return;
        int[] a = d.ammo.get(g);
        if (a == null || a[0] >= g.clip(cfg())) return;
        if (a[1] <= 0) {
            p.sendActionBar("§cOut of ammo!");
            return;
        }
        d.reloading = g;
        d.reloadDone = tick + g.reloadTicks(cfg());
        p.playSound(p.getLocation(), "minecraft:item.crossbow.loading_middle", 1f, 1f);
    }

    private void finishReload(Data d) {
        Gun g = d.reloading;
        d.reloading = null;
        int[] a = d.ammo.get(g);
        if (a == null) return;
        int take = Math.min(g.clip(cfg()) - a[0], a[1]);
        a[0] += take;
        a[1] -= take;
    }

    // ------------------------------------------------------------------ buying

    /** A right-clicked block. True if it was a door or a wall buy. */
    boolean use(Player p, Block b) {
        Data d = players.get(p.getUniqueId());
        if (!standing(d)) return false;
        for (Door door : doors) {
            int[] x = door.box;
            if (door.open || b.getX() < x[0] || b.getY() < x[1] || b.getZ() < x[2]
                    || b.getX() > x[3] || b.getY() > x[4] || b.getZ() > x[5]) continue;
            if (!pay(p, d, door.price)) return true;
            // doors that lead to the same zone open together
            for (Door other : doors) {
                if (other != door && !(other.zone.equals(door.zone) && !door.zone.equals(ZombieMaps.START))) continue;
                other.open = true;
                int[] o = other.box;
                for (int i = o[0]; i <= o[3]; i++)
                    for (int j = o[1]; j <= o[4]; j++)
                        for (int k = o[2]; k <= o[5]; k++) world.getBlockAt(i, j, k).setType(Material.AIR, true);
            }
            zones.add(door.zone);
            broadcast("§e" + p.getName() + " §7opened a door.");
            world.playSound(b.getLocation(), "minecraft:block.iron_door.open", 1f, 0.7f);
            return true;
        }
        Gun g = wallbuys.get(blockKey(b.getX(), b.getY(), b.getZ()));
        if (g == null) return false;
        int slot = -1;
        for (int i = 1; i <= 2; i++) if (gunIn(p.getInventory().getItem(i)) == g) slot = i;
        if (slot >= 0) {
            int[] a = d.ammo.get(g);
            if (a[1] >= g.reserve(cfg())) p.sendActionBar("§7Your ammo is already full.");
            else if (pay(p, d, Math.max(250, g.price(cfg()) / 2))) a[1] = g.reserve(cfg());
            return true;
        }
        if (!pay(p, d, g.price(cfg()))) return true;
        if (p.getInventory().getItem(2) == null) {
            slot = 2;
        } else {
            slot = p.getInventory().getHeldItemSlot() == 2 ? 2 : 1;
            d.ammo.remove(gunIn(p.getInventory().getItem(slot)));
        }
        d.reloading = null;
        giveGun(p, d, g, slot);
        p.getInventory().setHeldItemSlot(slot);
        return true;
    }

    private boolean pay(Player p, Data d, int price) {
        if (d.points < price) {
            p.sendActionBar("§cThat costs " + price + " points.");
            return false;
        }
        d.points -= price;
        p.playSound(p.getLocation(), "minecraft:entity.experience_orb.pickup", 1f, 1f);
        return true;
    }

    // ------------------------------------------------------------------ downs

    void hurt(Player p) {
        Data d = players.get(p.getUniqueId());
        if (d != null) d.lastHurt = tick;
    }

    void goDown(Player p) {
        Data d = players.get(p.getUniqueId());
        if (!standing(d)) return;
        d.down = true;
        d.downs++;
        d.reviveTicks = 0;
        d.bleedUntil = tick + num("bleedout-seconds", 45) * 20L;
        p.setHealth(2);
        p.setFireTicks(0);
        p.setWalkSpeed(0.03f);
        jump(p, false);
        for (int i = 1; i <= 2; i++) {
            if (gunIn(p.getInventory().getItem(i)) == Gun.PISTOL) p.getInventory().setHeldItemSlot(i);
        }
        broadcast("§c" + p.getName() + " is down! §7Sneak next to them to revive.");
        checkOver();
    }

    boolean isDown(Player p) {
        Data d = players.get(p.getUniqueId());
        return d != null && d.down;
    }

    boolean isStanding(Player p) {
        return standing(players.get(p.getUniqueId()));
    }

    private void getUp(Player p) {
        p.setWalkSpeed(0.2f);
        p.setPose(Pose.STANDING, false);
        jump(p, true);
    }

    private static void jump(Player p, boolean can) {
        AttributeInstance a = p.getAttribute(Attribute.JUMP_STRENGTH);
        if (a != null) a.setBaseValue(can ? a.getDefaultValue() : 0);
    }

    private void revive(Player p, Data d, Player helper) {
        d.down = false;
        d.lastHurt = tick;
        getUp(p);
        p.setHealth(10);
        players.get(helper.getUniqueId()).revives++;
        broadcast("§a" + helper.getName() + " revived " + p.getName() + ".");
    }

    private void die(Player p, Data d) {
        d.down = false;
        d.dead = true;
        d.deaths++;
        getUp(p);
        p.getInventory().clear();
        p.setGameMode(GameMode.SPECTATOR);
        broadcast("§c" + p.getName() + " bled out. §7Back next round.");
        checkOver();
    }

    private void checkOver() {
        for (Data d : players.values()) if (standing(d)) return;
        end("Everyone went down.");
    }

    // ------------------------------------------------------------------ leaving / ending

    /** Takes someone out of the game. Putting them back in the waiting area is up to the caller. */
    void remove(Player p) {
        Data d = players.remove(p.getUniqueId());
        if (d == null) return;
        getUp(p);
        if (!ended) {
            record(p.getUniqueId(), p.getName(), d);
            plugin.stats().gameDone();
        }
        broadcast("§e" + p.getName() + " §7left the game.");
        if (!ended) {
            if (players.isEmpty()) end("Everyone left.");
            else checkOver();
        }
    }

    void end(String why) {
        if (ended) return;
        ended = true;
        if (task != null) task.cancel();
        removeMobs();
        title("§4§lGame Over", "§7You reached round " + round);
        broadcast("§c" + why + " §7You reached round §f" + round + "§7.");
        players.forEach((id, d) -> {
            Player p = Bukkit.getPlayer(id);
            broadcast("§f" + (p == null ? "?" : p.getName()) + " §7kills §f" + d.kills + " §7headshots §f" + d.headshots
                    + " §7downs §f" + d.downs + " §7revives §f" + d.revives);
        });
        players.forEach((id, d) -> {
            Player p = Bukkit.getPlayer(id);
            record(id, p == null ? null : p.getName(), d);
        });
        plugin.stats().gameDone();
        if (plugin.isEnabled()) Bukkit.getScheduler().runTaskLater(plugin, () -> manager.close(this), 160L);
    }

    /** Adds one player's game to /stats. Co-op, so nobody wins or places. */
    private void record(UUID id, String name, Data d) {
        if (testing || round < 1) return;
        var all = plugin.stats();
        String key = Mode.ZOMBIES.key;
        all.add(id, name, key, Stat.GAMES, 1);
        all.finishGame(id, name, key, false, 0, d.kills, (int) (tick / 20));
        all.add(id, name, key, Stat.KILLS, d.kills);
        all.add(id, name, key, Stat.HEADSHOTS, d.headshots);
        all.add(id, name, key, Stat.DOWNS, d.downs);
        all.add(id, name, key, Stat.DEATHS, d.deaths);
        all.add(id, name, key, Stat.REVIVES, d.revives);
        all.max(id, name, key, Stat.BEST_ROUND, round);
    }

    private void removeMobs() {
        for (UUID id : mobs.keySet()) {
            Entity e = Bukkit.getEntity(id);
            if (e != null) e.remove();
        }
        mobs.clear();
    }

    void release(Player p) {
        players.remove(p.getUniqueId());
        getUp(p);
    }

    private void board(UUID id) {
        Player p = Bukkit.getPlayer(id);
        if (p == null) return;
        Scoreboard b = Bukkit.getScoreboardManager().getNewScoreboard();
        Objective o = b.registerNewObjective("zm", org.bukkit.scoreboard.Criteria.DUMMY, "§2§lZOMBIES");
        o.setDisplaySlot(DisplaySlot.SIDEBAR);
        int line = 15;
        o.getScore("§fRound: §c" + round).setScore(line--);
        o.getScore("§fZombies left: §a" + (toSpawn + mobs.size())).setScore(line--);
        o.getScore(" ").setScore(line--);
        for (Player other : online()) {
            Data d = players.get(other.getUniqueId());
            String state = d.dead ? " §8(dead)" : d.down ? " §c(down)" : "";
            o.getScore("§f" + other.getName() + " §e" + d.points + state).setScore(line--);
        }
        p.setScoreboard(b);
    }
}
