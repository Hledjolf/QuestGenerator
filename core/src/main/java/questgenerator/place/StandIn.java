package questgenerator.place;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import questgenerator.json.Json;

/**
 * A stand-in for Hal's Mapper: fixed answers from one JSON file, so every demo's Hal's Mapper road can
 * be tested headless, and the other road too (by leaving a capability out). Answers come at once.
 *
 * <pre>
 * { "capabilities": [ "site:caveEntrance", "prefabs", "nearest:ore", "route", "describeSite:terse", "markers" ],
 *   "sites":   { "caveEntrance": [ { "at": [120, 41, -388], "site": "default:3:-13:entrance:120,41,-388" } ] },
 *   "prefabs": { "Npc/Kweebec": [ { "at": [300, 70, 12] } ] },
 *   "nearest": { "ore": [ { "at": [131, 38, -402], "ref": "Ore_Copper" } ] },
 *   "route":   [ { "at": [100, 64, 0], "kind": "surface" }, { "at": [120, 41, -388], "kind": "entrance" } ],
 *   "words":   { "default:3:-13:entrance:120,41,-388": "A dark mouth under the cliff." } }
 * </pre>
 *
 * Positions are in the world {@code default} unless an entry gives {@code "world"}. A kind or family with no entry
 * answers {@code none}; one missing from {@code capabilities} answers {@code not available}.
 */
public final class StandIn implements Places.PlaceSource, Places.MarkerSink {

    private final Set<String> capabilities = new LinkedHashSet<>();
    private final Map<String, List<Places.Found>> sites = new LinkedHashMap<>();
    private final Map<String, List<Places.Found>> prefabs = new LinkedHashMap<>();
    private final Map<String, List<Places.Found>> nearest = new LinkedHashMap<>();
    private final List<Places.Found> route = new ArrayList<>();
    private final Map<String, String> words = new LinkedHashMap<>();
    private final Map<String, Places.Marker> markers = new LinkedHashMap<>();
    private int nextMarker = 1;

    /** Reads the stand-in's file; throws {@link IllegalArgumentException} on a bad one (it's a test fixture). */
    public StandIn(String json) {
        Map<String, Object> root = Json.parseObject(json);
        if (root.get("capabilities") instanceof List<?> l) {
            for (Object c : l) capabilities.add(String.valueOf(c));
        }
        group(root.get("sites"), sites);
        group(root.get("prefabs"), prefabs);
        group(root.get("nearest"), nearest);
        if (root.get("route") instanceof List<?> l) {
            for (Object o : l) route.add(found(o, null));
        }
        if (root.get("words") instanceof Map<?, ?> m) {
            for (Map.Entry<?, ?> e : m.entrySet()) words.put(String.valueOf(e.getKey()), String.valueOf(e.getValue()));
        }
    }

    private static void group(Object v, Map<String, List<Places.Found>> into) {
        if (!(v instanceof Map<?, ?> m)) return;
        for (Map.Entry<?, ?> e : m.entrySet()) {
            List<Places.Found> list = new ArrayList<>();
            if (e.getValue() instanceof List<?> l) {
                for (Object o : l) list.add(found(o, String.valueOf(e.getKey())));
            }
            into.put(String.valueOf(e.getKey()), list);
        }
    }

    private static Places.Found found(Object o, String kind) {
        if (!(o instanceof Map<?, ?> m) || !(m.get("at") instanceof List<?> at) || at.size() != 3) {
            throw new IllegalArgumentException("each stand-in place is { \"at\": [x, y, z], ... }");
        }
        long[] c = new long[3];
        for (int k = 0; k < 3; k++) {
            if (!(at.get(k) instanceof Long n)) throw new IllegalArgumentException("\"at\" is three whole numbers");
            c[k] = n;
        }
        String world = m.get("world") instanceof String w ? w : "default";
        return new Places.Found(new Places.Pos(world, c[0], c[1], c[2]), m.get("site") instanceof String s ? s : null,
                m.get("ref") instanceof String r ? r : null, m.get("kind") instanceof String k ? k : kind);
    }

