package questgenerator.run;

import java.util.HashSet;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import questgenerator.model.Node;

/**
 * Aliases a map provider fills ({@code anchor: site|prefab|nearest}, {@code fill: halsmapper} routes), and what the
 * provider does for a running quest besides: routes' nodes, markers and words. One question per alias, asked once;
 * a route to a site that answers none takes the site search's next answer.
 */
final class Searches {
    private final Director d;

    Searches(Director d) {
        this.d = d;
    }

    /** A question the map provider is answering for one alias. */
    private record Job(Instance in, String alias, Node node, Object handle) {}

    private final List<Job> jobs = new ArrayList<>();
    /** Aliases already asked about ({@code <instance>|<alias>}): each is asked once, found or not. */
    private final Set<String> asked = new HashSet<>();
    /** A site alias's answers not used yet, best first. */
    private final Map<String, List<Mapper.Found>> spares = new HashMap<>();
    /** The provider's {@code why} for a search that answered none. */
    private final Map<String, String> whys = new HashMap<>();
    /** What the provider said about a filled alias (its site reference, for words). */
    private final Map<String, Mapper.Found> sites = new HashMap<>();
    /** The route node last shown as {@code .next}. */
    private final Map<String, Integer> reachedNode = new HashMap<>();
    /** Routes' trails, when the provider gives them; not saved. */
    private final Map<String, List<int[]>> trails = new HashMap<>();

    private record Words(Instance in, String player, Object handle) {}

    private final List<Words> words = new ArrayList<>();

    /** How many results to ask for when some may be excluded (quest-format.md 6.2, exclude). */
    static final int EXCLUDE_ASK = 8;
    static final double EXCLUDE_WITHIN = 16;
    /** The widest {@code awayFrom} radius Hal's Mapper takes. */
    static final long AWAY_RADIUS_MAX = 256;
    /** How many sites a route tries in turn, the first included (Hal's Mapper's own hunt tries three). */
    static final int SITE_TRIES = 3;
    /** QuestGenerator's own keys in a Hal's Mapper query, read here and never sent on. */
    static final String BY_MODE = "by_mode", AWAY_FROM_SPAWN = "away_from_spawn";
    static final String NOT_MAPPED_LINE = "questgenerator.log.not_mapped";

    private static String key(Instance in, String alias) {
        return in.id + "|" + alias;
    }

    // ---- queries ------------------------------------------------------------------------------------------

    /**
     * A query as this instance asks it: {@code by_mode.<mode>} merged over the rest (Easy nearer than Medium), and
     * QuestGenerator's own {@code by_mode} taken out.
     */
    static Map<String, Object> queryFor(Object query, String mode) {
        Map<String, Object> q = new LinkedHashMap<>();
        if (query instanceof Map<?, ?> m) m.forEach((k, v) -> q.put(String.valueOf(k), v));
        Object byMode = q.remove(BY_MODE);
        if (mode != null && byMode instanceof Map<?, ?> bm && bm.get(mode) instanceof Map<?, ?> over) over.forEach((k, v) -> q.put(String.valueOf(k), v));
        return q;
    }

    /**
     * Turns {@code away_from_spawn} in a site query into Hal's Mapper's {@code awayFrom}: applied before the limit,
     * so the answers are the nearest outside it, where filtering afterwards could leave none in a new world. Only for
     * a search in spawn's world.
     */
    static void awayFrom(Map<String, Object> site, String world, Supplier<Pos> spawnOf) {
        Object away = site.remove(AWAY_FROM_SPAWN);
        if (!(away instanceof Number n) || n.doubleValue() <= 0) return;
        Pos spawn = spawnOf.get();
        if (spawn == null || !spawn.world().equals(world)) return;
        long r = Math.min(AWAY_RADIUS_MAX, Math.round(n.doubleValue()));
        Map<String, Object> pos = new LinkedHashMap<>();
        pos.put("world", spawn.world());
        pos.put("x", (long) Math.floor(spawn.x()));
        pos.put("y", (long) Math.floor(spawn.y()));
        pos.put("z", (long) Math.floor(spawn.z()));
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("pos", pos);
        entry.put("radius", r);
        site.put("awayFrom", List.of(entry));
    }

    /** How far from the world's spawn a found site must be ({@code away_from_spawn}), or 0. */
    static double awayFromSpawn(Object query, String mode) {
        return queryFor(query, mode).get(AWAY_FROM_SPAWN) instanceof Number n ? n.doubleValue() : 0;
    }

    // ---- asking -------------------------------------------------------------------------------------------

