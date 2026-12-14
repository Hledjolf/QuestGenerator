package questgenerator.load;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import questgenerator.model.Condition;
import questgenerator.model.Count;
import questgenerator.model.Node;

/**
 * Reads the parts shared by quests and dialogue: conditions (section 11), actions (8) and objectives (7.2).
 * Names they use are recorded in the {@link Reading} and checked later.
 */
final class Parts {
    private Parts() {}

    /** The widest {@code near} (11.2). */
    static final long NEAR_MOST = 128;

    /** Actions that load but aren't carried out yet (section 12, {@code not_built}). */
    static final Set<String> NOT_BUILT = Set.of("hytale.change_reputation");

    static final String[] OPS = {"eq", "ne", "lt", "le", "gt", "ge"};

    /** CommandDeck's shared condition types (commanddeck.conditions 1.1, and {@code block} of 1.2, CommandDeck 1.4.0), checked by its library. */
    static final Set<String> SHARED_CONDITIONS = Set.of("item_count", "stat", "health", "time_of_day", "distance",
            "in_area", "counter", "player_online", "is_night", "weather", "zone", "in_fluid", "near_fluid",
            "near_entity", "wielding", "wearing", "game_mode", "movement", "out_of_combat", "alive", "is_player",
            "has_permission", "light_level", "players_online", "block");

    /** Section 13. {@code place} and {@code break} are defined in 7.2; {@code affect} and {@code offer} left the draft at 1.0. */
    static final Set<String> RESERVED_OBJECTIVES = Set.of("deliver_player", "use_item_on", "escort", "race", "carry",
            "hold", "world_state", "travel", "catch", "heal", "affect", "offer");

    static final Set<String> RESERVED_ACTIONS = Set.of("react", "follow", "steal", "truce", "movement", "name", "combine", "count");

    /** Section 13, "for the targets". */
    static final Set<String> RESERVED_CONDITIONS = Set.of("seen_by");

    private static final Set<String> NPC = Set.of("npc");
    private static final Set<String> AREA = Set.of("area");
    private static final Set<String> LOCATION = Set.of("location");
    private static final Set<String> ANY_ALIAS = Set.of("npc", "location", "area", "player", "route");
    private static final Set<String> PLACED = Set.of("npc", "location");
    private static final Set<String> ITEMISH = Set.of("item", "items");
    private static final Set<String> BLOCK = Set.of("block");
    private static final Set<String> SUBJECTS = Set.of("npc", "player");
    private static final Set<String> NONE = Set.of();
    /** Aliases that have a position. */
    private static final Set<String> WHERE = Set.of("npc", "location", "area", "player");

    /** Where an action list is, which decides whether {@code this} may be used. */
    enum Place {
        SETUP, CLEANUP, STEP, ON_EACH, ON_PICKUP, OPTION, ENTRY, DIALOGUE;

        boolean thisOk() {
            return this == ON_EACH || this == OPTION;
        }
    }

    /** State shared while reading one quest: the spawn groups and objective ids it declares. */
    static final class Declared {
        final Map<String, String> spawns = new LinkedHashMap<>();
        final Map<String, String> objectives = new LinkedHashMap<>();
    }

    // ---- conditions ---------------------------------------------------------------------------------------

