package questgenerator.model;

/**
 * A count (quest-format.md 1.5, and 7.2 for {@link OfFact}): rolled once when the action or step that uses it
 * starts.
 */
public sealed interface Count permits Count.Whole, Count.Dice, Count.Scaled, Count.OfFact {

    /** A fixed number. */
    record Whole(long value) implements Count {}

    /** {@code NdS}, then {@code +K}, {@code -K} or {@code xK}: {@code "4d6+20"}, {@code "3d6x10"}. */
    record Dice(long dice, long sides, long plus, long times, String text) implements Count {

        /** Parses a dice expression; null if it isn't one. */
        public static Dice parse(String s) {
            int d = s.indexOf('d');
            if (d <= 0) return null;
            long n = digits(s, 0, d);
            int k = d + 1;
            int end = k;
            while (end < s.length() && Character.isDigit(s.charAt(end))) end++;
            long sides = digits(s, k, end);
            if (n < 1 || sides < 1) return null;
            if (end == s.length()) return new Dice(n, sides, 0, 1, s);
            char op = s.charAt(end);
            long m = digits(s, end + 1, s.length());
            if (m < 0) return null;
            return switch (op) {
                case '+' -> new Dice(n, sides, m, 1, s);
                case '-' -> new Dice(n, sides, -m, 1, s);
                case 'x' -> m < 1 ? null : new Dice(n, sides, 0, m, s);
                default -> null;
            };
        }

        /** The digits in [from, to) as a number, or -1 if there are none, they aren't all digits, or too many. */
        private static long digits(String s, int from, int to) {
            if (from >= to || to - from > 9) return -1;
            long v = 0;
            for (int k = from; k < to; k++) {
                char c = s.charAt(k);
                if (c < '0' || c > '9') return -1;
                v = v * 10 + (c - '0');
            }
            return v;
        }
    }

    /** A count that depends on the server: {@code base}, plus {@code perPlayer} for each player online, clamped. */
    record Scaled(Count base, long perPlayer, long min, Long max) implements Count {}

    /** Read from a fact whenever progress is checked (objective counts only). */
    record OfFact(String fact) implements Count {}
}
