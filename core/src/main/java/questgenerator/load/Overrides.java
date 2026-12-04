package questgenerator.load;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import questgenerator.json.Json;

/**
 * A server's overrides of one mod's content (quest-format.md section 12; the ecosystem standard's "Server
 * overrides"). An override names what it replaces by its kind and id, whatever file the mod keeps it in, so it
 * survives the mod reorganizing its files:
 *
 * <ul>
 *   <li><b>replace:</b> a whole quest, giver, dialogue, binding or template file, with the same {@code kind} and
 *       {@code id} (a binding: the same {@code quest} and {@code game}) as the mod's;</li>
 *   <li><b>disable:</b> {@code { "kind": ..., "id": ..., "disabled": true }}, which takes the mod's one out;</li>
 *   <li><b>{@code based_on}:</b> the mod version the override was written against. When the installed version
 *       differs, a {@code check} line says so, and the override still wins.</li>
 * </ul>
 *
 * Overrides only replace or disable: one that names an id the mod doesn't have is refused ("new content goes in
 * your own mod or in default"). A file that isn't one of those kinds (a pack's {@code commands.json}) replaces the
 * mod's file at the same path, as 1.0.0's overrides did, and is refused if the mod has none there. An override
 * without {@code based_on} still works, and the log suggests adding it, once per override.
 *
 * <p>The core works on file texts only; the adapter finds the files and writes the lines out.
 */
public final class Overrides {
    private Overrides() {}

    /**
     * What applying a mod's overrides gave.
     *
     * @param files   the mod's files with the overrides applied (path to text)
     * @param applied how many overrides took effect
     * @param lines   log lines: what each override did, or why it was refused
     * @param checks  {@code check} warnings ({@code based_on} older or newer than the installed mod)
     */
    public record Result(Map<String, String> files, int applied, List<String> lines, List<String> checks) {}

    /** The path an override that replaces by id is kept at, so it sorts beside, and never collides with, the mod's own. */
    public static final String KEPT = "~overrides/";

    /**
     * Applies {@code overrides} (path to text, as found in the override folder) to {@code mod}'s files.
     *
     * @param version the installed mod's version, or null when unknown (no {@code based_on} check then)
     */
    public static Result apply(String mod, String version, Map<String, String> files, Map<String, String> overrides) {
        Map<String, String> out = new TreeMap<>(files);
        Map<String, String> where = new LinkedHashMap<>();
        for (Map.Entry<String, String> f : files.entrySet()) {
            String key = key(parse(f.getValue()));
            if (key != null) where.putIfAbsent(key, f.getKey());
        }
        List<String> lines = new ArrayList<>();
        List<String> checks = new ArrayList<>();
        int applied = 0;
        for (Map.Entry<String, String> o : new TreeMap<>(overrides).entrySet()) {
            String path = o.getKey();
            Map<String, Object> m = parse(o.getValue());
            String key = key(m);
            if (key == null) {
                // Not content with an id: a whole file at the same path, as 1.0.0 read every override.
                if (!files.containsKey(path)) {
                    lines.add("override " + path + " for " + mod + " refused: " + mod + " has no file there, and an override only replaces or disables (new content goes in your own mod or in default)");
                    continue;
                }
                out.put(path, o.getValue());
                lines.add("override " + path + " replaces " + mod + "'s file of that path");
                applied++;
                continue;
            }
            String name = describe(key);
            String theirs = where.get(key);
            if (theirs == null) {
                lines.add("override " + path + " for " + mod + " refused: " + mod + " has no " + name + ", and an override only replaces or disables (new content goes in your own mod or in default)");
                continue;
            }
            Object basedOn = m.get("based_on");
            if (basedOn instanceof String b && version != null && !b.equals(version)) {
                checks.add("your override of " + name + " (" + path + ") is based on " + mod + " " + b + "; " + mod + " is now " + version + ". The override still wins");
            }
            out.remove(theirs);
            if (Boolean.TRUE.equals(m.get("disabled"))) {
                lines.add("override " + path + " disables " + mod + "'s " + name);
            } else {
                m.remove("based_on");
                out.put(KEPT + path, Json.write(m));
                lines.add("override " + path + " replaces " + mod + "'s " + name + (theirs.equals(path) ? "" : " (from " + theirs + ")"));
            }
            if (!(basedOn instanceof String)) {
                lines.add("override " + path + ": add \"based_on\": \"<" + mod + "'s version>\" so an update that changes " + name + " is pointed out");
            }
            where.remove(key);
            applied++;
        }
        return new Result(out, applied, lines, checks);
    }

    /** {@code kind|id}, a binding's {@code binding|quest|game}; null for a file with neither. */
    static String key(Map<String, Object> m) {
        if (m == null || !(m.get("kind") instanceof String kind)) return null;
        if ("binding".equals(kind)) {
            return m.get("quest") instanceof String q && m.get("game") instanceof String g ? kind + "|" + q + "|" + g : null;
        }
        return m.get("id") instanceof String id ? kind + "|" + id : null;
    }

    private static String describe(String key) {
        int bar = key.indexOf('|');
        String kind = key.substring(0, bar), rest = key.substring(bar + 1);
        if ("binding".equals(kind)) {
            int g = rest.indexOf('|');
            return "binding of " + rest.substring(0, g) + " for " + rest.substring(g + 1);
        }
        return kind + " " + rest;
    }

    private static Map<String, Object> parse(String text) {
        try {
            return Json.parseObject(text);
        } catch (RuntimeException e) {
            return null;
        }
    }
}