    static Condition condition(Object v, String where, Reading r) {
        Ctx c = Ctx.of(v, where, r, "a condition");
        if (c == null) return null;
        String type = c.str("type", true);
        if (type == null) {
            c.takeRest();
            return null;
        }
        String hint = c.textKey("hint", false);
        subject(c, type);
        List<Condition> of = new ArrayList<>();
        switch (type) {
            case "all", "any" -> {
                Object list = c.raw("of");
                if (list instanceof List<?> l && !l.isEmpty()) {
                    for (int k = 0; k < l.size(); k++) {
                        Condition child = condition(l.get(k), Ctx.child(c.at("of"), k), r);
                        if (child != null) of.add(child);
                    }
                } else {
                    c.invalid("of", "\"" + type + "\" takes \"of\": a list of at least one condition");
                }
            }
            case "not" -> {
                Object one = c.raw("of");
                if (one instanceof List) c.invalid("of", "\"not\" takes one condition in \"of\", not a list");
                else if (one == null) c.invalid(null, "\"not\" needs \"of\"");
                else {
                    Condition child = condition(one, c.at("of"), r);
                    if (child != null) of.add(child);
                }
            }
            case "step" -> {
                if (c.has("quest")) {
                    String q = c.contentId("quest", true);
                    String step = c.id("step", true);
                    if (q != null && step != null) c.refAt(Reading.RefKind.QUEST_STEP, q, c.at("quest"), NONE, step);
                } else {
                    c.raw("quest");
                    c.ref(Reading.RefKind.STEP, "step", true, NONE);
                }
                c.choice("is", null, "active", "complete", "failed", "ended");
            }
            case "fact" -> {
                String fact = c.ref(Reading.RefKind.FACT, "fact", true, NONE);
                String op = c.choice("op", null, OPS);
                Object value = c.raw("value");
                if (!c.has("value")) {
                    c.invalid(null, "\"value\" is required here");
                } else if (value instanceof Map) {
                    Ctx other = Ctx.of(value, c.at("value"), r, "\"value\"");
                    String f2 = other.ref(Reading.RefKind.FACT, "fact", true, NONE);
                    other.finish();
                    if (f2 != null) {
                        c.values.put("value_fact", f2);
                        if (fact != null) r.refs.add(new Reading.Ref(Reading.RefKind.FACT, fact, c.at("fact"), Set.of("same:" + f2), op));
                    }
                } else {
                    c.values.put("value", value);
                    if (fact != null) r.refs.add(new Reading.Ref(Reading.RefKind.FACT, fact, c.at("value"), NONE, new Reading.FactValue(value)));
                    if (fact != null && op != null && !"eq".equals(op) && !"ne".equals(op)) {
                        r.refs.add(new Reading.Ref(Reading.RefKind.FACT, fact, c.at("op"), Set.of("number"), null));
                    }
                }
            }
            case "quest" -> {
                String q = c.contentId("quest", true);
                if (q != null) c.refAt(Reading.RefKind.QUEST, q, c.at("quest"), NONE, null);
                c.choice("is", null, "active", "complete", "failed", "never", "available");
            }
            case "near" -> {
                // 1.1: a location alias, or a place another mod registers (its qualified name).
                if (c.map.get("at") instanceof String s && s.indexOf('/') >= 0) c.contentId("at", true);
                else c.ref(Reading.RefKind.ALIAS, "at", true, LOCATION);
                Long within = c.whole("within", 8L, false, 1);
                if (within != null && within > NEAR_MOST) c.invalid("within", "\"within\" is at most " + NEAR_MOST + " blocks");
            }
            case "installed" -> {
                String mod = c.str("mod", true);
                if (mod != null && !Names.isModId(mod)) c.invalid("mod", "\"" + mod + "\" isn't a mod id (\"Hledjolf:HalsMapper\")");
            }
            case "export" -> {
                String q = c.contentId("quest", true);
                String f = c.id("fact", true);
                if (q != null && f != null) c.refAt(Reading.RefKind.EXPORT, q, c.at("fact"), NONE, f);
                c.choice("op", null, OPS);
                if (!c.has("value")) c.invalid(null, "\"value\" is required here");
                else c.values.put("value", c.raw("value"));
            }
            case "occasion" -> {
                c.contentId("occasion", true);
                c.choice("is", null, "active", "ended");
            }
            case "spawns_left" -> {
                c.refs(Reading.RefKind.ANY_SPAWNS, "spawns", true, NONE);
                c.choice("op", null, OPS);
                c.whole("value", null, true, 0);
            }
            case "time_up" -> { }
            case "timer_left" -> {
                c.ref(Reading.RefKind.STEP, "step", true, Set.of("timer"));
                c.choice("op", null, OPS);
                c.duration("value", true);
            }
            case "objective" -> {
                c.ref(Reading.RefKind.OBJECTIVE, "objective", true, NONE);
                c.choice("op", null, OPS);
                c.whole("value", null, true, 0);
            }
            case "entered" -> {
                c.ref(Reading.RefKind.ENTRY, "entry", true, NONE);
                c.bool("first", null);
            }
            case "chosen" -> {
                option(c, "option", null);
                c.choice("is", null, "chosen", "open", "closed");
            }
            case "filled" -> {
                c.ref(Reading.RefKind.ALIAS, "alias", true, NONE);
                if (c.has("by")) c.choice("by", null, "first", "otherwise");
                else c.raw("by");
            }
            case "held" -> {
                if (c.has("of")) {
                    Condition child = condition(c.raw("of"), c.at("of"), r);
                    if (child != null) of.add(child);
                } else {
                    c.invalid(null, "\"held\" needs \"of\": the condition that must hold");
                }
                c.duration("for", true);
            }
            default -> {
                if (RESERVED_CONDITIONS.contains(type)) {
                    c.invalid("type", "\"" + type + "\" is reserved for a later format (section 13)");
                } else if (!SHARED_CONDITIONS.contains(type) && type.indexOf('.') < 0) {
                    c.invalid("type", "\"" + type + "\" isn't a condition type: QuestGenerator's, CommandDeck's shared ones, or a namespaced one (\"mymod.type\")");
                }
                c.takeRest();
                c.values.remove("type");
                c.values.remove("hint");
                for (Map.Entry<String, Object> e : c.values.entrySet()) {
                    if (!"subject".equals(e.getKey())) aliasesIn(c, e.getValue(), c.at(e.getKey()));
                }
                return new Condition(type, List.of(), c.values, hint, where);
            }
        }
        c.values.remove("hint");
        c.finish();
        return new Condition(type, List.copyOf(of), c.values, hint, where);
    }

    /** The name in {@code { "alias": name }}, which stands for that alias's position; null when it isn't one. */
    static String aliasPosition(Object v) {
        return v instanceof Map<?, ?> m && m.size() == 1 && m.get("alias") instanceof String s ? s : null;
    }

    /** Records every alias another mod's condition gives as a position. */
    private static void aliasesIn(Ctx c, Object v, String where) {
        String alias = aliasPosition(v);
        if (alias != null) c.refAt(Reading.RefKind.ALIAS, alias, Ctx.child(where, "alias"), WHERE, null);
        else if (v instanceof Map<?, ?> m) m.forEach((k, x) -> aliasesIn(c, x, Ctx.child(where, String.valueOf(k))));
        else if (v instanceof List<?> l) {
            for (int k = 0; k < l.size(); k++) aliasesIn(c, l.get(k), Ctx.child(where, k));
        }
    }

