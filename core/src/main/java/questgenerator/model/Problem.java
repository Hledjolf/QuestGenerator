package questgenerator.model;

/**
 * Something the loader or the validator found (quest-format.md, section 12).
 *
 * @param severity {@code REFUSED}: the quest (or giver, or dialogue) isn't loaded. {@code WARNING}: it loads, and
 *                 the author and operators are shown this
 * @param code     one of the codes in section 12 ({@code invalid}, {@code dead_end}, {@code missing_text}, ...)
 * @param file     the file it was found in
 * @param id       the quest, giver or dialogue id, or "" when the file has none yet
 * @param pointer  a JSON Pointer to the field ({@code /steps/1/objectives/0/spawns}); "" is the whole file
 * @param message  plain words for the author
 */
public record Problem(Severity severity, String code, String file, String id, String pointer, String message) {

    public enum Severity { REFUSED, WARNING }

    // Refusals.
    public static final String INVALID = "invalid";
    public static final String UNKNOWN_FIELD = "unknown_field";
    public static final String UNKNOWN_REF = "unknown_ref";
    public static final String UNBOUND_THING = "unbound_thing";
    public static final String DUPLICATE_BINDING = "duplicate_binding";
    public static final String UNREACHABLE = "unreachable";
    public static final String DEAD_END = "dead_end";
    public static final String LOST_ITEM = "lost_item";
    public static final String CYCLE = "cycle";
    public static final String NO_REFILL = "no_refill";
    public static final String UNKNOWN_MODE = "unknown_mode";

    // Warnings.
    public static final String INVISIBLE_BLOCKER = "invisible_blocker";
    public static final String MISSING_TEXT = "missing_text";
    public static final String ENGINE_NOT_LISTED = "engine_not_listed";
    public static final String EXCESSIVE = "excessive";
    public static final String TAKES_ITEMS = "takes_items";
    public static final String FORECLOSED = "foreclosed";
    public static final String SILENT_CLOSURE = "silent_closure";
    public static final String RETIRED_REFERENCE = "retired_reference";
    public static final String NOT_BUILT = "not_built";
    public static final String NO_FALLBACK = "no_fallback";
    public static final String DROP_UNUSED = "drop_unused";
    public static final String DROP_NEEDS_APPROVAL = "drop_needs_approval";

    public boolean refused() {
        return severity == Severity.REFUSED;
    }

    /** One line: {@code REFUSED dead_end quests/hunt.json easter-egg-hunt /steps/0: ...}. */
    public String line() {
        StringBuilder b = new StringBuilder();
        b.append(severity).append(' ').append(code).append(' ').append(file);
        if (!id.isEmpty()) b.append(' ').append(id);
        b.append(' ').append(pointer.isEmpty() ? "/" : pointer);
        return b.append(": ").append(message).toString();
    }

    @Override
    public String toString() {
        return line();
    }
}
