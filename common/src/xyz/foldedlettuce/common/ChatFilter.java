package xyz.foldedlettuce.common;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * The chat rules. The proxy owns the file (plugins/lettucechat/filter.txt) and sends it to the backends,
 * so every place that shows chat reaches the same verdict.
 */
public final class ChatFilter {
    public static final String CHANNEL = "lettuce:filter";
    public static final String BYPASS = "lettucechat.filter.bypass";

    public static final String DEFAULT = """
            # Lettuce MC chat filter. After editing: /chatfilter reload
            enabled=true
            block-invites=true
            block-ips=true
            lower-caps=true
            block-spam=true
            # blocked words, one per line. Whole words only, and tricks like n1gg3r or f a g are caught
            nigger
            nigga
            faggot
            fag
            retard
            tranny
            kike
            spic
            chink
            kys
            """;

    /** reason is null when the message is fine. text is what should be shown. */
    public record Verdict(String reason, String text, boolean badWord) {
        public boolean blocked() {
            return reason != null;
        }
    }

    private static final Pattern INVITE = Pattern.compile("(?i)(discord\\.gg|discord(app)?\\.com/invite)/\\S+");
    private static final Pattern IP = Pattern.compile("\\b(\\d{1,3}\\.){3}\\d{1,3}\\b");
    private static final long REPEAT_MS = 30_000, FLOOD_MS = 5_000;
    private static final int REPEATS = 3, FLOOD = 6;

    private record Sent(long at, String text) { }

    private final Map<UUID, List<Sent>> recent = new ConcurrentHashMap<>();
    private volatile String source = "";
    private volatile Set<Pattern> words = Set.of();
    private volatile boolean enabled = true, invites = true, ips = true, caps = true, spam = true;

    public ChatFilter() {
        load(DEFAULT);
    }

    public String source() {
        return source;
    }

    public void load(String text) {
        Set<Pattern> found = new LinkedHashSet<>();
        boolean on = true, inv = true, ip = true, cap = true, sp = true;
        for (String raw : text.split("\\R")) {
            String line = raw.trim().toLowerCase(Locale.ROOT);
            if (line.isEmpty() || line.startsWith("#")) continue;
            int eq = line.indexOf('=');
            if (eq > 0) {
                boolean value = !line.substring(eq + 1).trim().equals("false");
                switch (line.substring(0, eq).trim()) {
                    case "enabled" -> on = value;
                    case "block-invites" -> inv = value;
                    case "block-ips" -> ip = value;
                    case "lower-caps" -> cap = value;
                    case "block-spam" -> sp = value;
                    default -> { }
                }
            } else {
                found.add(word(line));
            }
        }
        words = found;
        enabled = on;
        invites = inv;
        ips = ip;
        caps = cap;
        spam = sp;
        source = text;
    }

    /** Each letter may be stretched (faaag), and an s or z may follow. */
    private static Pattern word(String w) {
        StringBuilder p = new StringBuilder("(?<![a-z])");
        for (char c : w.toCharArray()) p.append(Pattern.quote(String.valueOf(c))).append('+');
        return Pattern.compile(p.append("[sz]*(?![a-z])").toString());
    }

    private static String normalize(String s) {
        StringBuilder out = new StringBuilder();
        for (char c : s.toLowerCase(Locale.ROOT).toCharArray()) {
            out.append(switch (c) {
                case '0' -> 'o';
                case '1', '!' -> 'i';
                case '3' -> 'e';
                case '4', '@' -> 'a';
                case '5', '$' -> 's';
                case '7' -> 't';
                default -> c;
            });
        }
        // "f a g" and "f.a.g" become "fag", ordinary words are left alone
        return Pattern.compile("(?<![a-z])(?:[a-z][ ._*-]+){2,}[a-z](?![a-z])").matcher(out)
                .replaceAll(m -> m.group().replaceAll("[ ._*-]", ""));
    }

    /** Words, links and caps only: for signs, private messages and Discord, where spam rules don't apply. */
    public Verdict check(String message) {
        if (!enabled) return new Verdict(null, message, false);
        String plain = normalize(message);
        for (Pattern w : words) {
            if (w.matcher(plain).find()) return new Verdict("that language isn't allowed here", message, true);
        }
        if (invites && INVITE.matcher(message).find()) return new Verdict("no Discord invites", message, false);
        if (ips && IP.matcher(message).find()) return new Verdict("no IP addresses", message, false);
        String shown = message;
        if (caps) {
            long upper = message.chars().filter(Character::isUpperCase).count();
            long letters = message.chars().filter(Character::isLetter).count();
            if (letters >= 10 && upper * 10 > letters * 7) shown = message.toLowerCase(Locale.ROOT);
        }
        return new Verdict(null, shown, false);
    }

    /** One chat message from a player: everything in check, plus spam. */
    public Verdict chat(UUID who, String message, long now) {
        Verdict v = check(message);
        if (!enabled || !spam || v.blocked()) return v;
        List<Sent> list = recent.computeIfAbsent(who, x -> new ArrayList<>());
        synchronized (list) {
            list.removeIf(s -> now - s.at() > REPEAT_MS);
            String key = message.toLowerCase(Locale.ROOT).trim();
            long same = list.stream().filter(s -> s.text().equals(key)).count();
            long fast = list.stream().filter(s -> now - s.at() <= FLOOD_MS).count();
            if (same >= REPEATS - 1) return new Verdict("you already said that", message, false);
            if (fast >= FLOOD - 1) return new Verdict("slow down", message, false);
            list.add(new Sent(now, key));
        }
        return v;
    }
}