    /**
     * {@code subject} (11.1): an {@code npc} or {@code player} alias, {@code this}, or CommandDeck's own forms. On a shared or
     * namespaced condition also {@code { "alias": name }}: the condition is asked about that place.
     */
    private static void subject(Ctx c, String type) {
        if (!c.has("subject")) return;
        Object s = c.raw("subject");
        String place = aliasPosition(s);
        if (place != null && (SHARED_CONDITIONS.contains(type) || type.indexOf('.') >= 0)) {
            c.refAt(Reading.RefKind.ALIAS, place, Ctx.child(c.at("subject"), "alias"), WHERE, null);
            c.values.put("subject", s);
            return;
        }
        if (!(s instanceof String name) || name.isEmpty()) {
            c.invalid("subject", "\"subject\" is an npc alias, \"this\", or a player name or placeholder");
            return;
        }
        c.values.put("subject", name);
        if ("this".equals(name)) {
            if (c.r.thisDepth == 0) c.invalid("subject", "\"this\" names the NPC or spawn involved, so it's only for \"on_each\" and an option's actions");
        } else if (c.r.inQuestScope() && Names.isLocalId(name)) {
            c.refAt(Reading.RefKind.ALIAS, name, c.at("subject"), SUBJECTS, null);
        }
    }

    /** An option reference: {@code <step>/<option>}, or a bare {@code <option>} within {@code step}. */
    static String option(Ctx c, String key, String step) {
        String s = c.str(key, true);
        if (s == null) return null;
        String full = optionRef(c.r, s, step, c.at(key));
        if (full != null) c.values.put(key, full);
        return full;
    }

    static String optionRef(Reading r, String s, String step, String where) {
        int slash = s.indexOf('/');
        String full;
        if (slash < 0) {
            if (step == null) {
                r.refuse(questgenerator.model.Problem.INVALID, where, "\"" + s + "\" names an option as \"<step>/<option>\"");
                return null;
            }
            full = step + "/" + s;
        } else {
            full = s;
        }
        int at = full.indexOf('/');
        if (!Names.isLocalId(full.substring(0, at)) || !Names.isLocalId(full.substring(at + 1))) {
            r.refuse(questgenerator.model.Problem.INVALID, where, "\"" + s + "\" isn't an option reference: \"<step>/<option>\", each a local id");
            return null;
        }
        if (!r.inQuestScope()) {
            r.refuse(questgenerator.model.Problem.INVALID, where, "names a quest's option, but this file isn't a quest (a dialogue names one with \"quest\")");
            return null;
        }
        r.refs.add(new Reading.Ref(Reading.RefKind.OPTION, full, where, NONE, null));
        return full;
    }

    static Condition condition(Ctx parent, String key, boolean required) {
        if (!parent.has(key)) {
            parent.raw(key);
            if (required) parent.invalid(null, "\"" + key + "\" is required here");
            return null;
        }
        Condition c = condition(parent.raw(key), parent.at(key), parent.r);
        if (c != null) parent.values.put(key, c);
        return c;
    }

    // ---- actions ------------------------------------------------------------------------------------------

    static List<Node> actions(Ctx parent, String key, Place place, Declared d) {
        List<Node> out = new ArrayList<>();
        if (place.thisOk()) parent.r.thisDepth++;
        try {
            for (Ctx a : parent.objList(key, false)) {
                Node n = action(a, place, d);
                if (n != null) out.add(n);
            }
        } finally {
            if (place.thisOk()) parent.r.thisDepth--;
        }
        parent.values.put(key, out);
        return out;
    }

