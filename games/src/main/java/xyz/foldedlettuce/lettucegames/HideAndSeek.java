package xyz.foldedlettuce.lettucegames;

import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.GameMode;
import org.bukkit.Input;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.Axis;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.Orientable;
import org.bukkit.block.data.type.Leaves;
import org.bukkit.block.data.type.Slab;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.entity.Display;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Hide and Seek, Hive style. Hiders pick a block and walk around disguised as it. Standing still for a few seconds turns
 * them solid: they snap into the block grid and look like a real block to everyone else. Seekers hit blocks to find them.
 * One Hide and Seek game = one of these, owned by its {@link Match}.
 */
public class HideAndSeek {
    public static final TeamColor SEEKERS = TeamColor.RED, HIDERS = TeamColor.BLUE;

    static final String PICKER = "§b§lPick Your Block §7(Right-click)";
    static final String TAUNT = "§6§lTaunt §7(Right-click)";
    static final String ROTATE = "§a§lRotate §7(Right-click or F)";
    static final String SWORD = "§c§lSeeker Sword";
    static final String MENU_TITLE = "§8Pick your block";

    /** ticks standing still before a hider goes solid */
    private static final int SOLID_TICKS = 60;
    /** seconds between a hider's taunts */
    private static final int TAUNT_COOLDOWN = 20;
    /** carries 96 blocks */
    private static final float NOISE_VOLUME = 6f;
    /** how far a seeker's hit reaches, in blocks */
    private static final double REACH = 4.0;
    /** seconds a found hider waits, blind, before seeking */
    private static final int WAKE = 4;

    /** Blocks hiders can pick on a map that doesn't list its own. */
    static final List<Material> DEFAULT_BLOCKS = List.of(
            Material.BOOKSHELF, Material.CRAFTING_TABLE, Material.HAY_BLOCK, Material.BARREL, Material.PUMPKIN,
            Material.MELON, Material.OAK_PLANKS, Material.SPRUCE_PLANKS, Material.STONE_BRICKS, Material.COBBLESTONE,
            Material.OAK_LOG, Material.BRICKS, Material.FURNACE, Material.SMOOTH_STONE, Material.OAK_LEAVES,
            Material.GRASS_BLOCK, Material.TNT, Material.NOTE_BLOCK);

    /**
     * A block that works as a disguise: placeable, has an item to show in the picker, and draws as a block display
     * (chests, signs, beds, heads and the like are drawn by the client as block entities and would be invisible).
     */
    public static boolean usable(Material m) {
        if (m == null || !m.isBlock() || !m.isItem() || m.isAir()) return false;
        String n = m.name();
        if (m == Material.BARRIER || m == Material.LIGHT || m == Material.STRUCTURE_VOID) return false;
        for (String bad : new String[]{"CHEST", "SIGN", "_BED", "BANNER", "SKULL", "_HEAD", "SHULKER_BOX", "DECORATED_POT",
                "CONDUIT", "PORTAL", "COMMAND_BLOCK", "STRUCTURE_BLOCK", "JIGSAW"}) {
            if (n.contains(bad)) return false;
        }
        return true;
    }

    private final LettuceGames plugin;
    private final Match m;
    private final List<Material> choices;
    /** game second the seekers are let go, and the second the hiders win */
    public final int releaseAt, endAt;

    private final Map<UUID, Material> disguise = new HashMap<>();
    private final Map<UUID, BlockDisplay> displays = new HashMap<>();
    /** solid hiders and the cell they fill */
    private final Map<UUID, Block> solid = new HashMap<>();
    private final Map<UUID, Integer> still = new HashMap<>();
    /** how each hider has turned their block */
    private final Map<UUID, Integer> turn = new HashMap<>();
    /** what was in a cell before a solid hider filled it */
    private final Map<UUID, BlockState> under = new HashMap<>();
    private final Map<UUID, Location> lastPos = new HashMap<>();
    private final Map<UUID, Long> hitCooldown = new HashMap<>();
    private final Map<UUID, Integer> tauntReady = new HashMap<>();
    private final Map<UUID, Integer> taunts = new HashMap<>();
    /** found hiders waiting to start seeking: game second they're let go */
    private final Map<UUID, Integer> wakeAt = new HashMap<>();
    private final Set<UUID> startedAsHider = new HashSet<>();
    private int seekerSpot = 0, hiderSpot = -1;
    private BukkitTask fastTask;
    private boolean stopped = false;

    /** true while the game itself is hurting a hider, every other kind of damage is cancelled */
    static boolean hitting = false;

