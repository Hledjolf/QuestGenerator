package questgenerator.run;

import java.util.HashSet;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import questgenerator.model.Binding;
import questgenerator.model.Node;

/**
 * {@code place_block} (quest-format.md 8; in 1.0.x without {@code mark_for}): where the block goes, what was there
 * (kept in the ledger, {@code block@<pos>|<old>|<placed>} in {@link #BLOCK_GROUP}), filling it, and putting it back at
 * the end unless players opened or changed it. Blocks in chunks that aren't loaded wait, and are given up after ten
 * minutes.
 */
final class Placing {
    private final Director d;

    Placing(Director d) {
        this.d = d;
    }

    /** The ledger group of blocks a quest placed. */
    static final String BLOCK_GROUP = "~blocks";
    /** A placed block's ledger entry starts with this, then the position's alias text ({@code @<world>:...}). */
    static final String BLOCK_PREFIX = "block@";
    /** How long a block or a cleanup waits for its chunk. */
    static final long WAIT_MILLIS = 600_000;
    /** How often a chunk is asked to load, at most. */
    static final long ASK_EVERY_MILLIS = 30_000;

    private record PendingBlock(Instance in, Node n, long since) {}

    private record PendingCleanup(Instance in, String world, int x, int y, int z, String old, String placed, long since) {}

    private final List<PendingBlock> pendingBlocks = new ArrayList<>();
    private final List<PendingCleanup> pendingCleanups = new ArrayList<>();
    /** Chunks asked to load for a pending block, and when. */
    private final Map<String, Long> loadAsked = new HashMap<>();
    /** Blocks players have used (opened) since the server started, by "world x,y,z". */
    private final Set<String> touched = new HashSet<>();
    /** Opened chests from an author's finished test, by author. */
    private final Map<String, List<Leftover>> leftovers = new HashMap<>();

    private record Leftover(String world, int x, int y, int z, String old, String placed) {}

    void place(Host.Action a) {
        if (!place(a.instance(), a.action())) {
            pendingBlocks.add(new PendingBlock(a.instance(), a.action(), d.game.millis()));
            d.log(a.instance(), "place_block at " + a.action().pointer() + ": its chunk isn't loaded yet; placed when it is");
        }
    }

    /** Places it; false only when its chunk isn't loaded (try again later). Other failures are logged and done. */
    private boolean place(Instance in, Node n) {
        Pos at = d.where(in, n.text("at"));
        Binding.ThingBinding b = Director.thingOf(in, n.text("block"));
        String id = b == null ? null : b.block();
        if (at == null || id == null) {
            d.log(in, "place_block at " + n.pointer() + ": " + (at == null ? "alias " + n.text("at") + " isn't filled" : "no block bound"));
            return true;
        }
        String world = at.world();
        if (!d.game.hasWorld(world)) {
            d.log(in, "place_block at " + n.pointer() + ": the world " + world + " isn't running, skipped");
            return true;
        }
        int x = (int) Math.floor(at.x());
        int z = (int) Math.floor(at.z());
        // Where the quest placed a block before (its alias was moved there), it goes in the same cell, not on top of it.
        int y = placedAt(in, world, x, (int) Math.floor(at.y()), z) ? (int) Math.floor(at.y()) : height(in, n, at, world, x, z);
        String old = d.game.block(world, x, y, z);
        if (old == null) {
            // Not loaded: ask for it (every 30 s at most per chunk), and place it once it is.
            String chunk = world + " " + (x >> 5) + "," + (z >> 5);
            long now = d.game.millis();
            Long asked = loadAsked.get(chunk);
            if (asked == null || now - asked > ASK_EVERY_MILLIS) {
                loadAsked.put(chunk, now);
                d.game.loadChunk(world, x, y, z);
            }
            return false;
        }
        String facing = n.text("facing");
        int turn = facing == null ? -1 : d.game.facingOf(id, facing);
        if (facing != null && turn < 0) d.log(in, "place_block " + id + ": it can't face " + facing + ", placed its own way");
        if (!(turn < 0 ? d.game.setBlock(world, x, y, z, id) : d.game.setBlock(world, x, y, z, id, turn))) {
            d.log(in, "place_block " + id + " at " + x + "," + y + "," + z + ": couldn't (unknown block?)");
            return true;
        }
        // Placed there again (a step that puts its block back): cleanup still restores what stood there first.
        String here = BLOCK_PREFIX + new Pos(world, x, y, z).text() + "|";
        String first = old;
        for (String k : in.ledger().keySet()) {
            if (!k.startsWith(here)) continue;
            int bar = k.indexOf('|', here.length());
            if (bar > 0) first = k.substring(here.length(), bar);
        }
        in.forget(here);
        in.recordSpawn(BLOCK_GROUP, here + first + "|" + id);
        // The alias is where the block really went (on the ground, or under it), so "use it at" counts there.
        in.fillAlias(n.text("at"), new Pos(world, x + 0.5, y, z + 0.5).text());
        d.log(in, "place_block " + id + (n.flag("bury") ? " (buried)" : "") + (turn < 0 ? "" : " facing " + facing + " (" + turn + ")") + " at " + x + "," + y + "," + z + (world.equals(d.game.defaultWorld()) ? "" : " in " + world) + ", was " + old);
        if (n.text("fill") != null) {
            if (in.paidBefore.contains(FILL + n.pointer())) {
                d.log(in, "place_block fill " + n.text("fill") + ": opened before they started over, so it's empty this time");
            } else {
                if (!in.test) in.recordSpawn(FILLED_GROUP, filled(world, x, y, z) + n.pointer());
                fill(in, n.text("fill"), world, x, y, z);
            }
        }
        return true;
    }