    private static Node action(Ctx a, Place place, Declared d) {
        String does = a.str("do", true);
        if (does == null) {
            a.takeRest();
            return null;
        }
        String defaultTo = switch (does) {
            case "set", "add", "say", "message", "give", "take_items", "apply_effect", "remove_effect", "cure_effects", "start_quest",
                    "marker", "choose", "describe", "highlight", "hytale.change_reputation" -> "player";
            case "announce" -> "everyone";
            default -> null;
        };
        if (defaultTo != null) {
            a.choice("to", defaultTo, "player", "participants", "everyone");
            condition(a, "who", false);
        }
        condition(a, "if", false);
        boolean thisOk = place.thisOk();
        switch (does) {
            case "set" -> {
                String fact = a.ref(Reading.RefKind.FACT, "fact", true, Set.of("writable"));
                String which = a.oneOf("value", "roll");
                if ("value".equals(which)) {
                    Object v = a.raw("value");
                    a.values.put("value", v);
                    if (fact != null) a.r.refs.add(new Reading.Ref(Reading.RefKind.FACT, fact, a.at("value"), NONE, new Reading.FactValue(v)));
                } else if ("roll".equals(which)) {
                    a.count("roll", null, false);
                    if (fact != null) a.r.refs.add(new Reading.Ref(Reading.RefKind.FACT, fact, a.at("roll"), Set.of("number"), null));
                }
                a.raw("value");
                a.raw("roll");
            }
            case "add" -> {
                a.ref(Reading.RefKind.FACT, "fact", true, Set.of("number", "writable"));
                a.whole("by", null, true, -Names.MAX_WHOLE);
            }
            case "say" -> {
                Object npc = a.raw("npc");
                if ("this".equals(npc)) {
                    if (!thisOk) a.invalid("npc", "\"this\" names the NPC or spawn involved, so it's only for \"on_each\" and an option's actions");
                    a.values.put("npc", "this");
                } else {
                    a.ref(Reading.RefKind.ALIAS, "npc", true, NPC);
                }
                a.textKey("line", true);
                a.choice("channel", "chat", "chat", "overhead");
                a.whole("radius", 16L, false, 1);
            }
            case "message" -> {
                a.textKey("line", true);
                String style = a.choice("style", "chat", "chat", "popup", "title");
                String sub = a.textKey("subtitle", false);
                if (sub != null && "chat".equals(style)) a.invalid("subtitle", "\"subtitle\" goes with \"style\": \"popup\" or \"title\" (a banner)");
            }
            case "announce" -> a.textKey("line", true);
            case "give" -> {
                String which = a.oneOf("item", "kit");
                if ("item".equals(which)) a.ref(Reading.RefKind.QUEST_ITEM, "item", true, NONE);
                else if ("kit".equals(which)) a.contentId("kit", true);
                a.raw("item");
                a.raw("kit");
                giftData(a);
            }
            case "take_items" -> {
                a.ref(Reading.RefKind.THING, "thing", true, ITEMISH);
                a.choice("from", "all", "inventory", "worn", "all");
                Object count = a.raw("count");
                if (count == null || "all".equals(count)) a.values.put("count", "all");
                else a.whole("count", null, true, 1);
                Object into = a.raw("into");
                if (into == null || "destroy".equals(into)) a.values.put("into", "destroy");
                else a.ref(Reading.RefKind.ALIAS, "into", true, NPC);
            }
            case "apply_effect" -> {
                a.contentId("effect", true);
                a.duration("duration", false);
                Object s = a.raw("strength");
                if (s != null) {
                    if (s instanceof Long || s instanceof Double) a.values.put("strength", s);
                    else a.invalid("strength", "\"strength\" is a number");
                }
                a.bool("ends_with_quest", false);
                a.bool("ends_with_step", false);
            }
            case "cure_effects" -> {
                // 2026-11-13: cures through BuffEffects by cure tag and/or effect id, any source's applications.
                if (!a.has("tags") && !a.has("effects")) a.invalid(null, "\"cure_effects\" needs \"tags\", \"effects\" or both");
                a.idList("tags", false, false);
                a.idList("effects", false, true);
            }
            case "remove_effect" -> {
                String which = a.oneOf("effect", "from_quest");
                if ("effect".equals(which)) a.contentId("effect", true);
                else if ("from_quest".equals(which) && !Boolean.TRUE.equals(a.bool("from_quest", null))) {
                    a.invalid("from_quest", "\"from_quest\" is true when used");
                }
                a.raw("effect");
                a.raw("from_quest");
            }
            case "spawn_items" -> {
                declareSpawn(a, d, "item");
                a.ref(Reading.RefKind.THING, "thing", true, Set.of("item"));
                a.count("count", null, false);
                a.ref(Reading.RefKind.ALIAS, "in", true, AREA);
                a.choice("placement", "hidden-ground", "hidden-ground", "ground");
                a.choice("protect", "none", "none", "owner");
                actions(a, "on_pickup", Place.ON_PICKUP, d);
            }
            case "spawn_npcs" -> {
                declareSpawn(a, d, "npc");
                a.ref(Reading.RefKind.THING, "thing", true, NPC);
                a.count("count", null, false);
                if (a.has("at")) a.ref(Reading.RefKind.ALIAS, "at", true, PLACED);
                else a.raw("at");
                a.whole("within", 8L, false, 0);
                a.bool("unharmable", false);
                if (a.has("stay_in")) a.ref(Reading.RefKind.ALIAS, "stay_in", true, AREA);
                else a.raw("stay_in");
                a.whole("wander", 0L, false, 0);
            }
            case "despawn" -> {
                String which = a.oneOf("spawns", "alias", "this");
                if ("spawns".equals(which)) a.refs(Reading.RefKind.ANY_SPAWNS, "spawns", true, NONE);
                else if ("alias".equals(which)) a.ref(Reading.RefKind.ALIAS, "alias", true, NPC);
                else if ("this".equals(which)) {
                    if (!Boolean.TRUE.equals(a.bool("this", null))) a.invalid("this", "\"this\" is true when used");
                    if (!thisOk) a.invalid("this", "\"this\" names the spawn involved, so it's only for \"on_each\" and an option's actions");
                }
                a.raw("spawns");
                a.raw("alias");
                a.raw("this");
            }
            case "start_quest" -> {
                String q = a.contentId("quest", true);
                if (q != null) a.refAt(Reading.RefKind.QUEST, q, a.at("quest"), Set.of("start"), null);
                if (a.has("mode")) {
                    String mode = a.id("mode", true);
                    if (q != null && mode != null) a.refAt(Reading.RefKind.QUEST_MODE, q, a.at("mode"), NONE, mode);
                } else {
                    a.raw("mode");
                }
            }
            case "command" -> {
                for (String f : new String[] {"line", "undo"}) {
                    if ("undo".equals(f) && !a.has(f)) {
                        a.raw(f);
                        continue;
                    }
                    String line = a.str(f, true);
                    if (line == null) continue;
                    String bare = line.startsWith("/") ? line.substring(1) : line;
                    if (bare.trim().isEmpty() || line.indexOf('\n') >= 0) a.invalid(f, "\"" + f + "\" is one command, such as \"/time set day\"");
                    placeholders(a, line, a.at(f));
                }
                a.choice("as", "console", "console", "player");
            }
            case "run_macro" -> {
                a.str("macro", true);
                a.choice("as", "console", "console", "player");
            }
            case "marker" -> {
                a.ref(Reading.RefKind.ALIAS, "alias", true, ANY_ALIAS);
                a.choice("style", "vague", "exact", "vague");
                a.whole("radius", 32L, false, 1);
                a.choice("until", "step_end", "step_end", "quest_end");
            }
            case "end_quest" -> a.choice("as", null, "complete", "failed");
            case "choose" -> option(a, "option", null);
            case "close" -> {
                Object v = a.raw("options");
                if (v instanceof List<?> l && !l.isEmpty()) {
                    List<String> out = new ArrayList<>();
                    for (int k = 0; k < l.size(); k++) {
                        String where = Ctx.child(a.at("options"), k);
                        if (l.get(k) instanceof String s) {
                            String full = optionRef(a.r, s, null, where);
                            if (full != null) out.add(full);
                        } else {
                            a.r.refuse(questgenerator.model.Problem.INVALID, where, "an option is \"<step>/<option>\"");
                        }
                    }
                    a.values.put("options", out);
                } else {
                    a.invalid(v == null ? null : "options", "\"options\" is a list of at least one \"<step>/<option>\"");
                }
            }
            case "swap_role" -> {
                a.ref(Reading.RefKind.ALIAS, "alias", true, NPC);
                a.ref(Reading.RefKind.THING, "to", true, NPC);
                a.bool("restore", true);
            }
            case "describe" -> {
                a.ref(Reading.RefKind.ALIAS, "alias", true, LOCATION);
                a.choice("style", "riddle", "detailed", "terse", "riddle");
                a.bool("route", false);
                if (a.has("into")) a.ref(Reading.RefKind.FACT, "into", true, Set.of("text", "writable"));
                else a.raw("into");
            }
            case "place_block" -> {
                String which = a.oneOf("block", "mark_for");
                if ("block".equals(which)) a.ref(Reading.RefKind.THING, "block", true, BLOCK);
                else if ("mark_for".equals(which)) a.ref(Reading.RefKind.ALIAS, "mark_for", true, LOCATION);
                a.raw("block");
                a.raw("mark_for");
                a.ref(Reading.RefKind.ALIAS, "at", true, LOCATION);
                a.bool("bury", false);
                a.facing("facing");
                if (a.has("fill")) a.contentId("fill", true);
                else a.raw("fill");
                if (a.has("as")) a.ref(Reading.RefKind.ALIAS, "as", true, LOCATION);
                else a.raw("as");
            }
            case "highlight" -> {
                a.ref(Reading.RefKind.ALIAS, "alias", true, LOCATION);
                if (a.has("effect")) a.str("effect", true);
                else a.raw("effect");
                a.choice("until", "step_end", "step_end", "quest_end");
            }
            case "hytale.set_game_flag" -> {
                a.str("flag", true);
                if (a.has("raise")) {
                    a.notHere("level", "and \"raise\" can't both be given");
                    a.raw("level");
                    a.whole("raise", null, true, 1);
                } else {
                    a.raw("raise");
                    a.whole("level", 1L, false, 0);
                }
            }
            case "hytale.change_reputation" -> {
                a.str("group", true);
                a.whole("by", null, true, -Names.MAX_WHOLE);
            }
            default -> {
                if (RESERVED_ACTIONS.contains(does)) a.invalid("do", "\"" + does + "\" is reserved for a later format");
                else a.invalid("do", "\"" + does + "\" isn't an action");
                a.takeRest();
                return null;
            }
        }
        a.finish();
        a.values.remove("do");
        if (NOT_BUILT.contains(does)) {
            a.r.warn(questgenerator.model.Problem.NOT_BUILT, a.ptr, "\"" + does + "\" isn't carried out by this QuestGenerator yet: the quest runs, and the action is skipped");
        }
        return new Node(does, a.values, a.ptr);
    }

