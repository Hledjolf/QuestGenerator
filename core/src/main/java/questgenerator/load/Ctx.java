package questgenerator.load;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import questgenerator.json.Json;
import questgenerator.model.Count;
import questgenerator.model.Duration;
import questgenerator.model.Problem;

/**
 * One JSON object being read, strictly: every getter checks the field against the format and records it as read,
 * and {@link #finish()} refuses any field nobody read ({@code unknown_field}). What's read is kept in
 * {@link #values}, under the field's name, with the format's defaults filled in.
 */
final class Ctx {
    final Map<String, Object> map;
    final String ptr;
    final Reading r;
    final Map<String, Object> values = new LinkedHashMap<>();
    private final Set<String> read = new HashSet<>();

    Ctx(Map<String, Object> map, String ptr, Reading r) {
        this.map = map;
        this.ptr = ptr;
        this.r = r;
    }

    /** Wraps a value that must be an object; refuses and returns null otherwise. */
    @SuppressWarnings("unchecked")
    static Ctx of(Object v, String ptr, Reading r, String what) {
        if (v instanceof Map) return new Ctx((Map<String, Object>) v, ptr, r);
        r.refuse(Problem.INVALID, ptr, what + " should be an object, not " + Json.typeName(v));
        return null;
    }

    static String child(String ptr, String key) {
        StringBuilder b = new StringBuilder(ptr).append('/');
        for (int k = 0; k < key.length(); k++) {
            char c = key.charAt(k);
            if (c == '~') b.append("~0");
            else if (c == '/') b.append("~1");
            else b.append(c);
        }
        return b.toString();
    }

    static String child(String ptr, int index) {
        return ptr + "/" + index;
    }

    String at(String key) {
        return child(ptr, key);
    }

    boolean has(String key) {
        return map.containsKey(key);
    }

    Object raw(String key) {
        read.add(key);
        return map.get(key);
    }

    /** Marks fields as read without checking them (other mods' condition types). */
    void takeRest() {
        for (Map.Entry<String, Object> e : map.entrySet()) {
            if (read.add(e.getKey())) values.put(e.getKey(), e.getValue());
        }
    }

    void invalid(String key, String message) {
        r.refuse(Problem.INVALID, key == null ? ptr : at(key), message);
    }

    private boolean missing(String key, boolean required) {
        if (map.containsKey(key)) return false;
        read.add(key);
        if (required) invalid(null, "\"" + key + "\" is required here");
        return true;
    }

    private Object put(String key, Object v) {
        if (v != null) values.put(key, v);
        return v;
    }

    // ---- plain values ---------------------------------------------------------------------------------------

    String str(String key, boolean required) {
        if (missing(key, required)) return null;
        Object v = raw(key);
        if (v instanceof String s && !s.isEmpty()) return (String) put(key, s);
        invalid(key, "\"" + key + "\" should be non-empty text, not " + Json.typeName(v));
        return null;
    }

    /** A text key (1.6). */
    String textKey(String key, boolean required) {
        String s = str(key, required);
        if (s != null) r.textKeys.putIfAbsent(s, at(key));
        return s;
    }

    /** A local id (1.2). */
    String id(String key, boolean required) {
        String s = str(key, required);
        if (s == null) return null;
        if (!Names.isLocalId(s)) {
            invalid(key, "\"" + s + "\" isn't a valid id: lower-case letters, digits, '_' and '-', starting with a letter or digit, at most 64 characters");
            values.remove(key);
            return null;
        }
        return s;
    }

    /** A content id: local, or {@code <mod id>/<id>} for another mod's (1.2). */
    String contentId(String key, boolean required) {
        String s = str(key, required);
        if (s == null) return null;
        if (!Names.isContentId(s)) {
            invalid(key, "\"" + s + "\" isn't a content id: a local id, or \"<mod id>/<id>\" for another mod's");
            values.remove(key);
            return null;
        }
        return s;
    }

    /** Which way a placed block faces: a compass name, up or down, or the game's rotation index from 0 to 63. Kept as text. */
    String facing(String key) {
        if (missing(key, false)) return null;
        Object v = raw(key);
        if (v instanceof Long n && n >= 0 && n <= 63) return (String) put(key, String.valueOf(n));
        if (v instanceof String s && FACINGS.contains(s)) return (String) put(key, s);
        invalid(key, "\"" + key + "\" is north, east, south, west, up or down, or a rotation index from 0 to 63; found " + describe(v));
        return null;
    }

    static final java.util.List<String> FACINGS = java.util.List.of("north", "east", "south", "west", "up", "down");

