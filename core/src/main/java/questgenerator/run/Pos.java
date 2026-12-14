package questgenerator.run;

import java.util.Locale;

/**
 * A position in a world, as alias values hold it: {@code @<world>:<x>,<y>,<z>} (two decimals). An NPC or a spawn is
 * held by its entity id instead, which isn't a position ({@link #parse} gives null for it).
 */
public record Pos(String world, double x, double y, double z) {

    /** The alias value for this position. */
    public String text() {
        return String.format(Locale.ROOT, "@%s:%.2f,%.2f,%.2f", world, x, y, z);
    }

    /** A position from an alias value, or null when it isn't one (an entity id, a route, nothing). */
    public static Pos parse(String s) {
        if (s == null || !s.startsWith("@")) return null;
        int colon = s.lastIndexOf(':');
        if (colon < 1) return null;
        String rest = s.substring(colon + 1);
        int c1 = rest.indexOf(',');
        int c2 = c1 < 0 ? -1 : rest.indexOf(',', c1 + 1);
        if (c2 < 0 || rest.indexOf(',', c2 + 1) >= 0) return null;
        try {
            return new Pos(s.substring(1, colon), Double.parseDouble(rest.substring(0, c1)), Double.parseDouble(rest.substring(c1 + 1, c2)),
                    Double.parseDouble(rest.substring(c2 + 1)));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** The corner of the block it's in. */
    public Pos block() {
        return new Pos(world, Math.floor(x), Math.floor(y), Math.floor(z));
    }

    /** {x, y, z}. */
    public double[] xyz() {
        return new double[] {x, y, z};
    }

    /** The straight-line distance to {x, y, z}. */
    public double distance(double[] p) {
        double dx = x - p[0], dy = y - p[1], dz = z - p[2];
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /** This position moved by {dx, dy, dz}. */
    public Pos plus(double dx, double dy, double dz) {
        return new Pos(world, x + dx, y + dy, z + dz);
    }
}