    /** The aliases a command line names ({@code {alias:<name>}}, {@code {alias:<name>.world}}). */
    private static void placeholders(Ctx a, String line, String where) {
        for (int k = line.indexOf("{alias:"); k >= 0; k = line.indexOf("{alias:", k + 1)) {
            int end = line.indexOf('}', k);
            String name = end < 0 ? "" : line.substring(k + 7, end);
            if (name.endsWith(".world")) name = name.substring(0, name.length() - 6);
            if (name.isEmpty()) a.r.refuse(questgenerator.model.Problem.INVALID, where, "an alias in a command is {alias:<name>} or {alias:<name>.world}");
            else a.refAt(Reading.RefKind.ALIAS, name, where, WHERE, null);
        }
    }

    /** {@code give}'s {@code data}: each value a text key or literal text, or {@code { "fact": name }}. */
    private static void giftData(Ctx a) {
        if (!a.has("data")) {
            a.raw("data");
            return;
        }
        Ctx data = a.obj("data", true);
        if (data == null) return;
        Map<String, Object> out = new LinkedHashMap<>();
        for (String k : data.map.keySet()) {
            Object v = data.raw(k);
            if (v instanceof String s && !s.isEmpty()) {
                out.put(k, s);
            } else if (v instanceof Map) {
                Ctx f = Ctx.of(v, data.at(k), a.r, "a data value");
                String fact = f.ref(Reading.RefKind.FACT, "fact", true, NONE);
                f.finish();
                if (fact != null) out.put(k, Map.of("fact", fact));
            } else {
                data.invalid(k, "each \"data\" value is text (a text key or literal text) or { \"fact\": name }");
            }
        }
        a.values.put("data", out);
    }

    private static void declareSpawn(Ctx a, Declared d, String kind) {
        String id = a.id("id", true);
        if (id == null) return;
        if (d == null) {
            a.invalid("do", "spawning belongs in a quest, not here");
        } else if (d.spawns.containsKey(id)) {
            a.invalid("id", "spawn group \"" + id + "\" is already declared at " + d.spawns.get(id).substring(d.spawns.get(id).indexOf(' ') + 1));
        } else {
            d.spawns.put(id, kind + " " + a.at("id"));
        }
    }

    // ---- objectives ---------------------------------------------------------------------------------------

