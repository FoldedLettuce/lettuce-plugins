package xyz.foldedlettuce.lettucegames.partygames;

import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import xyz.foldedlettuce.lettucegames.LettuceGames;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.GZIPInputStream;

/**
 * Saved arenas in plugins/LettuceGames/partymaps/&lt;name&gt;.lgmap, pasted at the coordinates they were cut from (so a
 * minigame can use plain numbers for spawns, traps and so on). The files are not part of the plugin or the repo.
 *
 * <p>Format (gzip): int magic, int palette size, that many UTF block data strings, int block count, then per block
 * three ints (x, y, z) and a short palette index. Air isn't stored.
 */
final class ArenaMaps {
    private static final int MAGIC = 0x4C474D31;
    /** gap between extra copies of a map, for games with a fixed number of stations */
    static final int COPY_GAP = 160;
    /** how long a tick may spend placing blocks */
    private static final long BUDGET_NANOS = 20_000_000L;

    static File file(LettuceGames plugin, String name) {
        return new File(new File(plugin.getDataFolder(), "partymaps"), name + ".lgmap");
    }

    static boolean exists(LettuceGames plugin, String name) {
        return file(plugin, name).isFile();
    }

    private static final class Job {
        final String key;
        final int dz;
        final BlockData[] palette;
        final int[] pos;
        final short[] state;
        int next;

        Job(String key, int dz, BlockData[] palette, int[] pos, short[] state) {
            this.key = key;
            this.dz = dz;
            this.palette = palette;
            this.pos = pos;
            this.state = state;
        }
    }

    /** Places queued maps into one game world, a few thousand blocks a tick. */
    static final class Paster {
        private final LettuceGames plugin;
        private final World world;
        private final Deque<Job> queue = new ArrayDeque<>();
        private final Set<String> done = new HashSet<>();
        private final Set<String> failed = new HashSet<>();

        Paster(LettuceGames plugin, World world) {
            this.plugin = plugin;
            this.world = world;
        }

        private static String key(String name, int copy) {
            return name + "#" + copy;
        }

        void add(String name, int copy) {
            String key = key(name, copy);
            if (done.contains(key) || queue.stream().anyMatch(j -> j.key.equals(key))) return;
            try {
                queue.add(read(key, name, copy * COPY_GAP));
                failed.remove(key);
            } catch (IOException | RuntimeException e) {
                plugin.getLogger().severe("Party Games couldn't read map " + name + ": " + e);
                failed.add(key);
            }
        }

        /** Place it again from scratch (the same map is about to be played twice). */
        void redo(String name, int copy) {
            done.remove(key(name, copy));
            add(name, copy);
        }

        boolean ready(String name, int copy) {
            return done.contains(key(name, copy));
        }

        boolean failed(String name, int copy) {
            return failed.contains(key(name, copy));
        }

        /** Moves a map to the front of the line. */
        void hurry(String name, int copy) {
            String key = key(name, copy);
            List<Job> jobs = new ArrayList<>(queue);
            jobs.sort((a, b) -> Boolean.compare(!a.key.equals(key), !b.key.equals(key)));
            queue.clear();
            queue.addAll(jobs);
        }

        void tick() {
            long start = System.nanoTime();
            while (!queue.isEmpty() && System.nanoTime() - start < BUDGET_NANOS) {
                Job j = queue.peek();
                int end = Math.min(j.state.length, j.next + 500);
                for (; j.next < end; j.next++) {
                    int i = j.next * 3;
                    world.getBlockAt(j.pos[i], j.pos[i + 1], j.pos[i + 2] + j.dz).setBlockData(j.palette[j.state[j.next]], false);
                }
                if (j.next >= j.state.length) {
                    queue.poll();
                    done.add(j.key);
                }
            }
        }

        private Job read(String key, String name, int dz) throws IOException {
            try (DataInputStream in = new DataInputStream(new BufferedInputStream(
                    new GZIPInputStream(new FileInputStream(file(plugin, name)))))) {
                if (in.readInt() != MAGIC) throw new IOException("not a party map file");
                BlockData[] palette = new BlockData[in.readInt()];
                for (int i = 0; i < palette.length; i++) {
                    String s = in.readUTF();
                    try {
                        palette[i] = Bukkit.createBlockData(s);
                    } catch (IllegalArgumentException e) {
                        plugin.getLogger().warning("Party map " + name + " has an unknown block: " + s);
                        palette[i] = Bukkit.createBlockData("minecraft:air");
                    }
                }
                int n = in.readInt();
                int[] pos = new int[n * 3];
                short[] state = new short[n];
                for (int i = 0; i < n; i++) {
                    pos[i * 3] = in.readInt();
                    pos[i * 3 + 1] = in.readInt();
                    pos[i * 3 + 2] = in.readInt();
                    state[i] = in.readShort();
                }
                return new Job(key, dz, palette, pos, state);
            }
        }
    }
}
