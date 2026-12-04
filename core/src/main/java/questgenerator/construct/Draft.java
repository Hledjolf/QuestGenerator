package questgenerator.construct;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A constructor draft is plain JSON values (maps, lists, strings, longs, booleans), so undo and redo keep whole
 * copies and the draft saves as it is ({@code questgenerator.draft} 1.0, beside the quest it writes). These are its
 * readers and a deep copy. The shape:
 *
 * <pre>
 * { "template", "id", "name", "summary", "scope": personal|shared, "repeat": once|daily|always,
 *   "gate": none|night|day|rain|underground|occasion, "occasion", "zone", "band", "reward", "time_limit",
 *   "modes": { "easy": true, ... }, "default_mode", "overrides": { "easy": { "3.hidden": "open" } },
 *   "places": { "here1": { "at": [x, y, z], "world": "default" } },
 *   "steps": [ { "kind", ...its fields (StepKind)..., "journal", "hint", "time_limit", "reward" } ] }
 * </pre>
 *
 * A place value is {@code {"from": start|spawn|here|site|prefab|nearest, ...}}; an area is
 * {@code {"centre": <place>, "radius": n}}; items, NPCs and blocks are game ids.
 */
public final class Draft {
    private Draft() {}

    public static final String FORMAT = "questgenerator.draft";
    public static final List<String> MODES = List.of("easy", "medium", "hard");

    public static String str(Map<String, Object> m, String k) {
        Object v = m == null ? null : m.get(k);
        return v instanceof String s ? s : null;
    }

    public static long whole(Map<String, Object> m, String k, long dflt) {
        Object v = m == null ? null : m.get(k);
        return v instanceof Long n ? n : v instanceof Integer i ? i : dflt;
    }

    public static boolean flag(Map<String, Object> m, String k) {
        return m != null && Boolean.TRUE.equals(m.get(k));
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> obj(Map<String, Object> m, String k) {
        Object v = m == null ? null : m.get(k);
        return v instanceof Map<?, ?> o ? (Map<String, Object>) o : null;
    }

    @SuppressWarnings("unchecked")
    public static List<Map<String, Object>> steps(Map<String, Object> d) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (d.get("steps") instanceof List<?> l) {
            for (Object o : l) {
                if (o instanceof Map<?, ?> m) out.add((Map<String, Object>) m);
            }
        }
        return out;
    }

    public static Map<String, Object> places(Map<String, Object> d) {
        Map<String, Object> p = obj(d, "places");
        return p == null ? Map.of() : p;
    }

    /** Whether a mode needs Hal's Mapper ({@code "mode_requires": { "<mode>": "halsmapper" }}, 2026-11-14). */
    public static boolean modeNeedsMapper(Map<String, Object> d, String mode) {
        Map<String, Object> r = obj(d, "mode_requires");
        return r != null && "halsmapper".equals(r.get(mode));
    }

    /** A mode's override that leaves a step out ({@code "<n>.skip": "true"}, Treasure's Medium has no route). */
    public static final String SKIP = "skip";

    /** The note key a mode that's coming later is shown with (3.7). */
    public static final String LATER_NOTE = "questgenerator.mode.later";

    /**
     * Whether a mode is coming later ({@code "modes_later": ["medium", "hard"]}, 2026-11-14, Treasure is Easy only in
     * 1.0.0): never switched on, compiled as {@code available: false} with the note "For future release".
     */
    public static boolean modeLater(Map<String, Object> d, String mode) {
        return d.get("modes_later") instanceof List<?> l && l.contains(mode);
    }

    /** The modes switched on, in their fixed order; empty when the quest has none. */
    public static List<String> modesOn(Map<String, Object> d) {
        List<String> out = new ArrayList<>();
        Map<String, Object> m = obj(d, "modes");
        if (m == null) return out;
        for (String mode : MODES) {
            if (Boolean.TRUE.equals(m.get(mode))) out.add(mode);
        }
        return out;
    }

    /** A step field's value in each mode that's on: its override, or the step's own. Empty without modes. */
    public static Map<String, String> byMode(Map<String, Object> d, int step, String field, String own) {
        Map<String, String> out = new LinkedHashMap<>();
        Map<String, Object> ov = obj(d, "overrides");
        for (String m : modesOn(d)) {
            Map<String, Object> o = obj(ov, m);
            String v = str(o, (step + 1) + "." + field);
            out.put(m, v != null ? v : own);
        }
        return out;
    }

    /** A map from alternating keys and values, keeping their order. */
    public static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(String.valueOf(kv[i]), kv[i + 1]);
        return m;
    }

    /** A deep copy of JSON values. */
    @SuppressWarnings("unchecked")
    public static <T> T copy(T v) {
        if (v instanceof Map<?, ?> m) {
            Map<String, Object> out = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : m.entrySet()) out.put(String.valueOf(e.getKey()), copy(e.getValue()));
            return (T) out;
        }
        if (v instanceof List<?> l) {
            List<Object> out = new ArrayList<>();
            for (Object o : l) out.add(copy(o));
            return (T) out;
        }
        return v;
    }

    /** A quest id from a name: lower case, letters and digits, words joined with hyphens. */
    public static String slug(String name) {
        StringBuilder b = new StringBuilder();
        boolean dash = false;
        for (char c : (name == null ? "" : name).toLowerCase(java.util.Locale.ROOT).toCharArray()) {
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')) {
                if (dash && b.length() > 0) b.append('-');
                b.append(c);
                dash = false;
            } else {
                dash = true;
            }
            if (b.length() >= 40) break;
        }
        return b.length() == 0 ? "quest" : b.toString();
    }
}