    /**
     * An objective (7.2), or an option's {@code on} (7.4) when {@code option} is true, which also allows
     * {@code { "type": "picked" }}.
     */
    static Node objective(Ctx o, Declared d, boolean shared, boolean option) {
        String type = o.str("type", true);
        if (type == null) {
            o.takeRest();
            return null;
        }
        if ("picked".equals(type)) {
            if (!option) o.invalid("type", "\"picked\" is only an option's \"on\": the option is chosen by a \"choose\" action");
            o.finish();
            o.values.remove("type");
            return new Node(type, o.values, o.ptr);
        }
        String id = o.id("id", false);
        if (id != null) {
            if (d.objectives.containsKey(id)) o.invalid("id", "objective \"" + id + "\" is already declared at " + d.objectives.get(id));
            else d.objectives.put(id, o.at("id"));
        }
        boolean counts = !"reach".equals(type) && !"leave".equals(type) && !"discover".equals(type) && !"clear".equals(type) && !"wait".equals(type);
        if (counts) o.count("count", new Count.Whole(1), true);
        else o.notHere("count", "doesn't apply to \"" + type + "\"");
        if (!counts) o.raw("count");
        String countInto = o.ref(Reading.RefKind.FACT, "count_into", false, Set.of("number", "writable"));
        o.textKey("show", false);
        o.textKey("hint", false);
        Long board = o.whole("leaderboard", null, false, 1);
        if (board != null && !shared) o.invalid("leaderboard", "a leaderboard ranks the participants of a shared quest; this quest is personal");
        if (board != null && countInto == null) o.invalid("leaderboard", "a leaderboard ranks by \"count_into\", which this objective doesn't have");
        if (o.has("on_each")) actions(o, "on_each", Place.ON_EACH, d);
        else o.raw("on_each");
        switch (type) {
            case "find" -> o.refs(Reading.RefKind.ITEM_SPAWNS, "spawns", true, NONE);
            case "collect", "craft" -> o.ref(Reading.RefKind.THING, "thing", true, ITEMISH);
            case "turn_in" -> {
                o.ref(Reading.RefKind.THING, "thing", true, ITEMISH);
                o.ref(Reading.RefKind.ALIAS, "to", true, NPC);
                o.bool("keep", false);
            }
            case "use" -> {
                by(o, true);
                String which = o.oneOf("target", "spawns", "block");
                if ("target".equals(which)) o.ref(Reading.RefKind.ALIAS, "target", true, NPC);
                else if ("spawns".equals(which)) o.refs(Reading.RefKind.NPC_SPAWNS, "spawns", true, NONE);
                else if ("block".equals(which)) o.ref(Reading.RefKind.THING, "block", true, BLOCK);
                o.raw("target");
                o.raw("spawns");
                o.raw("block");
                if ("block".equals(which)) {
                    if (o.has("at")) {
                        o.ref(Reading.RefKind.ALIAS, "at", true, PLACED);
                        o.whole("within", 4L, false, 0);
                    } else {
                        o.notHere("within", "goes with \"at\"");
                        o.raw("at");
                        o.raw("within");
                    }
                } else {
                    o.notHere("at", "goes with \"block\"");
                    o.notHere("within", "goes with \"block\" and \"at\"");
                    o.raw("at");
                    o.raw("within");
                }
                holding(o);
            }
            case "talk" -> {
                o.ref(Reading.RefKind.ALIAS, "to", true, NPC);
                if (o.has("node")) {
                    String node = o.id("node", true);
                    if (node != null) o.refAt(Reading.RefKind.NODE, node, o.at("node"), NONE, null);
                } else {
                    o.raw("node");
                }
            }
            case "reach" -> {
                String which = o.oneOf("area", "at", "route");
                if ("area".equals(which)) {
                    o.ref(Reading.RefKind.ALIAS, "area", true, AREA);
                    o.notHere("within", "goes with \"at\" or \"route\", not \"area\"");
                } else if ("at".equals(which)) {
                    o.ref(Reading.RefKind.ALIAS, "at", true, PLACED);
                    o.whole("within", null, true, 1);
                } else if ("route".equals(which)) {
                    o.ref(Reading.RefKind.ALIAS, "route", true, Set.of("route"));
                    o.whole("within", null, true, 1);
                }
                if ("route".equals(which)) o.choice("order", "in_order", "in_order", "any");
                else o.notHere("order", "goes with \"route\"");
                o.raw("area");
                o.raw("at");
                o.raw("route");
                o.raw("within");
                o.raw("order");
            }
            case "kill" -> {
                String which = o.oneOf("thing", "alias", "spawns");
                if ("thing".equals(which)) o.ref(Reading.RefKind.THING, "thing", true, NPC);
                else if ("alias".equals(which)) o.ref(Reading.RefKind.ALIAS, "alias", true, NPC);
                else if ("spawns".equals(which)) o.refs(Reading.RefKind.NPC_SPAWNS, "spawns", true, NONE);
                o.raw("thing");
                o.raw("alias");
                o.raw("spawns");
                o.choice("credit", "participants", "participants", "last_hit");
                causes(o);
            }
            case "contribute" -> {
                if (!shared) o.invalid("type", "\"contribute\" is for shared quests; this quest is personal");
                o.ref(Reading.RefKind.THING, "thing", true, ITEMISH);
                o.ref(Reading.RefKind.FACT, "into", true, Set.of("number", "instance", "writable"));
                o.whole("min", 1L, false, 1);
                o.ref(Reading.RefKind.ALIAS, "to", true, NPC);
            }
            case "wait" -> {
                String which = o.oneOf("for", "until");
                if ("for".equals(which)) o.duration("for", true);
                else if ("until".equals(which)) condition(o, "until", true);
                o.raw("for");
                o.raw("until");
            }
            case "damage" -> {
                target(o);
                o.whole("amount", 1L, false, 1);
                causes(o);
            }
            case "speak" -> {
                Object p = o.raw("phrase");
                if (p instanceof String) {
                    o.textKey("phrase", true);
                } else if (p instanceof List<?> l && !l.isEmpty()) {
                    List<String> out = new ArrayList<>();
                    for (int k = 0; k < l.size(); k++) {
                        if (l.get(k) instanceof String s && !s.isEmpty()) {
                            out.add(s);
                            o.r.textKeys.putIfAbsent(s, Ctx.child(o.at("phrase"), k));
                        } else {
                            o.r.refuse(questgenerator.model.Problem.INVALID, Ctx.child(o.at("phrase"), k), "a phrase is a text key");
                        }
                    }
                    o.values.put("phrase", out);
                } else {
                    o.invalid(p == null ? null : "phrase", "\"phrase\" is a text key, or a list of them");
                }
                if (o.has("near")) o.ref(Reading.RefKind.ALIAS, "near", true, NPC);
                else {
                    o.raw("near");
                    o.notHere("within", "goes with \"near\"");
                }
                o.whole("within", 8L, false, 1);
                o.bool("contains", false);
            }
            case "break", "place" -> {
                o.ref(Reading.RefKind.THING, "block", true, BLOCK);
                where(o);
                if ("break".equals(type)) by(o, false);
                // 7.2, 2026-11-13: "as" records where the last one went ("near the fire you lit").
                if ("place".equals(type) && o.has("as")) o.ref(Reading.RefKind.ALIAS, "as", true, LOCATION);
            }
            case "die" -> {
                causes(o);
                if (o.has("by")) o.ref(Reading.RefKind.THING, "by", true, NPC);
                else o.raw("by");
            }
            case "discover" -> {
                String which = o.oneOf("zone", "instance");
                if (which != null) strings(o, which);
                o.raw("zone");
                o.raw("instance");
            }
            case "enter" -> {
                if (o.has("instance") && o.has("portal")) o.invalid(null, "takes \"instance\" or \"portal\", not both");
                if (o.has("instance")) strings(o, "instance");
                else o.raw("instance");
                if (o.has("portal")) strings(o, "portal");
                else o.raw("portal");
            }
            case "leave" -> o.ref(Reading.RefKind.ALIAS, "area", true, AREA);
            case "shoot" -> holding(o);
            case "cast" -> cast(o);
            case "clear" -> o.ref(Reading.RefKind.ALIAS, "at", true, LOCATION);
            case "perform" -> perform(o);
            case "event" -> event(o);
            default -> {
                if (RESERVED_OBJECTIVES.contains(type)) o.invalid("type", "\"" + type + "\" is reserved for a later format");
                else o.invalid("type", "\"" + type + "\" isn't an objective type");
                o.takeRest();
                return null;
            }
        }
        o.finish();
        o.values.remove("type");
        return new Node(type, o.values, o.ptr);
    }

