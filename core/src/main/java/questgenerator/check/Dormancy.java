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
                if (searched(a.getValue()) && needed(a.getValue())) out.add("alias \"" + a.getKey() + "\" needs Hal's Mapper, which isn't installed");
            }
        } else if (!engines.contains(LIVE_SPAWNERS)) {
            for (Map.Entry<String, questgenerator.model.Node> a : q.aliases().entrySet()) {
                if (spawner(a.getValue()) && needed(a.getValue())) out.add("alias \"" + a.getKey() + "\" needs " + SPAWNERS_MOD + " to find spawners");
            }
        }
        if (engines.contains("affordances") && !engines.contains(AFFORDANCE_AREAS) && byArea(q)) {
            out.add("a perform objective with \"area\" needs a newer CustomAffordances (capability within_area)");
        }
        return out;
    }

    /**
     * The engine CustomAffordances adds when it binds by area (capability {@code within_area}). Without it, a quest with
     * a {@code perform} over an area isn't offered: "Needs a newer CustomAffordances".
     */
    public static final String AFFORDANCE_AREAS = "affordance_areas";

    private static final String AREAS_MOD = "a newer CustomAffordances";

    /** Whether a {@code perform} objective binds an area. */
    private static boolean byArea(Quest q) {
        for (questgenerator.model.Node o : questgenerator.model.Walk.objectives(q)) {
            if ("perform".equals(o.type()) && o.text("area") != null) return true;
        }
        return false;
    }

    /**
     * The engine CustomAffordances adds when it binds a block with its own Use, a chest, door, coffin, bench or fire
     * (capability {@code bind_native_use}). Without it, a quest with a {@code perform} on such a block isn't offered.
     */
    public static final String AFFORDANCE_NATIVE_USE = "affordance_native_use";

    /** What a player is told such a quest needs. */
    public static final String NATIVE_USE_MOD = "a newer CustomAffordances";

    /**
     * The blocks with their own Use that a quest's {@code perform} objectives name: their {@code block} thing, or else
     * what the quest's {@code place_block} puts at their place. A block found by a search or matched by family can't be
     * told before the quest runs: a binding refused then is a loss, as {@code if_lost} says.
     *
     * @param binding the quest's binding for this game, or null
     * @param ownUse  whether a block id has its own Use here
     */
    public static Set<String> ownUseBlocks(Quest q, Binding binding, java.util.function.Predicate<String> ownUse) {
        Set<String> out = new java.util.TreeSet<>();
        if (binding == null) return out;
        Map<String, String> placedAt = new java.util.HashMap<>();
        for (questgenerator.model.Node a : questgenerator.model.Walk.actions(q)) {
            if ("place_block".equals(a.type()) && a.text("at") != null && a.text("block") != null) placedAt.putIfAbsent(a.text("at"), a.text("block"));
        }
        for (questgenerator.model.Node o : questgenerator.model.Walk.objectives(q)) {
            if (!"perform".equals(o.type())) continue;
            String thing = o.text("block") != null ? o.text("block") : placedAt.get(o.text("at"));
            Binding.ThingBinding b = thing == null ? null : binding.things().get(thing);
            if (b == null) continue;
            List<String> ids = new ArrayList<>();
            if (b.block() != null) ids.add(b.block());
            for (Binding.Match m : b.match() == null ? List.<Binding.Match>of() : b.match()) {
                if (m.block() != null) ids.add(m.block());
            }
            for (String id : ids) {
                if (ownUse.test(id)) out.add(id);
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

    /**
     * The engine a map provider adds when it finds spawners by itself. Without it, a nearest spawner is found only where
     * an operator has had them read in (Hal's Mapper 1.0.1 and older), so a quest that needs one isn't offered.
     */
    public static final String LIVE_SPAWNERS = "live_spawners";

    private static final String SPAWNERS_MOD = "Hal's Mapper 1.0.2 or later";

    /** Whether this alias looks for the nearest spawner. */
    private static boolean spawner(questgenerator.model.Node a) {
        return "nearest".equals(a.text("anchor")) && a.fields().get("nearest") instanceof Map<?, ?> n && "spawner".equals(n.get("kind"));
    }

    /** Whether the quest can't do without this search finding something. */
    private static boolean needed(questgenerator.model.Node a) {
        return !a.flag("optional") && a.fields().get("otherwise") == null;
    }

    private static String modOf(String engine) {
        return switch (engine) {
            case "effects" -> "BuffEffects";
            case "places" -> "Hal's Mapper";
            case "spells" -> "SpellCrafter";
            case "affordances" -> "CustomAffordances";
            case "deck_events" -> "CommandDeck 1.4";
            case "loot" -> "CommandDeck 1.4.1";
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
                if (searched(a) && needed(a)) out.add(modOf("places"));
            }
        } else if (!engines.contains(LIVE_SPAWNERS)) {
            for (questgenerator.model.Node a : q.aliases().values()) {
                if (spawner(a) && needed(a)) out.add(SPAWNERS_MOD);
            }
        }
        if (engines.contains("affordances") && !engines.contains(AFFORDANCE_AREAS) && byArea(q)) out.add(AREAS_MOD);
        return out;
    }
}
