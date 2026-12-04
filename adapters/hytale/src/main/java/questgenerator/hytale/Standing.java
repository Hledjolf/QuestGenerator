package questgenerator.hytale;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Set;

/**
 * Where a spawned NPC or a placed giver stands (quest-format.md, the npc alias's {@code within}):
 * the spot nearest the wanted one with solid ground and two clear blocks above it, at about the anchor's own
 * height (within {@value #RISE} blocks up or down), reachable on foot from the anchor. Null when there's none
 * within the distance; then the caller falls back to the surface. Pure: the world is asked through {@link World}.
 */
final class Standing {
    private Standing() {}

    /** How far up or down from the anchor's height a spot may be. */
    static final int RISE = 4;

    /** How far one step may climb (a block) or drop (three blocks) while walking. */
    static final int CLIMB = 1, DROP = 3;

    /** Cells looked at, at most, so a huge {@code within} can't stall the world thread. */
    static final int MOST = 40_000;

    /** The world as the search sees it: 1 solid, 0 clear, -1 not loaded. */
    interface World {
        int solid(int x, int y, int z);
    }

    /**
     * The standing cell (the block the feet are in) nearest to {@code (tx, tz)} among those reachable on foot from
     * the anchor, or null.
     *
     * @param ax      the anchor (feet), in blocks
     * @param tx      where the caller would like it (a scattered spot within {@code within}), x
     * @param tz      the same, z
     * @param within  how far from the anchor, across, a spot may be
     */
    static int[] find(World w, double ax, double ay, double az, double tx, double tz, double within) {
        int x0 = (int) Math.floor(ax), y0 = (int) Math.floor(ay), z0 = (int) Math.floor(az);
        int[] start = nearestStand(w, x0, y0, z0);
        if (start == null) return null;
        double r = Math.max(1, within);
        ArrayDeque<int[]> queue = new ArrayDeque<>();
        Set<Long> seen = new HashSet<>();
        queue.add(start);
        seen.add(key(start[0], start[1], start[2]));
        int[] best = null;
        double bestD = Double.MAX_VALUE;
        int looked = 0;
        while (!queue.isEmpty() && looked++ < MOST) {
            int[] c = queue.poll();
            double d = sq(c[0] + 0.5 - tx) + sq(c[2] + 0.5 - tz);
            if (d < bestD || (d == bestD && Math.abs(c[1] - y0) < Math.abs(best[1] - y0))) {
                best = c;
                bestD = d;
            }
            for (int[] dir : DIRS) {
                int nx = c[0] + dir[0], nz = c[2] + dir[1];
                if (sq(nx + 0.5 - ax) + sq(nz + 0.5 - az) > r * r) continue;
                for (int dy = CLIMB; dy >= -DROP; dy--) {
                    int ny = c[1] + dy;
                    if (Math.abs(ny - y0) > RISE) continue;
                    if (!stands(w, nx, ny, nz)) continue;
                    // Climbing needs headroom over where it stands now; dropping needs the way down clear.
                    if (dy > 0 && w.solid(c[0], c[1] + 2, c[2]) != 0) continue;
                    if (dy < 0 && !clearDown(w, nx, c[1], ny, nz)) continue;
                    if (seen.add(key(nx, ny, nz))) queue.add(new int[] { nx, ny, nz });
                    break;
                }
            }
        }
        return best;
    }

    private static final int[][] DIRS = { { 1, 0 }, { -1, 0 }, { 0, 1 }, { 0, -1 } };

    /** Solid ground under the cell and two clear blocks: the cell and the one above. */
    static boolean stands(World w, int x, int y, int z) {
        return w.solid(x, y - 1, z) == 1 && w.solid(x, y, z) == 0 && w.solid(x, y + 1, z) == 0;
    }

    private static boolean clearDown(World w, int x, int from, int to, int z) {
        for (int y = from + 1; y > to; y--) {
            if (w.solid(x, y, z) != 0) return false;
        }
        return true;
    }

    /** The standing cell in the anchor's column nearest its height, within {@link #RISE}; or null. */
    static int[] nearestStand(World w, int x, int y, int z) {
        for (int d = 0; d <= RISE; d++) {
            if (stands(w, x, y - d, z)) return new int[] { x, y - d, z };
            if (d > 0 && stands(w, x, y + d, z)) return new int[] { x, y + d, z };
        }
        return null;
    }

    private static double sq(double v) {
        return v * v;
    }

    private static long key(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFF);
    }
}
