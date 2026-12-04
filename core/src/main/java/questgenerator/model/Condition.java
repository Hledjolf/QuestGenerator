package questgenerator.model;

import java.util.List;
import java.util.Map;

/**
 * A condition in CommandDeck's shared format (quest-format.md, section 11): a type and its fields, or {@code all},
 * {@code any} and {@code not} over {@link #of()}.
 *
 * @param type    QuestGenerator's own ({@code step}, {@code fact}, ...), a shared type ({@code item_count}), or a
 *                namespaced one ({@code buffeffects.has_effect})
 * @param of      the children of {@code all}, {@code any}, {@code not} and {@code held}; empty otherwise
 * @param fields  the other fields, as read (QuestGenerator's types: checked values; others: as written)
 * @param hint    a text key telling the player what's needed, or null
 * @param pointer where it is in its file
 */
public record Condition(String type, List<Condition> of, Map<String, Object> fields, String hint, String pointer) {

    public boolean isLogic() {
        return "all".equals(type) || "any".equals(type) || "not".equals(type);
    }

    public String text(String field) {
        return fields.get(field) instanceof String s ? s : null;
    }

    @SuppressWarnings("unchecked")
    public List<String> ids(String field) {
        Object v = fields.get(field);
        return v instanceof List<?> l && (l.isEmpty() || l.get(0) instanceof String) ? (List<String>) l : List.of();
    }
}