    /** Asks for a site, prefab or nearest thing for a location alias, once. */
    void find(Instance in, String name, Node a) {
        Mapper m = d.game.mapper();
        if (m == null || asked.contains(key(in, name))) return;
        // Outward from its near alias, in that alias's world, once it's filled; else in the run's own world: from its
        // starter while they're in it, else from its spawn.
        String near = a.text("near");
        Pos from = near != null ? d.where(in, near) : in.starter != null ? d.game.entityPos(in.starter) : null;
        if (near != null) {
            if (from == null) return;
        } else if (from == null || d.runWorld(in) != null && !d.runWorld(in).equals(from.world())) from = d.spawn(in);
        // Its distance from the world's spawn can only be asked for once that's known.
        boolean far = a.fields().get("site") instanceof Map<?, ?> s && s.containsKey("away_from_spawn");
        if (from == null || far && d.game.worldSpawn(from.world()) == null && !from.world().equals(d.game.defaultWorld())) {
            d.await(in, name, "the spawn of the world " + d.runWorld(in));
            return;
        }
        asked.add(key(in, name));
        String world = from.world();
        boolean excludes = a.fields().get("exclude") instanceof List<?> l && !l.isEmpty() || a.fields().get("exclude_reached") != null;
        // A site a route goes to asks for a few answers, for the next-site retry. Each one the provider checks is
        // reachable costs a path search, and a wide search for eight ran the game out of memory.
        boolean routed = in.quest.aliases().values().stream().anyMatch(r -> "route".equals(r.type()) && name.equals(r.text("to")));
        int limit = excludes ? EXCLUDE_ASK : routed ? SITE_TRIES : 1;
        Map<String, Object> site = queryFor(a.fields().get("site"), in.mode);
        awayFrom(site, world, () -> d.game.worldSpawn(world));
        Object h;
        try {
            h = switch (String.valueOf(a.text("anchor"))) {
                case "site" -> m.can("sites") ? m.findSites(from, site, limit) : null;
                case "prefab" -> m.can("prefabs") ? m.findPrefabs(from, strings(a.fields().get("prefab")), limit) : null;
                default -> m.can("nearest") ? m.findNearest(from, map(a.fields().get("nearest")), limit) : null;
            };
        } catch (RuntimeException e) {
            d.log(in, "alias " + name + ": Hal's Mapper refused the search: " + e.getMessage());
            return;
        }
        if (h == null) {
            d.log(in, "alias " + name + ": Hal's Mapper can't answer " + a.text("anchor") + " here");
            return;
        }
        jobs.add(new Job(in, name, a, h));
        d.log(in, "alias " + name + ": asked Hal's Mapper (" + a.text("anchor") + ")");
    }

    /** Asks for a route once both its ends are known, once. */
    void route(Instance in, String name, Node a) {
        Mapper m = d.game.mapper();
        if (m == null || !m.can("route")) return;
        Pos from = d.where(in, a.text("from"));
        Pos to = d.where(in, a.text("to"));
        if (from == null || to == null) return; // asked again once both ends are known
        if (!asked.add(key(in, name))) return;
        // The alias's query, as Hal's Mapper's own hunt asks it. A placement end follows the instance's mode
        // (easy: in sight of the arrival), unless the query says.
        Map<String, Object> query = queryFor(a.fields().get("query"), in.mode);
        if ("placement".equals(query.get("end")) && in.mode != null && List.of("easy", "medium", "hard").contains(in.mode)) query.putIfAbsent("mode", in.mode);
        Object h;
        try {
            h = m.findRoute(from, to, query);
        } catch (RuntimeException e) {
            d.log(in, "alias " + name + ": Hal's Mapper refused the route: " + e.getMessage());
            return;
        }
        jobs.add(new Job(in, name, a, h));
        d.log(in, "alias " + name + ": asked Hal's Mapper for a route");
    }

    /** A restored instance's waiting step asks again: the search before the restart is gone. */
    void refill(Instance in, String alias) {
        Node a = in.quest.aliases().get(alias);
        if (a == null || in.alias(alias) != null) return;
        if ("route".equals(a.type()) && "halsmapper".equals(a.text("fill"))) {
            for (String end : new String[] {a.text("from"), a.text("to")}) {
                if (end != null && !end.equals(alias)) refill(in, end);
            }
            route(in, alias, a);
        } else if ("location".equals(a.type()) && List.of("site", "prefab", "nearest").contains(String.valueOf(a.text("anchor")))) {
            find(in, alias, a);
        } else if ("location".equals(a.type()) && "alias".equals(a.text("anchor")) && Routes.ofAlias(a) != null && !Routes.ofAlias(a).equals(alias)) {
            refill(in, Routes.ofAlias(a));
        }
    }

