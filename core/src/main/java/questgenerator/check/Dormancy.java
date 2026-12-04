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
            if ("rewards".equals(e) || engines.contains(e)) continue;
            out.add("spells".equals(e) ? "needs SpellCrafter's casts, which this server doesn't have" : "needs " + modOf(e) + ", which isn't installed");
        }
        // A place only Hal's Mapper can find, and not optional (6.2): no Hal's Mapper, no quest.
        if (!engines.contains("places")) {
            for (Map.Entry<String, questgenerator.model.Node> a : q.aliases().entrySet()) {
                if (searched(a.getValue()) && !a.getValue().flag("optional")) out.add("alias \"" + a.getKey() + "\" needs Hal's Mapper, which isn't installed");
            }
        }
        return out;
    }

    /** Whether only Hal's Mapper can find this alias's place (6.2, 6.4). */
    private static boolean searched(questgenerator.model.Node a) {
        String anchor = a.text("anchor");
        return "site".equals(anchor) || "prefab".equals(anchor) || "nearest".equals(anchor)
                || ("route".equals(a.type()) && "halsmapper".equals(a.text("fill")));
    }

    private static String modOf(String engine) {
        return switch (engine) {
            case "effects" -> "BuffEffects";
            case "places" -> "Hal's Mapper";
            case "spells" -> "SpellCrafter";
            default -> engine;
        };
    }

    /** The names of the mods whose engines a quest can't run without here, for the player ("Needs Hal's Mapper"). */
    public static Set<String> needs(Quest q, Set<String> engines) {
        Set<String> out = new java.util.LinkedHashSet<>();
        for (String e : q.engines()) {
            if (!"rewards".equals(e) && !engines.contains(e)) out.add(modOf(e));
        }
        if (!engines.contains("places")) {
            for (questgenerator.model.Node a : q.aliases().values()) {
                if (searched(a) && !a.flag("optional")) out.add(modOf("places"));
            }
        }
        return out;
    }
}
