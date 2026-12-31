package questgenerator.load;

/** The id rules of quest-format.md 1.2 and the number bound of 1.3. */
public final class Names {
    private Names() {}

    public static final long MAX_WHOLE = 1L << 53;

    /** {@code [a-z0-9][a-z0-9_-]*}, at most 64 characters. */
    public static boolean isLocalId(String s) {
        if (s == null || s.isEmpty() || s.length() > 64) return false;
        for (int k = 0; k < s.length(); k++) {
            char c = s.charAt(k);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || (k > 0 && (c == '-' || c == '_'));
            if (!ok) return false;
        }
        return true;
    }

    /** A mod id as the ecosystem writes them ({@code Hledjolf:CalendarSeasons}): letters, digits, {@code : . _ -}. */
    public static boolean isModId(String s) {
        if (s == null || s.isEmpty() || s.length() > 128) return false;
        for (int k = 0; k < s.length(); k++) {
            char c = s.charAt(k);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || c == ':' || c == '.' || c == '_' || c == '-';
            if (!ok) return false;
        }
        return true;
    }

    /** A local id, or {@code <mod id>/<local id>}. */
    public static boolean isContentId(String s) {
        if (s == null) return false;
        int slash = s.indexOf('/');
        if (slash < 0) return isLocalId(s);
        return slash == s.lastIndexOf('/') && isModId(s.substring(0, slash)) && isLocalId(s.substring(slash + 1));
    }

    /** The mod part of a full content id, or {@code ownMod} for a local one. */
    public static String modOf(String contentId, String ownMod) {
        int slash = contentId.indexOf('/');
        return slash < 0 ? ownMod : contentId.substring(0, slash);
    }

    /**
     * The ids nearest to one that isn't known, best first: those that hold it or are held by it, then those a few letters
     * off. Local ids are compared, whatever the case.
     */
    public static java.util.List<String> nearest(String given, java.util.Collection<String> ids, int most) {
        String g = localOf(given).toLowerCase(java.util.Locale.ROOT);
        java.util.Map<String, Integer> score = new java.util.HashMap<>();
        for (String id : ids) {
            String l = localOf(id).toLowerCase(java.util.Locale.ROOT);
            int off = distance(g, l);
            if (g.length() >= 3 && (l.contains(g) || l.length() >= 3 && g.contains(l))) score.put(id, off - 1000);
            else if (off <= Math.max(2, Math.min(g.length(), l.length()) / 3)) score.put(id, off);
        }
        java.util.List<String> out = new java.util.ArrayList<>(score.keySet());
        out.sort(java.util.Comparator.<String>comparingInt(score::get).thenComparing(x -> x));
        return out.size() > most ? java.util.List.copyOf(out.subList(0, most)) : out;
    }

    /**
     * What an operator is told when no player by that name is online: that every world was searched, and the nearest
     * name that is online.
     *
     * @param uuid whether the command takes a UUID for a player who's away
     */
    public static String noPlayer(String given, java.util.Collection<String> online, boolean uuid) {
        java.util.List<String> near = nearest(given, online, 1);
        return "No player " + given + " online in any world" + (uuid ? " (or give their UUID)" : "") + "."
                + (near.isEmpty() ? "" : " Did you mean " + near.get(0) + "?");
    }

    /** How many letters must be added, left out or changed to make one word the other. */
    private static int distance(String a, String b) {
        int[] row = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) row[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            int corner = row[0];
            row[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int up = row[j];
                row[j] = Math.min(Math.min(row[j], row[j - 1]) + 1, corner + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
                corner = up;
            }
        }
        return row[b.length()];
    }

    /** The local part of a content id. */
    public static String localOf(String contentId) {
        int slash = contentId.indexOf('/');
        return slash < 0 ? contentId : contentId.substring(slash + 1);
    }
}
