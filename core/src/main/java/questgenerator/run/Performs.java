package questgenerator.run;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import questgenerator.model.Binding;
import questgenerator.model.Node;

/**
 * {@code perform} (quest format 1.2): a verb on one block, bound for the instance's players through CustomAffordances while
 * the objective is active. Bindings aren't saved there, so each running instance's are made again after a restart; progress
 * is the instance's own. A block that's lost is dealt with as {@code if_destroyed} says, and when that can't, as
 * {@code if_lost} does. With {@code area} it's any matching block in an area: no block is named, so none is watched or lost.
 */
final class Performs {
    static final String GROUP = "~perform";
    /** A bound block's ledger entry: {@code perform|<objective key>|<position>|<block>|<facing>}, for putting it back. */
    static final String PREFIX = "perform|";
    /** How long the block may be missing before its first binding (something may still be placing it). */
    static final long MISSING_MILLIS = 60_000;
    /** The line players are told when a step fails for a lost block, by the reason. */
    static final String LINE = "questgenerator.perform.lost.";
    /** What the players are told when a lost block hands the step to an operator ({@code if_lost: complete}); {@code {block}}. */
    static final String HANDED_OFF = "questgenerator.perform.lost";
    private static final Set<String> REASONS = Set.of("player", "environment", "type_changed", "chunk_regenerated");

    private record Bound(long instance, String key, Node objective, String handle, Pos at, Set<String> audience) {}

    private final Director d;
    private final Map<String, Bound> bound = new HashMap<>();
    /** Objectives whose block drops nothing while they hold it ({@code if_destroyed: restore}), by id. */
    private final Set<String> held = new HashSet<>();
    /** When each objective's block was first seen missing. */
    private final Map<String, Long> missing = new HashMap<>();
    /** Bound blocks that weren't there at the last look. */
    private final Set<String> seenGone = new HashSet<>();
    /** Objectives whose place is being chosen again ({@code rebind}). */
    private final Set<String> rebinding = new HashSet<>();

    Performs(Director d) {
        this.d = d;
    }

    private static String id(long instance, String key) {
        return instance + "|" + key;
    }

    /** Binds what's active and isn't bound, keeps audiences right, and lets go of what's over. */
    void sweep() {
        Engine e = d.engine();
        Game.Affordances a = d.game.affordances();
        if (e == null || a == null) return;
        Set<String> wanted = new HashSet<>();
        for (Instance in : List.copyOf(e.running())) {
            for (Instance.Open o : in.open("perform")) {
                String id = id(in.id, o.key());
                Bound b = bound.get(id);
                if (b != null && !b.objective().equals(o.objective())) {
                    a.release(b.handle()); // the quest's file changed under it
                    bound.remove(id);
                    b = null;
                }
                if (b == null || !gone(in, b)) {
                    seenGone.remove(id);
                } else if (!seenGone.add(id)) {
                    // CustomAffordances tells of a player's breaking; anything else that takes the block away is seen here,
                    // at the second look, so that a player's comes first.
                    seenGone.remove(id);
                    lost(b.handle(), null, "environment", null, 0);
                    b = bound.get(id);
                }
                if (b == null) {
                    if (in.running() && in.isOpen(o.key())) bind(a, in, o, id);
                } else if (!b.audience().equals(in.participants())) {
                    a.audience(b.handle(), List.copyOf(in.participants()));
                    bound.put(id, new Bound(b.instance(), b.key(), b.objective(), b.handle(), b.at(), in.participants()));
                }
                if (in.running() && in.isOpen(o.key())) wanted.add(id);
            }
        }
        for (String id : List.copyOf(bound.keySet())) {
            if (!wanted.contains(id)) a.release(bound.remove(id).handle());
        }
        for (String id : List.copyOf(held)) {
            if (!wanted.contains(id)) unhold(id);
        }
        missing.keySet().retainAll(wanted);
        seenGone.retainAll(wanted);
        rebinding.retainAll(wanted);
    }

    /** The block at a place, whatever state it's in; null when it isn't loaded. */
    private String there(Pos at) {
        String b = d.game.block(at.world(), (int) at.x(), (int) at.y(), (int) at.z());
        return b == null ? null : d.game.baseBlock(b);
    }

