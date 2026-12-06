package xyz.foldedlettuce.lettucediscord;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.logging.Logger;

/** Play time and join counts, saved as uuid=name,first,last,seconds,joins. */
final class PlayerStats {
    record Stat(String name, long first, long last, long seconds, int joins) { }

    private final Path file;
    private final Logger log;
    private final Properties saved = new Properties();
    private final Map<UUID, Long> since = new HashMap<>();

    PlayerStats(Path file, Logger log) {
        this.file = file;
        this.log = log;
        if (!Files.exists(file)) return;
        try (var in = Files.newBufferedReader(file)) {
            saved.load(in);
        } catch (IOException e) {
            log.warning("LettuceDiscord: could not read " + file + ": " + e.getMessage());
        }
    }

    synchronized Stat get(UUID id) {
        String v = saved.getProperty(id.toString());
        if (v == null) return null;
        String[] p = v.split(",");
        return new Stat(p[0], Long.parseLong(p[1]), Long.parseLong(p[2]), Long.parseLong(p[3]), Integer.parseInt(p[4]));
    }

    synchronized java.util.Set<UUID> everyone() {
        java.util.Set<UUID> out = new java.util.HashSet<>();
        saved.stringPropertyNames().forEach(k -> out.add(UUID.fromString(k)));
        return out;
    }

    synchronized void join(UUID id, String name, long now) {
        Stat s = get(id);
        since.put(id, now);
        put(id, s == null ? new Stat(name, now, now, 0, 1) : new Stat(name, s.first(), now, s.seconds(), s.joins() + 1));
    }

    synchronized void leave(UUID id, long now) {
        Long from = since.remove(id);
        Stat s = get(id);
        if (s != null) put(id, new Stat(s.name(), s.first(), now, s.seconds() + (from == null ? 0 : now - from), s.joins()));
    }

    private void put(UUID id, Stat s) {
        saved.setProperty(id.toString(), s.name() + "," + s.first() + "," + s.last() + "," + s.seconds() + "," + s.joins());
        try (var out = Files.newBufferedWriter(file)) {
            saved.store(out, "uuid=name,first,last,seconds,joins");
        } catch (IOException e) {
            log.warning("LettuceDiscord: could not save " + file + ": " + e.getMessage());
        }
    }
}
