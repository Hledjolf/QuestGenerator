package questgenerator.model;

import java.util.ArrayList;
import java.util.List;

/** Every action, objective and condition in a quest, wherever the format allows them. */
public final class Walk {
    private Walk() {}

    /** Every objective: steps', options' {@code on} (not {@code picked}), and trigger entries' {@code on}. */
    public static List<Node> objectives(Quest q) {
        List<Node> out = new ArrayList<>();
        for (Step s : q.steps()) {
            out.addAll(s.objectives());
            for (Step.Option o : s.choices()) {
                if (!o.picked()) out.add(o.on());
            }
        }
        for (Quest.Entry e : q.availability().entries()) {
            if (e.on() != null) out.add(e.on());
        }
        return out;
    }

    /** Every action, nested ones ({@code on_pickup}) included. */
    public static List<Node> actions(Quest q) {
        List<Node> out = new ArrayList<>();
        add(q.setup(), out);
        add(q.cleanup(), out);
        for (Quest.Entry e : q.availability().entries()) add(e.actions(), out);
        for (Step s : q.steps()) {
            add(s.onStart(), out);
            add(s.onComplete(), out);
            add(s.onFail(), out);
            for (Step.Option o : s.choices()) add(o.actions(), out);
        }
        for (Node o : objectives(q)) add(o.actions("on_each"), out);
        return out;
    }

    private static void add(List<Node> list, List<Node> out) {
        for (Node a : list) {
            out.add(a);
            add(a.actions("on_pickup"), out);
        }
    }

    /** Every reward list's rewards: steps' and options'. */
    public static List<Step.Reward> rewards(Quest q) {
        List<Step.Reward> out = new ArrayList<>();
        for (Step s : q.steps()) {
            out.addAll(s.rewards());
            for (Step.Option o : s.choices()) out.addAll(o.rewards());
        }
        return out;
    }

    /** Every condition, with every condition inside it. */
    public static List<Condition> conditions(Quest q) {
        List<Condition> out = new ArrayList<>();
        add(q.availability().requires(), out);
        for (Quest.Entry e : q.availability().entries()) add(e.requires(), out);
        for (Step s : q.steps()) {
            add(s.requires(), out);
            add(s.completesOn(), out);
            add(s.failsIf(), out);
            for (Step.Option o : s.choices()) add(o.requires(), out);
        }
        for (Step.Reward r : rewards(q)) add(r.who(), out);
        for (Node o : objectives(q)) add(o.condition("until"), out);
        for (Node a : actions(q)) {
            add(a.condition("who"), out);
            add(a.condition("if"), out);
        }
        return out;
    }

    private static void add(Condition c, List<Condition> out) {
        if (c == null) return;
        out.add(c);
        for (Condition child : c.of()) add(child, out);
    }
}
