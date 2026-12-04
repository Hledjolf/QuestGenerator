package questgenerator.load;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import questgenerator.model.Problem;

/** The state of reading one file: what it's found, and the names it uses, to check once everything is read. */
final class Reading {
    final String mod;
    final String file;
    /** Whether the file is a quest, so quest-local names (steps, facts, aliases) can be looked up. */
    final boolean inQuest;
    /** A dialogue's {@code quest} (section 10): its names are looked up in that quest. */
    String dialogueQuest;
    /** Above 0 while reading actions where {@code this} names the NPC or spawn involved. */
    int thisDepth;
    String id = "";
    final List<Problem> out = new ArrayList<>();
    final List<Ref> refs = new ArrayList<>();
    /** Every text key used, with where it was first used. */
    final Map<String, String> textKeys = new LinkedHashMap<>();

    Reading(String mod, String file, boolean inQuest) {
        this.mod = mod;
        this.file = file;
        this.inQuest = inQuest;
    }

    /** Whether quest-local names may be used: in a quest, or in a dialogue that names its quest. */
    boolean inQuestScope() {
        return inQuest || dialogueQuest != null;
    }

    void refuse(String code, String pointer, String message) {
        out.add(new Problem(Problem.Severity.REFUSED, code, file, id, pointer, message));
    }

    void warn(String code, String pointer, String message) {
        out.add(new Problem(Problem.Severity.WARNING, code, file, id, pointer, message));
    }

    boolean refused() {
        for (Problem p : out) {
            if (p.refused()) return true;
        }
        return false;
    }

    /** What a name refers to. */
    enum RefKind {
        FACT, ALIAS, THING, STEP, ITEM_SPAWNS, NPC_SPAWNS, ANY_SPAWNS, OBJECTIVE, QUEST_ITEM, OPTION, ENTRY,
        /** Resolved across the mod's files. */
        QUEST, EXPORT, DIALOGUE, NODE, PLACE, QUEST_STEP, QUEST_MODE;

        boolean questLocal() {
            return ordinal() < QUEST.ordinal();
        }
    }

    /**
     * A name used somewhere, checked once the file (or, for the later kinds, the mod) is read.
     *
     * @param kinds for ALIAS and THING, the kinds allowed; for FACT, constraints: {@code number}, {@code text},
     *              {@code player}, {@code shared} (instance or server scope), {@code instance}, {@code writable}
     *              (not the read-only {@code mode}); for STEP, {@code timer} (it has one); for QUEST, how it's used:
     *              {@code giver} (offered by one), {@code offer:<dialogue>}, {@code start} (by an action)
     * @param value for FACT: a value it's set to or compared with, to check against the fact's type; for EXPORT:
     *              the fact name; for QUEST_STEP: the step; for QUEST_MODE: the mode
     */
    record Ref(RefKind kind, String name, String pointer, Set<String> kinds, Object value) {}

    /** Marks a value that a fact is set to or compared with. */
    record FactValue(Object value) {}
}