    /** Forgets what was asked and answered for an alias, so it can be asked again or filled another way. */
    void drop(Instance in, String alias) {
        Mapper m = d.game.mapper();
        for (Job j : List.copyOf(jobs)) {
            if (j.in() != in || !j.alias().equals(alias)) continue;
            jobs.remove(j);
            if (m != null) m.cancel(j.handle());
        }
        for (Map<String, ?> kept : List.of(spares, whys, sites)) kept.remove(key(in, alias));
        asked.remove(key(in, alias));
    }

    /** UNKNOWN while the provider is asked, or while what the alias is filled from (a route's ends, its anchor) is. */
    Tri fillState(Instance in, String alias, int depth) {
        if (in.alias(alias) != null) return Tri.TRUE;
        if (d.settling(in, alias)) return Tri.UNKNOWN;
        for (Job j : List.copyOf(jobs)) {
            if (j.in() == in && j.alias().equals(alias)) return Tri.UNKNOWN;
        }
        Node a = in.quest.aliases().get(alias);
        if (a == null || depth > 4) return Tri.FALSE;
        for (String f : Routes.filledFrom(a)) {
            if (f != null && !f.equals(alias) && fillState(in, f, depth + 1) == Tri.UNKNOWN) return Tri.UNKNOWN;
        }
        return Tri.FALSE;
    }

    /** The provider said nothing near is mapped yet, for this alias or what it's filled from. */
    boolean notMapped(Instance in, String alias, int depth) {
        if (Mapper.NOT_MAPPED_YET.equals(whys.get(key(in, alias)))) return true;
        Node a = in.quest.aliases().get(alias);
        if (a == null || depth > 4) return false;
        for (String f : Routes.filledFrom(a)) {
            if (f != null && !f.equals(alias) && notMapped(in, f, depth + 1)) return true;
        }
        return false;
    }

    // ---- answers ------------------------------------------------------------------------------------------

    void sweep() {
        poll();
        tellWords();
    }

    /** The provider's answers fill their aliases (and aliases anchored on them). */
    private void poll() {
        Mapper m = d.game.mapper();
        if (m == null || jobs.isEmpty()) return;
        for (Job j : List.copyOf(jobs)) {
            if (!j.in().running()) {
                jobs.remove(j);
                m.cancel(j.handle());
                continue;
            }
            Mapper.Answer r;
            try {
                r = m.poll(j.handle());
            } catch (RuntimeException e) {
                r = new Mapper.Answer("failed", List.of(), null, String.valueOf(e.getMessage()));
            }
            if (!r.done()) continue;
            jobs.remove(j);
            String value = "ok".equals(r.status()) && !r.found().isEmpty() ? answered(j, r) : null;
            if (value == null) {
                d.log(j.in(), "alias " + j.alias() + ": Hal's Mapper found nothing (" + r.status() + (r.reason() == null ? "" : ", " + r.reason())
                        + (r.why() == null ? "" : ", " + r.why()) + ")");
                if (r.why() != null) whys.put(key(j.in(), j.alias()), r.why());
                if ("route".equals(j.node().type())) nextSite(j.in(), j.alias(), j.node());
                else if (j.node().fields().get("otherwise") != null) d.refilled(j.in());
                continue;
            }
            j.in().fillAlias(j.alias(), value);
            d.log(j.in(), "alias " + j.alias() + " = " + value + " (Hal's Mapper)");
            d.refilled(j.in()); // aliases anchored on it, and routes to it, can fill now
        }
    }

