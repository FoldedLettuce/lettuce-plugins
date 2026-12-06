package xyz.foldedlettuce.lettucediscord;

import java.security.SecureRandom;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * One-time codes shown to a player who isn't linked yet. Only someone signed in to that Minecraft account sees
 * the code, so typing it in Discord proves the account is theirs.
 */
final class LinkCodes {
    record Pending(UUID id, String name, long until) { }

    static final long LASTS_MS = 10 * 60_000;
    private static final String LETTERS = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"; // nothing that looks like another
    private final SecureRandom random = new SecureRandom();
    private final Map<String, Pending> codes = new HashMap<>();

    /** The same player gets the same code until it runs out. */
    synchronized String issue(UUID id, String name, long now) {
        codes.values().removeIf(p -> p.until() < now);
        for (var e : codes.entrySet()) if (e.getValue().id().equals(id)) return e.getKey();
        String code;
        do {
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < 6; i++) b.append(LETTERS.charAt(random.nextInt(LETTERS.length())));
            code = b.toString();
        } while (codes.containsKey(code));
        codes.put(code, new Pending(id, name, now + LASTS_MS));
        return code;
    }

    /** Who the code belongs to, once. null when it's wrong or too old. */
    synchronized Pending redeem(String typed, long now) {
        Pending p = codes.remove(typed.trim().toUpperCase(Locale.ROOT));
        return p == null || p.until() < now ? null : p;
    }
}
