package questgenerator.load;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import questgenerator.check.Graphs;
import questgenerator.model.Binding;
import questgenerator.model.Condition;
import questgenerator.model.Node;
import questgenerator.model.Problem;
import questgenerator.model.Quest;
import questgenerator.model.Step;

/**
 * Reads a quest file (quest-format.md, section 3) and checks the names it uses within itself. Never throws for
 * bad input: what's wrong is in the {@link Reading}, and a quest with any refusal there isn't loaded.
 */
final class QuestReader {
    private QuestReader() {}

    static final Set<String> TYPES = Set.of("main", "side", "epic", "occasion", "daily");
    static final String WORLD_SPAWN = "world-spawn";
    static final String COUNTDOWN = "Hledjolf:QuestGenerator/countdown";

    private static final Set<String> NPC = Set.of("npc");
    private static final Set<String> PLACED = Set.of("npc", "location");
    private static final Set<String> LOCATION = Set.of("location");

    /** Reads the quest; null only when it has no usable id. The caller has read format, format_version and kind. */
    static Quest read(Ctx q) {
        Reading r = q.r;
        String id = q.id("id", true);
        if (id != null) r.id = id;
        String type = q.str("type", true);
        if (type != null && !TYPES.contains(type) && type.indexOf('.') < 0) {
            q.invalid("type", "\"" + type + "\" isn't a quest type: main, side, epic, occasion, daily, or your own namespaced one (\"mymod.holiday\")");
        }
        String title = q.textKey("title", true);
        String summary = q.textKey("summary", false);
        boolean silent = Boolean.TRUE.equals(q.bool("silent", false));
        String banners = q.choice("banners", "all", "all", "end", "none");
        Quest.Modes modes = modes(q.obj("modes", false));
        Long zone = q.whole("zone", null, false, 1);
        String band = q.has("band") ? q.choice("band", null, "errand", "standard", "hard", "boss") : null;
        q.raw("band");

        Quest.Scope scope = scope(q.obj("scope", true));
        boolean shared = scope.shared();
        Parts.Declared d = new Parts.Declared();
        Quest.Availability availability = availability(q.obj("availability", true), d, shared);
        Set<String> engines = engines(q);
        Quest.Showcase showcase = showcase(q, availability);
        boolean retired = Boolean.TRUE.equals(q.bool("retired", false));
        boolean restart = Boolean.TRUE.equals(q.bool("restart", true));

        Map<String, Quest.Thing> things = new LinkedHashMap<>();
        for (Map.Entry<String, Ctx> e : q.entries("things", "thing").entrySet()) {
            Ctx t = e.getValue();
            String kind = t.choice("kind", null, "item", "items", "block", "npc");
            t.finish();
            if (kind != null) things.put(e.getKey(), new Quest.Thing(e.getKey(), kind, t.ptr));
        }

        Map<String, Quest.QuestItem> items = new LinkedHashMap<>();
        for (Map.Entry<String, Ctx> e : q.entries("items", "quest item").entrySet()) {
            Ctx t = e.getValue();
            String kit = t.contentId("kit", true);
            String thing = t.ref(Reading.RefKind.THING, "thing", true, Set.of("item", "items"));
            Boolean bound = t.bool("bound", false);
            String reobtain = t.choice("reobtain", "reissue", "reissue", "source", "none");
            t.finish();
            items.put(e.getKey(), new Quest.QuestItem(e.getKey(), kit, thing, bound, reobtain, t.ptr));
        }

        Map<String, Quest.Fact> facts = new LinkedHashMap<>();
        for (Map.Entry<String, Ctx> e : q.entries("facts", "fact").entrySet()) {
            Quest.Fact f = fact(e.getKey(), e.getValue());
            if (f == null) continue;
            if (modes != null && Quest.MODE_FACT.equals(f.name())) {
                r.refuse(Problem.INVALID, f.pointer(), "\"mode\" is the read-only fact holding the quest's mode (3.7); call this fact something else");
                continue;
            }
            facts.put(e.getKey(), f);
        }

        Map<String, Node> aliases = new LinkedHashMap<>();
        for (Map.Entry<String, Ctx> e : q.entries("aliases", "alias").entrySet()) {
            Node a = alias(e.getValue(), shared);
            if (a != null) aliases.put(e.getKey(), a);
        }

        List<Node> setup = Parts.actions(q, "setup", Parts.Place.SETUP, d);
        List<Node> cleanup = Parts.actions(q, "cleanup", Parts.Place.CLEANUP, d);

        List<Step> steps = new ArrayList<>();
        Set<String> stepIds = new LinkedHashSet<>();
        List<Ctx> stepObjs = q.objList("steps", true);
        if (q.has("steps") && stepObjs.isEmpty()) q.invalid("steps", "a quest has at least one step");
        for (Ctx s : stepObjs) {
            Step st = step(s, d, shared);
            if (st == null) continue;
            if (!stepIds.add(st.id())) {
                r.refuse(Problem.INVALID, Ctx.child(st.pointer(), "id"), "two steps have the id \"" + st.id() + "\"");
                continue;
            }
            steps.add(st);
        }

        List<String> exports = q.refs(Reading.RefKind.FACT, "exports", false, Set.of());
        var timeLimit = q.duration("time_limit", false);

        Quest partial = new Quest(r.mod, r.file, id == null ? "" : id, type, title, summary, silent, banners, modes,
                zone == null ? 1 : zone, band, scope, availability, engines, things, items, facts, aliases, setup,
                cleanup, steps, exports == null ? List.of() : exports, timeLimit, Map.of(), showcase, retired, restart);
        if (!silent || partial.hasRewards()) {
            String why = silent ? "a silent quest that gives rewards needs it, for reward sizing" : "it's required here";
            if (zone == null && !q.has("zone")) q.invalid(null, "\"zone\" is missing: " + why);
            if (band == null && !q.has("band")) q.invalid(null, "\"band\" is missing: " + why);
        }

        Map<String, Binding> bindings = new LinkedHashMap<>();
        Ctx b = q.obj("bindings", false);
        if (b != null) {
            for (String game : b.map.keySet()) {
                if (!Names.isLocalId(game)) {
                    b.invalid(game, "\"" + game + "\" isn't a game name (hytale, necesse, ...)");
                    b.raw(game);
                    continue;
                }
                Ctx body = Ctx.of(b.raw(game), b.at(game), r, "a binding");
                if (body == null) continue;
                Binding bound = Bindings.body(body, r.mod, r.file, partial.id(), game, true);
                Bindings.check(bound, partial, r);
                bindings.put(game, bound);
            }
            b.finish();
        }
        q.finish();
        if (id == null) return null;

        Quest quest = new Quest(r.mod, r.file, id, type, title, summary, silent, banners, modes, partial.zone(), band, scope,
                availability, engines, things, items, facts, aliases, setup, cleanup, steps, partial.exports(),
                timeLimit, bindings, showcase, retired, restart);
        resolve(quest, d, r);
        aliasCycles(quest, r);
        return quest;
    }

