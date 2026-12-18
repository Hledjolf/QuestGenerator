package questgenerator.run;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import questgenerator.json.Json;

/**
 * A test server's playtest index ({@code hledjolf.playtest-index} 1.0): per quest, the plans on the server that use
 * it, who plays each, and why it's a priority now. Hal's Test Server's update writes it; a server without one isn't
 * a test server, and the Quest Log's playtest tabs work as before.
 */
public final class PlaytestIndex {
    public static final String FORMAT = "hledjolf.playtest-index";

    /**
     * A plan a quest supports.
     *
     * @param players  {@code anyone}, {@code non-operators}, {@code operators} or {@code together}
     * @param priority why it's a priority now ("CommandDeck 1.4.2", "probe portal-room"); empty when it's catalog
     */
    public record Plan(String plan, String id, String title, String players, List<String> priority) {
        /** Whether it belongs in the operators' tab: an operators' plan, or one for two players at once. */
        public boolean forOperators() {
            return "operators".equals(players) || "together".equals(players);
        }

        public boolean together() {
            return "together".equals(players);
        }
    }

    /** A quest some plan uses: its mod, the mod's name for people, and its plans. */
    public record Entry(String quest, String mod, String modName, List<Plan> plans) {}

    private final Map<String, Entry> quests;

    private PlaytestIndex(Map<String, Entry> quests) {
        this.quests = quests;
    }

    /** The quests, in the index's order. */
    public List<Entry> entries() {
        return List.copyOf(quests.values());
    }

    /** A quest's entry, or null when no plan here uses it. */
    public Entry entry(String quest) {
        return quests.get(quest);
    }

    /** The titles of the plans a quest supports, for its "supports" line; empty when none. */
    public List<String> titles(String quest) {
        Entry en = quests.get(quest);
        if (en == null) return List.of();
        List<String> out = new ArrayList<>();
        for (Plan p : en.plans()) {
            if (p.title() != null && !out.contains(p.title())) out.add(p.title());
        }
        return out;
    }

    /**
     * Reads an index file. Throws IllegalArgumentException, with the reason, for one that isn't an index or is of a
     * later major version; a quest or plan entry missing its id is skipped.
     */
    public static PlaytestIndex parse(String json) {
        Map<String, Object> m;
        try {
            m = Json.parseObject(json);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("not JSON: " + e.getMessage());
        }
        if (!FORMAT.equals(m.get("format"))) throw new IllegalArgumentException("its format isn't " + FORMAT);
        String v = String.valueOf(m.get("version"));
        if (!v.equals("1") && !v.startsWith("1.")) throw new IllegalArgumentException("version " + v + " is newer than 1.x");
        Map<String, Entry> out = new LinkedHashMap<>();
        if (m.get("quests") instanceof List<?> qs) {
            for (Object o : qs) {
                if (!(o instanceof Map<?, ?> q) || !(q.get("quest") instanceof String id)) continue;
                List<Plan> plans = new ArrayList<>();
                if (q.get("plans") instanceof List<?> ps) {
                    for (Object po : ps) {
                        if (!(po instanceof Map<?, ?> p) || !(p.get("id") instanceof String pid)) continue;
                        plans.add(new Plan(text(p.get("plan")), pid, text(p.get("title")), p.get("players") instanceof String s ? s : "anyone",
                                texts(p.get("priority"))));
                    }
                }
                String mod = text(q.get("mod"));
                if (mod == null && id.contains("/")) mod = id.substring(0, id.indexOf('/'));
                String name = text(q.get("mod_name"));
                if (name == null && mod != null) name = mod.substring(mod.indexOf(':') + 1);
                out.put(id, new Entry(id, mod, name, List.copyOf(plans)));
            }
        }
        return new PlaytestIndex(out);
    }

    private static String text(Object o) {
        return o instanceof String s && !s.isBlank() ? s : null;
    }

    private static List<String> texts(Object o) {
        List<String> out = new ArrayList<>();
        if (o instanceof List<?> l) {
            for (Object x : l) {
                if (x instanceof String s && !s.isBlank()) out.add(s);
            }
        }
        return List.copyOf(out);
    }
}
