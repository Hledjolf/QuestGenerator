package questgenerator.run;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * {@code place_block} with {@code fill} and its own fallback (quest-format.md 8). A placed container owes
 * its kit to the first player to open it until the rewards mod has filled it: the debt is a ledger entry
 * ({@code fill@<pos>|<kit>} in group {@link #GROUP}), so it's saved with the instance and gone with it. Filling pays
 * it; the first opening pays it the other way, once. Generous Operator answers a fill before its {@code give}
 * returns, so a fill is never still pending when a player gets there; one heard after an opening is logged.
 */
public final class ChestFills {
    public static final String GROUP = "~fill";

    private ChestFills() {}

    public static String ref(String world, int x, int y, int z, String kit) {
        return prefix(world, x, y, z) + kit;
    }

    private static String prefix(String world, int x, int y, int z) {
        return "fill@" + new Pos(world, x, y, z).text() + "|";
    }

    /** The container at a position owes the kit to its first opener; the debt's ledger reference. */
    public static String owe(Instance in, String world, int x, int y, int z, String kit) {
        String ref = ref(world, x, y, z, kit);
        in.recordSpawn(GROUP, ref);
        return ref;
    }

    /** The rewards mod filled it: nothing's owed. False if an opener was already paid. */
    public static boolean filled(Instance in, String ref) {
        boolean owed = in.ledger().containsKey(ref);
        in.spawnGone(ref);
        return owed;
    }

    /** A kit owed by a running instance's container. */
    public record Owed(Instance in, String kit) {}

    /** Someone opened the block at a position: what its containers owed, now paid (forgotten), so only once. */
    public static List<Owed> opened(Iterable<Instance> running, String world, int x, int y, int z) {
        String prefix = prefix(world, x, y, z);
        List<Owed> out = new ArrayList<>();
        for (Instance in : running) {
            for (Map.Entry<String, String> l : in.ledger().entrySet()) {
                if (!GROUP.equals(l.getValue()) || !l.getKey().startsWith(prefix)) continue;
                in.spawnGone(l.getKey());
                out.add(new Owed(in, l.getKey().substring(prefix.length())));
            }
        }
        return out;
    }
}
