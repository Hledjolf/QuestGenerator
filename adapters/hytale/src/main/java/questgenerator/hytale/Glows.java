package questgenerator.hytale;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.ParticleUtil;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import java.util.ArrayList;
import java.util.List;

/**
 * Glows only one player sees (probe 16: a particle effect sent with a viewer list): the {@code highlight} action's
 * glow at a place (quest-format.md 8), and the constructor's glow at the edge of an area around the author
 * (constructor.md 3, "Area around here"). Called every 2 s by whoever owns the glow; each call is one puff.
 */
final class Glows {
    private Glows() {}

    /** The game's own soft glow at a block's top, used when a quest names no effect. */
    static final String DEFAULT = "Block_Top_Glow";
    /** How far a highlight is seen from (quest-format.md 8). */
    static final double SEEN_WITHIN = 48;
    /** Puffs around an area's edge. */
    static final int RING_POINTS = 24;

    /** One puff of {@code effect} at a place, seen by this player alone. False when it couldn't be sent. */
    static boolean at(String player, double x, double y, double z, String effect) {
        PlayerRef p = HytaleHost.player(player);
        Ref<EntityStore> ref = p == null ? null : p.getReference();
        if (ref == null || !ref.isValid()) return false;
        try {
            ParticleUtil.spawnParticleEffect(effect == null ? DEFAULT : effect, x, y, z, List.of(ref), ref.getStore());
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** A ring of puffs at an area's edge, for this player. */
    static void ring(String player, double cx, double cy, double cz, double radius) {
        for (double[] p : ringPoints(cx, cy, cz, radius, RING_POINTS)) at(player, p[0], p[1], p[2], DEFAULT);
    }

    /** Points spaced evenly around a horizontal circle, a block above the centre's height. */
    static List<double[]> ringPoints(double cx, double cy, double cz, double radius, int n) {
        List<double[]> out = new ArrayList<>();
        for (int k = 0; k < n; k++) {
            double a = 2 * Math.PI * k / n;
            out.add(new double[] {cx + radius * Math.cos(a), cy + 1, cz + radius * Math.sin(a)});
        }
        return out;
    }
}