    public HideAndSeek(LettuceGames plugin, Match m) {
        this.plugin = plugin;
        this.m = m;
        List<Material> listed = m.arena == null ? List.of() : plugin.sg().disguises(m.arena);
        this.choices = listed.isEmpty() ? DEFAULT_BLOCKS : listed;
        this.releaseAt = SurvivalGames.COUNTDOWN + m.s.get(Setting.HS_HIDE);
        this.endAt = releaseAt + m.s.get(Setting.HS_TIME);
    }

    // ------------------------------------------------------------------ who's who

    public boolean isSeeker(UUID id) {
        return m.teams.get(id) == SEEKERS;
    }

    public boolean isHider(UUID id) {
        return m.teams.get(id) == HIDERS && m.alive.contains(id);
    }

    public boolean isSolid(UUID id) {
        return solid.containsKey(id);
    }

    public boolean released() {
        return m.elapsed >= releaseAt;
    }

    /** Seekers are held still (and blind) while the hiders hide, found hiders for a few seconds after. */
    public boolean frozen(UUID id) {
        if (!m.alive.contains(id) || !isSeeker(id)) return false;
        return m.elapsed < releaseAt || m.elapsed < wakeAt.getOrDefault(id, 0);
    }

    private List<UUID> hiders() {
        List<UUID> out = new ArrayList<>();
        for (UUID id : m.alive) if (m.teams.get(id) == HIDERS) out.add(id);
        return out;
    }

    private List<UUID> seekers() {
        List<UUID> out = new ArrayList<>();
        for (UUID id : m.alive) if (m.teams.get(id) == SEEKERS) out.add(id);
        return out;
    }

    /** Seekers team volunteers seek first, then whoever has sought least lately. A solo test game is all hider. */
    public void assign(List<Player> players) {
        List<UUID> ids = new ArrayList<>();
        Set<UUID> volunteers = new HashSet<>();
        for (Player p : players) {
            ids.add(p.getUniqueId());
            if (m.party.teams.get(p.getUniqueId()) == SEEKERS) volunteers.add(p.getUniqueId());
        }
        int count = Math.min(m.s.get(Setting.HS_SEEKERS), players.size() - 1);
        Set<UUID> wantHide = new HashSet<>();
        for (UUID id : ids) if (m.party.teams.get(id) == HIDERS) wantHide.add(id);
        List<UUID> picked = plugin.teamPicker().role("hs-seekers", ids, count, volunteers, wantHide);
        for (UUID id : ids) {
            m.teams.put(id, picked.contains(id) ? SEEKERS : HIDERS);
            if (!picked.contains(id)) startedAsHider.add(id);
        }
    }

    /** Where a player starts: hiders spread over the hider spawns, seekers on the seeker spots (or the middle). */
    public Location spot(UUID id) {
        if (isSeeker(id)) return seekerSpot(seekerSpot++);
        List<Location> spawns = plugin.sg().spawns(m.arena, m.world);
        if (hiderSpot < 0) hiderSpot = ThreadLocalRandom.current().nextInt(spawns.size());
        return spawns.get(Math.floorMod(hiderSpot++, spawns.size())).clone();
    }

    private Location seekerSpot(int i) {
        List<Location> spots = plugin.sg().seekerSpots(m.arena, m.world);
        if (spots.isEmpty()) return m.middle().clone().add(0, 0.5, 0);
        return spots.get(Math.floorMod(i, spots.size())).clone();
    }

    /** Seeker spots are often sealed waiting rooms, so letting a seeker go puts them where the hiders started. */
    private void leaveRoom(Player p) {
        if (plugin.sg().seekerSpots(m.arena, m.world).isEmpty()) return;
        List<Location> spawns = plugin.sg().spawns(m.arena, m.world);
        p.teleport(spawns.get(ThreadLocalRandom.current().nextInt(spawns.size())));
    }

    // ------------------------------------------------------------------ kits

    private static ItemStack named(Material type, String name, String... lore) {
        ItemStack it = new ItemStack(type);
        ItemMeta meta = it.getItemMeta();
        meta.setDisplayName(name);
        meta.setLore(List.of(lore));
        meta.setUnbreakable(true);
        it.setItemMeta(meta);
        return it;
    }

    static boolean isItem(ItemStack it, String name) {
        if (it == null || !it.hasItemMeta()) return false;
        ItemMeta meta = it.getItemMeta();
        return meta != null && meta.hasDisplayName() && name.equals(meta.getDisplayName());
    }