    /** One of the choices; {@code fallback} when left out (null fallback: required). */
    String choice(String key, String fallback, String... choices) {
        if (missing(key, fallback == null)) return (String) put(key, fallback);
        Object v = raw(key);
        if (v instanceof String s) {
            for (String c : choices) {
                if (c.equals(s)) return (String) put(key, s);
            }
        }
        invalid(key, "\"" + key + "\" is one of " + String.join(", ", choices) + "; found " + describe(v));
        return fallback;
    }

    Long whole(String key, Long fallback, boolean required, long min) {
        if (missing(key, required)) return (Long) put(key, fallback);
        Object v = raw(key);
        if (v instanceof Long n && n >= min && Math.abs(n) <= Names.MAX_WHOLE) return (Long) put(key, n);
        invalid(key, "\"" + key + "\" is a whole number" + (min > Long.MIN_VALUE ? ", " + min + " or more" : "") + "; found " + describe(v));
        return fallback;
    }

    /** A number from {@code min} to {@code max}, whole or not. */
    Double number(String key, Double fallback, double min, double max) {
        if (missing(key, false)) return (Double) put(key, fallback);
        Object v = raw(key);
        double d = v instanceof Long n ? n : v instanceof Double x ? x : Double.NaN;
        if (d >= min && d <= max) return (Double) put(key, d);
        invalid(key, "\"" + key + "\" is a number from " + plain(min) + " to " + plain(max) + "; found " + describe(v));
        return fallback;
    }

    private static String plain(double d) {
        return d == Math.rint(d) ? String.valueOf((long) d) : String.valueOf(d);
    }

    Boolean bool(String key, Boolean fallback) {
        if (missing(key, false)) return (Boolean) put(key, fallback);
        Object v = raw(key);
        if (v instanceof Boolean b) return (Boolean) put(key, b);
        invalid(key, "\"" + key + "\" is true or false; found " + describe(v));
        return fallback;
    }

    Duration duration(String key, boolean required) {
        if (missing(key, required)) return null;
        Object v = raw(key);
        Duration d = v instanceof String s ? Duration.parse(s) : null;
        if (d != null) return (Duration) put(key, d);
        invalid(key, "\"" + key + "\" is a duration such as \"30s\", \"20m\", \"2h\", \"1d\" or \"game:1d\"; found " + describe(v));
        return null;
    }

    /** A count (1.5); with {@code allowFact}, also {@code { "fact": name }} (7.2). */
    Count count(String key, Count fallback, boolean allowFact) {
        if (missing(key, fallback == null)) return (Count) put(key, fallback);
        Count c = countValue(raw(key), at(key), allowFact);
        return (Count) put(key, c == null ? fallback : c);
    }

    private Count countValue(Object v, String where, boolean allowFact) {
        if (v instanceof Long n && n >= 0 && n <= Names.MAX_WHOLE) return new Count.Whole(n);
        if (v instanceof String s) {
            Count.Dice d = Count.Dice.parse(s);
            if (d != null) return d;
        }
        if (v instanceof Map) {
            Ctx o = Ctx.of(v, where, r, "a count");
            if (o.has("fact") && allowFact) {
                String f = o.ref(Reading.RefKind.FACT, "fact", true, Set.of("number", "shared"));
                o.finish();
                return f == null ? null : new Count.OfFact(f);
            }
            if (!o.has("base")) {
                r.refuse(Problem.INVALID, where, "a count object needs \"base\"" + (allowFact ? " (or is { \"fact\": name })" : ""));
                o.takeRest();
                return null;
            }
            Count base = o.countValue(o.raw("base"), o.at("base"), false);
            if (base instanceof Count.Scaled) {
                r.refuse(Problem.INVALID, o.at("base"), "\"base\" is a whole number or dice");
                base = null;
            }
            Long per = o.whole("per_player", 0L, false, 0);
            Long min = o.whole("min", 0L, false, 0);
            Long max = o.whole("max", null, false, 0);
            o.finish();
            if (max != null && min != null && max < min) r.refuse(Problem.INVALID, o.at("max"), "\"max\" is below \"min\"");
            return base == null ? null : new Count.Scaled(base, per, min, max);
        }
        r.refuse(Problem.INVALID, where, "a count is a whole number, dice (\"4d6+20\") or { \"base\", \"per_player\", \"min\", \"max\" }; found " + describe(v));
        return null;
    }

    // ---- names --------------------------------------------------------------------------------------------

    /** A name of something declared elsewhere, checked once everything is read. */
    String ref(Reading.RefKind kind, String key, boolean required, Set<String> kinds) {
        String s = str(key, required);
        if (s == null) return null;
        refAt(kind, s, at(key), kinds, null);
        return s;
    }