    private boolean gone(Instance in, Bound b) {
        if (b.objective().text("area") != null) return false;
        String there = there(b.at());
        if (there == null) return false;
        Binding.ThingBinding thing = Director.thingOf(in, b.objective().text("block"));
        return d.game.air(there) || thing != null && !Things.isThing(thing, there, d.game::hasTag);
    }

    private void bind(Game.Affordances a, Instance in, Instance.Open open, String id) {
        Node o = open.objective();
        if (o.text("area") != null) {
            bindArea(a, in, open, id);
            return;
        }
        Pos p = d.where(in, o.text("at"));
        if (p == null) {
            // Still being looked for; or an optional place that wasn't found, which the step's other ways deal with.
            if (rebinding.contains(id) && d.fillState(in, o.text("at")) != Tri.UNKNOWN) lose(in, open, "environment", "no other place was found");
            return;
        }
        Pos at = p.block();
        int x = (int) at.x();
        int y = (int) at.y();
        int z = (int) at.z();
        Binding.ThingBinding thing = Director.thingOf(in, o.text("block"));
        String there = there(at);
        String type = there;
        if (there == null) {
            // Not loaded: one known block can be bound unseen; a set of them waits for a player to come near.
            type = thing == null ? null : thing.block();
            if (thing != null && type == null) return;
        } else if (d.game.air(there) || thing != null && !Things.isThing(thing, there, d.game::hasTag)) {
            if (!putBack(in, open, at)) {
                waitFor(in, open, id, there, at);
                return;
            }
            type = there(at);
        }
        if (type != null && !a.nativeUse() && d.game.ownUse(type)) {
            // CustomAffordances 1.0.0 binds it, but the verb answers nothing there: the block's own Use comes first.
            lose(in, open, "environment", type + " has its own Use, which CustomAffordances can't share yet (capability bind_native_use)");
            return;
        }
        String handle;
        try {
            handle = a.bind(new Game.Deed(o.text("verb"), o.text("rule"), o.fields().get("hold_seconds") instanceof Double s ? s : null, o.text("message"),
                    o.flag("alone"), at, thing == null ? null : type, o.text("if_destroyed"), List.copyOf(in.participants()),
                    notAfter(in, o, at)));
        } catch (IllegalArgumentException ex) {
            lose(in, open, "environment", "CustomAffordances refused it: " + ex.getMessage());
            return;
        }
        if (handle == null) return; // it hasn't started yet
        missing.remove(id);
        rebinding.remove(id);
        bound.put(id, new Bound(in.id, open.key(), o, handle, at, in.participants()));
        if (there != null) remember(in, open.key(), at, type, d.game.facing(at.world(), x, y, z));
        d.log(in, "perform " + (o.text("verb") != null ? o.text("verb") : o.text("rule")) + " on " + (type == null ? "the block" : type) + " at " + at.text()
                + " for " + in.participants().size() + " player(s)");
        if ("restore".equals(o.text("if_destroyed")) && !held.contains(id)) hold(in, id, at, type, thing);
    }

    // ---- no drops from a block that comes back -------------------------------------------------------------

    /** The loot rules' owner for one objective's held block. Under {@link Drops#OWNER}, so it goes at shutdown with the rest. */
    static String heldOwner(String id) {
        StringBuilder s = new StringBuilder(Drops.OWNER).append("/~held/");
        for (char c : id.toLowerCase(java.util.Locale.ROOT).toCharArray()) s.append(c >= 'a' && c <= 'z' || c >= '0' && c <= '9' || c == '-' || c == '.' ? c : '_');
        return s.toString();
    }

    /**
     * A block the quest puts back when it's broken would otherwise drop the game's loot each time: a farm. While the
     * objective holds it, a rule in the game's drop engine takes every item out of that one block's drops.
     */
    private void hold(Instance in, String id, Pos at, String type, Binding.ThingBinding thing) {
        Game.Loot loot = d.game.loot();
        if (loot == null) return;
        List<String> ids = new java.util.ArrayList<>();
        if (type != null) ids.add(type);
        else ids.addAll(ids(thing));
        if (ids.isEmpty()) return;
        String game = d.engine().game();
        Map<String, Object> region = new java.util.LinkedHashMap<>();
        List<Integer> xyz = List.of((int) at.x(), (int) at.y(), (int) at.z());
        region.put("min", xyz);
        region.put("max", xyz);
        region.put("world", at.world());
        Map<String, Object> selector = new java.util.LinkedHashMap<>();
        selector.put("id", ids.stream().map(i -> i.indexOf(':') >= 0 ? i : game + ":" + i).toList());
        selector.put("region", region);
        Map<String, Object> r = new java.util.LinkedHashMap<>();
        r.put("kind", "scale");
        r.put("sources", Map.of("blocks", Map.of("selector", selector)));
        r.put("axis", "quantity");
        r.put("value", -10); // the sum is floored at -1, nothing; this much outweighs any bonus a player has
        String why = loot.rule(heldOwner(id), "held", questgenerator.json.Json.write(r));
        held.add(id);
        d.log(in, "perform at " + at.text() + ": " + (why == null ? "it drops nothing while the quest puts it back" : "the loot rules refused its no-drops rule, " + why));
    }

