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
 * (constructor.md 3, "Area around here"). Called every 2 s by whoever owns the glow; each call is one puff, which the
 * client ends after {@link #LIFETIME}: the white beam never ends by itself.
 */
final class Glows {
    private Glows() {}

    /** The game's own soft glow at a block's top: the constructor's area edge. */
    static final String DEFAULT = "Block_Top_Glow";
    /**
     * A {@code highlight}'s look when the quest names no effect: Hal's Mapper's white beam, the game's
     * {@code Lore_Note_Glow}, drawn at the centre of the block ({@link #beam}).
     */
    static final String BEAM = "Lore_Note_Glow";
    /** How long one puff lasts, in seconds: a little over the 2 s between puffs, so a steady light doesn't blink. */
    static final float LIFETIME = 2.5f;
    /** Puffs around an area's edge. */
    static final int RING_POINTS = 24;

    /** One puff of {@code effect} at a place, seen by this player alone. False when it couldn't be sent. */
    static boolean at(String player, double x, double y, double z, String effect) {
        PlayerRef p = HytaleHost.player(player);
        Ref<EntityStore> ref = p == null ? null : p.getReference();
        if (ref == null || !ref.isValid()) return false;
        // A player in another world sees it from their world's thread, the only one that may read them.
        if (!Elsewhere.here(ref)) {
            Elsewhere.on(p, () -> {
                Ref<EntityStore> now = p.getReference();
                if (now != null && now.isValid() && Elsewhere.here(now)) send(now, x, y, z, effect);
            });
            return true;
        }
        return send(ref, x, y, z, effect);
    }

    private static boolean send(Ref<EntityStore> ref, double x, double y, double z, String effect) {
        try {
            ParticleUtil.spawnParticleEffect(effect == null ? DEFAULT : effect, x, y, z, 0f, 0f, 0f, 1f, null, null, List.of(ref), ref.getStore(), LIFETIME);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** One white beam in the block at {@code (x, y, z)}, drawn at its centre, seen by this player alone. */
    static boolean beam(String player, int x, int y, int z) {
        return at(player, x + 0.5, y + 0.5, z + 0.5, BEAM);
    }

    /** A ring of white beams at an area's edge, for this player (the purple squares of 1.0.0 are gone). */
    static void ring(String player, double cx, double cy, double cz, double radius) {
        for (double[] p : ringPoints(cx, cy, cz, radius, RING_POINTS)) at(player, p[0], p[1], p[2], BEAM);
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
