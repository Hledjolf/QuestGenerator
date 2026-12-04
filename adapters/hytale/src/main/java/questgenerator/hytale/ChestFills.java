package questgenerator.hytale;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import questgenerator.run.Instance;

/**
 * {@code place_block} with {@code fill} and its own fallback (quest-format.md 8). A placed container owes
 * its kit to the first player to open it until Generous Operator has filled it: the debt is a ledger entry
 * ({@code fill@<pos>|<kit>} in group {@link #GROUP}), so it's saved with the instance and gone with it. Filling pays
 * it; the first opening pays it the other way, once. Generous Operator answers a fill before its {@code give}
 * returns, so a fill is never still pending when a player gets there; one heard after an opening is logged.
 */
final class ChestFills {
    static final String GROUP = "~fill";

    private ChestFills() {}

    static String ref(String world, int x, int y, int z, String kit) {
        return prefix(world, x, y, z) + kit;
    }

    private static String prefix(String world, int x, int y, int z) {
        return "fill@" + new HytaleHost.Pos(world, x, y, z).text() + "|";
    }

    /** The container at a position owes the kit to its first opener; the debt's ledger reference. */
    static String owe(Instance in, String world, int x, int y, int z, String kit) {
        String ref = ref(world, x, y, z, kit);
        in.recordSpawn(GROUP, ref);
        return ref;
    }

    /** Generous Operator filled it: nothing's owed. False if an opener was already paid. */
    static boolean filled(Instance in, String ref) {
        boolean owed = in.ledger().containsKey(ref);
        in.spawnGone(ref);
        return owed;
    }

    /** A kit owed by a running instance's container. */
    record Owed(Instance in, String kit) {}

    /** Someone opened the block at a position: what its containers owed, now paid (forgotten), so only once. */
    static List<Owed> opened(Iterable<Instance> running, String world, int x, int y, int z) {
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