    private void unhold(String id) {
        held.remove(id);
        Game.Loot loot = d.game.loot();
        if (loot != null) loot.removeAll(heldOwner(id));
    }

    /**
     * Any block it describes within the area. The binding is the area's centre and a sphere round it: an area alias that's
     * a cylinder or a box gives the sphere holding all of it, so a block near a corner still counts.
     */
    private void bindArea(Game.Affordances a, Instance in, Instance.Open open, String id) {
        Node o = open.objective();
        String alias = o.text("area");
        if (!a.areas()) return; // dormant: the quest isn't offered without it, and one already running waits for it
        Pos p = d.where(in, alias);
        if (p == null) return; // still being looked for, or optional and not found
        Node shape = in.quest.aliases().get(alias);
        double[] c = centre(shape, p);
        Pos at = new Pos(p.world(), c[0], c[1], c[2]).block();
        List<String> ids = ids(Director.thingOf(in, o.text("block")));
        if (o.text("block") != null && ids.isEmpty()) {
            lose(in, open, "environment", "its block thing names no block id an area can match");
            return;
        }
        List<String> families = o.text("family") == null ? List.of() : List.of(o.text("family"));
        String handle;
        try {
            handle = a.bind(new Game.Deed(o.text("verb"), o.text("rule"), o.fields().get("hold_seconds") instanceof Double s ? s : null, o.text("message"),
                    o.flag("alone"), at, null, null, List.copyOf(in.participants()), notAfterArea(in, shape, p),
                    new Game.Area(c[3], families, ids)));
        } catch (IllegalArgumentException ex) {
            lose(in, open, "environment", "CustomAffordances refused it: " + ex.getMessage());
            return;
        }
        if (handle == null) return;
        bound.put(id, new Bound(in.id, open.key(), o, handle, at, in.participants()));
        d.log(in, "perform " + (o.text("verb") != null ? o.text("verb") : o.text("rule")) + " on " + (families.isEmpty() ? "" : families.get(0) + " ")
                + (ids.isEmpty() ? "blocks" : String.join(", ", ids)) + " within " + c[3] + " of " + at.text() + " for " + in.participants().size() + " player(s)");
        String note = a.note(handle);
        if (note != null) d.game.log("check " + in.quest.fullId() + " #" + in.id + ": perform " + open.key() + " matches nothing: " + note);
    }

    /** The area's centre and the radius of a sphere holding all of it: {x, y, z, radius}. */
    static double[] centre(Node shape, Pos p) {
        double r;
        double y = p.y();
        switch (shape == null ? "" : String.valueOf(shape.text("shape"))) {
            case "sphere" -> r = Things.radius(shape);
            case "cylinder" -> {
                double h = shape.fields().get("height") instanceof Number n ? n.doubleValue() : 0;
                r = Math.sqrt(Things.radius(shape) * Things.radius(shape) + h * h / 4);
                y += h / 2;
            }
            default -> {
                double[] s = Things.three(shape == null ? null : shape.fields().get("size"));
                r = Math.sqrt(s[0] * s[0] + s[1] * s[1] + s[2] * s[2]) / 2;
            }
        }
        return new double[] {p.x(), y, p.z(), r};
    }

    /** The block ids a thing names, for an area: its block and its matches' blocks. A tag can't be passed on. */
    static List<String> ids(Binding.ThingBinding b) {
        List<String> out = new java.util.ArrayList<>();
        if (b == null) return out;
        if (b.block() != null) out.add(b.block());
        for (Binding.Match m : b.match() == null ? List.<Binding.Match>of() : b.match()) {
            if (m.block() != null && !out.contains(m.block())) out.add(m.block());
        }
        return out;
    }