    /** What {@link Instance#paid} calls a chest that was opened; its action's pointer follows. */
    private static final String FILL = "fill ";
    /** The ledger group noting which action filled which chest. */
    private static final String FILLED_GROUP = "~filled";

    private static String filled(String world, int x, int y, int z) {
        return "filled@" + new Pos(world, x, y, z).text() + "|";
    }

    /**
     * Where it stands (quest-format.md 6, opening). A place found by the map provider (a site, a prefab, a route's
     * end) or a fixed one is used as it is, on the floor at its own height: the ground's height is the top of the
     * column, which over a cave is its roof. A spot set a distance from somewhere follows the spawn rule: solid
     * ground at about its own height, else the surface; one with a height (a y offset) exactly where it says. A buried
     * one goes two blocks under its floor.
     */
    private static boolean placedAt(Instance in, String world, int x, int y, int z) {
        String here = BLOCK_PREFIX + new Pos(world, x, y, z).text() + "|";
        for (String k : in.ledger().keySet()) {
            if (k.startsWith(here)) return true;
        }
        return false;
    }

    private int height(Instance in, Node n, Pos at, String world, int x, int z) {
        double ground = d.game.groundY(world, at.x(), at.z(), at.y());
        Node alias = in.aliasNode(n.text("at"));
        // An offset with a height is taken as written (6.2): a stalactite hangs from the stone four blocks up, in the air.
        if (alias != null && alias.fields().get("offset") != null && Things.offset(alias)[1] != 0 && !n.flag("bury")) {
            return (int) Math.floor(at.y());
        }
        String anchor = alias == null ? null : alias.text("anchor");
        boolean found = alias == null || "route".equals(alias.type()) || anchor != null && List.of("site", "prefab", "nearest", "place").contains(anchor);
        int[] floor = n.flag("bury") && !found ? null : d.game.floorNear(world, x, (int) Math.floor(at.y()), z);
        int y;
        if (floor != null) y = floor[1];
        else if (found) y = (int) Math.floor(at.y());
        else y = (int) Math.floor(!n.flag("bury") || Math.abs(ground - at.y()) <= 24 ? ground : at.y());
        return n.flag("bury") ? y - 2 : y;
    }

    // ---- fill ---------------------------------------------------------------------------------------------

