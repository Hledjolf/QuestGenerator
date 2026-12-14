package questgenerator.check;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import questgenerator.json.Json;
import questgenerator.load.ContentLoader;
import questgenerator.model.Condition;
import questgenerator.model.Quest;
import questgenerator.model.Walk;

/**
 * Checks the conditions a quest hands to CommandDeck (its shared types, and namespaced ones another mod registers there)
 * against CommandDeck's own rules, so a condition that could never be true is caught before it ships: a field of the
 * wrong type, or one the type doesn't have, is ignored there and counts nothing. The rules are CommandDeck's, asked
 * through {@link Rules}; nothing here knows its schema.
 */
public final class SharedConditions {
    private SharedConditions() {}

    /** One thing wrong with a condition: where in it (a JSON Pointer within the condition), and what. */
    public record Fault(String pointer, String message) {}

    /** CommandDeck's check of one condition, as JSON: what it finds wrong, leaving out what it can't tell here. */
    @FunctionalInterface
    public interface Rules {
        List<Fault> faults(String conditionJson);
    }

    /** A condition that doesn't fit, with where it is in its quest's file. */
    public record Finding(Quest quest, String pointer, String message) {
        /** {@code quests/x.json x /steps/0/requires/id: should be a string, not a list (near_entity)}. */
        public String text() {
            return quest.file() + " " + quest.id() + " " + pointer + ": " + message;
        }
    }

    /** Whether a condition type is asked of CommandDeck rather than answered by QuestGenerator itself. */
    public static boolean asksCommandDeck(String type) {
        return ContentLoader.sharedCondition(type);
    }

    /** Every condition of the quests CommandDeck would answer that doesn't fit its rules. */
    public static List<Finding> check(Iterable<Quest> quests, Rules rules) {
        List<Finding> out = new ArrayList<>();
        for (Quest q : quests) {
            for (Condition c : Walk.conditions(q)) {
                if (!asksCommandDeck(c.type())) continue;
                for (Fault f : rules.faults(Json.write(standIn(c, q)))) {
                    String at = f.pointer() == null ? "" : f.pointer();
                    out.add(new Finding(q, c.pointer() + at, f.message() + " (" + c.type() + ")"));
                }
            }
        }
        return out;
    }

    /**
     * The condition as CommandDeck would get it, with a stand-in for what's known only while the quest runs: an alias
     * as the subject is dropped (its entity is the one asked about), {@code this} too, a place as the subject is
     * {@code {here}}, and an alias's position elsewhere is a block position.
     */
    static Map<String, Object> standIn(Condition c, Quest q) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("type", c.type());
        for (Map.Entry<String, Object> e : c.fields().entrySet()) {
            Object v = e.getValue();
            if ("subject".equals(e.getKey())) {
                if (v instanceof String s && (q.aliases().containsKey(s) || "this".equals(s))) continue;
                if (v instanceof Map<?, ?> m && m.size() == 1 && m.get("alias") instanceof String) v = "{here}";
            } else {
                v = position(v);
            }
            json.put(e.getKey(), v);
        }
        return json;
    }

    private static Object position(Object v) {
        if (v instanceof Map<?, ?> m) {
            if (m.size() == 1 && m.get("alias") instanceof String) return List.of(0L, 0L, 0L);
            Map<String, Object> out = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : m.entrySet()) out.put(String.valueOf(e.getKey()), position(e.getValue()));
            return out;
        }
        if (v instanceof List<?> l) {
            List<Object> out = new ArrayList<>();
            for (Object o : l) out.add(position(o));
            return out;
        }
        return v;
    }
}
