package questgenerator.check;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import questgenerator.load.Lookups;
import questgenerator.model.Condition;
import questgenerator.model.Node;
import questgenerator.model.Problem;
import questgenerator.model.Quest;
import questgenerator.model.Step;
import questgenerator.model.Walk;

/**
 * The checks on a quest that's been read (quest-format.md, section 12): the graph ({@code unreachable},
 * {@code dead_end}, {@code cycle}) over every combination of choices, ways in, modes and optional aliases;
 * quest items ({@code lost_item}); engines ({@code engine_not_listed}); and the warnings {@code takes_items}, {@code invisible_blocker} and
 * {@code foreclosed}. ({@code silent_closure} needs the mod's dialogue, so the loader checks it.)
 */
public final class Validator {

    /** Above this many combinations, every option is taken as chosen at once instead. */
    static final int MAX_SCENARIOS = 4096;

    private final Quest q;
    private final Lookups lookups;
    private final Collection<String> textKeys;
    private final List<Problem> out = new ArrayList<>();
    private final Map<String, Step> steps = new LinkedHashMap<>();
    private final boolean personal;

    private Validator(Quest q, Collection<String> textKeys, Lookups lookups) {
        this.q = q;
        this.textKeys = textKeys;
        this.lookups = lookups;
        this.personal = !q.isShared();
        for (Step s : q.steps()) steps.put(s.id(), s);
    }

    /**
     * @param textKeys every text key the quest uses, to find facts its text shows ({@code {fact:name}})
     */
    public static List<Problem> validate(Quest q, Collection<String> textKeys, Lookups lookups) {
        Validator v = new Validator(q, textKeys, lookups);
        v.silent();
        v.graph();
        v.foreclosed();
        v.lostItems();
        v.engines();
        v.drops();
        v.filledBy();
        v.blockers();
        return v.out;
    }

    private void refuse(String code, String pointer, String message) {
        out.add(new Problem(Problem.Severity.REFUSED, code, q.file(), q.id(), pointer, message));
    }

    private void warn(String code, String pointer, String message) {
        out.add(new Problem(Problem.Severity.WARNING, code, q.file(), q.id(), pointer, message));
    }

    private void silent() {
        if (q.silent() && q.availability().startsBy("giver")) {
            refuse(Problem.INVALID, "/availability", "a silent quest is never offered, so it can't start by \"giver\" (3.6)");
        }
    }

    // ---- scenarios ----------------------------------------------------------------------------------------

    /**
     * One combination the graph is checked under.
     *
     * @param entry  the first way in ({@code start} without entries)
     * @param mode   the mode, or null when no condition reads it
     * @param filled the optional aliases that filled (others read by {@code filled} didn't)
     * @param chosen options chosen, as {@code <step>/<option>}
     * @param closed options closed: by {@code closes}, or by another option of a {@code pick: one} step
     * @param merged true when choices are taken all at once (too many combinations)
     */
    record Scenario(String entry, String mode, Set<String> filled, Set<String> chosen, Set<String> closed,
            boolean merged) {

        String describe() {
            List<String> parts = new ArrayList<>();
            if (entry != null && !"start".equals(entry)) parts.add("entered by \"" + entry + "\"");
            if (mode != null) parts.add("in mode \"" + mode + "\"");
            if (!merged && !chosen.isEmpty()) parts.add("choosing " + String.join(", ", chosen));
            return parts.isEmpty() ? "" : " (" + String.join("; ", parts) + ")";
        }
    }