    /**
     * Fills a placed container from the kit. Until it's filled, the kit is owed to the first player to open it
     * ({@link #opened}): if filling isn't there, or it's refused, that's how the treasure comes, once. Try it never
     * fills; it says what would be in it.
     */
    private void fill(Instance in, String kit, String world, int x, int y, int z) {
        if (in.test) {
            for (String p : in.participants()) d.game.chat(p, "[Try it] The chest would be filled with " + kit + " (not in a test).");
            d.log(in, "place_block fill " + kit + ": not in a test");
            return;
        }
        String qualified = Things.kit(in, kit);
        String ref = ChestFills.owe(in, world, x, y, z, qualified);
        Game.Gifts g = d.game.gifts();
        if (g == null || !g.canFill() || !d.rewardsOn(in.quest)) {
            d.log(in, "place_block fill " + qualified + ": " + (g == null ? "Generous Operator isn't installed"
                    : !g.canFill() ? "Generous Operator can't fill containers" : "rewards are off for this quest")
                    + "; the kit goes to whoever opens it first");
            return;
        }
        String why = d.text(in.starter, in.quest.title());
        g.fill(List.of(qualified), world, x, y, z, why, in.quest.mod(), Director.sizeOf(in.quest), problem -> {
            if (problem == null) {
                boolean owed = ChestFills.filled(in, ref);
                d.log(in, "place_block fill " + qualified + " at " + x + "," + y + "," + z + ": filled" + (owed ? "" : " (it had already been opened and paid out)"));
            } else {
                d.log(in, "place_block fill " + qualified + " at " + x + "," + y + "," + z + ": " + problem + "; the kit goes to whoever opens it first");
            }
        });
    }

    /** A player used a block: if a container a quest placed there owes its kit, it goes to them, once. */
    void opened(String player, String world, int x, int y, int z) {
        Engine e = d.engine();
        if (e == null || player == null || world == null) return;
        String here = filled(world, x, y, z);
        for (Instance in : e.running()) {
            for (String ref : in.ledger().keySet()) {
                if (ref.startsWith(here)) in.paid.add(FILL + ref.substring(here.length()));
            }
        }
        for (ChestFills.Owed o : ChestFills.opened(e.running(), world, x, y, z)) {
            d.log(o.in(), "place_block fill " + o.kit() + ": the chest wasn't filled, so " + d.game.name(player) + " gets it for opening it");
            d.giving.give(o.in(), List.of(o.kit()), player, o.in().quest.title());
        }
    }

    void touched(String world, int x, int y, int z) {
        touched.add(world + " " + x + "," + y + "," + z);
    }

    // ---- cleanup ------------------------------------------------------------------------------------------

    /** The quest is over: its placed blocks go back (those in unloaded chunks once they load). */
    void ended(Instance in) {
        for (Map.Entry<String, String> e : in.ledger().entrySet()) {
            // block@<position text, itself starting with @>|<old>|<placed>
            if (!BLOCK_GROUP.equals(e.getValue()) || !e.getKey().startsWith(BLOCK_PREFIX)) continue;
            String rest = e.getKey().substring(BLOCK_PREFIX.length());
            int b1 = rest.indexOf('|');
            int b2 = b1 < 0 ? -1 : rest.indexOf('|', b1 + 1);
            if (b2 < 0) continue;
            Pos p = Pos.parse(rest.substring(0, b1));
            if (p == null) continue;
            String old = rest.substring(b1 + 1, b2), placed = rest.substring(b2 + 1);
            int x = (int) p.x(), y = (int) p.y(), z = (int) p.z();
            if (!clean(in, p.world(), x, y, z, old, placed)) {
                // Its chunk has unloaded (a chest set where no one is): loaded on purpose and put back then.
                pendingCleanups.add(new PendingCleanup(in, p.world(), x, y, z, old, placed, d.game.millis()));
                d.game.loadChunk(p.world(), x, y, z);
                d.log(in, "cleanup: " + placed + " at " + x + "," + y + "," + z + ": its chunk isn't loaded; put back when it is");
            }
        }
    }