    // ---- top-level parts ----------------------------------------------------------------------------------

    /** Section 3.8. A showcase quest is listed in the Showcase tab, so a player starts it there: by offer or command. */
    private static Quest.Showcase showcase(Ctx q, Quest.Availability availability) {
        Ctx s = q.obj("showcase", false);
        if (s == null) return null;
        String kind = s.choice("kind", null, Quest.Showcase.FIRST, Quest.Showcase.WHATS_NEW, Quest.Showcase.INTEGRATION);
        String version = null;
        if (Quest.Showcase.WHATS_NEW.equals(kind)) {
            version = s.str("version", true);
            if (version != null && !Quest.Showcase.isVersion(version)) {
                s.invalid("version", "\"version\" is the mod's version whose features it shows, such as \"1.1.0\"");
                version = null;
            }
        } else {
            s.notHere("version", "goes with \"kind\": \"whats_new\"");
            s.raw("version");
        }
        List<String> with = List.of();
        if (Quest.Showcase.INTEGRATION.equals(kind)) {
            with = partners(s);
        } else {
            s.notHere("with", "goes with \"kind\": \"integration\"");
            s.raw("with");
        }
        Long order = s.whole("order", 0L, false, -Names.MAX_WHOLE);
        String plan = null;
        if (s.has("plan")) plan = s.id("plan", true);
        else s.raw("plan");
        s.finish();
        String why = "a showcase quest is started from the Showcase tab, so its \"start\" is \"offer\" or \"command\", not ";
        if (availability.entries().isEmpty()) {
            String start = availability.start();
            if (start != null && !startsFromTab(start)) q.r.refuse(Problem.INVALID, "/availability/start", why + "\"" + start + "\"");
        }
        for (Quest.Entry e : availability.entries()) {
            if (!startsFromTab(e.start())) q.r.refuse(Problem.INVALID, Ctx.child(e.pointer(), "start"), why + "\"" + e.start() + "\"");
        }
        return kind == null ? null : new Quest.Showcase(kind, version, order == null ? 0 : order, with, plan);
    }