    // ---- answers ------------------------------------------------------------------------------------------

    /** An answer that's ready at once. */
    record Fixed(Places.Status status, List<Places.Found> results, String text, String reason) implements Places.Ask {
        @Override
        public Places.Status poll() {
            return status;
        }

        @Override
        public void cancel() {}
    }

    private static Places.Ask notAvailable() {
        return new Fixed(Places.Status.NOT_AVAILABLE, List.of(), null, null);
    }

    private static Places.Ask of(List<Places.Found> found) {
        return found == null || found.isEmpty() ? new Fixed(Places.Status.NONE, List.of(), null, null)
                : new Fixed(Places.Status.OK, List.copyOf(found), null, null);
    }

    @Override
    public Set<String> capabilities() {
        return Set.copyOf(capabilities);
    }

    @Override
    public Places.Ask findSites(Places.Pos near, Map<String, Object> query) {
        String kind = String.valueOf(query.get("kind"));
        if (!capabilities.contains("site:" + kind)) return notAvailable();
        return of(sites.get(kind));
    }

    @Override
    public Places.Ask findPrefabs(Places.Pos near, List<String> kinds) {
        if (!capabilities.contains("prefabs")) return notAvailable();
        List<Places.Found> out = new ArrayList<>();
        for (String k : kinds) out.addAll(prefabs.getOrDefault(k, List.of()));
        return of(out);
    }

    @Override
    public Places.Ask findNearest(Places.Pos near, Map<String, Object> query) {
        String kind = String.valueOf(query.get("kind"));
        if (!capabilities.contains("nearest:" + kind)) return notAvailable();
        return of(nearest.get(kind));
    }

    @Override
    public Places.Ask findRoute(Places.Pos from, Places.Found to, Map<String, Object> query) {
        if (!capabilities.contains("route")) return notAvailable();
        return of(route);
    }

    @Override
    public Places.Ask describe(Places.Found place, Places.Pos from, String style, String player) {
        if (!capabilities.contains((from == null ? "describeSite:" : "describeRoute:") + style)) return notAvailable();
        String key = place.site() != null ? place.site() : place.pos().x() + "," + place.pos().y() + "," + place.pos().z();
        String text = words.get(from == null ? key : "route:" + key);
        return text == null ? new Fixed(Places.Status.NONE, List.of(), null, null) : new Fixed(Places.Status.OK, List.of(place), text, null);
    }

    // ---- markers ------------------------------------------------------------------------------------------

    @Override
    public String add(Places.Marker m) {
        if (!capabilities.contains("markers")) return null;
        if (!m.owner().startsWith(Places.OWNERS) || m.label().length() > 48 || (m.vague() && (m.radius() < 8 || m.radius() > 256))) return null;
        String id = "m" + nextMarker++;
        markers.put(id, m);
        return id;
    }

    @Override
    public int removeByOwner(String ownerPrefix) {
        int before = markers.size();
        markers.values().removeIf(m -> underPrefix(m.owner(), ownerPrefix));
        return before - markers.size();
    }

    @Override
    public List<String> listOwners(String ownerPrefix) {
        Set<String> out = new LinkedHashSet<>();
        for (Places.Marker m : markers.values()) {
            if (underPrefix(m.owner(), ownerPrefix)) out.add(m.owner());
        }
        return List.copyOf(out);
    }

    /** Whole segments: "a:b:1" is under "a:b:" and "a:b:1", not under "a:b:12". */
    static boolean underPrefix(String owner, String prefix) {
        if (!owner.startsWith(prefix)) return false;
        return owner.length() == prefix.length() || prefix.endsWith(":") || owner.charAt(prefix.length()) == ':';
    }

    /** The markers shown now, for tests. */
    public List<Places.Marker> markers() {
        return List.copyOf(markers.values());
    }
}
