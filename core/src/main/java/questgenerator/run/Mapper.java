package questgenerator.run;

import java.util.List;
import java.util.Map;

/**
 * A map provider as the {@link Director} asks it: finding sites, prefabs and the nearest thing, routes, words and
 * markers. On Hytale it's Hal's Mapper's {@code halsmapper.places} contract, behind the adapter's own seam; tests use
 * a stand-in. Questions are asked once and polled about once a second, by handle.
 */
public interface Mapper {

    /** Hal's Mapper's {@code why} for "less than half the search area surveyed" (contract 0.6). */
    String NOT_MAPPED_YET = "notMappedYet";

    /** A place it found: where to stand, its kind, and its site reference (for words and routes). */
    record Found(String world, int x, int y, int z, String kind, String site) {}

    /**
     * A poll's answer.
     *
     * @param status {@code pending}, {@code ok}, {@code none}, {@code notAvailable} or {@code failed}
     * @param found  places, nearest first (a route's nodes in order); empty unless {@code ok}
     * @param text   words, for a description
     * @param reason why it failed, or null
     * @param why    for {@code none}: {@code nothingMatched} or {@code notMappedYet}, or null
     * @param trail  a route's trail (points to light, {x, y, z} each), when the provider gives one; else empty
     */
    record Answer(String status, List<Found> found, String text, String reason, String why, List<int[]> trail) {
        public Answer(String status, List<Found> found, String text, String reason) {
            this(status, found, text, reason, null, List.of());
        }

        public Answer(String status, List<Found> found, String text, String reason, String why) {
            this(status, found, text, reason, why, List.of());
        }

        public boolean done() {
            return !"pending".equals(status);
        }
    }

    /** What this install answers: {@code sites}, {@code prefabs}, {@code nearest}, {@code route}, {@code markers}, {@code describe}, {@code trail}. */
    boolean can(String what);

    Object findSites(Pos from, Map<String, Object> query, int limit);

    Object findPrefabs(Pos from, List<String> kinds, int limit);

    Object findNearest(Pos from, Map<String, Object> query, int limit);

    /** A route, asked with the alias's own query (its keys are the provider's). */
    Object findRoute(Pos from, Pos to, Map<String, Object> query);

    /** Words for a place ({@code from} null), or for the way there from {@code from}. */
    Object describe(Found at, String style, String player, Pos from);

    /** The describe style to ask for: the one wanted or the next one down this install has; null with none. */
    String style(String wanted, boolean route);

    Answer poll(Object handle);

    void cancel(Object handle);

    /** A marker for these players; its id, or null when it was refused. */
    String marker(String owner, List<String> players, Found at, String label, boolean exact, int radius);

    /** Removes every marker under an owner prefix; how many. */
    int removeMarkers(String ownerPrefix);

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
