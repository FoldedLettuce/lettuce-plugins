package xyz.foldedlettuce.lettucegames.football;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** A tiny 5-row pixel font for drone and band formations. */
final class Glyphs {
    /** One lit pixel: x to the right, y up, and which character of the text it came from. */
    record Px(double x, double y, int ch) {
    }

    private static final Map<Character, String[]> FONT = new HashMap<>();

    static {
        put('0', "###", "#.#", "#.#", "#.#", "###");
        put('1', ".#.", "##.", ".#.", ".#.", "###");
        put('2', "###", "..#", "###", "#..", "###");
        put('3', "###", "..#", ".##", "..#", "###");
        put('4', "#.#", "#.#", "###", "..#", "..#");
        put('5', "###", "#..", "###", "..#", "###");
        put('6', "###", "#..", "###", "#.#", "###");
        put('7', "###", "..#", ".#.", ".#.", ".#.");
        put('8', "###", "#.#", "###", "#.#", "###");
        put('9', "###", "#.#", "###", "..#", "###");
        put('-', "...", "...", "###", "...", "...");
        put(' ', "..", "..", "..", "..", "..");
        put('A', ".#.", "#.#", "###", "#.#", "#.#");
        put('B', "##.", "#.#", "##.", "#.#", "##.");
        put('C', ".##", "#..", "#..", "#..", ".##");
        put('E', "###", "#..", "##.", "#..", "###");
        put('G', ".##", "#..", "#.#", "#.#", ".##");
        put('L', "#..", "#..", "#..", "#..", "###");
        put('M', "#...#", "##.##", "#.#.#", "#...#", "#...#");
        put('S', ".##", "#..", ".#.", "..#", "##.");
        put('T', "###", ".#.", ".#.", ".#.", ".#.");
        put('U', "#.#", "#.#", "#.#", "#.#", "###");
        put('V', "#.#", "#.#", "#.#", "#.#", ".#.");
        put('W', "#...#", "#...#", "#.#.#", "##.##", "#...#");
    }

    private static void put(char c, String... rows) {
        FONT.put(c, rows);
    }

    private Glyphs() {
    }

    /** The lit pixels of a line of text, centred on (0, 0), one unit per pixel. Unknown characters are skipped. */
    static List<Px> text(String s) {
        List<Px> out = new ArrayList<>();
        int x = 0;
        for (int i = 0; i < s.length(); i++) {
            String[] rows = FONT.get(Character.toUpperCase(s.charAt(i)));
            if (rows == null) continue;
            for (int r = 0; r < 5; r++) {
                for (int col = 0; col < rows[r].length(); col++) {
                    if (rows[r].charAt(col) == '#') out.add(new Px(x + col, 4 - r, i));
                }
            }
            x += rows[0].length() + 1;
        }
        double w = x - 1;
        List<Px> centred = new ArrayList<>();
        for (Px p : out) centred.add(new Px(p.x() - (w - 1) / 2, p.y() - 2, p.ch()));
        return centred;
    }

    /** The same pixels at double resolution, so a letter can use more performers or drones. */
    static List<Px> doubled(List<Px> px) {
        List<Px> out = new ArrayList<>();
        for (Px p : px) {
            for (double dx : new double[]{-0.25, 0.25}) {
                for (double dy : new double[]{-0.25, 0.25}) out.add(new Px(p.x() + dx, p.y() + dy, p.ch()));
            }
        }
        return out;
    }

    /** Picks exactly n of the points, spread evenly (repeating some if there are fewer than n). */
    static <T> List<T> spread(List<T> points, int n) {
        List<T> out = new ArrayList<>(n);
        if (points.isEmpty()) return out;
        for (int i = 0; i < n; i++) out.add(points.get((int) ((long) i * points.size() / n)));
        return out;
    }
}
