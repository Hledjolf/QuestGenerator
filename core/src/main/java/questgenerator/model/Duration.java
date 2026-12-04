package questgenerator.model;

/**
 * A duration (quest-format.md 1.4): a whole number and a unit, {@code s}, {@code m}, {@code h} or {@code d}, in
 * real time unless prefixed {@code game:}.
 */
public record Duration(long amount, char unit, boolean gameTime) {

    /** The length in seconds (of real time, or of game time when {@link #gameTime()}). */
    public long seconds() {
        return switch (unit) {
            case 's' -> amount;
            case 'm' -> amount * 60;
            case 'h' -> amount * 3600;
            default -> amount * 86400;
        };
    }

    /** Parses {@code "30s"}, {@code "game:1d"}; null if it isn't a duration. */
    public static Duration parse(String s) {
        boolean game = s.startsWith("game:");
        String t = game ? s.substring(5) : s;
        if (t.length() < 2 || t.length() > 17) return null;
        char unit = t.charAt(t.length() - 1);
        if (unit != 's' && unit != 'm' && unit != 'h' && unit != 'd') return null;
        long n = 0;
        for (int k = 0; k < t.length() - 1; k++) {
            char c = t.charAt(k);
            if (c < '0' || c > '9') return null;
            n = n * 10 + (c - '0');
        }
        return new Duration(n, unit, game);
    }

    @Override
    public String toString() {
        return (gameTime ? "game:" : "") + amount + unit;
    }
}
