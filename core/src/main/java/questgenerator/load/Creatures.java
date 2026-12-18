package questgenerator.load;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import questgenerator.json.Json;

/**
 * Which of a game's NPC roles are wild creatures, for the tag {@code <game>:creature} in an {@code npc} thing's
 * match ({@code hytale:creature}: any animal or monster, not townsfolk, merchants or tamed animals). Kept as data:
 * every mod may ship {@code questgenerator/creatures/*.json} ({@code questgenerator.creatures} 1.0), and the files
 * for one game add up. A role is a creature when no file leaves it out, and a file names it or one of its groups.
 * Names may hold {@code *} for any run of characters ({@code Trilobite*}), as the game's own groups do.
 */
public final class Creatures {
    public static final String FORMAT = "questgenerator.creatures";
    /** Where the files are, under {@code questgenerator/}. */
    public static final String DIR = "creatures/";
    /** The tag's name after the game's namespace: {@code hytale:creature}. */
    public static final String TAG = "creature";

    /** One file that read: its mod, path, and what it says. */
    public record Source(String mod, String file, List<String> groups, List<String> roles, List<String> leaveOut) {}

    private final String game;
    private final List<Source> sources;
    private final Set<String> groups = new LinkedHashSet<>();
    private final Set<String> roles = new LinkedHashSet<>();
    private final Set<String> leaveOut = new LinkedHashSet<>();

    private Creatures(String game, List<Source> sources) {
        this.game = game;
        this.sources = List.copyOf(sources);
        for (Source s : sources) {
            groups.addAll(s.groups());
            roles.addAll(s.roles());
            leaveOut.addAll(s.leaveOut());
        }
    }

    /** No files: nothing is a creature. */
    public static Creatures none(String game) {
        return new Creatures(game, List.of());
    }

    /**
     * Every mod's creature files for one game. {@code files} is each mod's files by path under {@code questgenerator/}
     * (other files are passed over); a file that doesn't read is told to {@code warn} and left out.
     */
    public static Creatures read(String game, Map<String, Map<String, String>> files, Consumer<String> warn) {
        List<Source> out = new ArrayList<>();
        for (Map.Entry<String, Map<String, String>> mod : files.entrySet()) {
            for (Map.Entry<String, String> f : new TreeMap<>(mod.getValue()).entrySet()) {
                if (!f.getKey().startsWith(DIR)) continue;
                List<String> problems = new ArrayList<>();
                Source s = source(mod.getKey(), f.getKey(), f.getValue(), problems);
                for (String p : problems) warn.accept(mod.getKey() + " " + DIR + f.getKey().substring(DIR.length()) + ": " + p);
                if (s != null && problems.isEmpty() && game.equals(gameOf(f.getValue()))) out.add(s);
            }
        }
        return new Creatures(game, out);
    }

    /** What's wrong with one creature file; empty when it reads. For the offline checker too. */
    public static List<String> problems(String text) {
        List<String> problems = new ArrayList<>();
        source("", "", text, problems);
        return problems;
    }

    private static String gameOf(String text) {
        try {
            return Json.parseObject(text).get("game") instanceof String g ? g : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static Source source(String mod, String file, String text, List<String> problems) {
        Map<String, Object> json;
        try {
            json = Json.parseObject(text);
        } catch (Json.ParseException e) {
            problems.add("not valid JSON: " + e.getMessage());
            return null;
        }
        if (!FORMAT.equals(json.get("format"))) {
            problems.add("\"format\" isn't \"" + FORMAT + "\"");
            return null;
        }
        if (!(json.get("format_version") instanceof String v) || !(v.equals("1") || v.startsWith("1."))) {
            problems.add("\"format_version\" isn't 1.x (this QuestGenerator reads 1.0)");
        }
        if (!(json.get("game") instanceof String g) || g.isEmpty()) problems.add("\"game\" is required (\"hytale\")");
        for (String k : json.keySet()) {
            if (!List.of("format", "format_version", "game", "groups", "roles", "leave_out", "note").contains(k)) {
                problems.add("\"" + k + "\" isn't a field of a creature file (groups, roles, leave_out)");
            }
        }
        List<String> groups = names(json, "groups", problems);
        List<String> roles = names(json, "roles", problems);
        List<String> leaveOut = names(json, "leave_out", problems);
        if (groups.isEmpty() && roles.isEmpty() && leaveOut.isEmpty()) problems.add("it names no groups, roles or leave_out");
        return new Source(mod, file, groups, roles, leaveOut);
    }

    private static List<String> names(Map<String, Object> json, String field, List<String> problems) {
        Object v = json.get(field);
        if (v == null) return List.of();
        if (!(v instanceof List<?> l)) {
            problems.add("\"" + field + "\" is a list of names");
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (Object o : l) {
            if (o instanceof String s && !s.isBlank() && s.strip().equals(s)) out.add(s);
            else problems.add("\"" + field + "\" holds " + Json.write(o) + ", not a name");
        }
        return out;
    }

    public String game() {
        return game;
    }

    /** The files that read, in mod order. */
    public List<Source> sources() {
        return sources;
    }

    public Set<String> groups() {
        return Set.copyOf(groups);
    }

    /**
     * Whether a role is a creature. {@code inGroup} answers whether a role is in one of the game's groups; any
     * name in a file may be a pattern with {@code *}, matched against the role (groups by name only).
     */
    public boolean covers(String role, BiPredicate<String, String> inGroup) {
        if (role == null) return false;
        for (String p : leaveOut) {
            if (glob(p, role)) return false;
        }
        for (String p : roles) {
            if (glob(p, role)) return true;
        }
        for (String g : groups) {
            if (inGroup.test(role, g)) return true;
        }
        return false;
    }

    /**
     * Why a role is or isn't a creature, for an operator: "left out: Temple_* (Hledjolf:QuestGenerator)", "named:
     * Lobster (...)", "in the group Prey (...)", or "not named, and in none of the groups".
     */
    public String why(String role, BiPredicate<String, String> inGroup) {
        for (Source s : sources) {
            for (String p : s.leaveOut()) {
                if (glob(p, role)) return "left out: " + p + " (" + s.mod() + ")";
            }
        }
        for (Source s : sources) {
            for (String p : s.roles()) {
                if (glob(p, role)) return "named: " + p + " (" + s.mod() + ")";
            }
        }
        for (Source s : sources) {
            for (String g : s.groups()) {
                if (inGroup.test(role, g)) return "in the group " + g + " (" + s.mod() + ")";
            }
        }
        return "not named, and in none of the groups";
    }

    /** Whether {@code s} fits {@code pattern}, where {@code *} is any run of characters (none too). Case counts. */
    public static boolean glob(String pattern, String s) {
        int p = 0;
        int i = 0;
        int star = -1;
        int mark = 0;
        while (i < s.length()) {
            if (p < pattern.length() && pattern.charAt(p) == '*') {
                star = p++;
                mark = i;
            } else if (p < pattern.length() && pattern.charAt(p) == s.charAt(i)) {
                p++;
                i++;
            } else if (star >= 0) {
                p = star + 1;
                i = ++mark;
            } else {
                return false;
            }
        }
        while (p < pattern.length() && pattern.charAt(p) == '*') p++;
        return p == pattern.length();
    }
}