    /** {@code by} on {@code use} and {@code break}. */
    private static void by(Ctx o, boolean use) {
        o.choice("by", "player", "player", "other", "anyone");
    }

    private static void holding(Ctx o) {
        if (o.has("holding")) o.ref(Reading.RefKind.THING, "holding", true, ITEMISH);
        else o.raw("holding");
    }

    /** {@code at} + {@code within}, or {@code area}, both optional ({@code break}, {@code place}). */
    private static void where(Ctx o) {
        if (o.has("at") && o.has("area")) o.invalid(null, "takes \"at\" or \"area\", not both");
        if (o.has("at")) {
            o.ref(Reading.RefKind.ALIAS, "at", true, PLACED);
            o.whole("within", 4L, false, 0);
        } else {
            o.raw("at");
            o.notHere("within", "goes with \"at\"");
            o.raw("within");
        }
        if (o.has("area")) o.ref(Reading.RefKind.ALIAS, "area", true, AREA);
        else o.raw("area");
    }

    /** {@code affect} and {@code damage}'s target: an npc alias, spawns, an npc thing, or {@code self}. */
    private static void target(Ctx o) {
        String which = o.oneOf("target", "spawns", "thing");
        if ("target".equals(which)) {
            if ("self".equals(o.map.get("target"))) {
                o.raw("target");
                o.values.put("target", "self");
            } else {
                o.ref(Reading.RefKind.ALIAS, "target", true, NPC);
            }
        } else if ("spawns".equals(which)) {
            o.refs(Reading.RefKind.NPC_SPAWNS, "spawns", true, NONE);
        } else if ("thing".equals(which)) {
            o.ref(Reading.RefKind.THING, "thing", true, NPC);
        }
        o.raw("target");
        o.raw("spawns");
        o.raw("thing");
    }

    /**
     * {@code cast} (1.1): exactly one of {@code spell} (an id or a list), {@code category} or {@code group}
     * (SpellCrafter's ids, opaque here); {@code vessel}; {@code target} (optional); {@code at} + {@code within};
     * {@code result}.
     */
    private static void cast(Ctx o) {
        String which = o.oneOf("spell", "category", "group");
        if (which != null) {
            Object v = o.map.get(which);
            if (v instanceof String s && !s.isEmpty()) {
                o.raw(which);
                o.values.put(which, List.of(s));
            } else {
                strings(o, which);
            }
        }
        o.raw("spell");
        o.raw("category");
        o.raw("group");
        if (o.has("vessel")) o.choice("vessel", null, "scroll", "potion", "wand");
        else o.raw("vessel");
        if (o.has("target") || o.has("spawns") || o.has("thing")) target(o);
        if (o.has("at")) {
            o.ref(Reading.RefKind.ALIAS, "at", true, LOCATION);
            o.whole("within", 8L, false, 1);
        } else {
            o.raw("at");
            o.notHere("within", "goes with \"at\"");
            o.raw("within");
        }
        o.choice("result", "cast", "cast", "fizzled", "any");
    }

