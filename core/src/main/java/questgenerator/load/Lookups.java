package questgenerator.load;

/**
 * What the game side can tell the loader. Every method may answer null for "don't know", and the check that
 * needs it is skipped.
 */
public interface Lookups {

    /** The translated text of a key in the content mod's language files, or null if it has none. */
    default String text(String key) {
        return null;
    }

    /** Whether text lookups work at all; when false, {@code missing_text} isn't checked. */
    default boolean hasText() {
        return false;
    }

    /** Whether a kit is marked {@code reissuable: true} in its Generous Operator catalog; null if unknown. */
    default Boolean kitReissuable(String kitId) {
        return null;
    }

    Lookups NONE = new Lookups() {};
}
