package questgenerator.run;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import questgenerator.model.Node;
import questgenerator.model.Quest;
import questgenerator.model.Step;

/**
 * What a player's Quest Log shows (release-1.0.md, "The Quest Log"), in the core's terms: text keys and numbers,
 * no game types. Active quests with their current steps and objective lines ("Torches placed: 2 of 3"),
 * finished ones with their history, and what silent quests noticed. The adapter draws it.
 */
public final class QuestLog {
    private QuestLog() {}

    /**
     * One objective line.
     *
     * @param text the objective's {@code show} key, or null when it has none (then it isn't listed)
     * @param have progress so far; -1 when it's a yes-or-no objective
     * @param need the target; -1 when it's a yes-or-no objective
     * @param hint the objective's {@code hint} key, or null
     * @param where where the objective's place is, while it's open and the quest's mode isn't {@code hard}; or null
     * @param node  a route's node this line is for, from 1 (7.2: each node ticks off its own line); 0 otherwise
     * @param nodes how many nodes the route has; 0 when this isn't a route's line
     * @param vars  the line's placeholders ({@code count}, {@code target}, {@code fact:<name>}), filled by {@link #label}
     * @param board the objective's {@code leaderboard}: its top participants by {@code count_into}, best first; empty
     *              when it has none, or nobody has counted yet
     */
    public record Line(String text, long have, long need, boolean done, String hint, Where where, int node, int nodes,
            Map<String, String> vars, List<Rank> board) {
        public Line {
            vars = vars == null ? Map.of() : Map.copyOf(vars);
            board = board == null ? List.of() : List.copyOf(board);
        }

        public Line(String text, long have, long need, boolean done, String hint, Where where, int node, int nodes,
                Map<String, String> vars) {
            this(text, have, need, done, hint, where, node, nodes, vars, null);
        }

        public Line(String text, long have, long need, boolean done, String hint) {
            this(text, have, need, done, hint, null, 0, 0, null);
        }

        public Line(String text, long have, long need, boolean done, String hint, Where where) {
            this(text, have, need, done, hint, where, 0, 0, null);
        }

        public Line(String text, long have, long need, boolean done, String hint, Where where, int node, int nodes) {
            this(text, have, need, done, hint, where, node, nodes, null);
        }

        Line with(Where w) {
            return new Line(text, have, need, done, hint, w, node, nodes, vars, board);
        }

        Line with(Map<String, String> v) {
            return new Line(text, have, need, done, hint, where, node, nodes, v, board);
        }

        Line ranked(List<Rank> b) {
            return new Line(text, have, need, done, hint, where, node, nodes, vars, b);
        }

        /**
         * The translated {@code show} with its placeholders filled: a route's {@code {n}} and {@code {total}},
         * {@code {count}} (0 before any progress), {@code {target}} and {@code {fact:<name>}}.
         */
        public String label(String translated) {
            if (translated == null) return null;
            return Text.fill(translated, name -> {
                if (nodes > 0 && name.equals("n")) return String.valueOf(node);
                if (nodes > 0 && name.equals("total")) return String.valueOf(nodes);
                return vars.get(name);
            });
        }

        /** Whether the translated text counts for itself ({@code {count}}), so no "have of need" is added to it. */
        public static boolean countsItself(String translated) {
            return translated != null && translated.contains("{count}");
        }
    }

    /**
     * Which way an objective's place is (a treasure with nothing pointing to it): its block position, and
     * how far it is from the player in whole blocks, or -1 when the player's position isn't known or it's in
     * another world, which {@code world} then names (null otherwise).
     */
    public record Where(long x, long y, long z, long distance, String world) {
        public Where(long x, long y, long z, long distance) {
            this(x, y, z, distance, null);
        }
    }

    /** A leaderboard's place: a participant (player id) and their {@code count_into} tally. */
    public record Rank(String player, long count) {}

    /** The mode in which a place is never pointed to: Hard is silent (constructor.md 2). */
    static final String SILENT_MODE = "hard";

    /** Shown in place of a step's lines while a place for it is still being found (quest-format.md 6, opening). */
    public static final String GENERATING = "questgenerator.log.generating";
    /** An objective whose block was lost, waiting for an operator ({@code if_lost: complete}). */
    public static final String HANDED_OFF = "questgenerator.perform.waiting";

