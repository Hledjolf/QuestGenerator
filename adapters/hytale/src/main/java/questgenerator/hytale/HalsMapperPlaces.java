package questgenerator.hytale;

import hledjolf.halsmapper.api.Capabilities;
import hledjolf.halsmapper.api.HalsMapperApi;
import hledjolf.halsmapper.api.Handle;
import hledjolf.halsmapper.api.MarkerRequest;
import hledjolf.halsmapper.api.MarkerResult;
import hledjolf.halsmapper.api.NearestResult;
import hledjolf.halsmapper.api.Places;
import hledjolf.halsmapper.api.PollResult;
import hledjolf.halsmapper.api.PollStatus;
import hledjolf.halsmapper.api.Pos;
import hledjolf.halsmapper.api.PrefabQuery;
import hledjolf.halsmapper.api.PrefabResult;
import hledjolf.halsmapper.api.RouteNode;
import hledjolf.halsmapper.api.RouteResult;
import hledjolf.halsmapper.api.RouteText;
import hledjolf.halsmapper.api.SiteRef;
import hledjolf.halsmapper.api.SiteResult;
import hledjolf.halsmapper.api.SiteText;
import hledjolf.halsmapper.api.Viewers;
import com.hypixel.hytale.server.core.universe.world.World;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import questgenerator.run.Mapper;

/**
 * Every call QuestGenerator makes to Hal's Mapper's {@code halsmapper.places} contract (draft 0.5; release-1.0.md,
 * "Hal's Mapper: built in parallel, one boundary"): finding sites, prefabs and the nearest thing, routes, words,
 * and markers. It's the only class that names {@code hledjolf.halsmapper.api}, and it's touched only after
 * {@link #find} (QuestGenerator runs the same without Hal's Mapper: aliases that need it stay unfilled, and optional
 * ones let the quest take its plain road).
 *
 * <p>Answers come back in the core's types ({@link Mapper.Found}, {@link Mapper.Answer}), so the rest of the adapter
 * and its tests don't need the API jar. Tests install a stand-in with {@code HalsMapperApi.install}, as the contract intends.
 */
final class HalsMapperPlaces implements Mapper {
    static final String CALLER = "Hledjolf:QuestGenerator";

    private final Places places;

    private HalsMapperPlaces(Places p) {
        this.places = p;
    }

    /** Null when Hal's Mapper isn't installed (or its API isn't there). */
    static HalsMapperPlaces find() {
        try {
            return HalsMapperApi.places(CALLER).map(HalsMapperPlaces::new).orElse(null);
        } catch (LinkageError | RuntimeException e) {
            return null;
        }
    }

    /** One line for the boot log: what this install of Hal's Mapper answers. */
    String summary() {
        List<String> out = new ArrayList<>();
        for (String w : new String[] {"sites", "prefabs", "nearest", "route", "markers", "describe"}) {
            try {
                if (can(w)) out.add(w);
            } catch (RuntimeException e) {
                out.add(w + "?");
            }
        }
        return out.isEmpty() ? "nothing yet" : String.join(", ", out);
    }

    /** What this install answers: {@code sites}, {@code prefabs}, {@code nearest}, {@code route}, {@code markers}, {@code describe}. */
    @Override
    public boolean can(String what) {
        Capabilities c = places.capabilities();
        return switch (what) {
            case "sites" -> c.sites() != null && !c.sites().isEmpty();
            case "prefabs" -> c.prefabs();
            case "nearest" -> c.nearest() != null && !c.nearest().isEmpty();
            case "route" -> c.route();
            case "markers" -> c.markers();
            case "describe" -> c.describeSite() != null && !c.describeSite().isEmpty();
            case "trail" -> listsTrail(c);
            case "spawners" -> "live".equals(named(c, "spawners"));
            default -> false;
        };
    }