    private List<Scenario> scenarios() {
        List<String> entries = new ArrayList<>();
        for (Quest.Entry e : q.availability().entries()) entries.add(e.id());
        if (entries.isEmpty()) entries.add("start");

        List<String> modes = new ArrayList<>();
        boolean modeRead = false;
        for (Condition c : Walk.conditions(q)) modeRead |= "fact".equals(c.type()) && Quest.MODE_FACT.equals(c.text("fact"));
        if (q.modes() != null && modeRead) {
            for (Quest.Mode m : q.modes().list()) modes.add(m.id());
        }
        if (modes.isEmpty()) modes.add(null);

        List<String> optional = new ArrayList<>();
        for (Condition c : Walk.conditions(q)) {
            if (!"filled".equals(c.type())) continue;
            Node a = q.aliases().get(c.text("alias"));
            if (a != null && a.flag("optional") && !optional.contains(c.text("alias"))) optional.add(c.text("alias"));
        }

        List<Step> ones = new ArrayList<>();
        long combos = (long) entries.size() * modes.size() << Math.min(optional.size(), 20);
        for (Step s : q.steps()) {
            if (s.hasChoices() && !s.pickAny()) {
                ones.add(s);
                combos *= s.choices().size();
                if (combos > MAX_SCENARIOS) break;
            }
        }
        boolean merged = combos > MAX_SCENARIOS;
        if (merged) ones.clear();

        List<Scenario> out = new ArrayList<>();
        for (String entry : entries) {
            for (String mode : modes) {
                for (int mask = 0; mask < (1 << Math.min(optional.size(), 12)); mask++) {
                    Set<String> filled = new HashSet<>();
                    for (int k = 0; k < optional.size(); k++) {
                        if (k >= 12 || (mask & (1 << k)) != 0) filled.add(optional.get(k));
                    }
                    choose(ones, 0, new ArrayList<>(), entry, mode, filled, merged, out);
                }
            }
        }
        return out;
    }

    private void choose(List<Step> ones, int k, List<String> picked, String entry, String mode, Set<String> filled,
            boolean merged, List<Scenario> out) {
        if (k < ones.size()) {
            for (Step.Option o : ones.get(k).choices()) {
                picked.add(ones.get(k).id() + "/" + o.id());
                choose(ones, k + 1, picked, entry, mode, filled, merged, out);
                picked.remove(picked.size() - 1);
            }
            return;
        }
        Set<String> chosen = new LinkedHashSet<>(picked);
        Set<String> closed = new HashSet<>();
        for (Step s : q.steps()) {
            if (!s.hasChoices()) continue;
            boolean one = !s.pickAny() && !merged;
            for (Step.Option o : s.choices()) {
                String ref = s.id() + "/" + o.id();
                if (one && !chosen.contains(ref)) closed.add(ref);
            }
        }
        for (String c : picked) closed.addAll(q.option(c).closes());
        // Options of "pick: any" steps (and every option, when merged) are chosen unless a picked one closes them.
        for (Step s : q.steps()) {
            if (!s.hasChoices() || (!s.pickAny() && !merged)) continue;
            for (Step.Option o : s.choices()) {
                String ref = s.id() + "/" + o.id();
                if (!closed.contains(ref) || merged) chosen.add(ref);
            }
        }
        // Two picked options that close each other can't both be chosen.
        for (String a : picked) {
            for (String b : picked) {
                if (!a.equals(b) && q.option(a).closes().contains(b) && q.option(b).closes().contains(a)) return;
            }
        }
        if (!merged) {
            for (String c : picked) closed.remove(c); // chosen first, then the other closes nothing that's already chosen
        }
        out.add(new Scenario(entry, mode, filled, chosen, merged ? Set.of() : closed, merged));
    }

    // ---- the graph ----------------------------------------------------------------------------------------