    /**
     * An active step.
     *
     * @param journal  the step's journal key, or null
     * @param timeLeft seconds left on its timer, or -1
     */
    public record StepView(String id, String journal, List<Line> lines, long timeLeft) {}

    /**
     * One quest in the log.
     *
     * @param state   {@code running}, {@code complete} or {@code failed}
     * @param endedAt when it ended (seconds), or 0
     * @param history its journal lines (text keys) from this run, or the last one, oldest first: earlier runs' lines are
     *                kept but not shown
     * @param timeLeft seconds left on the quest's own time limit, or -1 (2026-11-16 playtest, s7.4: it wasn't shown)
     * @param run     which of the player's runs of the quest it is, from 1; 0 when it isn't running, or is a test
     * @param lost    the quest items the player lost and could have again
     * @param over    whether the player may start it over
     * @param advancedBy who advanced a step of this run ({@code /quest advance}): the first operator's name, "" when
     *                not known, or null when no step was advanced
     */
    public record Entry(String quest, String mod, String title, String summary, String state, List<StepView> steps,
            List<String> history, long endedAt, int participants, long timeLeft, long run, List<Director.Lost> lost, boolean over,
            String advancedBy) {
        public Entry(String quest, String mod, String title, String summary, String state, List<StepView> steps,
                List<String> history, long endedAt, int participants) {
            this(quest, mod, title, summary, state, steps, history, endedAt, participants, -1, 0, List.of(), false, null);
        }

        public Entry(String quest, String mod, String title, String summary, String state, List<StepView> steps,
                List<String> history, long endedAt, int participants, long timeLeft, long run, List<Director.Lost> lost, boolean over) {
            this(quest, mod, title, summary, state, steps, history, endedAt, participants, timeLeft, run, lost, over, null);
        }

        Entry of(Engine e, Instance in, String player) {
            return new Entry(quest, mod, title, summary, state, steps, history, endedAt, participants, in.questTimeLeft(), in.run,
                    e.host().lost(in, player), Recover.canStartOver(e, in, player),
                    in.advancedBy().isEmpty() ? null : in.advancedBy().values().iterator().next());
        }
    }

    /** The player's running quests, in the order they started (silent ones aren't shown). */
    public static List<Entry> active(Engine e, String player) {
        List<Entry> out = new ArrayList<>();
        for (Instance in : e.running()) {
            if (in.quest.silent() || (!in.participants().contains(player) && !player.equals(in.starter))) continue;
            List<StepView> steps = new ArrayList<>();
            for (Step s : in.quest.steps()) {
                if (in.waitingToFill().contains(s.id()) && in.step(s.id()) == Instance.StepState.INACTIVE) {
                    // A place still being found: "Generating..." in place of its lines; no timer runs yet.
                    steps.add(new StepView(s.id(), null, List.of(new Line(GENERATING, 0, 1, false, null)), -1));
                    continue;
                }
                if (in.step(s.id()) != Instance.StepState.ACTIVE || s.isTerminal()) continue;
                steps.add(new StepView(s.id(), s.journal(), lines(e, in, s, player), s.timer() == null ? -1 : Math.max(0, in.timerLeft(s))));
            }
            out.add(entry(e, in.quest, "running", steps, player, 0, in.participants().size(), in.id).of(e, in, player));
        }
        return out;
    }

    /** Quests the player finished or failed, most recent first. */
    public static List<Entry> completed(Engine e, String player) {
        List<Entry> out = new ArrayList<>();
        java.util.Set<String> running = new java.util.HashSet<>();
        for (Instance in : e.running()) {
            if (in.participants().contains(player) || player.equals(in.starter)) running.add(in.quest.fullId());
        }
        for (Map.Entry<String, Instance.State> h : e.history(player).entrySet()) {
            Quest q = e.quest(h.getKey());
            if (q == null || q.silent() || h.getValue() == Instance.State.RUNNING || running.contains(h.getKey())) continue;
            Long at = e.endedAt(h.getKey(), player);
            out.add(entry(e, q, h.getValue() == Instance.State.COMPLETE ? "complete" : "failed", List.of(), player, at == null ? 0 : at, 0, -1));
        }
        out.sort((a, b) -> Long.compare(b.endedAt(), a.endedAt()));
        return out;
    }

