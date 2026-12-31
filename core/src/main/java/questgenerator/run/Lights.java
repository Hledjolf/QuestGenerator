package questgenerator.run;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import questgenerator.model.Node;

/**
 * {@code highlight} (quest-format.md 8): a light at a place, seen only by the action's players, every 2 s, within 48
 * blocks. With no {@code effect} it's a white beam in the block. On a route's {@code .next}, when the map provider gave
 * the route a trail, the next {@link #TRAIL_AHEAD} trail points ahead of the player are lit too (Hal's Mapper's Easy).
 */
final class Lights {
    private final Director d;

    Lights(Director d) {
        this.d = d;
    }

    /** How far a highlight is seen from. */
    static final double SEEN_WITHIN = 48;
    /** How many trail points ahead of the player are lit. */
    static final int TRAIL_AHEAD = 6;

    /** A highlight: its place, who sees it, its effect, and the step it ends with (null: the quest). */
    private record Highlight(Instance in, String alias, List<String> players, String effect, String step) {}

    private final List<Highlight> highlights = new ArrayList<>();

    /** How long a lost item's beam lasts, in seconds, unless the player has it back sooner. */
    static final long POINT_SECONDS = 300;

    /** A beam on a lost item ("item|player" in its instance), for that player alone, until a time. */
    private record Point(Instance in, String key, String player, Pos at, long until) {}

    private final List<Point> points = new ArrayList<>();

    /** Lights a lost item's place for its player. */
    void point(Instance in, String key, String player, Pos at) {
        points.removeIf(p -> p.in() == in && p.key().equals(key));
        points.add(new Point(in, key, player, at, d.now() + POINT_SECONDS));
    }
    private long ticks;

    void add(Host.Action a) {
        Instance in = a.instance();
        Node n = a.action();
        List<String> to = a.to().isEmpty() ? new ArrayList<>(in.participants()) : a.to();
        String until = "quest_end".equals(n.text("until")) ? null : a.step();
        for (int k = 0; k < highlights.size(); k++) {
            Highlight h = highlights.get(k);
            if (h.in() != in || !h.alias().equals(n.text("alias")) || !java.util.Objects.equals(h.effect(), n.text("effect"))
                    || !java.util.Objects.equals(h.step(), until)) continue;
            // The same light again: for the players who don't see it yet.
            Set<String> all = new LinkedHashSet<>(h.players());
            if (!all.addAll(to)) return;
            highlights.set(k, new Highlight(in, h.alias(), List.copyOf(all), h.effect(), until));
            d.log(in, "highlight " + h.alias() + " for " + all.size() + " player(s)");
            return;
        }
        highlights.add(new Highlight(in, n.text("alias"), List.copyOf(to), n.text("effect"), until));
        d.log(in, "highlight " + n.text("alias") + " for " + to.size() + " player(s)");
    }

    void stepEnded(Instance in, String step) {
        highlights.removeIf(h -> h.in() == in && step.equals(h.step()));
    }

    void ended(Instance in) {
        highlights.removeIf(h -> h.in() == in);
        points.removeIf(p -> p.in() == in);
    }

    /** Every other call (every 2 s): each highlight glows for its players within 48 blocks. */
    void sweep() {
        if ((highlights.isEmpty() && points.isEmpty()) || ticks++ % 2 != 0) return;
        long now = d.now();
        points.removeIf(p -> !p.in().running() || now > p.until() || !p.in().pointed.contains(p.key()));
        for (Point p : points) {
            Pos me = d.game.entityPos(p.player());
            if (me != null && me.world().equals(p.at().world()) && p.at().distance(me.xyz()) <= SEEN_WITHIN) {
                d.game.beam(p.player(), (int) Math.floor(p.at().x()), (int) Math.floor(p.at().y()), (int) Math.floor(p.at().z()));
            }
        }
        for (Highlight h : List.copyOf(highlights)) {
            if (!h.in().running()) {
                highlights.remove(h);
                continue;
            }
            Pos p = d.where(h.in(), h.alias());
            if (p == null) continue;
            String route = routeOfNext(h.alias());
            List<int[]> trail = route == null ? null : d.searches.trail(h.in(), route);
            for (String player : h.players()) {
                Pos me = d.game.entityPos(player);
                if (me == null || !me.world().equals(p.world())) continue;
                double[] at = me.xyz();
                if (trail != null) {
                    // The trail: the next points ahead of the player, from the last checkpoint reached on.
                    for (int k : trailAhead(trail, at, nearestIndex(trail, d.searches.lastReached(h.in(), route)), TRAIL_AHEAD)) {
                        int[] t = trail.get(k);
                        double dx = t[0] + 0.5 - at[0], dy = t[1] - at[1], dz = t[2] + 0.5 - at[2];
                        if (dx * dx + dy * dy + dz * dz <= SEEN_WITHIN * SEEN_WITHIN) d.game.beam(player, t[0], t[1], t[2]);
                    }
                }
                if (p.distance(at) > SEEN_WITHIN) continue;
                if (h.effect() == null) d.game.beam(player, (int) Math.floor(p.x()), (int) Math.floor(p.y()), (int) Math.floor(p.z()));
                else d.game.glow(player, p.x() + 0.5, p.y() + 1, p.z() + 0.5, h.effect());
            }
        }
    }

    /** The route of a {@code <route>.next} alias, or null. */
    static String routeOfNext(String alias) {
        int dot = alias == null ? -1 : alias.lastIndexOf('.');
        return dot > 0 && "next".equals(alias.substring(dot + 1)) ? alias.substring(0, dot) : null;
    }

    /**
     * Which trail points to light: the {@code ahead} points after the one nearest the player, counting only from
     * {@code from} on (the trail point nearest the last checkpoint reached). Indices into {@code trail}, in order.
     */
    static List<Integer> trailAhead(List<int[]> trail, double[] me, int from, int ahead) {
        List<Integer> out = new ArrayList<>();
        if (trail.isEmpty()) return out;
        int start = Math.max(0, Math.min(from, trail.size() - 1));
        int nearest = start;
        double best = Double.MAX_VALUE;
        for (int i = start; i < trail.size(); i++) {
            int[] t = trail.get(i);
            double dx = t[0] + 0.5 - me[0], dy = t[1] - me[1], dz = t[2] + 0.5 - me[2];
            double dd = dx * dx + dy * dy + dz * dz;
            if (dd < best) {
                best = dd;
                nearest = i;
            }
        }
        for (int i = nearest + 1; i < trail.size() && out.size() < ahead; i++) out.add(i);
        return out;
    }

    /** The index of the trail point nearest {@code p}, or 0. */
    static int nearestIndex(List<int[]> trail, int[] p) {
        int k = 0;
        long best = Long.MAX_VALUE;
        for (int i = 0; i < trail.size(); i++) {
            int[] t = trail.get(i);
            long dx = t[0] - p[0], dy = t[1] - p[1], dz = t[2] - p[2];
            long dd = dx * dx + dy * dy + dz * dz;
            if (dd < best) {
                best = dd;
                k = i;
            }
        }
        return k;
    }
}
