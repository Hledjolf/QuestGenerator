package questgenerator.run;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import questgenerator.json.Json;
import questgenerator.model.Node;
import questgenerator.model.Quest;
import questgenerator.model.Walk;

/**
 * The {@code event} objective (quest format 1.2): other mods' events on the server's event bus. The game is asked to
 * listen to the types the loaded quests name, and each event is matched here against every active objective, for the
 * players its {@code credit} says.
 */
final class BusEvents {
    /** How near an event a participant must be for {@code credit: nearest}. */
    static final double NEAREST_WITHIN = 16;
    /** The owner form for "staged by this player", which {@code "{owner}"} matches the start of. */
    static final String OWNER = "operator/";

    private final Director d;
    private Engine heardFor;
    private int heardQuests = -1;

    BusEvents(Director d) {
        this.d = d;
    }

    /** Listens to what the quests loaded now name; does nothing while they're the same quests. */
    void sweep() {
        Engine e = d.engine();
        if (e == null || e == heardFor && e.loaded().size() == heardQuests) return;
        heardFor = e;
        heardQuests = e.loaded().size();
        Set<String> types = new TreeSet<>();
        for (Quest q : e.loaded()) {
            for (Node o : Walk.objectives(q)) {
                if ("event".equals(o.type()) && o.text("event") != null) types.add(o.text("event"));
            }
        }
        d.game.listen(types);
    }

    /** An event on the bus: {@code world} is where it was sent, or null. */
    void heard(String type, String world, Map<String, Object> payload) {
        Engine e = d.engine();
        if (e == null) return;
        String who = player(payload);
        for (Instance in : List.copyOf(e.running())) {
            for (Instance.Open o : in.open("event")) {
                if (!type.equals(o.objective().text("event"))) continue;
                Pos at = position(payload, null, world);
                for (String p : credited(in, o.objective(), payload, world, who, at)) {
                    Event ev = Event.of("event", p).withId(type).forInstance(in.id, o.key());
                    e.event(at == null ? ev : ev.at(at.xyz()).in(at.world()));
                }
            }
        }
        // A way into a quest (3.2, trigger) has no instance yet: the engine asks starts() about the event's own player.
        if (who == null) return;
        for (Quest q : e.loaded()) {
            for (Quest.Entry en : q.availability().entries()) {
                if (en.on() != null && "event".equals(en.on().type()) && type.equals(en.on().text("event"))) {
                    e.event(Event.of("event", who).withId(type).named(world == null ? "" : world).saying(Json.write(payload)));
                    return;
                }
            }
        }
    }

    /** The players an event counts for ({@code credit}). */
    private List<String> credited(Instance in, Node o, Map<String, Object> payload, String world, String who, Pos at) {
        Function<String, Pos> where = a -> d.where(in, a);
        return switch (String.valueOf(o.text("credit"))) {
            case "participants" -> in.participants().stream().filter(p -> matches(o, payload, world, p, where)).toList();
            case "nearest" -> {
                String best = null;
                double far = NEAREST_WITHIN;
                for (String p : at == null ? Set.<String>of() : in.participants()) {
                    Pos me = d.game.entityPos(p);
                    if (me == null || !me.world().equals(at.world()) || me.distance(at.xyz()) > far) continue;
                    best = p;
                    far = me.distance(at.xyz());
                }
                yield best != null && matches(o, payload, world, best, where) ? List.of(best) : List.of();
            }
            default -> who != null && in.participants().contains(who) && matches(o, payload, world, who, where) ? List.of(who) : List.of();
        };
    }

    /** Whether a trigger's event starts the quest for the event's player. */
    static boolean starts(Node o, Event e) {
        if (!String.valueOf(o.text("event")).equals(e.id()) || e.text() == null) return false;
        String world = e.names().isEmpty() || e.names().get(0).isEmpty() ? null : e.names().get(0);
        return matches(o, Json.parseObject(e.text()), world, e.player(), a -> null);
    }

    /** The player an event is about: its {@code player}, or its {@code actor}. */
    static String player(Map<String, Object> payload) {
        Object v = payload.get("player") != null ? payload.get("player") : payload.get("actor");
        return v instanceof String s && !s.isEmpty() ? s : null;
    }

    /** Whether every field {@code match} lists has its value, for this player. */
    static boolean matches(Node o, Map<String, Object> payload, String world, String player, Function<String, Pos> where) {
        if (!(o.fields().get("match") instanceof Map<?, ?> m)) return true;
        long within = o.whole("within") == null ? 1 : o.whole("within");
        for (Map.Entry<?, ?> e : m.entrySet()) {
            Object want = e.getValue();
            Object have = payload.get(String.valueOf(e.getKey()));
            if (want instanceof Map<?, ?> a) {
                Pos place = where.apply(String.valueOf(a.get("alias")));
                Pos at = position(payload, String.valueOf(e.getKey()), world);
                if (place == null || at == null || !place.world().equals(at.world()) || place.block().distance(at.block().xyz()) > within) return false;
            } else if ("{player}".equals(want)) {
                if (!(have instanceof String s) || !s.equalsIgnoreCase(player)) return false;
            } else if ("{owner}".equals(want)) {
                String mine = OWNER + player;
                if (!(have instanceof String s) || !s.equals(mine) && !s.startsWith(mine + "/")) return false;
            } else if (want instanceof Number x) {
                if (!(have instanceof Number y) || x.doubleValue() != y.doubleValue()) return false;
            } else if (!want.equals(have)) {
                return false;
            }
        }
        return true;
    }

    /** Where an event happened: the field {@code key} when it's a position, else the usual ones; null when it says nowhere. */
    static Pos position(Map<String, Object> payload, String key, String world) {
        String in = payload.get("world") instanceof String s ? s : world;
        for (String f : new String[] {key, "position", "pos", "at", "target"}) {
            Pos p = f == null ? null : pos(payload.get(f), in);
            if (p != null) return p;
        }
        return pos(payload, in);
    }

    /** {@code {x, y, z}} (with its own {@code world} or not) or {@code [x, y, z]}. */
    private static Pos pos(Object v, String world) {
        Object x;
        Object y;
        Object z;
        if (v instanceof Map<?, ?> m) {
            x = m.get("x");
            y = m.get("y");
            z = m.get("z");
            if (m.get("world") instanceof String s) world = s;
        } else if (v instanceof List<?> l && l.size() == 3) {
            x = l.get(0);
            y = l.get(1);
            z = l.get(2);
        } else {
            return null;
        }
        return world != null && x instanceof Number a && y instanceof Number b && z instanceof Number c
                ? new Pos(world, a.doubleValue(), b.doubleValue(), c.doubleValue()) : null;
    }
}
