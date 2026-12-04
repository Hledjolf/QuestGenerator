package questgenerator.construct;

/**
 * How the constructor puts things into words: its sentence templates are text keys ({@code
 * questgenerator.constructor.*}) with numbered arguments, and game ids get their names. The adapter answers from
 * the game's language files; tests answer with the keys themselves.
 */
public interface Words {
    /** The key's text with {@code {0}}, {@code {1}}, ... filled in. */
    String say(String key, Object... args);

    /** An item's name ("Egg"), or the id. */
    default String item(String id) {
        return id;
    }

    /** An NPC role's name ("Kweebec"), or the id. */
    default String npc(String id) {
        return id;
    }

    /** A block's name ("Chest"), or the id. */
    default String block(String id) {
        return id;
    }

    /** Fills {@code {0}}, {@code {1}}, ... in a template. */
    static String fill(String template, Object... args) {
        String out = template;
        for (int i = 0; i < args.length; i++) out = out.replace("{" + i + "}", String.valueOf(args[i]));
        return out;
    }
}