    /** As {@link #notAfter}, for an area: any block's age counts when the quest placed one inside it. */
    static long notAfterArea(Instance in, Node shape, Pos c) {
        for (String k : in.ledger().keySet()) {
            if (!k.startsWith(Placing.BLOCK_PREFIX)) continue;
            int bar = k.indexOf('|', Placing.BLOCK_PREFIX.length());
            Pos q = Pos.parse(bar < 0 ? k.substring(Placing.BLOCK_PREFIX.length()) : k.substring(Placing.BLOCK_PREFIX.length(), bar));
            if (q != null && shape != null && Things.inside(shape, c, q.xyz())) return Long.MAX_VALUE;
        }
        return in.startedAt * 1000 + 999;
    }

    /**
     * A block a player puts there once the quest has begun doesn't count: nobody finishes "search the library" at a shelf
     * of their own. The same answer after a restart. The exceptions are a place the quest has the player build on, and a
     * block the quest placed, or put back after it was broken ({@code if_destroyed: restore}): always newer than the quest.
     */
    static long notAfter(Instance in, Node o, Pos at) {
        boolean ours = in.placedByPlayer(o.text("at")) || in.putBack.contains(at.text()) || placedByQuest(in, at);
        return ours ? Long.MAX_VALUE : in.startedAt * 1000 + 999;
    }

    /** Whether the quest placed a block there ({@code place_block}). */
    static boolean placedByQuest(Instance in, Pos at) {
        String placed = Placing.BLOCK_PREFIX + at.text() + "|";
        for (String k : in.ledger().keySet()) {
            if (k.startsWith(placed)) return true;
        }
        return false;
    }

    private void waitFor(Instance in, Instance.Open open, String id, String there, Pos at) {
        long now = d.game.millis();
        Long since = missing.putIfAbsent(id, now);
        if (since == null) d.log(in, "perform at " + at.text() + ": " + there + " is there, not its block; waiting for it");
        else if (now - since >= MISSING_MILLIS) lose(in, open, "environment", "its block isn't there (" + there + " is)");
    }

    // ---- the block it was --------------------------------------------------------------------------------------

    private static void remember(Instance in, String key, Pos at, String type, int facing) {
        in.forget(PREFIX + key + "|");
        in.recordSpawn(GROUP, PREFIX + key + "|" + at.text() + "|" + type + "|" + facing);
    }

    /** With {@code restore}: the block bound there before is put back. False when there's none, or it can't be. */
    private boolean putBack(Instance in, Instance.Open open, Pos at) {
        if (!"restore".equals(open.objective().text("if_destroyed"))) return false;
        String start = PREFIX + open.key() + "|" + at.text() + "|";
        for (String k : in.ledger().keySet()) {
            if (!k.startsWith(start)) continue;
            int bar = k.lastIndexOf('|');
            String type = k.substring(start.length(), bar);
            if (type.equals(there(at))) return true; // the break didn't happen, or it's back already
            return restore(in, at, type, Integer.parseInt(k.substring(bar + 1)));
        }
        return false;
    }

    private boolean restore(Instance in, Pos at, String type, int facing) {
        if (type == null || !d.game.setBlock(at.world(), (int) at.x(), (int) at.y(), (int) at.z(), type, facing)) return false;
        in.putBack.add(at.text());
        d.log(in, "perform: " + type + " put back at " + at.text());
        return true;
    }

    // ---- what CustomAffordances reports ------------------------------------------------------------------------

    private Bound byHandle(String handle) {
        for (Bound b : bound.values()) {
            if (b.handle().equals(handle)) return b;
        }
        return null;
    }

    private Instance instance(Bound b) {
        Engine e = d.engine();
        for (Instance in : e == null ? List.<Instance>of() : e.running()) {
            if (in.id == b.instance()) return in;
        }
        return null;
    }

    /** A player did the verb on a bound block. */
    void completed(String handle, String player) {
        Bound b = byHandle(handle);
        Instance in = b == null ? null : instance(b);
        if (in != null && player != null) count(in, b, player);
    }

    private void count(Instance in, Bound b, String player) {
        d.engine().event(Event.of("perform", player).at(b.at().xyz()).in(b.at().world()).forInstance(in.id, b.key()));
    }

