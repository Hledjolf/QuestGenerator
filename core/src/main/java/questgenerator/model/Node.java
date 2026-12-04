package questgenerator.model;

import java.util.List;
import java.util.Map;

/**
 * An action (section 8), objective (7.2) or alias (6) as read: its type and its checked fields.
 *
 * <p>Field values are typed by what the format says the field is: {@link String} (ids, text keys, choices),
 * {@link Long}, {@link Boolean}, {@link Duration}, {@link Count}, {@link Condition}, a {@code List<String>} of
 * ids, or a {@code List<Node>} of actions. Fields with a default in the format hold the default when left out.
 *
 * @param type    the action's {@code do}, the objective's {@code type}, or the alias's {@code kind}
 * @param fields  every field but the type
 * @param pointer where it is in its file
 */
public record Node(String type, Map<String, Object> fields, String pointer) {

    public String text(String field) {
        return fields.get(field) instanceof String s ? s : null;
    }

    public Long whole(String field) {
        return fields.get(field) instanceof Long n ? n : null;
    }

    public boolean flag(String field) {
        return Boolean.TRUE.equals(fields.get(field));
    }

    public Condition condition(String field) {
        return fields.get(field) instanceof Condition c ? c : null;
    }

    @SuppressWarnings("unchecked")
    public List<String> ids(String field) {
        Object v = fields.get(field);
        return v instanceof List<?> l && (l.isEmpty() || l.get(0) instanceof String) ? (List<String>) l : List.of();
    }

    @SuppressWarnings("unchecked")
    public List<Node> actions(String field) {
        Object v = fields.get(field);
        return v instanceof List<?> l && (l.isEmpty() || l.get(0) instanceof Node) ? (List<Node>) l : List.of();
    }
}
