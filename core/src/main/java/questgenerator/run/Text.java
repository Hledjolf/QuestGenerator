package questgenerator.run;

import java.util.function.Function;

/**
 * Placeholders in translated text (quest-format.md, "Placeholders"): {@code {count}}, {@code {target}},
 * {@code {fact:<name>}}, {@code {player}}, {@code {players}} and the rest. QuestGenerator fills them after the
 * game has translated the key; an unknown placeholder, or one with no value here, is left as written.
 */
public final class Text {
    private Text() {}

    /** Fills every {@code {name}} that {@code value} knows (returns non-null for). */
    public static String fill(String s, Function<String, String> value) {
        if (s == null || s.indexOf('{') < 0) return s;
        StringBuilder out = new StringBuilder(s.length() + 16);
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            int close = c == '{' ? s.indexOf('}', i + 1) : -1;
            if (close > i + 1) {
                String name = s.substring(i + 1, close);
                String v = name.indexOf('{') < 0 ? value.apply(name) : null;
                if (v != null) {
                    out.append(v);
                    i = close + 1;
                    continue;
                }
            }
            out.append(c);
            i++;
        }
        return out.toString();
    }

    /** A fact's value as text: whole numbers without a decimal point, flags as yes or no. */
    public static String of(Object v) {
        if (v == null) return null;
        if (v instanceof Double d && d == Math.rint(d) && !d.isInfinite()) return String.valueOf(d.longValue());
        if (v instanceof Float f && f == Math.rint(f) && !f.isInfinite()) return String.valueOf(f.longValue());
        if (v instanceof Boolean b) return b ? "yes" : "no";
        return String.valueOf(v);
    }

    /**
     * The instance's own placeholders for one player: {@code {fact:<name>}} for that player (facts of every scope),
     * {@code {player}} as {@code playerName}, and {@code {players}} as the participants' names.
     */
    public static Function<String, String> of(Instance in, String player, String playerName, Function<String, String> nameOf) {
        return name -> {
            if (name.startsWith("fact:")) {
                return in == null ? null : of(in.fact(name.substring(5), player));
            }
            if (name.equals("player")) return playerName;
            if (name.equals("players") && in != null) {
                StringBuilder b = new StringBuilder();
                for (String p : in.participants()) {
                    String n = nameOf.apply(p);
                    if (n == null) continue;
                    if (b.length() > 0) b.append(", ");
                    b.append(n);
                }
                return b.length() == 0 ? null : b.toString();
            }
            return null;
        };
    }
}