    /** Right after the player is reset and teleported in. */
    public void setup(Player p) {
        UUID id = p.getUniqueId();
        p.setGameMode(GameMode.ADVENTURE);
        PlayerInventory inv = p.getInventory();
        inv.clear();
        if (isSeeker(id)) {
            seekerKit(p);
            p.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 20 * (releaseAt + 2), 0, false, false, false));
            return;
        }
        disguise.put(id, choices.get(ThreadLocalRandom.current().nextInt(choices.size())));
        inv.setItem(0, named(Material.NAME_TAG, PICKER, "§7Choose what you'll look like.", "§7Change it any time."));
        inv.setItem(1, named(Material.FIREWORK_STAR, TAUNT, "§7Make some noise so the seekers", "§7know you're out there."));
        inv.setItem(2, named(Material.CLOCK, ROTATE, "§7Turn your block, handy for", "§7stairs, logs and furnaces."));
        inv.setHeldItemSlot(3);
        p.addPotionEffect(new PotionEffect(PotionEffectType.INVISIBILITY, PotionEffect.INFINITE_DURATION, 0, false, false, false));
        Match.noPush(p, true);
        showDisguise(p);
    }

    private void seekerKit(Player p) {
        PlayerInventory inv = p.getInventory();
        inv.clear();
        inv.setItem(0, named(Material.IRON_SWORD, SWORD, "§7Hit blocks that look out of place."));
        inv.setHeldItemSlot(0);
    }

    // ------------------------------------------------------------------ the disguise

    private static Location flat(Location l) {
        Location at = l.clone();
        at.setYaw(0f);
        at.setPitch(0f);
        return at;
    }

    /** Every way a block can be turned. Blocks that look the same from every side have just the one. */
    static List<BlockData> variants(Material type) {
        BlockData base = type.createBlockData();
        if (base instanceof Leaves leaves) leaves.setPersistent(true);
        List<BlockData> out = new ArrayList<>();
        BlockFace[] sides = {BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST, BlockFace.UP, BlockFace.DOWN};
        if (base instanceof Stairs) {
            for (Bisected.Half half : Bisected.Half.values()) {
                for (int i = 0; i < 4; i++) {
                    Stairs s = (Stairs) base.clone();
                    s.setHalf(half);
                    s.setFacing(sides[i]);
                    out.add(s);
                }
            }
        } else if (base instanceof Directional dir) {
            for (BlockFace face : sides) {
                if (!dir.getFaces().contains(face)) continue;
                Directional d = (Directional) base.clone();
                d.setFacing(face);
                out.add(d);
            }
        } else if (base instanceof Orientable or) {
            for (Axis axis : new Axis[]{Axis.Y, Axis.X, Axis.Z}) {
                if (!or.getAxes().contains(axis)) continue;
                Orientable o = (Orientable) base.clone();
                o.setAxis(axis);
                out.add(o);
            }
        } else if (base instanceof Slab) {
            for (Slab.Type t : new Slab.Type[]{Slab.Type.BOTTOM, Slab.Type.TOP}) {
                Slab s = (Slab) base.clone();
                s.setType(t);
                out.add(s);
            }
        }
        if (out.isEmpty()) out.add(base);
        return out;
    }

    private BlockData look(UUID id) {
        List<BlockData> all = variants(disguise.get(id));
        return all.get(Math.floorMod(turn.getOrDefault(id, 0), all.size()));
    }

    /** Turns a hider's block to its next position, walking or solid. */
    public void rotate(Player p) {
        UUID id = p.getUniqueId();
        if (!isHider(id) || !disguise.containsKey(id)) return;
        if (variants(disguise.get(id)).size() < 2) {
            p.sendActionBar("§7" + Msg.pretty(disguise.get(id)) + " looks the same every way.");
            return;
        }
        turn.merge(id, 1, Integer::sum);
        Block cell = solid.get(id);
        if (cell != null) {
            cell.setBlockData(look(id), false);
            showSolidSelf(p, cell);
        } else {
            showDisguise(p);
        }
        p.playSound(p.getLocation(), "minecraft:ui.button.click", 0.6f, 1.4f);
    }

    /** The moving block that follows a hider around. The hider sees it too, nobody sees the hider. */
    private void showDisguise(Player p) {
        UUID id = p.getUniqueId();
        BlockDisplay old = displays.remove(id);
        if (old != null) old.remove();
        BlockData data = look(id);
        BlockDisplay d = p.getWorld().spawn(flat(p.getLocation()), BlockDisplay.class, e -> {
            e.setBlock(data);
            e.setTransformation(new Transformation(new Vector3f(-0.5f, 0f, -0.5f), new Quaternionf(), new Vector3f(1f, 1f, 1f), new Quaternionf()));
            e.setTeleportDuration(2);
            e.setPersistent(false);
        });
        displays.put(id, d);
        hideFromEveryone(p);
    }

    private void hideFromEveryone(Player p) {
        for (Player o : p.getWorld().getPlayers()) if (!o.equals(p)) o.hidePlayer(plugin, p);
    }

    /** Takes every trace of the disguise off a player: the block, the fake block and the hiding. */
    public void undisguise(Player p) {
        UUID id = p.getUniqueId();
        if (solid.containsKey(id)) unsolidify(p, false);
        BlockDisplay d = displays.remove(id);
        if (d != null) d.remove();
        turn.remove(id);
        still.remove(id);
        lastPos.remove(id);
        if (disguise.remove(id) == null) return;
        p.removePotionEffect(PotionEffectType.INVISIBILITY);
        Match.noPush(p, false);
        for (Player o : Bukkit.getOnlinePlayers()) o.showPlayer(plugin, p);
        p.getInventory().clear();
    }

    private void pick(Player p, Material type) {
        UUID id = p.getUniqueId();
        if (!isHider(id) || !choices.contains(type)) return;
        disguise.put(id, type);
        turn.remove(id);
        if (solid.containsKey(id)) unsolidify(p, false);
        showDisguise(p);
        p.sendActionBar("§aYou're now §f" + Msg.pretty(type));
        p.playSound(p.getLocation(), "minecraft:block.note_block.chime", 1f, 1.4f);
    }

    /** The cell a hider would go solid in, or null if it's taken or not empty. */
    private Block cellFor(Player p) {
        Block cell = p.getLocation().getBlock();
        if (!cell.isPassable() || cell.isLiquid()) return null;
        if (!cell.getRelative(0, -1, 0).getType().isSolid() && !p.isOnGround()) return null;
        BoundingBox box = BoundingBox.of(cell);
        for (Map.Entry<UUID, Block> e : solid.entrySet()) if (e.getValue().equals(cell)) return null;
        for (UUID o : m.alive) {
            Player op = Bukkit.getPlayer(o);
            if (op == null || op.equals(p) || !op.getWorld().equals(p.getWorld()) || displays.containsKey(o)) continue;
            if (op.getBoundingBox().overlaps(box)) return null;
        }
        return cell;
    }

    /**
     * The block really goes into the world, so anyone standing on it or bumping into it behaves like it's any other
     * block. The hider's own client is told it's air (or it would shove them out) and gets a display to look at instead.
     */
    private void solidify(Player p, Block cell) {
        UUID id = p.getUniqueId();
        Location here = p.getLocation();
        Location center = cell.getLocation().add(0.5, 0, 0.5);
        center.setY(here.getY());
        center.setYaw(here.getYaw());
        center.setPitch(here.getPitch());
        if (Math.abs(here.getX() - center.getX()) > 0.05 || Math.abs(here.getZ() - center.getZ()) > 0.05) p.teleport(center);
        lastPos.put(id, center);
        under.put(id, cell.getState());
        solid.put(id, cell);
        cell.setBlockData(look(id), false);
        showSolidSelf(p, cell);
        p.playSound(p.getLocation(), "minecraft:block.stone.place", 0.8f, 1.2f);
        p.sendActionBar("§a§lSOLID! §7Move to break out.");
    }

    /** A copy of a solid hider's block that only they can see. */
    private void showSolidSelf(Player p, Block cell) {
        UUID id = p.getUniqueId();
        BlockDisplay old = displays.remove(id);
        if (old != null) old.remove();
        BlockData data = look(id);
        BlockDisplay d = cell.getWorld().spawn(cell.getLocation().add(0.5, 0, 0.5), BlockDisplay.class, e -> {
            e.setBlock(data);
            e.setTransformation(new Transformation(new Vector3f(-0.5f, 0f, -0.5f), new Quaternionf(), new Vector3f(1f, 1f, 1f), new Quaternionf()));
            // the cell is solid on the server, so without this it would draw pitch black
            e.setBrightness(new Display.Brightness(10, 15));
            e.setVisibleByDefault(false);
            e.setPersistent(false);
        });
        p.showEntity(plugin, d);
        displays.put(id, d);
        sendAir(p, cell);
    }

    /** A tick later, so the real block change has gone out first. */
    private void sendAir(Player p, Block cell) {
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (cell.equals(solid.get(p.getUniqueId()))) p.sendBlockChange(cell.getLocation(), Material.AIR.createBlockData());
        }, 1L);
    }

    private void restore(UUID id) {
        BlockState was = under.remove(id);
        if (was != null) was.update(true, false);
    }

    /** Whether a solid hider's block is sitting in this spot. */
    public boolean isDisguiseBlock(Block b) {
        return solid.containsValue(b);
    }

    private void unsolidify(Player p, boolean showBlock) {
        UUID id = p.getUniqueId();
        if (solid.remove(id) == null) return;
        restore(id);
        BlockDisplay d = displays.remove(id);
        if (d != null) d.remove();
        still.put(id, 0);
        if (showBlock && disguise.containsKey(id)) showDisguise(p);
    }

    /** Only the hider's own keys break them out. Being stepped on, bumped or pushed doesn't. */
    private static boolean pressingMove(Player p) {
        Input in = p.getCurrentInput();
        return in.isForward() || in.isBackward() || in.isLeft() || in.isRight() || in.isJump();
    }

    // ------------------------------------------------------------------ ticking

    public void start() {
        fastTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickFast, 1L, 1L);
    }

    /** Every tick: blocks follow their hiders, and hiders that stood still long enough go solid. */
    private void tickFast() {
        if (stopped || m.ended) return;
        boolean bar = Bukkit.getCurrentTick() % 10 == 0;
        for (UUID id : hiders()) {
            Player p = Bukkit.getPlayer(id);
            if (p == null || !disguise.containsKey(id)) continue;
            Location loc = p.getLocation();
            Location last = lastPos.get(id);
            boolean moved = last == null || !last.getWorld().equals(loc.getWorld()) || last.distanceSquared(loc) > 0.0004;
            Block cell = solid.get(id);
            if (cell != null) {
                if (pressingMove(p) || !last.getWorld().equals(loc.getWorld()) || last.distanceSquared(loc) > 4) {
                    unsolidify(p, true);
                    lastPos.put(id, loc);
                } else if (moved) {
                    Location back = last.clone();
                    back.setYaw(loc.getYaw());
                    back.setPitch(loc.getPitch());
                    p.teleport(back);
                    sendAir(p, cell);
                }
                continue;
            }
            lastPos.put(id, loc);
            BlockDisplay d = displays.get(id);
            if (d == null || !d.isValid()) {
                showDisguise(p);
                d = displays.get(id);
            }
            if (moved) d.teleport(flat(loc));
            int n = moved || !p.isOnGround() ? 0 : still.getOrDefault(id, 0) + 1;
            still.put(id, n);
            if (n >= SOLID_TICKS && m.elapsed >= SurvivalGames.COUNTDOWN) {
                Block at = cellFor(p);
                if (at != null) {
                    solidify(p, at);
                    continue;
                }
            }
            if (bar) {
                String block = "§f" + Msg.pretty(disguise.get(id));
                if (n > 10 && m.elapsed >= SurvivalGames.COUNTDOWN) {
                    int filled = Math.min(10, n * 10 / SOLID_TICKS);
                    p.sendActionBar(block + " §8• §7Going solid §a" + "▮".repeat(filled) + "§8" + "▮".repeat(10 - filled));
                } else {
                    p.sendActionBar(block + " §8• §7Stand still to go solid" + (released() ? "" : " §8• §eSeekers in " + (releaseAt - m.elapsed) + "s"));
                }
            }
        }
    }

    /** Every game second, from the match clock. */
    public void tick() {
        int free = SurvivalGames.COUNTDOWN;
        if (m.elapsed <= free) {
            for (Player p : m.viewers()) {
                boolean seeker = isSeeker(p.getUniqueId()) && m.alive.contains(p.getUniqueId());
                if (m.elapsed < free) {
                    p.sendTitle("§e§l" + (free - m.elapsed), seeker ? "§7Get ready to seek" : "§7Right-click the name tag to pick a block", 0, 25, 0);
                } else {
                    p.sendTitle(seeker ? "§c§lWAIT..." : "§a§lHIDE!", seeker ? "§7The hiders are hiding" : "§7Seekers are let go in " + (releaseAt - free) + "s", 0, 40, 10);
                }
                p.playSound(p.getLocation(), "minecraft:block.note_block.pling", 1f, m.elapsed < free ? 1f : 2f);
            }
        }
        if (m.elapsed > free && m.elapsed < releaseAt) {
            int left = releaseAt - m.elapsed;
            for (UUID id : seekers()) {
                Player p = Bukkit.getPlayer(id);
                if (p == null) continue;
                p.sendActionBar("§7Hiders are hiding... §eyou're let go in " + left + "s");
                if (left <= 5) p.playSound(p.getLocation(), "minecraft:block.note_block.hat", 0.8f, 1.6f);
            }
        }
        if (m.elapsed == releaseAt) release();
        for (Map.Entry<UUID, Integer> e : new ArrayList<>(wakeAt.entrySet())) {
            if (m.elapsed < e.getValue()) continue;
            wakeAt.remove(e.getKey());
            Player p = Bukkit.getPlayer(e.getKey());
            if (p == null || !m.alive.contains(e.getKey())) continue;
            p.removePotionEffect(PotionEffectType.BLINDNESS);
            leaveRoom(p);
            p.sendTitle("§c§lGO!", "§7Find the rest of the hiders", 0, 30, 10);
        }
        refresh();
        if (!released()) return;
        int left = endAt - m.elapsed;
        if (left == 60) m.broadcast(m.tag() + "§e1 minute §7left to find everyone!");
        if (left > 0 && left <= 60 && left % 15 == 0) hint();
        if (left <= 0) {
            for (UUID id : hiders()) {
                if (m.counted()) plugin.stats().add(id, m.name(id), m.mode.key, Stats.Stat.SURVIVED, 1);
            }
            m.end(HIDERS.name(), "Time's up, the hiders made it!");
        }
    }

    private void release() {
        for (Player p : m.viewers()) {
            boolean seeker = isSeeker(p.getUniqueId()) && m.alive.contains(p.getUniqueId());
            p.sendTitle(seeker ? "§c§lSEEK!" : "§c§lSeekers released!", seeker ? "§7Hit blocks that look out of place" : "§7Stay still...", 0, 40, 10);
            p.playSound(p.getLocation(), "minecraft:entity.wither.spawn", 0.4f, 1.6f);
            if (seeker) {
                p.removePotionEffect(PotionEffectType.BLINDNESS);
                leaveRoom(p);
            }
        }
        m.broadcast(m.tag() + "§c§lThe seekers are out! §7Hiders, stay still. " + Msg.time(endAt - releaseAt) + " on the clock.");
    }

    /**
     * Three rising bells. Volume above 1 is how far a sound carries (16 blocks each), and it fades over that distance,
     * so a bigger number is also much louder at any given distance.
     */
    private void noise(Location at) {
        float[] pitches = {1f, 1.3f, 1.7f};
        for (int i = 0; i < pitches.length; i++) {
            float pitch = pitches[i];
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (stopped || m.ended) return;
                at.getWorld().playSound(at, "minecraft:block.note_block.bell", NOISE_VOLUME, pitch);
                at.getWorld().playSound(at, "minecraft:block.note_block.pling", NOISE_VOLUME, pitch);
            }, i * 6L);
        }
    }

    /** Last minute: every hider makes a noise so the seekers have something to go on. */
    private void hint() {
        for (UUID id : hiders()) {
            Player p = Bukkit.getPlayer(id);
            if (p == null) continue;
            Location at = p.getLocation().add(0, 0.5, 0);
            noise(at);
            p.getWorld().spawnParticle(Particle.NOTE, at.clone().add(0, 0.8, 0), 3, 0.3, 0.2, 0.3, 1.0);
        }
        m.broadcast(m.tag() + "§eThe hiders make a noise!");
    }

    /** Re-sends each solid hider their air and keeps hiders hidden, for anyone who joined or reloaded chunks since. */
    private void refresh() {
        for (UUID id : hiders()) {
            Player p = Bukkit.getPlayer(id);
            if (p == null || !disguise.containsKey(id)) continue;
            hideFromEveryone(p);
            Block cell = solid.get(id);
            if (cell != null) sendAir(p, cell);
        }
    }

    // ------------------------------------------------------------------ seeking

    /** A seeker swung: if the swing lands on a hider's block before anything real, that hider is hit. */
    public void swing(Player seeker) {
        UUID sid = seeker.getUniqueId();
        if (stopped || m.ended || !m.alive.contains(sid) || !isSeeker(sid) || frozen(sid) || !released()) return;
        long now = System.currentTimeMillis();
        Long last = hitCooldown.get(sid);
        if (last != null && now - last < 500) return;
        Location eye = seeker.getEyeLocation();
        Vector from = eye.toVector(), dir = eye.getDirection().normalize();
        RayTraceResult wall = seeker.getWorld().rayTraceBlocks(eye, dir, REACH, FluidCollisionMode.NEVER, true);
        double limit = wall == null ? REACH : wall.getHitPosition().distance(from);
        Player best = null;
        double bestDist = limit;
        for (UUID id : hiders()) {
            Player h = Bukkit.getPlayer(id);
            if (h == null || !h.getWorld().equals(seeker.getWorld())) continue;
            // a solid hider is a real block, so the swing lands on it as the "wall"
            if (wall != null && wall.getHitBlock() != null && wall.getHitBlock().equals(solid.get(id))) {
                best = h;
                break;
            }
            RayTraceResult r = boxOf(h).rayTrace(from, dir, REACH);
            if (r == null) continue;
            double d = r.getHitPosition().distance(from);
            if (d <= bestDist) {
                bestDist = d;
                best = h;
            }
        }
        if (best == null) return;
        hitCooldown.put(sid, now);
        hit(seeker, best);
    }

    private BoundingBox boxOf(Player h) {
        Block cell = solid.get(h.getUniqueId());
        if (cell != null) return BoundingBox.of(cell);
        Location l = h.getLocation();
        return new BoundingBox(l.getX() - 0.5, l.getY(), l.getZ() - 0.5, l.getX() + 0.5, l.getY() + 1.0, l.getZ() + 0.5);
    }

    private void hit(Player seeker, Player hider) {
        UUID id = hider.getUniqueId();
        Material type = disguise.get(id);
        Location at = boxOf(hider).getCenter().toLocation(hider.getWorld());
        if (type != null) hider.getWorld().spawnParticle(Particle.BLOCK, at, 25, 0.3, 0.3, 0.3, type.createBlockData());
        hider.getWorld().playSound(at, "minecraft:entity.player.hurt", 1f, 1f);
        if (solid.containsKey(id)) {
            unsolidify(hider, true);
            hider.sendTitle("", "§c§lYou've been spotted! §7Run!", 0, 30, 10);
            seeker.sendActionBar("§a§lFound one! §7Keep hitting it.");
        }
        Vector push = hider.getLocation().toVector().subtract(seeker.getLocation().toVector()).setY(0);
        if (push.lengthSquared() > 0.001) hider.setVelocity(push.normalize().multiply(0.5).setY(0.3));
        hitting = true;
        try {
            hider.damage(20.0 / Math.max(1, m.s.get(Setting.HS_HITS)) + 0.01, seeker);
        } finally {
            hitting = false;
        }
    }

    /** A hider took a lethal hit: they become a seeker, or are out, depending on the setting. */
    public void found(Player p) {
        UUID id = p.getUniqueId();
        UUID by = m.recentKiller(id);
        String who = m.colored(id) + "§7";
        String text = by == null ? who + " was found" : who + " was found by " + m.colored(by);
        if (m.s.get(Setting.HS_FOUND) != 0) {
            m.eliminate(p, text, false);
            return;
        }
        undisguise(p);
        if (m.counted()) plugin.stats().add(id, m.name(id), m.mode.key, Stats.Stat.DEATHS, 1);
        m.lastDamager.remove(id);
        m.teams.put(id, SEEKERS);
        for (Scoreboard sb : new Scoreboard[]{m.board(), m.spectatorBoard()}) {
            if (sb == null) continue;
            Team t = sb.getTeam("t_" + SEEKERS.name().toLowerCase());
            if (t != null) t.addEntry(p.getName());
        }
        p.setHealth(20.0);
        p.setFireTicks(0);
        p.setFallDistance(0f);
        p.setVelocity(new Vector(0, 0, 0));
        p.teleport(seekerSpot(ThreadLocalRandom.current().nextInt(1000)));
        seekerKit(p);
        wakeAt.put(id, m.elapsed + WAKE);
        p.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 20 * (WAKE + 1), 0, false, false, false));
        p.sendTitle("§c§lFOUND!", "§7You're a seeker now", 5, 50, 10);
        p.playSound(p.getLocation(), "minecraft:entity.player.death", 1f, 1f);
        int left = hiders().size();
        m.broadcast("§d✦ " + text + "§7! They're seeking now. §9" + left + " §7hider" + (left == 1 ? "" : "s") + " left.");
        m.checkWin();
    }

    // ------------------------------------------------------------------ taunts and the menu

    public void taunt(Player p) {
        UUID id = p.getUniqueId();
        if (!isHider(id)) return;
        if (!released()) {
            p.sendActionBar("§7Taunting opens once the seekers are let go.");
            return;
        }
        int ready = tauntReady.getOrDefault(id, 0);
        if (m.elapsed < ready) {
            p.sendActionBar("§cTaunt ready in " + (ready - m.elapsed) + "s");
            return;
        }
        tauntReady.put(id, m.elapsed + TAUNT_COOLDOWN);
        int n = taunts.merge(id, 1, Integer::sum);
        Location at = p.getLocation().add(0, 0.5, 0);
        World w = p.getWorld();
        noise(at);
        w.playSound(at, "minecraft:entity.firework_rocket.large_blast", NOISE_VOLUME, 1f);
        w.spawnParticle(Particle.FIREWORK, at.clone().add(0, 0.6, 0), 20, 0.2, 0.3, 0.2, 0.05);
        if (m.counted()) plugin.stats().add(id, m.name(id), m.mode.key, Stats.Stat.TAUNTS, 1);
        m.broadcast(m.tag() + m.colored(id) + " §6taunted! §7(" + n + ")");
    }

    /** The picker menu's holder, so clicks in it can be told apart. */
    public static class Picker implements InventoryHolder {
        final Inventory inv;
        final List<Material> options;

        Picker(List<Material> options) {
            this.options = options;
            int size = Math.min(54, Math.max(9, (options.size() + 8) / 9 * 9));
            this.inv = Bukkit.createInventory(this, size, MENU_TITLE);
        }

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    public void openPicker(Player p) {
        if (!isHider(p.getUniqueId())) return;
        Picker holder = new Picker(choices);
        Material now = disguise.get(p.getUniqueId());
        for (int i = 0; i < choices.size() && i < 54; i++) {
            Material type = choices.get(i);
            ItemStack it = Menus.item(type, (type == now ? "§a▶ " : "§f") + Msg.pretty(type), type == now ? "§aYou're this" : "§eClick to be this");
            holder.inv.setItem(i, it);
        }
        p.openInventory(holder.inv);
    }

    public void clicked(Player p, Picker holder, int slot) {
        if (slot < 0 || slot >= holder.options.size()) return;
        pick(p, holder.options.get(slot));
        p.closeInventory();
    }

    // ------------------------------------------------------------------ sidebar and the end

    public String timeLine() {
        if (!released()) return "§fSeekers out in: §e" + Msg.time(Math.max(0, releaseAt - m.elapsed));
        return "§fTime Left: §a" + Msg.time(Math.max(0, endAt - m.elapsed));
    }

    public void sidebar(List<String> lines) {
        lines.add(SEEKERS.code + "§lSeekers§7: §f" + seekers().size());
        lines.add(HIDERS.code + "§lHiders§7: §f" + hiders().size() + " left");
    }

    public String winnerText(List<UUID> winners, String reason) {
        boolean seekersWon = !winners.isEmpty() && m.teams.get(winners.get(0)) == SEEKERS;
        StringBuilder sb = new StringBuilder();
        for (UUID w : winners) {
            if (seekersWon && startedAsHider.contains(w)) continue;
            if (sb.length() > 0) sb.append("§7, ");
            sb.append(m.colored(w));
        }
        return "§6Winners: " + (seekersWon ? SEEKERS.code + "§lSeekers" : HIDERS.code + "§lHiders")
                + (sb.length() > 0 ? " §7(" + sb + "§7)" : "") + (reason != null ? " §7- " + reason : "");
    }

    /** Extra lines for the game over message. */
    public List<String> endLines() {
        List<String> out = new ArrayList<>();
        UUID top = null;
        for (Map.Entry<UUID, Integer> e : taunts.entrySet()) if (top == null || e.getValue() > taunts.get(top)) top = e.getKey();
        if (top != null) out.add("   §6Most Taunts: " + m.colored(top) + " §7(" + taunts.get(top) + ")");
        return out;
    }

    /** Game over: every disguise comes off and the per-tick work stops. */
    public void stop() {
        if (stopped) return;
        stopped = true;
        if (fastTask != null) fastTask.cancel();
        for (UUID id : new ArrayList<>(disguise.keySet())) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                undisguise(p);
            } else {
                BlockDisplay d = displays.remove(id);
                if (d != null) d.remove();
                solid.remove(id);
                restore(id);
            }
        }
        for (BlockDisplay d : displays.values()) d.remove();
        displays.clear();
    }
}