    /**
     * A bound block is gone: broken, changed into another, or regenerated with its chunk. Its binding is over.
     *
     * @param player who broke it, or null
     * @param type   the block it was, and {@code facing} how it stood, when nothing was noted at its binding
     */
    void lost(String handle, String player, String reason, String type, int facing) {
        Bound b = byHandle(handle);
        if (b == null) return;
        String id = id(b.instance(), b.key());
        bound.remove(id);
        // It's only told of: the binding itself lasts until it's let go of.
        if (d.game.affordances() != null) d.game.affordances().release(handle);
        Instance in = instance(b);
        Instance.Open open = in == null ? null : open(in, b.key());
        if (open == null) return;
        if (b.objective().text("area") != null) return; // an area loses no block: bound again at the next look
        d.log(in, "perform at " + b.at().text() + ": its block was lost (" + reason + ")");
        if (!"chunk_regenerated".equals(reason)) {
            switch (String.valueOf(b.objective().text("if_destroyed"))) {
                case "spill" -> {
                    if (player != null && in.participants().contains(player)) {
                        count(in, b, player);
                        if (!in.running() || !in.isOpen(b.key()) || !in.needs(b.key())) return;
                    }
                }
                case "restore" -> {
                    if (putBack(in, open, b.at())) return; // bound again at the next look
                    if (restore(in, b.at(), type, facing)) {
                        remember(in, b.key(), b.at(), type, facing);
                        return;
                    }
                }
                case "rebind" -> {
                    rebinding.add(id);
                    d.fillAgain(in, b.objective().text("at"));
                    return;
                }
                default -> { }
            }
        }
        lose(in, open, reason, "lost for good");
    }

    private static Instance.Open open(Instance in, String key) {
        for (Instance.Open o : in.open("perform")) {
            if (o.key().equals(key)) return o;
        }
        return null;
    }

    private void lose(Instance in, Instance.Open open, String reason, String why) {
        String id = id(in.id, open.key());
        missing.remove(id);
        rebinding.remove(id);
        String how = open.objective().text("if_lost");
        d.log(in, "perform " + open.key() + ": " + why + "; if_lost " + how);
        if ("complete".equals(how)) {
            String type = blockOf(in, open);
            for (String p : List.copyOf(in.participants())) {
                String name = type == null ? null : d.game.itemName(p, type);
                d.game.say(p, null, HANDED_OFF, t -> Text.fill(t, k -> "block".equals(k) ? (name == null ? d.text(p, "questgenerator.perform.block") : name) : null));
            }
        }
        in.lostBlock(open.key(), how, LINE + (REASONS.contains(reason) ? reason : "environment"));
    }

    /** The block an objective was bound to, as noted at its binding, or as its thing names it; null when neither says. */
    private static String blockOf(Instance in, Instance.Open open) {
        String start = PREFIX + open.key() + "|";
        for (String k : in.ledger().keySet()) {
            if (!k.startsWith(start)) continue;
            String rest = k.substring(start.length());
            int facing = rest.lastIndexOf('|');
            int type = facing <= 0 ? -1 : rest.lastIndexOf('|', facing - 1);
            if (type >= 0 && !"null".equals(rest.substring(type + 1, facing))) return rest.substring(type + 1, facing);
        }
        Binding.ThingBinding thing = Director.thingOf(in, open.objective().text("block"));
        return thing == null ? null : thing.block();
    }

    // ---- ends --------------------------------------------------------------------------------------------------

    /** Lets go of a step's bindings, or with no step of all the instance's. */
    void ended(Instance in, String step) {
        Game.Affordances a = d.game.affordances();
        for (Map.Entry<String, Bound> e : List.copyOf(bound.entrySet())) {
            Bound b = e.getValue();
            if (b.instance() != in.id || step != null && !b.key().startsWith(step + "#") && !b.key().startsWith(step + "/")) continue;
            bound.remove(e.getKey());
            if (a != null) a.release(b.handle());
        }
        String mine = in.id + "|";
        for (String id : List.copyOf(held)) {
            if (!id.startsWith(mine)) continue;
            String key = id.substring(mine.length());
            if (step == null || key.startsWith(step + "#") || key.startsWith(step + "/")) unhold(id);
        }
    }
}