    /** What silent quests noticed for the player (3.6): their journal lines, most recent first. */
    public static List<String> noticed(Engine e, String player) {
        List<String> out = new ArrayList<>();
        List<Engine.JournalLine> all = e.journal(player);
        for (int k = all.size() - 1; k >= 0; k--) {
            Quest q = e.quest(all.get(k).quest());
            if (q != null && q.silent()) out.add(all.get(k).key());
        }
        return out;
    }

    /** @param run the instance whose lines to show, or -1 for the quest's last one the player has lines from */
    private static Entry entry(Engine e, Quest q, String state, List<StepView> steps, String player, long endedAt, int participants, long run) {
        List<Engine.JournalLine> all = e.journal(player);
        if (run < 0) {
            for (Engine.JournalLine j : all) {
                if (j.quest().equals(q.fullId())) run = j.instance();
            }
        }
        List<String> history = new ArrayList<>();
        for (Engine.JournalLine j : all) {
            if (j.quest().equals(q.fullId()) && j.instance() == run) history.add(j.key());
        }
        return new Entry(q.fullId(), q.mod(), q.title(), q.summary(), state, steps, history, endedAt, participants);
    }

    /** What the quest log shows under an active step, for the player (the operators' view, {@link Progress}). */
    static List<Line> stepLines(Engine e, Instance in, Step s, String player) {
        return lines(e, in, s, player);
    }

    /** The step's objective lines, then its open, visible options'. */
    private static List<Line> lines(Engine e, Instance in, Step s, String player) {
        List<Line> out = new ArrayList<>();
        Map<String, String> facts = facts(in, player);
        for (int k = 0; k < s.objectives().size(); k++) {
            Node o = s.objectives().get(k);
            if (o.text("show") == null || in.dropped(s.id(), k)) continue;
            if (in.handedOff(s.id(), k)) {
                out.add(new Line(HANDED_OFF, -1, -1, false, null));
                continue;
            }
            int before = out.size();
            if ("reach".equals(o.type()) && o.text("route") != null && routeLines(e, in, s, k, o, player, out)) {
                for (int i = before; i < out.size(); i++) out.set(i, out.get(i).with(facts));
                continue;
            }
            long progress = in.progress(s.id(), k, player), target = in.target(s.id(), k, player);
            Line l = line(e, in, o, progress, target, player);
            Where w = l.done() ? null : where(e, in, o, player);
            out.add((w == null ? l : l.with(w)).with(vars(facts, in, o, l, progress, target, player)).ranked(board(in, o)));
        }
        Map<String, Boolean> chosen = new LinkedHashMap<>();
        for (String c : in.chosen()) chosen.put(c, true);
        for (Step.Option o : s.choices()) {
            if (o.hidden() || o.show() == null) continue;
            String ref = s.id() + "/" + o.id();
            boolean done = chosen.containsKey(ref);
            if (!done && !in.optionOpen(s, o, player)) continue;
            Node on = o.on();
            long have = on == null || o.picked() ? -1 : in.optionProgress(ref, player);
            long need = have < 0 || !(on.fields().get("count") instanceof questgenerator.model.Count.Whole w) ? (have < 0 ? -1 : 1) : w.value();
            Map<String, String> v = new LinkedHashMap<>(facts);
            long shown = done && need > 0 ? need : Math.max(0, have);
            v.put("count", String.valueOf(shown));
            long goal = on != null && on.fields().get("count") instanceof questgenerator.model.Count.Whole cw ? cw.value() : need;
            if (goal > 0) v.put("target", String.valueOf(goal));
            out.add(new Line(o.show(), done && need > 0 ? need : have, need, done, o.hint()).with(v));
        }
        return out;
    }

    /**
     * An objective's {@code leaderboard} (4.x): the participants with a {@code count_into} tally above 0, most
     * first (ties by id), at most {@code leaderboard} of them. A board of one is shown too.
     */
    static List<Rank> board(Instance in, Node o) {
        Long most = o.whole("leaderboard");
        String into = o.text("count_into");
        if (most == null || most <= 0 || into == null) return List.of();
        List<Rank> all = new ArrayList<>();
        for (String p : in.participants()) {
            long n = whole(in.fact(into, p));
            if (n > 0) all.add(new Rank(p, n));
        }
        all.sort((a, b) -> a.count() != b.count() ? Long.compare(b.count(), a.count()) : a.player().compareTo(b.player()));
        return all.size() > most ? List.copyOf(all.subList(0, (int) (long) most)) : all;
    }