    /** The alias's value from an answer that found something; null when every place found is excluded. */
    private String answered(Job j, Mapper.Answer r) {
        if ("route".equals(j.node().type())) {
            List<Pos> nodes = new ArrayList<>();
            for (Mapper.Found f : r.found()) nodes.add(new Pos(f.world(), f.x(), f.y(), f.z()));
            if (!r.trail().isEmpty()) {
                trails.put(key(j.in(), j.alias()), List.copyOf(r.trail()));
                d.log(j.in(), "alias " + j.alias() + ": a trail of " + r.trail().size() + " points (Hal's Mapper)");
            }
            return Routes.value(nodes);
        }
        List<double[]> excluded = new ArrayList<>();
        if (j.node().fields().get("exclude") instanceof List<?> l) {
            for (Object o : l) {
                Pos p = d.where(j.in(), String.valueOf(o));
                if (p != null) excluded.add(p.xyz());
            }
        }
        // exclude: reached (6.2): where this player has reached places, in this instance, today or ever.
        Object scope = j.node().fields().get("exclude_reached");
        Engine e = d.engine();
        if (scope != null && j.in().starter != null && e != null) {
            excluded.addAll(e.reachedPlaces(j.in().quest.fullId(), j.in().starter, String.valueOf(scope), j.in().id));
        }
        List<Mapper.Found> found = r.found();
        Mapper.Found f = Mapper.pick(found, excluded, EXCLUDE_WITHIN);
        if (f == null) return null;
        if (f.site() != null) sites.put(key(j.in(), j.alias()), f);
        // The next answers, for a route to this site that comes back none (as /hm hunt does).
        List<Mapper.Found> rest = new ArrayList<>();
        for (Mapper.Found o : found) {
            if (o != f && rest.size() < SITE_TRIES - 1 && Mapper.pick(List.of(o), excluded, EXCLUDE_WITHIN) != null) rest.add(o);
        }
        if (!rest.isEmpty()) spares.put(key(j.in(), j.alias()), new ArrayList<>(rest));
        return siteValue(j.node(), f);
    }

    /** A found place as a location alias's value, its {@code offset} added. */
    static String siteValue(Node a, Mapper.Found f) {
        double[] off = Things.offset(a);
        return new Pos(f.world(), f.x() + off[0], f.y() + off[1], f.z() + off[2]).text();
    }

    /**
     * A route to a site came back none: its {@code to} alias takes the site search's next answer, and the route is
     * asked again. False when there's no answer left.
     */
    boolean nextSite(Instance in, String route, Node a) {
        String to = a.text("to");
        List<Mapper.Found> rest = to == null ? null : spares.get(key(in, to));
        Node site = to == null ? null : in.quest.aliases().get(to);
        if (rest == null || rest.isEmpty() || site == null) return false;
        Mapper.Found f = rest.remove(0);
        String value = siteValue(site, f);
        in.fillAlias(to, value);
        if (f.site() != null) sites.put(key(in, to), f);
        else sites.remove(key(in, to));
        d.log(in, "alias " + to + " = " + value + " (Hal's Mapper's next site: no route to the one before)");
        asked.remove(key(in, route));
        route(in, route, a);
        return true;
    }

    // ---- routes -------------------------------------------------------------------------------------------

    /** One node of a route alias: {@code first}, {@code last}, {@code next} (the first not reached yet) or a number. */
    Pos routeNode(Instance in, String route, String value, String which) {
        List<String> nodes = Routes.nodes(value);
        if (nodes.isEmpty()) return null;
        int k;
        if ("next".equals(which)) {
            Pos me = in.starter == null ? null : d.game.entityPos(in.starter);
            k = Routes.next(in, route, nodes, me == null ? null : me.xyz(), reachedNode.getOrDefault(key(in, route), 0));
            reachedNode.put(key(in, route), k);
        } else {
            k = Routes.index(which, nodes.size());
        }
        return Pos.parse(nodes.get(k));
    }

    /** A route's trail, or null (none given). */
    List<int[]> trail(Instance in, String route) {
        List<int[]> t = trails.get(key(in, route));
        return t == null || t.isEmpty() ? null : t;
    }

    /** Where the player last reached a checkpoint on a route (the node before {@code .next}), or the trail's start. */
    int[] lastReached(Instance in, String route) {
        List<int[]> t = trails.get(key(in, route));
        int[] start = t == null || t.isEmpty() ? new int[] {0, 0, 0} : t.get(0);
        List<String> nodes = Routes.nodes(in.alias(route));
        int next = reachedNode.getOrDefault(key(in, route), 0);
        if (nodes.isEmpty() || next <= 0) return start;
        Pos p = Pos.parse(nodes.get(Math.min(nodes.size() - 1, next - 1)));
        return p == null ? start : new int[] {(int) Math.floor(p.x()), (int) Math.floor(p.y()), (int) Math.floor(p.z())};
    }

    // ---- markers and words --------------------------------------------------------------------------------

    /** A marker owner for an instance: {@code quest:<our mod id>:<quest>:<instance>}. */
    static String markerOwner(Instance in) {
        return "quest:" + Director.OWN_MOD + ":" + in.quest.fullId().replace(':', '_') + ":" + in.id;
    }