    /**
     * Whether this Hal's Mapper's routes carry a {@code trail} (planned for its contract 1.1; 1.0 has none). Read by
     * name, so this builds against the 1.0 API and picks the trail up the day a newer one ships it: a
     * {@code trail()} capability that's true, or a list of capabilities naming {@code trail}.
     */
    static boolean listsTrail(Object c) {
        if (c == null) return false;
        try {
            Object v = c.getClass().getMethod("trail").invoke(c);
            if (v instanceof Boolean b) return b;
        } catch (ReflectiveOperationException | RuntimeException e) {
            // not there
        }
        for (String name : new String[] {"features", "extras", "capabilities"}) {
            try {
                Object v = c.getClass().getMethod(name).invoke(c);
                if (v instanceof java.util.Collection<?> l && l.contains("trail")) return true;
            } catch (ReflectiveOperationException | RuntimeException e) {
                // not there
            }
        }
        return false;
    }

    /** A record component that newer APIs have, read by name; null when it isn't there. */
    static Object named(Object c, String name) {
        try {
            return c == null ? null : c.getClass().getMethod(name).invoke(c);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    /** A route result's {@code trail}, read by name (contract 1.1): each point a {@code Pos}, an {x, y, z} record or a map. */
    static List<int[]> trailOf(Object route) {
        List<int[]> out = new ArrayList<>();
        Object v;
        try {
            v = route.getClass().getMethod("trail").invoke(route);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return out;
        }
        if (!(v instanceof List<?> l)) return out;
        for (Object o : l) {
            int[] p = point(o);
            if (p != null) out.add(p);
        }
        return out;
    }

    static int[] point(Object o) {
        if (o == null) return null;
        if (o instanceof Pos p) return new int[] {p.x(), p.y(), p.z()};
        if (o instanceof Map<?, ?> m) {
            if (m.get("x") instanceof Number x && m.get("y") instanceof Number y && m.get("z") instanceof Number z) {
                return new int[] {(int) Math.floor(x.doubleValue()), (int) Math.floor(y.doubleValue()), (int) Math.floor(z.doubleValue())};
            }
            return null;
        }
        try {
            Object x = o.getClass().getMethod("x").invoke(o), y = o.getClass().getMethod("y").invoke(o), z = o.getClass().getMethod("z").invoke(o);
            if (x instanceof Number a && y instanceof Number b && z instanceof Number c) {
                return new int[] {(int) Math.floor(a.doubleValue()), (int) Math.floor(b.doubleValue()), (int) Math.floor(c.doubleValue())};
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            // not a point
        }
        try {
            Object p = o.getClass().getMethod("pos").invoke(o);
            if (p instanceof Pos q) return new int[] {q.x(), q.y(), q.z()};
        } catch (ReflectiveOperationException | RuntimeException e) {
            // not a point
        }
        return null;
    }

    /** The describe styles this install has, in the order the format falls back: the asked one, detailed, terse. */
    @Override
    public String style(String wanted, boolean route) {
        Capabilities c = places.capabilities();
        List<String> have = route ? c.describeRoute() : c.describeSite();
        if (have == null || have.isEmpty()) return null;
        for (String s : new String[] {wanted, "detailed", "terse"}) {
            if (s != null && have.contains(s)) return s;
        }
        return have.get(0);
    }

    /** A running world by name; none until the running server says (tests have no worlds). */
    static volatile java.util.function.Function<String, World> worlds = name -> null;

    /** The world a question is about when its thread isn't this one: every call is made on the world's own thread. */
    private static World away(String world) {
        World w = worlds.apply(world);
        return w == null || w.isInThread() ? null : w;
    }

    /** A question sent to another world: its handle there once it's asked, and the answer once it has come. */
    private static final class Away {
        final World world;
        volatile Handle handle;
        volatile Answer answer;
        final java.util.concurrent.atomic.AtomicBoolean asking = new java.util.concurrent.atomic.AtomicBoolean();

        Away(World world) {
            this.world = world;
        }
    }

    private static final Answer PENDING = new Answer("pending", List.of(), null, null);

    private static Away ask(World w, java.util.function.Supplier<Object> question) {
        Away a = new Away(w);
        boolean sent = Afar.send(w, () -> {
            try {
                a.handle = (Handle) question.get();
            } finally {
                if (a.handle == null) a.answer = new Answer("failed", List.of(), null, "refused");
            }
        });
        if (!sent) a.answer = new Answer("failed", List.of(), null, "worldNotLoaded");
        return a;
    }

    /** What another world has answered so far; it's polled there, and the answer read here the next time. */
    private Answer poll(Away a) {
        if (a.answer != null) return a.answer;
        if (a.handle != null && a.asking.compareAndSet(false, true)) {
            boolean sent = Afar.send(a.world, () -> {
                try {
                    Answer r = poll(a.handle);
                    if (r.done()) a.answer = r;
                } finally {
                    a.asking.set(false);
                }
            });
            if (!sent) a.answer = new Answer("failed", List.of(), null, "worldNotLoaded");
        }
        return PENDING;
    }

    /** Worlds markers were sent to, whose removals have to come after them. */
    private final java.util.Set<String> marked = java.util.concurrent.ConcurrentHashMap.newKeySet();

    static Pos pos(String world, double x, double y, double z) {
        return new Pos(world, (int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
    }

    @Override
    public Object findSites(questgenerator.run.Pos from, Map<String, Object> query, int limit) {
        World w = away(from.world());
        if (w != null) return ask(w, () -> findSites(from.world(), from.x(), from.y(), from.z(), query, limit));
        return findSites(from.world(), from.x(), from.y(), from.z(), query, limit);
    }

    Object findSites(String world, double x, double y, double z, Map<String, Object> query, int limit) {
        Map<String, Object> q = new LinkedHashMap<>(query);
        if (limit > 1 && !q.containsKey("limit")) q.put("limit", (long) limit);
        return places.findSites(pos(world, x, y, z), q);
    }

    @Override
    public Object findPrefabs(questgenerator.run.Pos from, List<String> kinds, int limit) {
        World w = away(from.world());
        if (w != null) return ask(w, () -> findPrefabs(from.world(), from.x(), from.y(), from.z(), kinds, limit));
        return findPrefabs(from.world(), from.x(), from.y(), from.z(), kinds, limit);
    }

    Object findPrefabs(String world, double x, double y, double z, List<String> kinds, int limit) {
        return places.findPrefabs(pos(world, x, y, z), new PrefabQuery(List.copyOf(kinds), 128, Math.max(1, limit), 85));
    }

    @Override
    public Object findNearest(questgenerator.run.Pos from, Map<String, Object> query, int limit) {
        World w = away(from.world());
        if (w != null) return ask(w, () -> findNearest(from.world(), from.x(), from.y(), from.z(), query, limit));
        return findNearest(from.world(), from.x(), from.y(), from.z(), query, limit);
    }

    Object findNearest(String world, double x, double y, double z, Map<String, Object> query, int limit) {
        Map<String, Object> q = new LinkedHashMap<>(query);
        if (limit > 1 && !q.containsKey("limit")) q.put("limit", (long) limit);
        return places.findNearest(pos(world, x, y, z), q);
    }

    /** A route, asked with the alias's own query (its keys are Hal's Mapper's); checkpoints default to records. */
    @Override
    public Object findRoute(questgenerator.run.Pos from, questgenerator.run.Pos to, Map<String, Object> query) {
        World w = away(from.world());
        if (w != null) return ask(w, () -> findRoute(from.world(), from.x(), from.y(), from.z(), to.world(), to.x(), to.y(), to.z(), query));
        return findRoute(from.world(), from.x(), from.y(), from.z(), to.world(), to.x(), to.y(), to.z(), query);
    }

    Object findRoute(String world, double x, double y, double z, String toWorld, double tx, double ty, double tz, Map<String, Object> query) {
        Map<String, Object> q = new LinkedHashMap<>(query);
        q.putIfAbsent("checkpoints", "records");
        return places.findRoute(pos(world, x, y, z), new SiteRef(null, pos(toWorld, tx, ty, tz)), q);
    }

    /** Words for a place ({@code from} null), or for the way there from {@code from}. */
    @Override
    public Object describe(Found at, String style, String player, questgenerator.run.Pos from) {
        return describe(at, style, player, from == null ? null : from.xyz(), from == null ? null : from.world());
    }

    Object describe(Found at, String style, String player, double[] from, String fromWorld) {
        World w = away(at.world());
        if (w != null) return ask(w, () -> describe(at, style, player, from, fromWorld));
        SiteRef ref = new SiteRef(at.site(), new Pos(at.world(), at.x(), at.y(), at.z()));
        UUID who = player == null ? null : UUID.fromString(player);
        if (from != null) return places.describeRoute(pos(fromWorld, from[0], from[1], from[2]), ref, style, who);
        return places.describeSite(ref, style, who);
    }

    @Override
    public Answer poll(Object handle) {
        if (handle instanceof Away a) return poll(a);
        PollResult r = places.poll((Handle) handle);
        PollStatus s = r.status();
        String status = s == PollStatus.PENDING ? "pending" : s == PollStatus.OK ? "ok" : s == PollStatus.NONE ? "none"
                : s == PollStatus.NOT_AVAILABLE ? "notAvailable" : "failed";
        List<Found> found = new ArrayList<>();
        List<int[]> trail = List.of();
        String text = null;
        if (s == PollStatus.OK) {
            if (r.result() instanceof List<?> l) {
                for (Object o : l) {
                    if (o instanceof SiteResult x) found.add(found(x.pos(), x.kind(), x.site()));
                    else if (o instanceof PrefabResult x) found.add(found(x.pos(), x.family(), null));
                    else if (o instanceof NearestResult x) found.add(found(place(x), x.ref(), x.site()));
                }
            } else if (r.result() instanceof RouteResult route) {
                for (RouteNode n : route.nodes()) found.add(found(n.pos(), n.kind(), n.site()));
                if (listsTrail(places.capabilities())) trail = trailOf(route);
            } else if (r.result() instanceof SiteText t) {
                // By the result's own type: siteText() casts, and threw on a route's words (build K, the hunt's describe).
                text = t.text().text();
            } else if (r.result() instanceof RouteText t) {
                text = t.summary().text();
            }
        }
        String why = null;
        try {
            why = r.why();
        } catch (LinkageError e) {
            // an older Hal's Mapper without why()
        }
        return new Answer(status, found, text, r.reason(), why, trail);
    }

    @Override
    public void cancel(Object handle) {
        if (handle instanceof Away a) Afar.send(a.world, () -> {
            if (a.handle != null) places.cancel(a.handle);
        });
        else places.cancel((Handle) handle);
    }

    /**
     * Where a nearest thing's alias is: a block itself, since a quest acts on it (a verb, a condition, another mod's
     * command); for anything else, the open floor beside it, where a player can stand.
     */
    static Pos place(NearestResult x) {
        return "block".equals(x.kind()) || x.standAt() == null ? x.pos() : x.standAt();
    }

    private static Found found(Pos p, String kind, SiteRef site) {
        return new Found(p.world(), p.x(), p.y(), p.z(), kind, site == null ? null : site.id());
    }

    /** A marker for these players; returns its id, or null with the reason logged by the caller. */
    @Override
    public String marker(String owner, List<String> players, Found at, String label, boolean exact, int radius) {
        World w = away(at.world());
        if (w != null) {
            marked.add(w.getName());
            return Afar.send(w, () -> marker(owner, players, at, label, exact, radius)) ? "sent to the world " + w.getName() : null;
        }
        List<UUID> ids = new ArrayList<>();
        for (String p : players) ids.add(UUID.fromString(p));
        Pos p = new Pos(at.world(), at.x(), at.y(), at.z());
        String l = label.length() > 48 ? label.substring(0, 48) : label;
        MarkerRequest m = exact ? MarkerRequest.exact(owner, Viewers.players(ids), p, l, "quest")
                : MarkerRequest.vague(owner, Viewers.players(ids), p, l, "quest", Math.max(8, Math.min(256, radius)));
        MarkerResult r = places.addMarker(m);
        return r.ok() ? r.id() : null;
    }

    @Override
    public int removeMarkers(String ownerPrefix) {
        for (String name : marked) {
            World w = away(name);
            if (w != null) Afar.send(w, () -> places.removeByOwner(ownerPrefix));
        }
        return places.removeByOwner(ownerPrefix);
    }

    boolean removeMarker(String id) {
        return places.removeMarker(id);
    }
}