    private void graph() {
        if (steps.isEmpty()) return;
        boolean anyTerminal = false;
        for (Step s : steps.values()) {
            if (!s.isTerminal()) continue;
            anyTerminal = true;
            if (s.requires() == null) {
                refuse(Problem.INVALID, s.pointer(), "a terminal step with no \"requires\" would end the quest the moment it starts");
            }
        }
        if (!anyTerminal && !q.silent()) {
            refuse(Problem.INVALID, "/steps", "a quest needs at least one terminal step (\"terminal\": \"complete\" or \"failed\")");
            return;
        }

        // Edges: S -> T when T's requirement can be met through S (a reference to S, or to one of S's options,
        // outside any "not").
        Map<String, List<String>> successors = new LinkedHashMap<>();
        for (String id : steps.keySet()) successors.put(id, new ArrayList<>());
        for (Step t : steps.values()) {
            Set<String> from = positiveRefs(t.requires());
            // An option that opens through S also makes S lead on to T, but isn't what activates T: no cycle edge.
            for (String s : from) {
                List<String> succ = successors.get(s);
                if (succ != null && !succ.contains(t.id())) succ.add(t.id());
            }
        }
        Map<String, List<String>> leadsOn = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> e : successors.entrySet()) leadsOn.put(e.getKey(), new ArrayList<>(e.getValue()));
        for (Step t : steps.values()) {
            for (Step.Option o : t.choices()) {
                for (String s : positiveRefs(o.requires())) {
                    List<String> succ = leadsOn.get(s);
                    if (succ != null && !s.equals(t.id()) && !succ.contains(t.id())) succ.add(t.id());
                }
            }
        }

        Set<String> inBadCycle = new HashSet<>();
        for (List<String> cycle : Graphs.cycles(successors)) {
            boolean allRepeatable = true;
            for (String id : cycle) allRepeatable &= steps.get(id).repeatable();
            if (allRepeatable) continue;
            List<String> shown = new ArrayList<>(cycle);
            if (shown.size() == 1) shown.add(shown.get(0));
            refuse(Problem.CYCLE, steps.get(cycle.get(0)).pointer(), "steps that activate each other in a loop: "
                    + String.join(" -> ", shown) + " (mark them all \"repeatable\" if the loop is meant)");
            inBadCycle.addAll(cycle);
        }

        Set<String> everReached = new HashSet<>();
        Map<String, Scenario> deadIn = new LinkedHashMap<>();
        Map<String, Scenario> noTerminalIn = new LinkedHashMap<>();
        Scenario last = null;
        for (Scenario sc : scenarios()) {
            last = sc;
            Set<String> reached = reach(sc);
            everReached.addAll(reached);
            if (q.silent()) continue;
            Set<String> canEnd = new HashSet<>();
            for (Step s : steps.values()) {
                if (s.isTerminal() && reached.contains(s.id())) canEnd.add(s.id());
            }
            boolean changed = true;
            while (changed) {
                changed = false;
                for (Step s : steps.values()) {
                    if (canEnd.contains(s.id()) || !reached.contains(s.id())) continue;
                    for (String t : leadsOn.get(s.id())) {
                        if (canEnd.contains(t)) {
                            canEnd.add(s.id());
                            changed = true;
                            break;
                        }
                    }
                }
            }
            for (Step s : steps.values()) {
                if (reached.contains(s.id()) && !canEnd.contains(s.id())) deadIn.putIfAbsent(s.id(), sc);
            }
            if (canEnd.isEmpty() && !q.availability().entries().isEmpty()) noTerminalIn.putIfAbsent(sc.entry(), sc);
        }

