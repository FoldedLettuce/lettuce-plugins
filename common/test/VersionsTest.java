package xyz.foldedlettuce.common;

import java.util.List;
import java.util.Map;

public final class VersionsTest {
    private static void expect(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    public static void main(String[] args) {
        expect(Versions.newer("1.10.0", "1.9.0"), "numeric compare");
        expect(!Versions.newer("1.7.0", "1.7.0"), "same");
        expect(!Versions.newer("1.7.0", "1.8.0"), "older release");
        expect(Versions.newer("1.7.1", "1.7"), "longer");
        var found = Versions.parse("{\"name\": \"v2026.12.04-b81\",\"assets\":[{\"name\":\"LettuceCore-1.7.0.jar\"},{\"name\": \"LettuceGames-2.50.0.jar\"}]}");
        expect(found.equals(Map.of("LettuceCore", "1.7.0", "LettuceGames", "2.50.0")), "parse " + found);
        var report = Versions.report(Map.of("LettuceCore", "1.6.0", "LettuceGames", "2.50.0", "LettuceOther", "1.0"), found, "");
        expect(report.all().size() == 3 && report.outdated().size() == 1, "report");
        expect(Versions.report(Map.of("LettuceCore", "1.6.0"), null, "x").outdated().isEmpty(), "failed check");
        expect(Versions.updatesKey(List.of("other:", "  key: ghp_no", "updates:", "  # key: ghp_old", "  key: 'github_pat_abc_1' # mine")).equals("github_pat_abc_1"), "token");
        expect(Versions.updatesKey(List.of("updates:", "  key: ''")).isEmpty(), "empty token");
        System.out.println("VersionsTest passed");
    }
}
