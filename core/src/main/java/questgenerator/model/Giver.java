package questgenerator.model;

import java.util.List;
import java.util.Map;

/**
 * A questgiver (quest-format.md, section 9).
 *
 * @param npc    the NPC role id, by game name
 * @param offers quest ids of the giver's own mod
 * @param place  where QuestGenerator puts one of its NPC if none exists (9): {@code none}, {@code spawn}
 *               (near world spawn on first load) or {@code prefab} (near the nearest prefab of {@code prefabKind})
 * @param name   the text key for the name over the NPC's head (9), or null for the role's own name key
 */
public record Giver(String mod, String file, String id, Map<String, String> npc, List<String> offers,
        String trigger, long radius, String pick, String dialogue, Duration cooldown, String place, String prefabKind,
        String name) {

    public Giver(String mod, String file, String id, Map<String, String> npc, List<String> offers,
            String trigger, long radius, String pick, String dialogue, Duration cooldown) {
        this(mod, file, id, npc, offers, trigger, radius, pick, dialogue, cooldown, "none", null, null);
    }

    public Giver(String mod, String file, String id, Map<String, String> npc, List<String> offers,
            String trigger, long radius, String pick, String dialogue, Duration cooldown, String place, String prefabKind) {
        this(mod, file, id, npc, offers, trigger, radius, pick, dialogue, cooldown, place, prefabKind, null);
    }

    public String fullId() {
        return mod + "/" + id;
    }
}