        for (Step s : steps.values()) {
            if (!everReached.contains(s.id()) && !inBadCycle.contains(s.id())) {
                refuse(Problem.UNREACHABLE, s.pointer(), "step \"" + s.id() + "\" can never become active: " + whyNot(s.requires(), last));
            }
        }
        for (Map.Entry<String, Scenario> e : deadIn.entrySet()) {
            Step s = steps.get(e.getKey());
            String why = !s.canComplete() && !s.canFail(personal)
                    ? "nothing can complete or fail it, and no step follows from it being active"
                    : "nothing that follows from it leads to a terminal step";
            refuse(Problem.DEAD_END, s.pointer(), "step \"" + s.id() + "\" is a dead end" + e.getValue().describe() + ": " + why);
        }
        for (Map.Entry<String, Scenario> e : noTerminalIn.entrySet()) {
            if (deadIn.containsValue(e.getValue())) continue;
            refuse(Problem.DEAD_END, "/availability/entries", "entering by \"" + e.getKey() + "\" can't lead to a terminal step" + e.getValue().describe());
        }
    }

    /** The steps that can become active under a scenario. */
    private Set<String> reach(Scenario sc) {
        Set<String> reached = new HashSet<>();
        boolean changed = true;
        while (changed) {
            changed = false;
            for (Step s : steps.values()) {
                if (!reached.contains(s.id()) && canHold(s.requires(), reached, sc)) {
                    reached.add(s.id());
                    changed = true;
                }
            }
        }
        return reached;
    }

    /** Whether a requirement can come true under a scenario, when only the steps in {@code reached} have been active. */
    private boolean canHold(Condition c, Set<String> reached, Scenario sc) {
        if (c == null) return true;
        switch (c.type()) {
            case "all":
                for (Condition child : c.of()) {
                    if (!canHold(child, reached, sc)) return false;
                }
                return true;
            case "any":
                for (Condition child : c.of()) {
                    if (canHold(child, reached, sc)) return true;
                }
                return false;
            case "not":
                return true; // assume what's negated can be avoided
            case "held":
                return c.of().isEmpty() || canHold(c.of().get(0), reached, sc);
            case "step": {
                if (c.text("quest") != null) return true; // another (silent) quest's step: it may have happened
                Step s = steps.get(c.text("step"));
                if (s == null || !reached.contains(s.id()) || s.isTerminal()) return false;
                String is = c.text("is");
                return switch (is == null ? "" : is) {
                    case "complete" -> canComplete(s, sc);
                    case "failed" -> s.canFail(personal);
                    case "ended" -> canComplete(s, sc) || s.canFail(personal);
                    default -> true;
                };
            }
            case "chosen": {
                String ref = c.text("option");
                if (ref == null) return true;
                Step s = steps.get(ref.substring(0, ref.indexOf('/')));
                if (s == null || !reached.contains(s.id())) return false;
                String is = c.text("is");
                return switch (is == null ? "" : is) {
                    case "chosen" -> sc.chosen().contains(ref);
                    case "open" -> !sc.closed().contains(ref) || sc.merged();
                    default -> !sc.chosen().contains(ref) || sc.merged() || closedByAction(ref);
                };
            }
            case "entered": {
                String entry = c.text("entry");
                if (entry == null || entry.equals(sc.entry())) return true;
                // Another way in can be taken later, but then it isn't the first.
                return !Boolean.TRUE.equals(c.fields().get("first"));
            }
            case "fact": {
                if (sc.mode() == null || !Quest.MODE_FACT.equals(c.text("fact")) || !q.facts().isEmpty() && q.facts().containsKey(Quest.MODE_FACT)) return true;
                Object v = c.fields().get("value");
                if (!(v instanceof String s)) return true;
                return switch (c.text("op") == null ? "" : c.text("op")) {
                    case "eq" -> sc.mode().equals(s);
                    case "ne" -> !sc.mode().equals(s);
                    default -> true;
                };
            }
            case "filled": {
                Node a = q.aliases().get(c.text("alias"));
                return a == null || !a.flag("optional") || sc.filled().contains(c.text("alias"));
            }
            default:
                return true;
        }
    }

    private boolean canComplete(Step s, Scenario sc) {
        if (!s.hasChoices()) return s.canComplete();
        if (s.completesOn() != null || (s.timer() != null && "complete".equals(s.timer().onExpire()))) return true;
        int open = 0;
        for (Step.Option o : s.choices()) {
            if (sc.chosen().contains(s.id() + "/" + o.id())) open++;
        }
        if (!s.pickAny()) return open > 0;
        long need = s.need() == 0 ? s.choices().size() : s.need();
        return open >= need;
    }

    private boolean closedByAction(String ref) {
        for (Node a : Walk.actions(q)) {
            if ("close".equals(a.type()) && a.ids("options").contains(ref)) return true;
        }
        return false;
    }

    private String whyNot(Condition c, Scenario sc) {
        List<String> missing = new ArrayList<>();
        Set<String> reachedAll = new HashSet<>();
        if (sc != null) reachedAll.addAll(reach(sc));
        collectMissing(c, reachedAll, sc, missing);
        if (missing.isEmpty()) return "its \"requires\" can't come true";
        return "it needs " + String.join(", ", missing);
    }

    private void collectMissing(Condition c, Set<String> reached, Scenario sc, List<String> missing) {
        if (c == null || sc == null || canHold(c, reached, sc)) return;
        if ("step".equals(c.type())) {
            Step s = steps.get(c.text("step"));
            String is = c.text("is");
            String what = "step \"" + c.text("step") + "\" " + is;
            if (s != null && s.isTerminal()) what += ", but it ends the quest";
            else if (s != null && reached.contains(s.id())) what += ", but nothing can make it " + is;
            else what += ", which can't become active";
            if (!missing.contains(what)) missing.add(what);
            return;
        }
        if ("chosen".equals(c.type())) {
            String what = "option \"" + c.text("option") + "\" " + c.text("is");
            if (!missing.contains(what)) missing.add(what);
            return;
        }
        for (Condition child : c.of()) collectMissing(child, reached, sc, missing);
    }

    private static Set<String> positiveRefs(Condition c) {
        Set<String> refs = new LinkedHashSet<>();
        addPositiveRefs(c, refs);
        return refs;
    }

    private static void addPositiveRefs(Condition c, Set<String> refs) {
        if (c == null || "not".equals(c.type())) return;
        if ("step".equals(c.type()) && c.text("step") != null && c.text("quest") == null) refs.add(c.text("step"));
        if ("chosen".equals(c.type()) && c.text("option") != null) {
            String ref = c.text("option");
            refs.add(ref.substring(0, ref.indexOf('/')));
        }
        for (Condition child : c.of()) addPositiveRefs(child, refs);
    }

    // ---- choices ------------------------------------------------------------------------------------------

    /** An option that can only open once something that closes it has been chosen. */
    private void foreclosed() {
        for (Step s : q.steps()) {
            for (Step.Option o : s.choices()) {
                String ref = s.id() + "/" + o.id();
                Set<String> needed = new LinkedHashSet<>();
                needed.addAll(necessarilyChosen(o.requires()));
                needed.addAll(necessarilyChosen(s.requires()));
                for (String n : needed) {
                    Step.Option x = q.option(n);
                    boolean closes = x != null && (x.closes().contains(ref)
                            || (n.startsWith(s.id() + "/") && !s.pickAny() && !n.equals(ref)));
                    if (closes) {
                        warn(Problem.FORECLOSED, o.pointer(), "option \"" + ref + "\" can never be chosen: it needs \"" + n + "\" chosen, which closes it");
                        break;
                    }
                }
            }
        }
    }

    private static Set<String> necessarilyChosen(Condition c) {
        Set<String> out = new LinkedHashSet<>();
        if (c == null) return out;
        switch (c.type()) {
            case "all" -> {
                for (Condition child : c.of()) out.addAll(necessarilyChosen(child));
            }
            case "any" -> {
                boolean first = true;
                for (Condition child : c.of()) {
                    Set<String> s = necessarilyChosen(child);
                    if (first) out.addAll(s);
                    else out.retainAll(s);
                    first = false;
                }
            }
            case "chosen" -> {
                if ("chosen".equals(c.text("is")) && c.text("option") != null) out.add(c.text("option"));
            }
            default -> { }
        }
        return out;
    }

    // ---- quest items --------------------------------------------------------------------------------------

    private void lostItems() {
        Set<String> given = new LinkedHashSet<>();
        for (Node a : Walk.actions(q)) {
            if ("give".equals(a.type()) && a.text("item") != null) given.add(a.text("item"));
        }
        Set<String> neededThings = new HashSet<>();
        for (Node o : Walk.objectives(q)) {
            for (String f : new String[] {"thing", "holding"}) {
                if (o.text(f) != null && !"craft".equals(o.type())) neededThings.add(o.text(f));
            }
        }
        for (Node a : Walk.actions(q)) {
            if ("take_items".equals(a.type()) && a.text("thing") != null) neededThings.add(a.text("thing"));
        }
        for (Quest.QuestItem item : q.items().values()) {
            if (!given.contains(item.name()) || !neededThings.contains(item.thing())) continue;
            if ("none".equals(item.reobtain())) {
                refuse(Problem.LOST_ITEM, item.pointer(), "quest item \"" + item.name() + "\" is handed out and needed later, but \"reobtain\" is \"none\": a player who loses it is stuck. Use \"reissue\" or \"source\"");
            } else if ("reissue".equals(item.reobtain()) && item.kit() != null && Boolean.FALSE.equals(lookups.kitReissuable(item.kit()))) {
                refuse(Problem.LOST_ITEM, item.pointer(), "quest item \"" + item.name() + "\" is reissued through kit \"" + item.kit() + "\", which isn't marked \"reissuable\": true in its Generous Operator catalog");
            }
        }
    }

    // ---- engines and warnings -----------------------------------------------------------------------------

    private void engines() {
        String effectUse = null;
        // A boon goes through BuffEffects (boons.md section 3).
        for (Step.Reward r : Walk.rewards(q)) {
            if (r.effect() != null && effectUse == null) effectUse = r.pointer();
        }
        for (Step s : q.steps()) {
            if (s.timer() != null && "effect".equals(s.timer().display()) && effectUse == null) effectUse = s.pointer() + "/timer";
        }
        for (Node a : Walk.actions(q)) {
            if (("apply_effect".equals(a.type()) || "remove_effect".equals(a.type()) || "cure_effects".equals(a.type())) && effectUse == null) effectUse = a.pointer();
            if ("take_items".equals(a.type()) && ("destroy".equals(a.text("into")) || !"inventory".equals(a.text("from")))) {
                List<String> what = new ArrayList<>();
                if ("destroy".equals(a.text("into"))) what.add("destroys what it takes");
                if (!"inventory".equals(a.text("from"))) what.add("takes worn items");
                warn(Problem.TAKES_ITEMS, a.pointer(), "this quest " + String.join(" and ", what) + " (shown to operators)");
            }
        }
        for (Condition c : Walk.conditions(q)) {
            if (c.type().startsWith("buffeffects.") && effectUse == null) effectUse = c.pointer();
        }
        // cast (1.1) is read from SpellCrafter's listener: without "spells" listed, the quest would wait for ever
        // on a server without SpellCrafter instead of being dormant (3.3).
        for (Node o : Walk.objectives(q)) {
            switch (o.type()) {
                case "cast" -> needs("spells", o.pointer(), "\"cast\"", "SpellCrafter");
                case "perform" -> needs("affordances", o.pointer(), "\"perform\"", "CustomAffordances");
                case "event" -> needs("deck_events", o.pointer(), "an \"event\" objective", "CommandDeck 1.4");
                default -> { }
            }
        }
        for (Step s : q.steps()) {
            if (!s.drops().isEmpty()) needs("loot", s.pointer() + "/drops", "\"drops\"", "CommandDeck 1.4.1");
        }
        // "rewards" in engines is accepted and ignored (3.3, 2026-11-14): QuestGenerator itself requires Generous Operator.
        if (effectUse != null && !q.engines().contains("effects")) {
            warn(Problem.ENGINE_NOT_LISTED, effectUse, "this uses effects (BuffEffects) without \"effects\" in \"engines\": without BuffEffects they'll do nothing");
        }
    }

    private final Set<String> saidNeeds = new HashSet<>();

    /** Refuses a use of another mod's engine the quest doesn't list, once each. */
    private void needs(String engine, String pointer, String what, String mod) {
        if (!q.engines().contains(engine) && saidNeeds.add(engine)) refuse(Problem.INVALID, pointer, what + " needs \"" + engine + "\" in \"engines\" (" + mod + ")");
    }

    /** A step's drop that no objective of this step or a later one counts (a set of items may hold it, so it isn't judged). */
    private void drops() {
        for (Step s : q.steps()) {
            if (s.drops().isEmpty()) continue;
            Set<String> counted = new HashSet<>();
            boolean sets = false;
            for (Step t : fromOn(s)) {
                List<Node> all = new ArrayList<>(t.objectives());
                for (Step.Option o : t.choices()) all.add(o.on());
                for (Node o : all) {
                    for (String f : new String[] {"thing", "holding"}) {
                        Quest.Thing thing = o.text(f) == null ? null : q.things().get(o.text(f));
                        if (thing == null) continue;
                        counted.add(thing.name());
                        sets |= "items".equals(thing.kind());
                    }
                }
            }
            for (Node n : s.drops()) {
                if (!sets && n.text("item") != null && !counted.contains(n.text("item"))) {
                    warn(Problem.DROP_UNUSED, n.pointer(), "\"" + n.text("item") + "\" drops, but no objective of this step or a later one counts it");
                }
            }
        }
    }

    /** A step and every step that can follow from it. */
    private Set<Step> fromOn(Step first) {
        Set<Step> out = new LinkedHashSet<>(List.of(first));
        boolean changed = true;
        while (changed) {
            changed = false;
            for (Step t : q.steps()) {
                if (out.contains(t)) continue;
                for (String from : positiveRefs(t.requires())) {
                    if (steps.get(from) != null && out.contains(steps.get(from))) changed |= out.add(t);
                }
            }
        }
        return out;
    }

    /** {@code filled} with {@code by} asks which of an alias's two definitions filled it, so it needs two. */
    private void filledBy() {
        for (Condition c : Walk.conditions(q)) {
            if (!"filled".equals(c.type()) || c.text("by") == null) continue;
            Node a = q.aliases().get(c.text("alias"));
            if (a != null && a.fields().get("otherwise") == null) refuse(Problem.INVALID, c.pointer(), "\"by\" goes with an alias that has \"otherwise\"; \"" + c.text("alias") + "\" has one way to fill");
        }
    }

    /** {@code requires} that read a fact, an export or another quest the player can't see, with no hint. */
    private void blockers() {
        Set<String> visible = new HashSet<>();
        for (Node o : Walk.objectives(q)) {
            String f = o.text("count_into");
            if (f != null && (o.text("show") != null || o.whole("leaderboard") != null)) visible.add(f);
        }
        if (lookups.hasText()) {
            for (String key : textKeys) {
                String t = lookups.text(key);
                if (t == null) continue;
                for (String f : q.facts().keySet()) {
                    if (t.contains("{fact:" + f + "}")) visible.add(f);
                }
            }
        }
        for (Step s : q.steps()) {
            blocker(s.requires(), visible, false);
            for (Step.Option o : s.choices()) blocker(o.requires(), visible, o.hint() != null || o.hidden());
        }
        blocker(q.availability().requires(), visible, false);
        for (Quest.Entry e : q.availability().entries()) blocker(e.requires(), visible, false);
    }

    private void blocker(Condition c, Set<String> visible, boolean hinted) {
        if (c == null) return;
        boolean h = hinted || c.hint() != null;
        String what = switch (c.type()) {
            case "fact" -> visible.contains(c.text("fact")) || Quest.MODE_FACT.equals(c.text("fact")) ? null : "fact \"" + c.text("fact") + "\"";
            case "export" -> "another quest's fact";
            case "quest" -> "another quest's state";
            default -> null;
        };
        if (what != null && !h) {
            warn(Problem.INVISIBLE_BLOCKER, c.pointer(), "this needs " + what + ", which no text in this quest shows: add a \"hint\"");
        }
        for (Condition child : c.of()) blocker(child, visible, h);
    }
}
