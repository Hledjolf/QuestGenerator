package questgenerator.check;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import questgenerator.model.Binding;
import questgenerator.model.Quest;

/**
 * Why a loaded quest is dormant on this server (quest-format.md, section 12): listed, never offered, with one log
 * line. Dormancy is decided at run time, because it depends on the game and the mods installed.
 */
public final class Dormancy {
    private Dormancy() {}

    /**
     * @param bindings the quest's bindings by game name
     * @param game     the running game's name ({@code hytale})
     * @param engines  the engines installed: {@code effects} (BuffEffects),
     *                 {@code places} (Hal's Mapper, wired)
     * @return the reasons, in plain words; empty when the quest can run
     */
    public static List<String> reasons(Quest q, Map<String, Binding> bindings, String game, Set<String> engines) {
        List<String> out = new ArrayList<>();
        if (!q.things().isEmpty() && (bindings == null || !bindings.containsKey(game))) {
            out.add("no binding for " + game);
        }
        for (String e : q.engines()) {
            if (!"rewards".equals(e) && !engines.contains(e)) out.add("needs BuffEffects, which isn't installed");
        }
        // A place only Hal's Mapper can find, and not optional (6.2): no Hal's Mapper, no quest.
        if (!engines.contains("places")) {
            for (Map.Entry<String, questgenerator.model.Node> a : q.aliases().entrySet()) {
                String anchor = a.getValue().text("anchor");
                boolean found = "site".equals(anchor) || "prefab".equals(anchor) || "nearest".equals(anchor)
                        || ("route".equals(a.getValue().type()) && "halsmapper".equals(a.getValue().text("fill")));
                if (found && !a.getValue().flag("optional")) out.add("alias \"" + a.getKey() + "\" needs Hal's Mapper, which isn't installed");
            }
        }
        return out;
    }
}
