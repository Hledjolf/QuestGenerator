package questgenerator.model;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * One quest's game ids for one game (quest-format.md, section 4), from a binding file or inline in the quest.
 *
 * @param file   the file it came from (the quest's own file, for an inline binding)
 * @param inline true for {@code bindings.<game>} in the quest file
 */
public record Binding(String mod, String file, String quest, String game, Map<String, ThingBinding> things,
        Map<String, Place> places, boolean inline, String pointer) {

    /**
     * What fills one thing. One form is set: {@code item} or {@code pick} (an {@code item} thing), {@code block},
     * {@code npc}, or {@code match} (a set: {@code items}, a {@code block} set, or an {@code npc} description,
     * which may name the role to {@code spawn}).
     */
    public record ThingBinding(String item, List<Pick> pick, String block, String npc, List<Match> match,
            String spawn, String pointer) {

        /** The thing kinds this body can fill. */
        public Set<String> kinds() {
            if (item != null || pick != null) return Set.of("item");
            if (block != null) return Set.of("block");
            if (npc != null) return Set.of("npc");
            boolean items = false;
            boolean blocks = false;
            boolean npcs = false;
            for (Match m : match) {
                items |= m.item() != null;
                blocks |= m.block() != null;
                npcs |= m.npc() != null;
            }
            if (spawn != null) return npcs || !(items || blocks) ? Set.of("npc") : Set.of();
            int n = (items ? 1 : 0) + (blocks ? 1 : 0) + (npcs ? 1 : 0);
            if (n > 1) return Set.of();
            if (items) return Set.of("items");
            if (blocks) return Set.of("block");
            if (npcs) return Set.of("npc");
            return Set.of("items", "block", "npc"); // tags only
        }

        /** Whether it names exactly one role, so it can be swapped to (8, {@code swap_role}). */
        public boolean singleRole() {
            return npc != null;
        }
    }

    public record Pick(String item, long weight) {}

    /** One of an item id, block id, NPC role id or registry tag; the rest are null. */
    public record Match(String item, String block, String npc, String tag) {}

    public record Place(List<Double> at, String world) {}
}
