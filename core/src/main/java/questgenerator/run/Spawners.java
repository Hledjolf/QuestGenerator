package questgenerator.run;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import questgenerator.model.Node;

/**
 * {@code clear} (quest-format.md 7.2): watches the spawner an active objective is about, once a second. It's cleared when,
 * with a participant close by, none of its creatures has been there for ten seconds running: they were defeated faster
 * than they came back, or the camp was empty already. One that turns up in that time starts the wait again.
 */
final class Spawners {
    /** How close a participant must be for an empty spawner to count, in blocks. */
    static final double CLOSE = 24;
    /** How long it must stay empty with a participant that close. */
    static final long QUIET_MILLIS = 10_000;

    private final Director d;
    /** Since when each has been empty with a participant close by, by instance and alias. */
    private final Map<String, Long> quiet = new HashMap<>();

    Spawners(Director d) {
        this.d = d;
    }

    void sweep() {
        Engine e = d.engine();
        if (e == null) return;
        Set<String> watched = new HashSet<>();
        for (Instance in : e.running()) {
            for (Node o : in.unmet("clear")) {
                watched.add(key(in, o.text("at")));
                look(e, in, o.text("at"));
            }
        }
        // A wait begun in a step that's no longer asking doesn't carry over to a later one.
        quiet.keySet().retainAll(watched);
    }

    private static String key(Instance in, String alias) {
        return in.id + "|" + alias;
    }

    private void look(Engine e, Instance in, String alias) {
        Pos at = d.where(in, alias);
        if (at == null) return;
        String key = key(in, alias);
        // -1 is "not loaded", which says nothing about the camp.
        if (d.game.creaturesOf(at) != 0 || !anyoneClose(in, at)) {
            quiet.remove(key);
            return;
        }
        Long since = quiet.putIfAbsent(key, d.game.millis());
        if (since == null || d.game.millis() - since < QUIET_MILLIS) return;
        quiet.remove(key);
        d.log(in, "the spawner at " + at.text() + " (" + alias + ") is cleared");
        for (String p : List.copyOf(in.participants())) e.event(Event.of("clear", p).at(at.xyz()).in(at.world()).forInstance(in.id, alias));
    }

    private boolean anyoneClose(Instance in, Pos at) {
        for (String p : in.participants()) {
            Pos me = d.game.entityPos(p);
            if (me != null && me.world().equals(at.world()) && me.distance(at.xyz()) <= CLOSE) return true;
        }
        return false;
    }

    void ended(Instance in) {
        quiet.keySet().removeIf(k -> k.startsWith(in.id + "|"));
    }
}
