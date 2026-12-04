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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Every call QuestGenerator makes to Hal's Mapper's {@code halsmapper.places} contract (draft 0.5; release-1.0.md,
 * "Hal's Mapper: built in parallel, one boundary"): finding sites, prefabs and the nearest thing, routes, words,
 * and markers. It's the only class that names {@code hledjolf.halsmapper.api}, and it's touched only after
 * {@link #find} (QuestGenerator runs the same without Hal's Mapper: aliases that need it stay unfilled, and optional
 * ones let the quest take its plain road).
 *
 * <p>Answers come back in plain types ({@link Found}, {@link Answer}), so the rest of the adapter and its tests
 * don't need the API jar. Tests install a stand-in with {@code HalsMapperApi.install}, as the contract intends.
 */
final class HalsMapperPlaces {
    static final String CALLER = "Hledjolf:QuestGenerator";

    /** A place Hal's Mapper found: where to stand, its kind, and its site reference (for words and routes). */
    record Found(String world, int x, int y, int z, String kind, String site) {}

    /**
     * A poll's answer.
     *
     * @param status {@code pending}, {@code ok}, {@code none}, {@code notAvailable} or {@code failed}
     * @param found  places, nearest first (a route's nodes in order); empty unless {@code ok}
     * @param text   words, for a description
     * @param reason why it failed, or null
     * @param why    for {@code none}: {@code nothingMatched} or {@code notMappedYet} (contract 0.6), or null
     */
    record Answer(String status, List<Found> found, String text, String reason, String why) {
        Answer(String status, List<Found> found, String text, String reason) {
            this(status, found, text, reason, null);
        }

        boolean done() {
            return !"pending".equals(status);
        }
    }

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
    boolean can(String what) {
        Capabilities c = places.capabilities();
        return switch (what) {
            case "sites" -> c.sites() != null && !c.sites().isEmpty();
            case "prefabs" -> c.prefabs();
            case "nearest" -> c.nearest() != null && !c.nearest().isEmpty();
            case "route" -> c.route();
            case "markers" -> c.markers();
            case "describe" -> c.describeSite() != null && !c.describeSite().isEmpty();
            default -> false;
        };
    }

    /** The describe styles this install has, in the order the format falls back: the asked one, detailed, terse. */
    String style(String wanted, boolean route) {
        Capabilities c = places.capabilities();
        List<String> have = route ? c.describeRoute() : c.describeSite();
        if (have == null || have.isEmpty()) return null;
        for (String s : new String[] {wanted, "detailed", "terse"}) {
            if (s != null && have.contains(s)) return s;
        }
        return have.get(0);
    }

    static Pos pos(String world, double x, double y, double z) {
        return new Pos(world, (int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
    }

    Object findSites(String world, double x, double y, double z, Map<String, Object> query, int limit) {
        Map<String, Object> q = new LinkedHashMap<>(query);
        if (limit > 1 && !q.containsKey("limit")) q.put("limit", (long) limit);
        return places.findSites(pos(world, x, y, z), q);
    }

    Object findPrefabs(String world, double x, double y, double z, List<String> kinds, int limit) {
        return places.findPrefabs(pos(world, x, y, z), new PrefabQuery(List.copyOf(kinds), 128, Math.max(1, limit), 85));
    }

    Object findNearest(String world, double x, double y, double z, Map<String, Object> query, int limit) {
        Map<String, Object> q = new LinkedHashMap<>(query);
        if (limit > 1 && !q.containsKey("limit")) q.put("limit", (long) limit);
        return places.findNearest(pos(world, x, y, z), q);
    }

    /** A route, asked with the alias's own query (its keys are Hal's Mapper's); checkpoints default to records. */
    Object findRoute(String world, double x, double y, double z, String toWorld, double tx, double ty, double tz, Map<String, Object> query) {
        Map<String, Object> q = new LinkedHashMap<>(query);
        q.putIfAbsent("checkpoints", "records");
        return places.findRoute(pos(world, x, y, z), new SiteRef(null, pos(toWorld, tx, ty, tz)), q);
    }

    /** Words for a place ({@code from} null), or for the way there from {@code from}. */
    Object describe(Found at, String style, String player, double[] from, String fromWorld) {
        SiteRef ref = new SiteRef(at.site(), new Pos(at.world(), at.x(), at.y(), at.z()));
        UUID who = player == null ? null : UUID.fromString(player);
        if (from != null) return places.describeRoute(pos(fromWorld, from[0], from[1], from[2]), ref, style, who);
        return places.describeSite(ref, style, who);
    }

    Answer poll(Object handle) {
        PollResult r = places.poll((Handle) handle);
        PollStatus s = r.status();
        String status = s == PollStatus.PENDING ? "pending" : s == PollStatus.OK ? "ok" : s == PollStatus.NONE ? "none"
                : s == PollStatus.NOT_AVAILABLE ? "notAvailable" : "failed";
        List<Found> found = new ArrayList<>();
        String text = null;
        if (s == PollStatus.OK) {
            if (r.result() instanceof List<?> l) {
                for (Object o : l) {
                    if (o instanceof SiteResult x) found.add(found(x.pos(), x.kind(), x.site()));
                    else if (o instanceof PrefabResult x) found.add(found(x.pos(), x.family(), null));
                    else if (o instanceof NearestResult x) found.add(found(x.standAt() != null ? x.standAt() : x.pos(), x.ref(), x.site()));
                }
            } else if (r.result() instanceof RouteResult route) {
                for (RouteNode n : route.nodes()) found.add(found(n.pos(), n.kind(), n.site()));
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
        return new Answer(status, found, text, r.reason(), why);
    }

    void cancel(Object handle) {
        places.cancel((Handle) handle);
    }

    /** Hal's Mapper's {@code why} for "less than half the search area surveyed" (contract 0.6). */
    static final String NOT_MAPPED_YET = "notMappedYet";

    private static Found found(Pos p, String kind, SiteRef site) {
        return new Found(p.world(), p.x(), p.y(), p.z(), kind, site == null ? null : site.id());
    }

    /** A marker for these players; returns its id, or null with the reason logged by the caller. */
    String marker(String owner, List<String> players, Found at, String label, boolean exact, int radius) {
        List<UUID> ids = new ArrayList<>();
        for (String p : players) ids.add(UUID.fromString(p));
        Pos p = new Pos(at.world(), at.x(), at.y(), at.z());
        String l = label.length() > 48 ? label.substring(0, 48) : label;
        MarkerRequest m = exact ? MarkerRequest.exact(owner, Viewers.players(ids), p, l, "quest")
                : MarkerRequest.vague(owner, Viewers.players(ids), p, l, "quest", Math.max(8, Math.min(256, radius)));
        MarkerResult r = places.addMarker(m);
        return r.ok() ? r.id() : null;
    }

    int removeMarkers(String ownerPrefix) {
        return places.removeByOwner(ownerPrefix);
    }

    boolean removeMarker(String id) {
        return places.removeMarker(id);
    }

    /**
     * The first place not within {@code within} blocks of any excluded position ({@code exclude}, quest-format.md
     * 6.2); null when all are excluded.
     */
    static Found pick(List<Found> found, List<double[]> excluded, double within) {
        for (Found f : found) {
            boolean near = false;
            for (double[] e : excluded) {
                double dx = f.x() - e[0], dy = f.y() - e[1], dz = f.z() - e[2];
                if (dx * dx + dy * dy + dz * dz <= within * within) near = true;
            }
            if (!near) return f;
        }
        return null;
    }
}