    /** Whether the block there is still the one placed, whatever state it's in (a lid open, spikes raised by another mod). */
    private boolean same(String placed, String now) {
        return now != null && (placed.equals(now) || d.game.baseBlock(placed).equals(d.game.baseBlock(now)));
    }

    /** Puts one placed block back unless players changed or opened it; false when its chunk isn't loaded. */
    private boolean clean(Instance in, String world, int x, int y, int z, String old, String placed) {
        String now = d.game.block(world, x, y, z);
        if (now == null) return false;
        String at = x + "," + y + "," + z;
        // Only a container is opened by being used: a barrel that was searched is cleaned up like any other block.
        boolean opened = touched.remove(world + " " + at) && d.game.isContainer(world, x, y, z);
        // quest-format.md 8: an opened chest is left as the players made it. A test's opened chest stays until
        // the author presses Stop, tries again or leaves.
        if (opened && !in.test && same(placed, now)) {
            d.log(in, "cleanup: " + placed + " at " + at + " was opened, left as it is");
        } else if (opened && in.test && same(placed, now) && in.starter != null) {
            leftovers.computeIfAbsent(in.starter, k -> new ArrayList<>()).add(new Leftover(world, x, y, z, old, placed));
            d.log(in, "cleanup: " + placed + " at " + at + " was opened in a test, left until Stop");
        } else if (same(placed, now)) {
            // An untouched chest's contents (a fill) go with it, not onto the ground.
            int emptied = d.game.emptyContainer(world, x, y, z);
            boolean back = d.game.setBlock(world, x, y, z, old);
            d.log(in, "cleanup: " + placed + " at " + at + (emptied > 0 ? " emptied (" + emptied + " stacks) and" : "")
                    + (back ? " put back to " + old : " couldn't be put back"));
        } else {
            d.log(in, "cleanup: " + placed + " at " + at + " was changed by players (" + now + "), left as it is");
        }
        return true;
    }

    /** Puts back what an author's finished tests left (opened chests); the number put back. */
    int clearLeftovers(String player) {
        List<Leftover> l = leftovers.remove(player);
        if (l == null) return 0;
        int n = 0;
        for (Leftover b : l) {
            if (!same(b.placed(), d.game.block(b.world(), b.x(), b.y(), b.z()))) continue;
            d.game.emptyContainer(b.world(), b.x(), b.y(), b.z());
            if (d.game.setBlock(b.world(), b.x(), b.y(), b.z(), b.old())) n++;
        }
        return n;
    }

    /** Blocks whose chunk has loaded since, and cleanups likewise; each given up after ten minutes. */
    void sweep() {
        long now = d.game.millis();
        for (PendingBlock p : List.copyOf(pendingBlocks)) {
            if (!p.in().running()) {
                pendingBlocks.remove(p);
            } else if (place(p.in(), p.n())) {
                pendingBlocks.remove(p);
            } else if (now - p.since() > WAIT_MILLIS) {
                pendingBlocks.remove(p);
                d.log(p.in(), "place_block at " + p.n().pointer() + ": its chunk didn't load within ten minutes; not placed");
            }
        }
        for (PendingCleanup c : List.copyOf(pendingCleanups)) {
            if (clean(c.in(), c.world(), c.x(), c.y(), c.z(), c.old(), c.placed())) {
                pendingCleanups.remove(c);
            } else if (d.worldGone(c.world())) {
                pendingCleanups.remove(c);
                d.log(c.in(), "cleanup: " + c.placed() + ": the world " + c.world() + " is gone, and the block with it");
            } else if (now - c.since() > WAIT_MILLIS) {
                pendingCleanups.remove(c);
                d.log(c.in(), "cleanup: " + c.placed() + " at " + c.x() + "," + c.y() + "," + c.z() + ": its chunk didn't load within ten minutes; left");
            } else if ((now - c.since()) % ASK_EVERY_MILLIS < 1_000) {
                d.game.loadChunk(c.world(), c.x(), c.y(), c.z());
            }
        }
    }
}