    void refAt(Reading.RefKind kind, String name, String where, Set<String> kinds, Object value) {
        if (!r.inQuestScope() && kind.questLocal()) {
            r.refuse(Problem.INVALID, where, "names a quest's " + kind.name().toLowerCase().replace('_', ' ') + ", but this file isn't a quest (a dialogue names one with \"quest\")");
            return;
        }
        r.refs.add(new Reading.Ref(kind, name, where, kinds, value));
    }

    /** A non-empty list of names. */
    List<String> refs(Reading.RefKind kind, String key, boolean required, Set<String> kinds) {
        List<String> ids = idList(key, required, false);
        if (ids == null) return null;
        for (int k = 0; k < ids.size(); k++) refAt(kind, ids.get(k), child(at(key), k), kinds, null);
        return ids;
    }

    /** A list of local ids (or, with {@code content}, content ids); at least one when present. */
    List<String> idList(String key, boolean required, boolean content) {
        if (missing(key, required)) return null;
        Object v = raw(key);
        if (!(v instanceof List<?> l) || l.isEmpty()) {
            invalid(key, "\"" + key + "\" is a list of at least one id; found " + describe(v));
            return null;
        }
        List<String> out = new ArrayList<>();
        for (int k = 0; k < l.size(); k++) {
            Object e = l.get(k);
            if (e instanceof String s && (content ? Names.isContentId(s) : Names.isLocalId(s))) out.add(s);
            else r.refuse(Problem.INVALID, child(at(key), k), "not a valid id: " + describe(e));
        }
        if (out.size() != l.size()) return null;
        values.put(key, out);
        return out;
    }

    // ---- structure ----------------------------------------------------------------------------------------

    Ctx obj(String key, boolean required) {
        if (missing(key, required)) return null;
        return Ctx.of(raw(key), at(key), r, "\"" + key + "\"");
    }

    /** A list of objects; empty when left out. */
    List<Ctx> objList(String key, boolean required) {
        List<Ctx> out = new ArrayList<>();
        if (missing(key, required)) return out;
        Object v = raw(key);
        if (!(v instanceof List<?> l)) {
            invalid(key, "\"" + key + "\" should be a list, not " + Json.typeName(v));
            return out;
        }
        for (int k = 0; k < l.size(); k++) {
            Ctx c = Ctx.of(l.get(k), child(at(key), k), r, "each entry of \"" + key + "\"");
            if (c != null) out.add(c);
        }
        return out;
    }

    /** An object of named entries, each name a local id; empty when left out. */
    Map<String, Ctx> entries(String key, String what) {
        Map<String, Ctx> out = new LinkedHashMap<>();
        if (missing(key, false)) return out;
        Ctx o = Ctx.of(raw(key), at(key), r, "\"" + key + "\"");
        if (o == null) return out;
        for (Map.Entry<String, Object> e : o.map.entrySet()) {
            String where = o.at(e.getKey());
            if (!Names.isLocalId(e.getKey())) {
                r.refuse(Problem.INVALID, where, "\"" + e.getKey() + "\" isn't a valid " + what + " name: lower-case letters, digits, '_' and '-'");
                continue;
            }
            Ctx c = Ctx.of(e.getValue(), where, r, "a " + what);
            if (c != null) out.put(e.getKey(), c);
        }
        return out;
    }

    /** Section 13, "for the targets": fields taken now, defined later, refused by name. */
    static final java.util.Set<String> RESERVED_FIELDS = java.util.Set.of("frame", "while", "reframes");

    /** Refuses every field nobody read. */
    void finish() {
        for (String k : map.keySet()) {
            if (read.contains(k)) continue;
            if (RESERVED_FIELDS.contains(k)) r.refuse(Problem.UNKNOWN_FIELD, at(k), "\"" + k + "\" is reserved for a later format (section 13)");
            else r.refuse(Problem.UNKNOWN_FIELD, at(k), "\"" + k + "\" isn't a field here in format " + ContentLoader.MAJOR + "." + ContentLoader.MINOR);
        }
    }

    /** Refuses unless exactly one of the keys is present; returns it, or null. */
    String oneOf(String... keys) {
        String found = null;
        int n = 0;
        for (String k : keys) {
            if (map.containsKey(k)) {
                n++;
                if (found == null) found = k;
            }
        }
        if (n != 1) {
            invalid(null, (n == 0 ? "needs one of " : "takes only one of ") + String.join(", ", keys));
            return n == 0 ? null : found;
        }
        return found;
    }

    /** Refuses a field that the format allows only in another case. */
    void notHere(String key, String why) {
        if (map.containsKey(key)) invalid(key, "\"" + key + "\" " + why);
    }

    static String describe(Object v) {
        if (v instanceof String s) return "\"" + s + "\"";
        if (v instanceof Long || v instanceof Double || v instanceof Boolean) return String.valueOf(v);
        return Json.typeName(v);
    }
}