    private static long whole(Object v) {
        if (v instanceof Number n) return n.longValue();
        try {
            return v == null ? 0 : (long) Double.parseDouble(String.valueOf(v));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** Every fact of the quest for the player, as {@code fact:<name>} placeholders. */
    private static Map<String, String> facts(Instance in, String player) {
        Map<String, String> out = new LinkedHashMap<>();
        for (String f : in.quest.facts().keySet()) {
            String v = Text.of(in.fact(f, player));
            if (v != null) out.put("fact:" + f, v);
        }
        String mode = Text.of(in.fact(Quest.MODE_FACT, player));
        if (mode != null) out.putIfAbsent("fact:" + Quest.MODE_FACT, mode);
        return out;
    }

    /**
     * An objective line's placeholders: {@code {count}} is its {@code count_into} tally when it has one (a running
     * tally keeps counting after the objective is met), else its progress, 0 before any; {@code {target}}
     * is its target from the start.
     */
    private static Map<String, String> vars(Map<String, String> facts, Instance in, Node o, Line l, long progress, long target, String player) {
        Map<String, String> v = new LinkedHashMap<>(facts);
        String into = o.text("count_into");
        String tally = into == null ? null : Text.of(in.fact(into, player));
        long have = l.have() >= 0 ? l.have() : Math.max(0, progress);
        v.put("count", tally != null ? tally : String.valueOf(have));
        if (target > 0) v.put("target", String.valueOf(target));
        return v;
    }

    /**
     * A route's lines, one per node (7.2), each ticked off as it's reached; the next node not reached says where it
     * is (not in the silent mode). False when the host doesn't know the route's nodes yet (one line, as for a place).
     */
    private static boolean routeLines(Engine e, Instance in, Step s, int k, Node o, String player, List<Line> out) {
        String route = o.text("route");
        int n = Math.min(e.host().routeNodes(in, route), Instance.ROUTE_MOST);
        if (n <= 0) return false;
        long mask = in.routeReached(s.id(), k, player);
        boolean pointed = SILENT_MODE.equals(in.mode);
        for (int i = 0; i < n; i++) {
            boolean done = (mask & (1L << i)) != 0;
            Where w = null;
            if (!done && !pointed) {
                pointed = true;
                w = whereOf(e, in, route + "." + i, player);
            }
            out.add(new Line(o.text("show"), -1, -1, done, o.text("hint"), w, i + 1, n));
        }
        return true;
    }

    /** Where an objective's {@code at} place is, unless the quest is in its silent mode. */
    static Where where(Engine e, Instance in, Node o, String player) {
        String at = o.text("at");
        if (at == null || SILENT_MODE.equals(in.mode)) return null;
        return whereOf(e, in, at, player);
    }

    private static Where whereOf(Engine e, Instance in, String at, String player) {
        double[] p = e.host().position(in, at);
        if (p == null || p.length < 3) return null;
        double[] me = e.host().playerPosition(player);
        long d = -1;
        Pos at3 = e.host().aliasPlace(in, at);
        String here = e.host().worldOf(player);
        String other = at3 != null && here != null && !here.equals(at3.world()) ? at3.world() : null;
        if (other == null && me != null && me.length >= 3) {
            double dx = p[0] - me[0], dy = p[1] - me[1], dz = p[2] - me[2];
            d = Math.round(Math.sqrt(dx * dx + dy * dy + dz * dz));
        }
        return new Where(Math.round(Math.floor(p[0])), Math.round(Math.floor(p[1])), Math.round(Math.floor(p[2])), d, other);
    }

    private static Line line(Engine e, Instance in, Node o, long progress, long target, String player) {
        switch (o.type()) {
            case "collect" -> {
                long held = e.host().held(in, player, o.text("thing"));
                long have = held >= 0 ? held : progress;
                return new Line(o.text("show"), Math.min(have, target), target, have >= target, o.text("hint"));
            }
            case "wait", "reach", "leave", "discover", "clear", "enter" -> {
                return new Line(o.text("show"), -1, -1, progress >= 1, o.text("hint"));
            }
            default -> {
                if (target <= 1) return new Line(o.text("show"), -1, -1, progress >= Math.max(1, target), o.text("hint"));
                return new Line(o.text("show"), Math.min(progress, target), target, progress >= target, o.text("hint"));
            }
        }
    }
}
