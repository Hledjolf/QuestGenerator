package questgenerator.construct;

import java.util.ArrayList;
import java.util.List;

/**
 * The ten kinds of step the constructor offers in 1.0.0 (constructor.md, section 3), and the fields each asks for.
 * The window generates a step's tab from its kind's fields, the way SpellCrafter's tab is generated from the effect.
 */
public enum StepKind {
    GOTO("goto", f("place", Type.PLACE), f("within", Type.WHOLE, 1, 64)),
    ROUTE("route", f("from", Type.PLACE), f("to", Type.PLACE), f("checkpoints", Type.BOOL), f("light", Type.BOOL)),
    FIND("find", f("item", Type.ITEM), f("count", Type.WHOLE, 1, 64), f("area", Type.AREA)),
    GATHER("gather", f("item", Type.ITEM), f("count", Type.WHOLE, 1, 999)),
    HAND_IN("hand_in", f("item", Type.ITEM), f("count", Type.WHOLE, 1, 999), f("npc", Type.NPC), f("place", Type.PLACE)),
    TALK("talk", f("npc", Type.NPC), f("place", Type.PLACE)),
    USE("use", f("block", Type.BLOCK), f("place", Type.PLACE), f("within", Type.WHOLE, 1, 64)),
    DEFEAT("defeat", f("npc", Type.NPC), f("count", Type.WHOLE, 1, 999)),
    TREASURE("treasure", f("place", Type.PLACE), f("hidden", Type.CHOICE, "open", "buried"), f("chest", Type.BLOCK)),
    WAIT("wait", f("seconds", Type.WHOLE, 5, 86400));

    /** What a field holds, which decides the control the window draws and the pick buttons it offers. */
    public enum Type { PLACE, AREA, ITEM, NPC, BLOCK, WHOLE, BOOL, CHOICE, TEXT }

    /** One field. {@code min}/{@code max} bound a whole number; {@code choices} list a choice's values. */
    public record Field(String name, Type type, long min, long max, List<String> choices) {}

    /** The fields every step has, after its kind's own (section 3, "Per step"). */
    public static final List<Field> COMMON = List.of(
            f("journal", Type.TEXT), f("hint", Type.TEXT), f("time_limit", Type.WHOLE, 0, 86400), f("reward", Type.TEXT));

    public final String id;
    public final List<Field> fields;

    StepKind(String id, Field... fields) {
        this.id = id;
        this.fields = List.of(fields);
    }

    /** The kind's own fields, then the common ones. */
    public List<Field> allFields() {
        List<Field> all = new ArrayList<>(fields);
        all.addAll(COMMON);
        return all;
    }

    public Field field(String name) {
        for (Field f : allFields()) {
            if (f.name().equals(name)) return f;
        }
        return null;
    }

    public static StepKind of(String id) {
        for (StepKind k : values()) {
            if (k.id.equals(id)) return k;
        }
        return null;
    }

    /** Whether a step of this kind needs Hal's Mapper whatever its places are. */
    public boolean needsMapper() {
        return this == ROUTE;
    }

    private static Field f(String name, Type type) {
        return new Field(name, type, 0, 0, List.of());
    }

    private static Field f(String name, Type type, long min, long max) {
        return new Field(name, type, min, max, List.of());
    }

    private static Field f(String name, Type type, String... choices) {
        return new Field(name, type, 0, 0, List.of(choices));
    }
}