    void marker(Host.Action a) {
        Instance in = a.instance();
        Node n = a.action();
        Mapper m = d.game.mapper();
        Pos p = d.where(in, n.text("alias"));
        if (!d.game.setting("markers")) {
            d.log(in, "marker at " + n.pointer() + ": skipped, QuestMarkers is off on this server");
            return;
        }
        if (m == null || !m.can("markers")) {
            d.log(in, "marker at " + n.pointer() + ": skipped, Hal's Mapper isn't installed (the Quest Log and the tracker say where it is)");
            return;
        }
        if (p == null) {
            d.log(in, "marker at " + n.pointer() + ": " + n.text("alias") + " isn't known yet");
            return;
        }
        boolean exact = "exact".equals(n.text("style"));
        int radius = n.whole("radius") == null ? 32 : (int) (long) n.whole("radius");
        String owner = markerOwner(in) + ("quest_end".equals(n.text("until")) ? ":quest" : ":step:" + a.step());
        List<String> to = a.to().isEmpty() ? new ArrayList<>(in.participants()) : a.to();
        if (to.isEmpty()) {
            d.log(in, "marker " + n.text("alias") + ": nobody's in the quest yet; each gets it as they join");
            return;
        }
        String label = d.text(to.get(0), in.quest.title());
        String id = m.marker(owner, to, found(p), label, exact, radius);
        d.log(in, "marker " + n.text("alias") + (id == null ? ": refused by Hal's Mapper" : " drawn (" + id + ")"));
    }

    private static Mapper.Found found(Pos p) {
        return new Mapper.Found(p.world(), (int) Math.floor(p.x()), (int) Math.floor(p.y()), (int) Math.floor(p.z()), null, null);
    }

    void describe(Host.Action a) {
        Instance in = a.instance();
        Node n = a.action();
        Mapper m = d.game.mapper();
        Pos p = d.where(in, n.text("alias"));
        boolean route = n.flag("route");
        String style = m == null ? null : m.style(n.text("style") == null ? "riddle" : n.text("style"), route);
        if (m == null || style == null || p == null) {
            d.log(in, "describe at " + n.pointer() + ": nothing said (" + (m == null ? "no Hal's Mapper" : style == null ? "no describer here" : "the place isn't known") + ")");
            return;
        }
        Mapper.Found known = sites.get(key(in, n.text("alias")));
        Mapper.Found at = known != null ? known : found(p);
        for (String player : a.to().isEmpty() ? new ArrayList<>(in.participants()) : a.to()) {
            Pos me = route ? d.game.entityPos(player) : null;
            // There's no way there on foot from another world: the place itself is described.
            boolean way = me != null && me.world().equals(at.world());
            String as = way || !route ? style : m.style(n.text("style") == null ? "riddle" : n.text("style"), false);
            if (as != null) words.add(new Words(in, player, m.describe(at, as, player, way ? me : null)));
        }
    }

    /** Descriptions answered since the last tick are told to their player. */
    private void tellWords() {
        Mapper m = d.game.mapper();
        if (m == null) return;
        for (Words w : List.copyOf(words)) {
            Mapper.Answer r = m.poll(w.handle());
            if (!r.done()) continue;
            words.remove(w);
            if (r.text() != null) d.game.chat(w.player(), "[" + d.text(w.player(), w.in().quest.title()) + "] " + r.text());
            else d.log(w.in(), "describe: nothing said (" + r.status() + ")");
        }
    }

    void stepEnded(Instance in, String step) {
        Mapper m = d.game.mapper();
        if (m != null) m.removeMarkers(markerOwner(in) + ":step:" + step);
    }

    void ended(Instance in) {
        Mapper m = d.game.mapper();
        for (Job j : List.copyOf(jobs)) {
            if (j.in() == in) {
                jobs.remove(j);
                if (m != null) m.cancel(j.handle());
            }
        }
        words.removeIf(w -> w.in() == in);
        String mine = in.id + "|";
        sites.keySet().removeIf(k -> k.startsWith(mine));
        asked.removeIf(k -> k.startsWith(mine));
        reachedNode.keySet().removeIf(k -> k.startsWith(mine));
        trails.keySet().removeIf(k -> k.startsWith(mine));
        if (m != null) m.removeMarkers(markerOwner(in));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object o) {
        return o instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
    }

    private static List<String> strings(Object o) {
        List<String> out = new ArrayList<>();
        if (o instanceof List<?> l) {
            for (Object x : l) out.add(String.valueOf(x));
        } else if (o != null) {
            out.add(String.valueOf(o));
        }
        return out;
    }
}
