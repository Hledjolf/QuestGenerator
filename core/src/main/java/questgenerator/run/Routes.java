package questgenerator.run;

import java.util.ArrayList;
import java.util.List;
import questgenerator.model.Node;
import questgenerator.model.Step;

/**
 * A route alias's value: {@code route:} and its nodes' positions, {@code |}-separated, in order (quest-format.md
 * 6.4). The nodes are {@code <route>.first}, {@code .last}, {@code .next} (the first not reached yet) and
 * {@code .<k>}, 0-based.
 */
public final class Routes {
    public static final String ROUTE = "route:";

    private Routes() {}

    /** A route's value from its nodes. */
    public static String value(List<Pos> nodes) {
        StringBuilder b = new StringBuilder(ROUTE);
        for (Pos p : nodes) {
            if (b.length() > ROUTE.length()) b.append('|');
            b.append(p.text());
        }
        return b.toString();
    }

    /** A route value's nodes, as written; empty when it isn't a route. */
    public static List<String> nodes(String value) {
        List<String> out = new ArrayList<>();
        if (value == null || !value.startsWith(ROUTE)) return out;
        int from = ROUTE.length();
        while (true) {
            int bar = value.indexOf('|', from);
            out.add(value.substring(from, bar < 0 ? value.length() : bar));
            if (bar < 0) return out;
            from = bar + 1;
        }
    }

    /** How many nodes a route value has; 0 when it isn't one. */
    public static int count(String value) {
        return nodes(value).size();
    }

    /**
     * Which node {@code which} names, of {@code n}: {@code first}, {@code last}, a number (clamped), or anything
     * else the last. {@code next} isn't answered here ({@link #next}).
     */
    public static int index(String which, int n) {
        return switch (which) {
            case "first" -> 0;
            case "last" -> n - 1;
            default -> {
                try {
                    yield Math.max(0, Math.min(n - 1, Integer.parseInt(which)));
                } catch (NumberFormatException e) {
                    yield n - 1;
                }
            }
        };
    }

    /**
     * {@code <route>.next}: the first node the engine hasn't counted as reached on an active step's {@code reach}
     * objective along this route; without one, the node after the last one {@code me} stood within 6 blocks of, or
     * {@code before} (what was shown last), whichever is further.
     */
    public static int next(Instance in, String route, List<String> nodes, double[] me, int before) {
        int counted = counted(in, route);
        if (counted >= 0) return Math.min(counted, nodes.size() - 1);
        int n = 0;
        for (int i = 0; i < nodes.size(); i++) {
            Pos p = Pos.parse(nodes.get(i));
            if (me != null && p != null && p.distance(me) <= 6) n = Math.min(nodes.size() - 1, i + 1);
        }
        return Math.max(n, before);
    }

    /** The first node the engine hasn't counted as reached on an active step's route objective, or -1 with none. */
    static int counted(Instance in, String route) {
        String who = in.starter != null ? in.starter : in.participants().stream().findFirst().orElse(null);
        if (who == null) return -1;
        for (Step s : in.quest.steps()) {
            if (in.step(s.id()) != Instance.StepState.ACTIVE) continue;
            for (int k = 0; k < s.objectives().size(); k++) {
                Node o = s.objectives().get(k);
                if (!"reach".equals(o.type()) || !route.equals(o.text("route"))) continue;
                return Long.numberOfTrailingZeros(~in.routeReached(s.id(), k, who));
            }
        }
        return -1;
    }

    /**
     * The alias an {@code anchor: alias} location is filled from: its {@code of} without a route's node
     * ({@code path.last} is {@code path}). Null when it has none.
     */
    public static String ofAlias(Node a) {
        String of = a.text("of");
        if (of == null) return null;
        int dot = of.indexOf('.');
        return dot > 0 ? of.substring(0, dot) : of;
    }

    /** The aliases an alias is filled from: a Hal's Mapper route's ends, or an {@code anchor: alias}'s alias. */
    static List<String> filledFrom(Node a) {
        List<String> out = new ArrayList<>();
        if ("route".equals(a.type()) && "halsmapper".equals(a.text("fill"))) {
            out.add(a.text("from"));
            out.add(a.text("to"));
        } else if ("alias".equals(a.text("anchor"))) {
            out.add(ofAlias(a));
        } else if ("area".equals(a.type())) {
            out.add(a.text("centre"));
        } else if ("npc".equals(a.type())) {
            out.add(a.text("at")); // world-spawn is no alias: nothing waits for it here
        } else if (a.text("near") != null) {
            out.add(a.text("near"));
        }
        return out;
    }
}