    /** {@code perform} (1.2): a verb of CustomAffordances' on one block, written here or a rule another mod ships. */
    private static void perform(Ctx o) {
        String which = o.oneOf("verb", "rule");
        if ("verb".equals(which)) {
            o.id("verb", true);
            o.number("hold_seconds", null, 0, 30);
            o.textKey("message", false);
        } else if ("rule".equals(which)) {
            String rule = o.contentId("rule", true);
            if (rule != null && rule.indexOf('/') < 0) o.invalid("rule", "\"" + rule + "\" isn't a full rule id (\"Hledjolf:MyMod/search_desk\")");
            o.notHere("hold_seconds", "goes with \"verb\": a rule has its own");
            o.notHere("message", "goes with \"verb\": a rule has its own");
            o.notHere("alone", "goes with \"verb\": a rule says it itself");
        }
        for (String f : new String[] {"verb", "rule", "hold_seconds", "message"}) o.raw(f);
        o.bool("alone", false);
        String where = o.oneOf("at", "area");
        if (where == null) {
            o.raw("at");
            o.raw("area");
        } else if ("area".equals(where)) {
            // Any matching block in an area: no one block is named, so nothing can be lost or lit.
            o.ref(Reading.RefKind.ALIAS, "area", true, AREA);
            if (!o.has("block") && !o.has("family")) o.invalid(null, "\"area\" needs \"block\" or \"family\": which blocks in it count");
            o.notHere("if_destroyed", "goes with \"at\": an area names no one block to lose");
            o.notHere("if_lost", "goes with \"at\": an area names no one block to lose");
            for (String f : new String[] {"if_destroyed", "if_lost"}) o.raw(f);
            if (o.has("family")) o.id("family", true);
            else o.raw("family");
        } else {
            o.ref(Reading.RefKind.ALIAS, "at", true, LOCATION);
            o.notHere("family", "goes with \"area\"");
            o.raw("family");
            o.raw("area");
            o.choice("if_destroyed", "restore", "restore", "spill", "rebind", "protect");
            if (!o.has("if_lost")) o.r.warn(questgenerator.model.Problem.NO_FALLBACK, o.ptr, "\"if_lost\" isn't given, so the step fails if its block is lost for good: say fail, complete or skip");
            o.choice("if_lost", "fail", "fail", "complete", "skip");
        }
        if (o.has("block")) o.ref(Reading.RefKind.THING, "block", true, BLOCK);
        else o.raw("block");
    }

    /** {@code event} (1.2): another mod's report on CommandDeck's event bus, its fields matched. */
    private static void event(Ctx o) {
        String type = o.str("event", true);
        if (type != null && !isEventType(type)) o.invalid("event", "\"" + type + "\" isn't an event type (\"mymod.something_happened\")");
        o.choice("credit", "player", "player", "nearest", "participants");
        boolean place = false;
        if (o.has("match")) {
            Ctx m = o.obj("match", true);
            Map<String, Object> out = new LinkedHashMap<>();
            for (String k : m == null ? Set.<String>of() : m.map.keySet()) {
                Object v = m.raw(k);
                String alias = aliasPosition(v);
                if (alias != null) {
                    place = true;
                    o.refAt(Reading.RefKind.ALIAS, alias, Ctx.child(m.at(k), "alias"), WHERE, null);
                } else if (v instanceof String s && s.startsWith("{") && !"{player}".equals(s) && !"{owner}".equals(s)) {
                    m.invalid(k, "a match is \"{player}\", \"{owner}\", { \"alias\": name } or a plain value; found \"" + s + "\"");
                } else if (!(v instanceof String || v instanceof Long || v instanceof Double || v instanceof Boolean)) {
                    m.invalid(k, "a match is text, a number, true, false or { \"alias\": name }");
                }
                if (v != null) out.put(k, v);
            }
            if (m != null && out.isEmpty()) o.invalid("match", "\"match\" names at least one field");
            o.values.put("match", out);
        } else {
            o.raw("match");
        }
        if (place) o.whole("within", 1L, false, 0);
        else o.notHere("within", "goes with an alias in \"match\"");
        o.raw("within");
    }

    /** Lower-case words, digits and underscores, with at least one dot between them. */
    private static boolean isEventType(String s) {
        boolean dot = false;
        char before = '.';
        for (int k = 0; k < s.length(); k++) {
            char c = s.charAt(k);
            if (c == '.') {
                if (before == '.') return false;
                dot = true;
            } else if (!(c >= 'a' && c <= 'z' || c >= '0' && c <= '9' || c == '_')) {
                return false;
            }
            before = c;
        }
        return dot && before != '.';
    }

    /** {@code cause}: the game's own damage cause names, opaque here. */
    private static void causes(Ctx o) {
        if (o.has("cause")) strings(o, "cause");
        else o.raw("cause");
    }

    /** A non-empty list of non-empty strings, kept as written (game names). */
    private static void strings(Ctx o, String key) {
        Object v = o.raw(key);
        if (v instanceof List<?> l && !l.isEmpty()) {
            List<String> out = new ArrayList<>();
            for (Object e : l) {
                if (e instanceof String s && !s.isEmpty()) out.add(s);
            }
            if (out.size() == l.size()) {
                o.values.put(key, out);
                return;
            }
        }
        o.invalid(key, "\"" + key + "\" is a list of at least one name");
    }
}
