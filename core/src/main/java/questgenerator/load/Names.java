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

    /** The local part of a content id. */
    public static String localOf(String contentId) {
        int slash = contentId.indexOf('/');
        return slash < 0 ? contentId : contentId.substring(slash + 1);
    }
}
