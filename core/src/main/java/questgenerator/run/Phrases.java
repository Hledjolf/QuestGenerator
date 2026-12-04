package questgenerator.run;

/** Matching what a player says (7.2 {@code speak}, 10 {@code keyword}): case, punctuation and spacing ignored. */
public final class Phrases {
    private Phrases() {}

    /** Lower case, letters and digits only. "Hail, Guide!" and "hail guide" are both "hailguide". */
    public static String normal(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int k = 0; k < s.length(); ) {
            int cp = s.codePointAt(k);
            if (Character.isLetterOrDigit(cp)) b.appendCodePoint(Character.toLowerCase(cp));
            k += Character.charCount(cp);
        }
        return b.toString();
    }

    /** Whether {@code said} is the phrase, or (with {@code contains}) holds it. */
    public static boolean heard(String said, String phrase, boolean contains) {
        String p = normal(phrase);
        if (p.isEmpty()) return false;
        String s = normal(said);
        return contains ? s.contains(p) : s.equals(p);
    }
}
