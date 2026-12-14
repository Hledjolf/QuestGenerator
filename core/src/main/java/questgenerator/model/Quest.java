package questgenerator.model;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * One quest (quest-format.md, section 3), as read and checked.
 *
 * @param mod      the content mod's id
 * @param file     the file it came from
 * @param silent   a silent quest (3.6)
 * @param banners  QuestGenerator's own banners: {@code all}, {@code end} or {@code none} (3, 2026-11-13)
 * @param modes    its modes (3.7), or null
 * @param bindings inline bindings by game name (section 2)
 * @param showcase its mod's showcase quest (3.8), or null
 * @param retired  loaded and readable, never offered or started again (3.9)
 * @param restart  whether a player may start a running run over
 */
public record Quest(String mod, String file, String id, String type, String title, String summary, boolean silent,
        String banners, Modes modes, long zone, String band, Scope scope, Availability availability, Set<String> engines,
        Map<String, Thing> things, Map<String, QuestItem> items, Map<String, Fact> facts, Map<String, Node> aliases,
        List<Node> setup, List<Node> cleanup, List<Step> steps, List<String> exports, Duration timeLimit,
        Map<String, Binding> bindings, Showcase showcase, boolean retired, boolean restart) {

    /** The read-only instance fact holding the chosen mode (3.7). */
    public static final String MODE_FACT = "mode";

    /** {@code <mod>/<id>}. */
    public String fullId() {
        return mod + "/" + id;
    }

    public boolean isShared() {
        return scope.shared();
    }

    public Step step(String stepId) {
        for (Step s : steps) {
            if (s.id().equals(stepId)) return s;
        }
        return null;
    }

    /** An option by {@code <step>/<option>}, or null. */
    public Step.Option option(String ref) {
        int slash = ref.indexOf('/');
        if (slash < 0) return null;
        Step s = step(ref.substring(0, slash));
        return s == null ? null : s.option(ref.substring(slash + 1));
    }

    /** Whether any step or option gives rewards. */
    public boolean hasRewards() {
        // A give with a kit counts too (reading 11).
        for (Node a : Walk.actions(this)) {
            if ("give".equals(a.type()) && a.text("kit") != null) return true;
        }
        for (Step s : steps) {
            if (!s.rewards().isEmpty()) return true;
            for (Step.Option o : s.choices()) {
                if (!o.rewards().isEmpty()) return true;
            }
        }
        return false;
    }

    /**
     * Section 3.8: a quest that walks a player through one mod's features.
     *
     * @param kind    {@code first}: the mod's tour of itself; {@code whats_new}: "What's new in {@code version}";
     *                {@code integration}: what the mod does together with the mods in {@code with}
     * @param version the version whose features it shows, with {@code whats_new}; else null
     * @param order   its place among the mod's showcase quests of the same kind, lowest first
     * @param with    the partner mods, with {@code integration}: while one isn't installed, the quest can't start
     * @param plan    the id of the playtest plan that mirrors it, or null
     */
    public record Showcase(String kind, String version, long order, List<String> with, String plan) {
        public Showcase(String kind, String version, long order, List<String> with) {
            this(kind, version, order, with, null);
        }

        public Showcase(String kind, String version, long order) {
            this(kind, version, order, List.of(), null);
        }

        public static final String FIRST = "first";
        public static final String WHATS_NEW = "whats_new";
        public static final String INTEGRATION = "integration";
        /** What a showcase quest's rewards are sized as, whatever its zone and band say. */
        public static final long REWARD_ZONE = 1;

        /** Where its kind is listed inside a mod: the tours, then what it does with other mods, then what's new. */
        public int rank() {
            return FIRST.equals(kind) ? 0 : INTEGRATION.equals(kind) ? 1 : 2;
        }

        /** Whether this is a version a mod may have: digits first, then letters, digits, {@code . + -}. */
        public static boolean isVersion(String v) {
            if (v == null || v.isEmpty() || v.length() > 64 || v.charAt(0) < '0' || v.charAt(0) > '9') return false;
            for (int k = 0; k < v.length(); k++) {
                char c = v.charAt(k);
                boolean ok = c >= '0' && c <= '9' || c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c == '.' || c == '+' || c == '-';
                if (!ok) return false;
            }
            return true;
        }

        /** Orders two versions: their numbers one by one (1.10.0 after 1.9.0), a pre-release ({@code 1.1.0-rc1}) before its release. */
        public static int compareVersions(String a, String b) {
            long[] x = numbers(a);
            long[] y = numbers(b);
            for (int k = 0; k < x.length; k++) {
                int c = Long.compare(x[k], y[k]);
                if (c != 0) return c;
            }
            return a.compareTo(b);
        }

        /** Up to four numbers, then 1 for a release or 0 for a pre-release. */
        private static long[] numbers(String v) {
            long[] out = new long[5];
            int part = 0;
            int k = 0;
            for (; k < v.length() && part < 4; k++) {
                char c = v.charAt(k);
                if (c == '.') part++;
                else if (c >= '0' && c <= '9') out[part] = Math.min(out[part] * 10 + (c - '0'), 1_000_000_000_000L);
                else break;
            }
            out[4] = k < v.length() && v.charAt(k) == '-' ? 0 : 1;
            return out;
        }
    }

    /** Section 3.1. {@code finish} and {@code join} are null on a personal quest. */
    public record Scope(String progress, String finish, String setup, String join) {
        public boolean shared() {
            return "shared".equals(progress);
        }
    }

    /**
     * Section 3.2. With {@code entries}, {@code start} is null; without, the quest has one way in, named
     * {@code start}.
     */
    public record Availability(String start, String occasion, Condition requires, String repeat, Duration cooldown,
            Duration manualTimeLimit, long offerWeight, List<Entry> entries) {

        /** Whether some way in has this start. */
        public boolean startsBy(String how) {
            if (entries.isEmpty()) return how.equals(start);
            for (Entry e : entries) {
                if (how.equals(e.start())) return true;
            }
            return false;
        }
    }

    /** A way into the quest (3.2). {@code on} is set with {@code start: trigger}. */
    public record Entry(String id, String start, Node on, Condition requires, List<Node> actions, String pointer) {}

    /** Section 3.7. */
    public record Modes(List<Mode> list, String defaultMode, String chosenBy) {
        public boolean has(String id) {
            return mode(id) != null;
        }

        /** A mode by id, or null. */
        public Mode mode(String id) {
            for (Mode m : list) {
                if (m.id().equals(id)) return m;
            }
            return null;
        }
    }

    /**
     * A mode (3.7). {@code requires} (2026-11-14): while it isn't TRUE, the mode isn't startable. {@code available}
     * false: never startable (a mode that's coming later). {@code note} (a text key): an unavailable mode
     * with one is still shown, greyed, with the note; without one it's hidden.
     */
    public record Mode(String id, String title, Condition requires, boolean available, String note) {
        public Mode(String id, String title) {
            this(id, title, null, true, null);
        }

        public Mode(String id, String title, Condition requires) {
            this(id, title, requires, true, null);
        }
    }

    /** Section 3.4: {@code kind} is {@code item}, {@code items}, {@code block} or {@code npc}. */
    public record Thing(String name, String kind, String pointer) {}

    /** Section 3.5. */
    public record QuestItem(String name, String kit, String thing, boolean bound, String reobtain, String pointer) {}

    /** Section 5. */
    public record Fact(String name, String type, String scope, Object defaultValue, String pointer) {
        public boolean isNumber() {
            return "number".equals(type);
        }

        /** One value per player: scope {@code player} (per instance) or {@code player_quest} (kept across repeats, 5). */
        public boolean perPlayer() {
            return "player".equals(scope) || "player_quest".equals(scope);
        }
    }
}