    /** The partner mods of an {@code integration} showcase quest: at least one, each once, never the quest's own mod. */
    private static List<String> partners(Ctx s) {
        Object v = s.raw("with");
        if (!(v instanceof List<?> l) || l.isEmpty()) {
            s.invalid(v == null ? null : "with", "an integration showcase quest names its partner mods in \"with\": a list of at least one mod id (\"Hledjolf:KnowItAll\")");
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (int k = 0; k < l.size(); k++) {
            String where = Ctx.child(s.at("with"), k);
            if (!(l.get(k) instanceof String mod) || !Names.isModId(mod)) {
                s.r.refuse(Problem.INVALID, where, "not a mod id (\"Hledjolf:KnowItAll\"): " + Ctx.describe(l.get(k)));
            } else if (mod.equalsIgnoreCase(s.r.mod)) {
                s.r.refuse(Problem.INVALID, where, "\"with\" names the other mods, not the quest's own");
            } else if (out.contains(mod)) {
                s.r.refuse(Problem.INVALID, where, mod + " is in \"with\" twice");
            } else {
                out.add(mod);
            }
        }
        return List.copyOf(out);
    }

    private static boolean startsFromTab(String start) {
        return "offer".equals(start) || "command".equals(start);
    }

    private static Quest.Modes modes(Ctx m) {
        if (m == null) return null;
        List<Quest.Mode> list = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        List<Ctx> entries = m.objList("list", true);
        if (m.has("list") && entries.isEmpty()) m.invalid("list", "\"list\" names at least one mode");
        for (Ctx e : entries) {
            String id = e.id("id", true);
            String title = e.textKey("title", true);
            Condition requires = Parts.condition(e, "requires", false);
            boolean available = !Boolean.FALSE.equals(e.bool("available", true));
            String note = e.textKey("note", false);
            e.finish();
            if (id == null) continue;
            if (!seen.add(id)) e.invalid("id", "two modes have the id \"" + id + "\"");
            else list.add(new Quest.Mode(id, title, requires, available, note));
        }
        String def = m.id("default", true);
        if (def != null && !seen.isEmpty() && !seen.contains(def)) {
            m.r.refuse(Problem.UNKNOWN_MODE, m.at("default"), "\"" + def + "\" isn't one of this quest's modes (" + String.join(", ", seen) + ")");
        }
        String chosenBy = m.choice("chosen_by", null, "template", "operator", "player");
        m.finish();
        return new Quest.Modes(List.copyOf(list), def, chosenBy);
    }

    /**
     * {@code exclude} (6.2: "the nearest village not yet sung at today"): a list of {@code location} alias
     * names, and/or {@code { "reached": true | "instance" | "today" | "ever" }} for the places this player has
     * reached: in this instance (the default), in this quest's instances begun this in-game day, or in any of them.
     * Kept as {@code exclude} (the names) and {@code exclude_reached} (the scope).
     */
    private static void exclude(Ctx a) {
        Object v = a.raw("exclude");
        if (v == null) return;
        if (!(v instanceof List<?> l) || l.isEmpty()) {
            a.invalid("exclude", "\"exclude\" is a list of location alias names and/or { \"reached\": true }");
            return;
        }
        List<String> names = new ArrayList<>();
        String reached = null;
        for (int k = 0; k < l.size(); k++) {
            Object e = l.get(k);
            String where = Ctx.child(a.at("exclude"), k);
            if (e instanceof String s) {
                names.add(s);
                a.refAt(Reading.RefKind.ALIAS, s, where, LOCATION_ONLY, null);
            } else if (e instanceof Map<?, ?> m && m.size() == 1 && m.containsKey("reached")) {
                Object r = m.get("reached");
                if (Boolean.TRUE.equals(r) || "instance".equals(r)) reached = "instance";
                else if ("today".equals(r) || "ever".equals(r)) reached = (String) r;
                else a.invalid("exclude", "\"reached\" is true, \"instance\", \"today\" or \"ever\"");
            } else {
                a.invalid("exclude", "each entry is a location alias name or { \"reached\": true | \"instance\" | \"today\" | \"ever\" }");
            }
        }
        a.values.put("exclude", names);
        if (reached != null) a.values.put("exclude_reached", reached);
    }

    private static final Set<String> LOCATION_ONLY = Set.of("location");

    private static Quest.Scope scope(Ctx s) {
        if (s == null) return new Quest.Scope("personal", null, "shared", null);
        String progress;
        if ("group".equals(s.raw("progress"))) {
            s.invalid("progress", "\"group\" is reserved for a later format (section 13)");
            progress = "personal";
        } else {
            progress = s.choice("progress", "personal", "personal", "shared");
        }
        boolean shared = "shared".equals(progress);
        String finish = null;
        String join = null;
        if (shared) {
            finish = s.choice("finish", "each", "first", "each", "collective", "top");
            join = s.choice("join", "all-online", "all-online", "opt-in");
        } else {
            s.notHere("finish", "is for shared quests; this one is personal");
            s.notHere("join", "is for shared quests; this one is personal");
            s.raw("finish");
            s.raw("join");
        }
        String setup = s.choice("setup", "shared", "shared", "per-player");
        s.finish();
        return new Quest.Scope(progress, finish, setup, join);
    }

    private static Quest.Availability availability(Ctx a, Parts.Declared d, boolean shared) {
        if (a == null) return new Quest.Availability("command", null, null, "once", null, null, 1, List.of());
        String start = null;
        List<Quest.Entry> entries = new ArrayList<>();
        if (a.has("entries")) {
            if (a.has("start")) a.invalid("start", "\"start\" and \"entries\" can't both be given: with entries, each way in has its own start");
            a.raw("start");
            Set<String> ids = new LinkedHashSet<>();
            List<Ctx> list = a.objList("entries", true);
            if (list.isEmpty()) a.invalid("entries", "\"entries\" lists at least one way in");
            for (Ctx e : list) {
                Quest.Entry entry = entry(e, d, shared);
                if (entry == null) continue;
                if (!ids.add(entry.id())) e.invalid("id", "two entries have the id \"" + entry.id() + "\"");
                else entries.add(entry);
            }
        } else {
            start = a.choice("start", "command", "auto", "giver", "command", "offer");
            a.raw("entries");
        }
        String occasion = a.contentId("occasion", false);
        Condition requires = Parts.condition(a, "requires", false);
        String repeat = a.choice("repeat", "once", "once", "per-occurrence", "daily", "always");
        var cooldown = a.duration("cooldown", false);
        if (cooldown != null && !"always".equals(repeat)) a.invalid("cooldown", "\"cooldown\" goes with \"repeat\": \"always\"");
        if ("per-occurrence".equals(repeat) && occasion == null) a.invalid("repeat", "\"per-occurrence\" needs an \"occasion\"");
        var manual = a.duration("manual_time_limit", false);
        Long weight = a.whole("offer_weight", 1L, false, 1);
        a.finish();
        return new Quest.Availability(start, occasion, requires, repeat, cooldown, manual, weight == null ? 1 : weight,
                List.copyOf(entries));
    }

    private static Quest.Entry entry(Ctx e, Parts.Declared d, boolean shared) {
        String id = e.id("id", true);
        String start = e.choice("start", null, "auto", "giver", "command", "trigger", "offer");
        Node on = null;
        if ("trigger".equals(start)) {
            Ctx o = e.obj("on", true);
            if (o != null) on = Parts.objective(o, d, shared, false);
            if (on != null && "perform".equals(on.type())) e.invalid("on", "a \"perform\" needs its block, and a quest's places aren't known before it starts");
            if (on != null && "event".equals(on.type()) && !"player".equals(on.text("credit"))) e.invalid("on", "a trigger starts the quest for the event's own player, so its \"credit\" is \"player\"");
        } else {
            e.notHere("on", "goes with \"start\": \"trigger\"");
            e.raw("on");
        }
        Condition requires = Parts.condition(e, "requires", false);
        List<Node> actions = Parts.actions(e, "actions", Parts.Place.ENTRY, d);
        e.finish();
        return id == null || start == null ? null : new Quest.Entry(id, start, on, requires, actions, e.ptr);
    }

    /** Section 3.3. */
    private static final List<String> ENGINES = List.of("rewards", "effects", "spells", "affordances", "deck_events", "loot");

    private static Set<String> engines(Ctx q) {
        Set<String> out = new LinkedHashSet<>();
        Object v = q.raw("engines");
        if (v == null) return out;
        if (!(v instanceof List<?> l)) {
            q.invalid("engines", "\"engines\" is a list of " + ENGINES);
            return out;
        }
        for (int k = 0; k < l.size(); k++) {
            Object e = l.get(k);
            if (e instanceof String s && ENGINES.contains(s) && out.add(s)) continue;
            q.r.refuse(Problem.INVALID, Ctx.child(q.at("engines"), k), "each engine is one of " + ENGINES + ", listed once; found " + Ctx.describe(e));
        }
        return out;
    }

    private static Quest.Fact fact(String name, Ctx f) {
        String type = f.choice("type", null, "flag", "number", "text");
        String scope = f.choice("scope", "player", "player", "instance", "server", "player_quest");
        Object def;
        if (f.has("default")) {
            def = f.raw("default");
            if (type != null && !fits(type, def)) f.invalid("default", "a " + type + " fact's default can't be " + Ctx.describe(def));
        } else {
            f.raw("default");
            def = type == null ? null : switch (type) {
                case "flag" -> Boolean.FALSE;
                case "number" -> 0L;
                default -> "";
            };
        }
        f.finish();
        return type == null ? null : new Quest.Fact(name, type, scope, def, f.ptr);
    }

    /** Whether a value fits a fact type. */
    static boolean fits(String type, Object v) {
        return switch (type) {
            case "flag" -> v instanceof Boolean;
            case "number" -> v instanceof Long n && Math.abs(n) <= Names.MAX_WHOLE;
            default -> v instanceof String;
        };
    }

    private static Node alias(Ctx a, boolean shared) {
        String kind = a.str("kind", true);
        if (kind == null) {
            a.takeRest();
            return null;
        }
        switch (kind) {
            case "npc" -> {
                a.ref(Reading.RefKind.THING, "thing", true, NPC);
                String fill = a.choice("fill", "spawn", "spawn", "giver", "nearest");
                Object at = a.raw("at");
                if (at == null || WORLD_SPAWN.equals(at)) a.values.put("at", WORLD_SPAWN);
                else a.ref(Reading.RefKind.ALIAS, "at", true, LOCATION);
                a.whole("within", 16L, false, 1);
                a.whole("wander", 0L, false, 0);
                a.bool("unharmable", false);
                if (a.has("refill")) {
                    String refill = a.choice("refill", null, "respawn-home", "pick-another", "fail-quest");
                    if ("pick-another".equals(refill) && !"nearest".equals(fill)) a.invalid("refill", "\"pick-another\" goes with \"fill\": \"nearest\"");
                } else {
                    a.raw("refill");
                    a.r.refuse(Problem.NO_REFILL, a.ptr, "an npc alias says what happens if its NPC dies or vanishes: \"refill\" is respawn-home, pick-another or fail-quest");
                }
                a.bool("despawn", "spawn".equals(fill));
                if ("nearest".equals(fill)) a.bool("exclusive", true);
                else {
                    a.notHere("exclusive", "goes with \"fill\": \"nearest\"");
                    a.raw("exclusive");
                }
            }
            case "location" -> {
                String anchor = a.choice("anchor", WORLD_SPAWN, WORLD_SPAWN, "player", "alias", "place", "site", "prefab", "nearest");
                if ("alias".equals(anchor)) a.ref(Reading.RefKind.ALIAS, "of", true, PLACED);
                else a.notHere("of", "goes with \"anchor\": \"alias\"");
                if ("place".equals(anchor)) {
                    // A qualified name ("<mod id>/<name>") is a place another mod registers at run time (6.2).
                    String place = a.contentId("place", true);
                    if (place != null && place.indexOf('/') < 0) a.refAt(Reading.RefKind.PLACE, place, a.at("place"), Set.of(), null);
                    // Which world's, for a run that sends its players there; the run's own when it isn't said.
                    if (a.has("world")) {
                        if (place != null && place.indexOf('/') < 0) a.invalid("world", "\"world\" goes with another mod's place; the binding's own places say their world there");
                        else a.str("world", true);
                    }
                } else {
                    a.notHere("place", "goes with \"anchor\": \"place\"");
                    a.notHere("world", "goes with \"anchor\": \"place\"");
                }
                if ("site".equals(anchor)) {
                    Object site = a.raw("site");
                    if (site instanceof Map<?, ?> m && !m.isEmpty()) a.values.put("site", site);
                    else a.invalid(site == null ? null : "site", "\"site\" is Hal's Mapper's query: an object (its contract, halsmapper.places, defines the keys)");
                } else {
                    a.notHere("site", "goes with \"anchor\": \"site\"");
                }
                if ("prefab".equals(anchor)) {
                    Object p = a.raw("prefab");
                    List<String> kinds = new ArrayList<>();
                    if (p instanceof List<?> l) {
                        for (Object e : l) {
                            if (e instanceof String s && !s.isEmpty()) kinds.add(s);
                        }
                    }
                    if (kinds.isEmpty() || !(p instanceof List<?> l2) || kinds.size() != l2.size()) {
                        a.invalid(p == null ? null : "prefab", "\"prefab\" is a list of at least one prefab kind (\"Npc/Kweebec\")");
                    } else {
                        a.values.put("prefab", kinds);
                    }
                } else {
                    a.notHere("prefab", "goes with \"anchor\": \"prefab\"");
                }
                if ("nearest".equals(anchor)) {
                    Ctx n = a.obj("nearest", true);
                    if (n != null) {
                        n.choice("kind", null, "ore", "block", "fluid", "mob", "spawner");
                        n.takeRest();
                        a.values.put("nearest", n.values);
                    }
                } else {
                    a.notHere("nearest", "goes with \"anchor\": \"nearest\"");
                }
                if ("prefab".equals(anchor) || "nearest".equals(anchor)) {
                    exclude(a);
                } else {
                    a.notHere("exclude", "goes with \"anchor\": \"prefab\" or \"nearest\"");
                    a.raw("exclude");
                }
                boolean search = "site".equals(anchor) || "prefab".equals(anchor) || "nearest".equals(anchor);
                if (search) {
                    if (a.has("near")) a.ref(Reading.RefKind.ALIAS, "near", true, PLACED);
                    else if (shared) a.invalid(null, "a shared quest has no starting player to search from: give \"near\"");
                    a.bool("optional", false);
                } else {
                    a.notHere("near", "goes with \"anchor\": \"site\", \"prefab\" or \"nearest\"");
                    String placed = "place".equals(anchor) && a.raw("place") instanceof String s ? s : null;
                    if (placed != null && placed.indexOf('/') >= 0) a.bool("optional", false); // another mod's place (6.2)
                    else a.notHere("optional", "goes with an anchor found by Hal's Mapper (\"site\", \"prefab\" or \"nearest\") or another mod's place");
                    a.raw("optional");
                }
                if ("player".equals(anchor) && shared) a.invalid("anchor", "a shared quest has no starting player to anchor to");
                offset(a);
                boolean mayMiss = search || "place".equals(anchor) && a.map.get("place") instanceof String p && p.indexOf('/') >= 0;
                if (a.has("otherwise")) {
                    if (!mayMiss) a.invalid("otherwise", "\"otherwise\" goes with an anchor that may find nothing (\"site\", \"prefab\", \"nearest\" or another mod's place)");
                    if (Boolean.TRUE.equals(a.map.get("optional"))) a.invalid("optional", "with \"otherwise\" the alias always fills, so it isn't optional");
                    Ctx o = a.obj("otherwise", true);
                    if (o != null) a.values.put("otherwise", otherwise(o, shared));
                } else {
                    a.raw("otherwise");
                }
                for (String f : new String[] {"of", "place", "world", "site", "prefab", "nearest", "near"}) a.raw(f);
                a.bool("movable", true);
            }
            case "area" -> {
                String shape = a.choice("shape", null, "sphere", "box", "cylinder");
                a.ref(Reading.RefKind.ALIAS, "centre", true, PLACED);
                boolean round = "sphere".equals(shape) || "cylinder".equals(shape);
                if (round) a.whole("radius", null, true, 1);
                else a.notHere("radius", "goes with a sphere or a cylinder");
                if ("cylinder".equals(shape)) a.whole("height", null, true, 1);
                else a.notHere("height", "goes with a cylinder");
                if ("box".equals(shape)) size(a);
                else a.notHere("size", "goes with a box");
                a.raw("radius");
                a.raw("height");
                a.raw("size");
            }
            case "route" -> route(a);
            case "player" -> {
                a.choice("who", null, "starter");
                if (shared) a.invalid("kind", "a shared quest has no starter, so it can't have a player alias");
            }
            case "item", "settlement" -> {
                a.invalid("kind", "alias kind \"" + kind + "\" is reserved for a later format");
                a.takeRest();
                return null;
            }
            default -> {
                a.invalid("kind", "\"" + kind + "\" isn't an alias kind: npc, location, area, route or player");
                a.takeRest();
                return null;
            }
        }
        a.finish();
        a.values.remove("kind");
        return new Node(kind, a.values, a.ptr);
    }

    /** A {@code location}'s second definition (1.2), used when the first finds nothing: one that needs no search. */
    private static Node otherwise(Ctx o, boolean shared) {
        String anchor = o.choice("anchor", WORLD_SPAWN, WORLD_SPAWN, "player", "alias", "place");
        if ("alias".equals(anchor)) o.ref(Reading.RefKind.ALIAS, "of", true, PLACED);
        else o.notHere("of", "goes with \"anchor\": \"alias\"");
        if ("place".equals(anchor)) {
            String place = o.id("place", true);
            if (place != null) o.refAt(Reading.RefKind.PLACE, place, o.at("place"), Set.of(), null);
        } else {
            o.notHere("place", "goes with \"anchor\": \"place\"");
        }
        if ("player".equals(anchor) && shared) o.invalid("anchor", "a shared quest has no starting player to anchor to");
        offset(o);
        o.raw("of");
        o.raw("place");
        o.finish();
        return new Node("location", o.values, o.ptr);
    }

    private static void route(Ctx a) {
        String fill = a.choice("fill", null, "halsmapper", "places", "aliases");
        if ("halsmapper".equals(fill)) {
            a.ref(Reading.RefKind.ALIAS, "from", true, PLACED);
            a.ref(Reading.RefKind.ALIAS, "to", true, PLACED);
            Object query = a.raw("query");
            if (query instanceof Map) a.values.put("query", query);
            else if (query != null) a.invalid("query", "\"query\" is Hal's Mapper's: an object");
        } else {
            for (String f : new String[] {"from", "to", "query"}) {
                a.notHere(f, "goes with \"fill\": \"halsmapper\"");
                a.raw(f);
            }
        }
        if ("places".equals(fill)) {
            List<String> places = a.idList("places", true, false);
            if (places != null) {
                for (int k = 0; k < places.size(); k++) a.refAt(Reading.RefKind.PLACE, places.get(k), Ctx.child(a.at("places"), k), Set.of(), null);
            }
        } else {
            a.notHere("places", "goes with \"fill\": \"places\"");
            a.raw("places");
        }
        if ("aliases".equals(fill)) a.refs(Reading.RefKind.ALIAS, "aliases", true, LOCATION);
        else {
            a.notHere("aliases", "goes with \"fill\": \"aliases\"");
            a.raw("aliases");
        }
        Long min = a.whole("min", 1L, false, 1);
        Long max = a.whole("max", 20L, false, 1);
        if (min != null && max != null && max < min) a.invalid("max", "\"max\" is below \"min\"");
        a.bool("optional", false);
    }

    private static void offset(Ctx a) {
        if (!a.has("offset")) {
            a.raw("offset");
            return;
        }
        Object v = a.raw("offset");
        if (v instanceof List<?> l && l.size() == 3) {
            List<Long> out = new ArrayList<>();
            for (Object e : l) {
                if (e instanceof Long n && Math.abs(n) <= Names.MAX_WHOLE) out.add(n);
            }
            if (out.size() == 3) {
                a.values.put("offset", out);
                return;
            }
        }
        a.invalid("offset", "\"offset\" is [x, y, z] in whole blocks");
    }

    private static void size(Ctx a) {
        Object v = a.raw("size");
        if (v instanceof List<?> l && (l.size() == 2 || l.size() == 3)) {
            List<Long> out = new ArrayList<>();
            for (Object e : l) {
                if (e instanceof Long n && n >= 1) out.add(n);
            }
            if (out.size() == l.size()) {
                a.values.put("size", out);
                return;
            }
        }
        a.invalid(v == null ? null : "size", "a box's \"size\" is a list of whole numbers of 1 or more, one per coordinate");
    }

    // ---- steps --------------------------------------------------------------------------------------------

    private static Step step(Ctx s, Parts.Declared d, boolean shared) {
        String id = s.id("id", true);
        Condition requires = Parts.condition(s, "requires", false);
        String terminal = s.choice("terminal", "", "complete", "failed");
        if (s.has("objectives") && s.has("choices")) s.invalid(null, "a step has \"objectives\" or \"choices\", not both");
        List<Node> objectives = new ArrayList<>();
        for (Ctx o : s.objList("objectives", false)) {
            Node n = Parts.objective(o, d, shared, false);
            if (n != null) objectives.add(n);
        }
        List<Step.Option> choices = new ArrayList<>();
        Set<String> optionIds = new LinkedHashSet<>();
        List<Ctx> optionObjs = s.objList("choices", false);
        if (s.has("choices") && optionObjs.isEmpty()) s.invalid("choices", "\"choices\" lists at least one option");
        for (Ctx o : optionObjs) {
            Step.Option opt = option(o, id, d, shared);
            if (opt == null) continue;
            if (!optionIds.add(opt.id())) o.invalid("id", "two options of this step have the id \"" + opt.id() + "\"");
            else choices.add(opt);
        }
        String pick = null;
        String chooseFor = null;
        if (s.has("choices")) {
            pick = s.choice("pick", "one", "one", "any");
            if (shared) chooseFor = s.choice("choose_for", "instance", "instance", "player");
            else {
                s.notHere("choose_for", "is for shared quests; this one is personal");
                s.raw("choose_for");
            }
        } else {
            s.notHere("pick", "goes with \"choices\"");
            s.notHere("choose_for", "goes with \"choices\"");
            s.raw("pick");
            s.raw("choose_for");
        }
        Long need = s.whole("need", 0L, false, 0);
        if (s.has("choices") && !"any".equals(pick)) s.notHere("need", "goes with \"objectives\", or with \"choices\" and \"pick\": \"any\"");
        int of = s.has("choices") ? choices.size() : objectives.size();
        if (need != null && need > of) s.invalid("need", "\"need\" is " + need + ", but the step has " + of + (s.has("choices") ? " options" : " objectives"));
        Condition completesOn = Parts.condition(s, "completes_on", false);
        Condition failsIf = Parts.condition(s, "fails_if", false);
        Step.Timer timer = timer(s.obj("timer", false));
        List<Node> onStart = Parts.actions(s, "on_start", Parts.Place.STEP, d);
        List<Node> onComplete = Parts.actions(s, "on_complete", Parts.Place.STEP, d);
        List<Node> onFail = Parts.actions(s, "on_fail", Parts.Place.STEP, d);
        List<Step.Reward> rewards = rewards(s, shared);
        String journal = s.textKey("journal", false);
        Boolean repeatable = s.bool("repeatable", false);
        List<String> replaces = s.idList("replaces", false, false);
        List<Node> drops = new ArrayList<>();
        for (Ctx x : s.objList("drops", false)) {
            Node n = drop(x);
            if (n != null) drops.add(n);
        }
        boolean isTerminal = !terminal.isEmpty();
        if (isTerminal) {
            for (String f : new String[] {"objectives", "choices", "need", "completes_on", "fails_if", "timer", "on_complete", "on_fail", "repeatable", "drops"}) {
                s.notHere(f, "has no use on a terminal step: it ends the quest the moment it's reached (its on_start and rewards run)");
            }
        }
        s.finish();
        if (id == null) return null;
        return new Step(id, requires, isTerminal ? terminal : null, objectives, List.copyOf(choices), pick, chooseFor,
                need == null ? 0 : need, completesOn, failsIf, timer, onStart, onComplete, onFail, rewards, journal,
                repeatable, replaces == null ? List.of() : replaces, List.copyOf(drops), s.ptr);
    }

    /** One of a step's {@code drops} (1.2): an item added to what some creatures, blocks or drop lists drop. */
    private static Node drop(Ctx x) {
        Ctx from = x.obj("from", true);
        String which = null;
        if (from != null) {
            which = from.oneOf("mobs", "blocks", "lists");
            if ("mobs".equals(which) || "blocks".equals(which)) {
                String thing = from.ref(Reading.RefKind.THING, which, true, Set.of("mobs".equals(which) ? "npc" : "block"));
                x.values.put("thing", thing);
            } else if ("lists".equals(which)) {
                Object v = from.raw("lists");
                List<String> ids = new ArrayList<>();
                if (v instanceof List<?> l) {
                    for (Object e : l) {
                        if (e instanceof String s && !s.isEmpty()) ids.add(s);
                    }
                }
                if (ids.isEmpty() || !(v instanceof List<?> l2) || ids.size() != l2.size()) from.invalid("lists", "\"lists\" is a list of at least one drop list id");
                x.values.put("ids", ids);
            }
            for (String f : new String[] {"mobs", "blocks", "lists"}) from.raw(f);
            from.finish();
        }
        x.values.put("from", which);
        x.ref(Reading.RefKind.THING, "item", true, Set.of("item"));
        long min = 1, max = 1;
        Object c = x.raw("count");
        if (c instanceof List<?> l && l.size() == 2 && l.get(0) instanceof Long a && l.get(1) instanceof Long b && a >= 1 && b >= a && b <= 64) {
            min = a;
            max = b;
        } else if (c != null) {
            x.invalid("count", "\"count\" is [min, max], whole numbers from 1 to 64");
        }
        x.values.put("min", min);
        x.values.put("max", max);
        x.number("chance", 1.0, 0, 1);
        x.finish();
        return which == null ? null : new Node("drop", x.values, x.ptr);
    }

    private static Step.Option option(Ctx o, String step, Parts.Declared d, boolean shared) {
        String id = o.id("id", true);
        Node on = null;
        Ctx onObj = o.obj("on", true);
        if (onObj != null) on = Parts.objective(onObj, d, shared, true);
        Condition requires = Parts.condition(o, "requires", false);
        String show = o.textKey("show", false);
        String hint = o.textKey("hint", false);
        Boolean hidden = o.bool("hidden", false);
        List<String> closes = new ArrayList<>();
        Object c = o.raw("closes");
        if (c instanceof List<?> l && !l.isEmpty()) {
            for (int k = 0; k < l.size(); k++) {
                String where = Ctx.child(o.at("closes"), k);
                if (l.get(k) instanceof String s) {
                    String full = step == null ? null : Parts.optionRef(o.r, s, step, where);
                    if (full != null) closes.add(full);
                } else {
                    o.r.refuse(Problem.INVALID, where, "an option is \"<option>\" in this step or \"<step>/<option>\"");
                }
            }
        } else if (c != null) {
            o.invalid("closes", "\"closes\" is a list of at least one option");
        }
        List<Node> actions = Parts.actions(o, "actions", Parts.Place.OPTION, d);
        List<Step.Reward> rewards = rewards(o, shared);
        String journal = o.textKey("journal", false);
        o.finish();
        if (id == null || on == null) return null;
        return new Step.Option(id, on, requires, show, hint, hidden, List.copyOf(closes), actions, rewards, journal, o.ptr);
    }

    private static List<Step.Reward> rewards(Ctx s, boolean shared) {
        List<Step.Reward> rewards = new ArrayList<>();
        for (Ctx rc : s.objList("rewards", false)) {
            Step.Reward rw = reward(rc, shared);
            if (rw != null) rewards.add(rw);
        }
        return rewards;
    }

    private static Step.Timer timer(Ctx t) {
        if (t == null) return null;
        var duration = t.duration("duration", true);
        String onExpire = t.choice("on_expire", "complete", "complete", "fail");
        String offline = t.choice("offline", "pause", "run", "pause", "fail");
        String display = t.choice("display", "objective", "objective", "effect", "none");
        String effect = null;
        if ("effect".equals(display)) {
            effect = t.has("effect") ? t.contentId("effect", true) : COUNTDOWN;
        } else {
            t.notHere("effect", "goes with \"display\": \"effect\"");
            t.raw("effect");
        }
        t.finish();
        return duration == null ? null : new Step.Timer(duration, onExpire, offline, display, effect);
    }

    private static Step.Reward reward(Ctx w, boolean shared) {
        List<String> kits = new ArrayList<>();
        String effect = null;
        questgenerator.model.Duration duration = null;
        Double strength = null;
        // A reward is a kit or a boon (7.3; boons.md section 3).
        String which = w.oneOf("kit", "effect");
        Object kit = w.raw("kit");
        if ("effect".equals(which)) {
            effect = w.contentId("effect", true);
            duration = w.duration("duration", false);
            Object s = w.raw("strength");
            if (s instanceof Long l) strength = l.doubleValue();
            else if (s instanceof Double x) strength = x;
            else if (s != null) w.invalid("strength", "\"strength\" is a number");
        } else if (which == null) {
            // oneOf has said what's missing.
        } else if (kit instanceof String) {
            String k = w.contentId("kit", true);
            if (k != null) kits.add(k);
        } else if (kit instanceof List) {
            List<String> l = w.idList("kit", true, true);
            if (l != null) kits.addAll(l);
        } else {
            w.invalid(kit == null ? null : "kit", "\"kit\" is a kit id, or a list of kit ids");
        }
        if (!"effect".equals(which)) {
            for (String f : new String[] {"duration", "strength"}) {
                w.notHere(f, "goes with \"effect\" (a boon)");
                w.raw(f);
            }
        }
        String to = w.choice("to", "all", "all", "top", "who");
        long n = 1;
        String tally = null;
        String ties = null;
        Condition who = null;
        if ("top".equals(to)) {
            if (!shared) w.invalid("to", "\"top\" ranks the participants of a shared quest; this quest is personal");
            Long nn = w.whole("n", 1L, false, 1);
            n = nn == null ? 1 : nn;
            tally = w.ref(Reading.RefKind.FACT, "tally", true, Set.of("number", "player"));
            ties = w.choice("ties", "all", "all", "none");
        } else {
            for (String f : new String[] {"n", "tally", "ties"}) {
                w.notHere(f, "goes with \"to\": \"top\"");
                w.raw(f);
            }
        }
        if ("who".equals(to)) {
            who = Parts.condition(w, "who", true);
        } else {
            w.notHere("who", "goes with \"to\": \"who\"");
            w.raw("who");
        }
        String reason = w.textKey("reason", true);
        w.finish();
        if (effect != null) return new Step.Reward(List.of(), to, n, tally, ties, who, reason, w.ptr, effect, duration, strength);
        return kits.isEmpty() ? null : new Step.Reward(List.copyOf(kits), to, n, tally, ties, who, reason, w.ptr);
    }

    // ---- names within the quest ---------------------------------------------------------------------------

    /**
     * Checks every quest-local name; leaves the names that need the mod's other files in {@code r.refs}. With a
     * null {@code d}, the names come from a dialogue that names this quest, which can't name spawn groups or
     * objective ids.
     */
    static void resolve(Quest q, Parts.Declared d, Reading r) {
        List<Reading.Ref> later = new ArrayList<>();
        for (Reading.Ref ref : r.refs) {
            switch (ref.kind()) {
                case FACT -> fact(q, ref, r);
                case ALIAS -> alias(q, ref, r);
                case THING -> {
                    Quest.Thing t = q.things().get(ref.name());
                    if (t == null) unknown(r, ref, "thing", "things");
                    else if (!ref.kinds().contains(t.kind())) {
                        r.refuse(Problem.INVALID, ref.pointer(), "\"" + ref.name() + "\" is " + article(t.kind()) + " thing; this needs " + either(ref.kinds()));
                    }
                }
                case STEP -> {
                    Step s = q.step(ref.name());
                    if (s == null) unknown(r, ref, "step", "steps");
                    else if (ref.kinds().contains("timer") && s.timer() == null) {
                        r.refuse(Problem.INVALID, ref.pointer(), "step \"" + ref.name() + "\" has no timer");
                    }
                }
                case OPTION -> {
                    String name = ref.name();
                    String step = name.substring(0, name.indexOf('/'));
                    Step s = q.step(step);
                    if (s == null) r.refuse(Problem.UNKNOWN_REF, ref.pointer(), "\"" + step + "\" isn't a step of this quest");
                    else if (s.option(name.substring(step.length() + 1)) == null) {
                        r.refuse(Problem.UNKNOWN_REF, ref.pointer(), "step \"" + step + "\" has no option \"" + name.substring(step.length() + 1) + "\"");
                    }
                }
                case ENTRY -> {
                    boolean found = false;
                    for (Quest.Entry e : q.availability().entries()) found |= e.id().equals(ref.name());
                    if (!found && !("start".equals(ref.name()) && q.availability().entries().isEmpty())) {
                        r.refuse(Problem.UNKNOWN_REF, ref.pointer(), "\"" + ref.name() + "\" isn't a way into this quest"
                                + (q.availability().entries().isEmpty() ? " (without \"entries\", its one way in is \"start\")" : " (see \"availability.entries\")"));
                    }
                }
                case ITEM_SPAWNS, NPC_SPAWNS, ANY_SPAWNS -> {
                    String decl = d == null ? null : d.spawns.get(ref.name());
                    if (decl == null) {
                        if (d == null) r.refuse(Problem.INVALID, ref.pointer(), "a dialogue can't name a quest's spawn groups");
                        else unknown(r, ref, "spawn group", "a spawn_items or spawn_npcs action");
                        continue;
                    }
                    String kind = decl.substring(0, decl.indexOf(' '));
                    if (ref.kind() == Reading.RefKind.ITEM_SPAWNS && !"item".equals(kind)) {
                        r.refuse(Problem.INVALID, ref.pointer(), "\"" + ref.name() + "\" is a group of NPCs; this needs items (spawn_items)");
                    } else if (ref.kind() == Reading.RefKind.NPC_SPAWNS && !"npc".equals(kind)) {
                        r.refuse(Problem.INVALID, ref.pointer(), "\"" + ref.name() + "\" is a group of items; this needs NPCs (spawn_npcs)");
                    }
                }
                case OBJECTIVE -> {
                    if (d == null) r.refuse(Problem.INVALID, ref.pointer(), "a dialogue can't name a quest's objectives");
                    else if (!d.objectives.containsKey(ref.name())) unknown(r, ref, "objective id", "an objective's \"id\"");
                }
                case QUEST_ITEM -> {
                    if (!q.items().containsKey(ref.name())) unknown(r, ref, "quest item", "items");
                }
                default -> later.add(ref);
            }
        }
        r.refs.clear();
        r.refs.addAll(later);
    }

    private static void alias(Quest q, Reading.Ref ref, Reading r) {
        String name = ref.name();
        Node a = q.aliases().get(name);
        if (a == null && WORLD_SPAWN.equals(name) && ref.kinds().contains("location")) return;
        int dot = name.lastIndexOf('.');
        if (a == null && dot > 0 && (name.endsWith(".next") || name.endsWith(".last"))) {
            Node route = q.aliases().get(name.substring(0, dot));
            if (route != null && "route".equals(route.type())) {
                if (!ref.kinds().isEmpty() && !ref.kinds().contains("location")) {
                    r.refuse(Problem.INVALID, ref.pointer(), "\"" + name + "\" is a node of a route, which is a location; this needs " + either(ref.kinds()) + " alias");
                }
                return;
            }
        }
        if (a == null) unknown(r, ref, "alias", "aliases");
        else if (!ref.kinds().isEmpty() && !ref.kinds().contains(a.type())) {
            r.refuse(Problem.INVALID, ref.pointer(), "\"" + name + "\" is " + article(a.type()) + " alias; this needs " + either(ref.kinds()) + " alias");
        }
    }

    private static void fact(Quest q, Reading.Ref ref, Reading r) {
        Quest.Fact f = q.facts().get(ref.name());
        if (f == null && q.modes() != null && Quest.MODE_FACT.equals(ref.name())) {
            f = new Quest.Fact(Quest.MODE_FACT, "text", "instance", q.modes().defaultMode(), "/modes");
            if (ref.kinds().contains("writable")) {
                r.refuse(Problem.INVALID, ref.pointer(), "\"mode\" is read-only: it's chosen when the instance starts (3.7)");
                return;
            }
            if (ref.value() instanceof Reading.FactValue v && v.value() instanceof String s && !q.modes().has(s)) {
                r.refuse(Problem.UNKNOWN_MODE, ref.pointer(), "\"" + s + "\" isn't one of this quest's modes");
                return;
            }
        }
        if (f == null) {
            unknown(r, ref, "fact", "facts");
            return;
        }
        for (String k : ref.kinds()) {
            String bad = switch (k) {
                case "number" -> f.isNumber() ? null : "a number fact";
                case "text" -> "text".equals(f.type()) ? null : "a text fact";
                case "writable" -> null;
                case "player" -> f.perPlayer() ? null : "a player-scope fact";
                case "instance" -> "instance".equals(f.scope()) ? null : "an instance-scope fact";
                case "shared" -> f.perPlayer() ? "an instance- or server-scope fact (so everyone sees the same number)" : null;
                default -> {
                    Quest.Fact other = q.facts().get(k.substring(5));
                    yield other == null || other.type().equals(f.type()) ? null : "a fact of the same type as \"" + other.name() + "\" (" + other.type() + ")";
                }
            };
            if (bad != null) {
                r.refuse(Problem.INVALID, ref.pointer(), "\"" + f.name() + "\" is a " + f.scope() + "-scope " + f.type() + " fact; this needs " + bad);
                return;
            }
        }
        if (ref.value() instanceof Reading.FactValue v && !fits(f.type(), v.value())) {
            r.refuse(Problem.INVALID, ref.pointer(), "fact \"" + f.name() + "\" is a " + f.type() + "; it can't be " + Ctx.describe(v.value()));
        }
    }

    private static void unknown(Reading r, Reading.Ref ref, String what, String where) {
        r.refuse(Problem.UNKNOWN_REF, ref.pointer(), "\"" + ref.name() + "\" isn't a " + what + " of this quest (declare it in " + where + ")");
    }

    private static String article(String kind) {
        return ("aeiou".indexOf(kind.charAt(0)) >= 0 ? "an " : "a ") + kind;
    }

    private static String either(Set<String> kinds) {
        List<String> l = new ArrayList<>(kinds);
        l.sort(null);
        String s = String.join(" or ", l);
        return ("aeiou".indexOf(s.charAt(0)) >= 0 ? "an " : "a ") + s;
    }

    /** Aliases placed relative to each other must not go round in a circle. */
    private static void aliasCycles(Quest q, Reading r) {
        Map<String, List<String>> refs = new LinkedHashMap<>();
        for (Map.Entry<String, Node> e : q.aliases().entrySet()) {
            List<String> to = new ArrayList<>();
            for (String f : new String[] {"at", "of", "centre", "near", "from", "to"}) {
                String t = e.getValue().text(f);
                if (t != null && q.aliases().containsKey(t)) to.add(t);
                t = e.getValue().fields().get("otherwise") instanceof Node o ? o.text(f) : null;
                if (t != null && q.aliases().containsKey(t)) to.add(t);
            }
            for (String t : e.getValue().ids("aliases")) {
                if (q.aliases().containsKey(t)) to.add(t);
            }
            refs.put(e.getKey(), to);
        }
        for (List<String> cycle : Graphs.cycles(refs)) {
            r.refuse(Problem.INVALID, q.aliases().get(cycle.get(0)).pointer(), "aliases placed relative to each other in a circle: " + String.join(" -> ", cycle));
        }
    }
}
