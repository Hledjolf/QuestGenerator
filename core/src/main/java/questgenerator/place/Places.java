package questgenerator.place;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The places side of QuestGenerator: what the core asks of a map provider, in its own terms, with no
 * game or Hal's Mapper types. Implementations: the stand-in ({@link StandIn}, fixed answers for tests and for
 * running without Hal's Mapper), and in the Hytale adapter, one over Hal's Mapper's {@code halsmapper.places}
 * contract. The native objective's markers implement {@link MarkerSink} alone.
 */
public final class Places {
    private Places() {}

    /** A block position in a world. */
    public record Pos(String world, long x, long y, long z) {}

    /**
     * One result: where it is, and what the provider knows about it.
     *
     * @param site  the provider's reference to the site (pass it back for words), or null
     * @param ref   the game id found ({@code findNearest}), or null
     * @param kind  the site kind, prefab family or node kind, or null
     */
    public record Found(Pos pos, String site, String ref, String kind) {}

    /** How an asked question stands. */
    public enum Status { PENDING, OK, NONE, NOT_AVAILABLE, FAILED }

    /** A question being answered later (the provider's handle). Polled about once a second, on the world thread. */
    public interface Ask {
        Status poll();

        /** With {@link Status#OK}: the results, nearest first (a route's nodes, in order). */
        List<Found> results();

        /** With {@link Status#OK}, for words: the text, in the asking player's language. */
        String text();

        /** With {@link Status#FAILED}: the provider's reason code. */
        String reason();

        void cancel();
    }

    /** Finding places and putting them into words (quest-format.md 6.2, 6.4, section 8 {@code describe}). */
    public interface PlaceSource {
        /**
         * What this install can answer now: {@code site:<kind>}, {@code prefabs}, {@code nearest:<kind>},
         * {@code route}, {@code describeSite:<style>}, {@code describeRoute:<style>}, {@code markers}.
         */
        Set<String> capabilities();

        Ask findSites(Pos near, Map<String, Object> query);

        Ask findPrefabs(Pos near, List<String> kinds);

        Ask findNearest(Pos near, Map<String, Object> query);

        Ask findRoute(Pos from, Found to, Map<String, Object> query);

        /** Words for a place ({@code from} null) or for the way there from {@code from}. */
        Ask describe(Found place, Pos from, String style, String player);
    }

    /**
     * A map marker (section 8 {@code marker}).
     *
     * @param owner   {@code quest:<mod id>:<quest>:<instance>}
     * @param viewers player ids
     * @param label   finished text, at most 48 characters
     * @param radius  for a vague marker, 8 to 256; 0 for an exact one
     */
    public record Marker(String owner, List<String> viewers, Pos pos, String label, String icon, long radius) {
        public boolean vague() {
            return radius > 0;
        }
    }

    /** Where markers go: Hal's Mapper's marker book, or the native objective's markers. */
    public interface MarkerSink {
        /** The marker's id, or null when it was refused (the reason is logged). */
        String add(Marker m);

        /** Removes every marker whose owner starts with the prefix (whole segments); returns how many. */
        int removeByOwner(String ownerPrefix);

        /** The owners of the markers under the prefix, to clean up after a restart. */
        List<String> listOwners(String ownerPrefix);
    }

    /** {@code describe}'s styles, best first: a style the install lacks falls back along this list. */
    public static final List<String> STYLES = List.of("riddle", "detailed", "terse");

    /** The style to ask for: the one wanted, or the next one down that the source can do; null if none. */
    public static String style(PlaceSource source, String wanted, boolean route) {
        String prefix = route ? "describeRoute:" : "describeSite:";
        int from = Math.max(0, STYLES.indexOf(wanted));
        for (int k = from; k < STYLES.size(); k++) {
            if (source.capabilities().contains(prefix + STYLES.get(k))) return STYLES.get(k);
        }
        return null;
    }

    /** QuestGenerator's own mod id: every marker owner it makes is under it. */
    public static final String MOD_ID = "Hledjolf:QuestGenerator";

    /** Every marker QuestGenerator owns starts with this. */
    public static final String OWNERS = "quest:" + MOD_ID + ":";

    /** The owner for an instance's markers: {@code quest:Hledjolf:QuestGenerator:<quest full id>:<instance>}. */
    public static String owner(String questFullId, long instance) {
        return OWNERS + questFullId + ":" + instance;
    }

    /** The instance id at the end of an owner, or -1. */
    public static long instanceOf(String owner) {
        int colon = owner.lastIndexOf(':');
        long n = 0;
        if (colon < 0 || colon == owner.length() - 1) return -1;
        for (int k = colon + 1; k < owner.length(); k++) {
            char c = owner.charAt(k);
            if (c < '0' || c > '9' || n > Long.MAX_VALUE / 10) return -1;
            n = n * 10 + (c - '0');
        }
        return n;
    }
}
