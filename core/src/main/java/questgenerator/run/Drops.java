package questgenerator.run;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import questgenerator.json.Json;
import questgenerator.model.Binding;
import questgenerator.model.Node;
import questgenerator.model.Problem;
import questgenerator.model.Quest;
import questgenerator.model.Step;

/**
 * A step's {@code drops} (quest format 1.2): one rule each in the game's drop engine, which adds the item only for a player
 * whose own step is active. Rules are registered while their quest can run here, and taken out when it can't, when the
 * quests are read again, and at shutdown.
 */
final class Drops {
    /** Every rule's owner starts with this. */
    static final String OWNER = "questgenerator";

    private final Director d;
    private Engine of;
    private int loaded = -1;
    private List<Quest> quests = List.of();
    private final Map<String, Boolean> on = new HashMap<>();
    private final Set<String> said = new HashSet<>();

    Drops(Director d) {
        this.d = d;
    }

    void sweep() {
        Engine e = d.engine();
        Game.Loot loot = e == null ? null : d.game.loot();
        if (loot == null) return;
        if (e != of || e.loaded().size() != loaded) {
            of = e;
            loaded = e.loaded().size();
            // Only the drops' own rules: a held block's (Performs) stays while its objective does.
            for (Quest q : quests) loot.removeAll(OWNER + "/" + q.fullId());
            on.clear();
            said.clear();
            quests = e.loaded().stream().filter(q -> q.steps().stream().anyMatch(s -> !s.drops().isEmpty())).toList();
        }
        for (Quest q : quests) {
            boolean runs = e.dormant(q.fullId()).isEmpty();
            if (runs == on.getOrDefault(q.fullId(), false)) continue;
            on.put(q.fullId(), runs);
            if (runs) register(e, loot, q);
            else loot.removeAll(OWNER + "/" + q.fullId());
        }
    }

    /** Takes every rule out (the server is stopping). */
    void clear() {
        Game.Loot loot = d.game.loot();
        if (loot != null) loot.removeAll(OWNER);
    }

    private void register(Engine e, Game.Loot loot, Quest q) {
        Binding b = e.binding(q.fullId());
        for (Step s : q.steps()) {
            for (int k = 0; k < s.drops().size(); k++) {
                Node n = s.drops().get(k);
                Binding.ThingBinding item = b == null ? null : b.things().get(n.text("item"));
                if (item == null || item.item() == null) continue;
                String why = loot.rule(OWNER + "/" + q.fullId() + "/" + s.id(), "drop" + k, Json.write(rule(q, s, n, b, item.item(), e.game())));
                d.game.log(q.fullId() + ": step " + s.id() + " drop " + item.item() + (why == null ? ": registered" : ": refused by the loot rules, " + why));
                if (d.game.modItem(item.item()) && said.add(item.item())) {
                    d.game.log("check " + Problem.DROP_NEEDS_APPROVAL + " " + q.fullId() + ": " + item.item() + " is a mod's own item, which CommandDeck may not be able"
                            + " to rate: if it doesn't drop, an operator lists it in CommandDeck's LootApprovedItems (or turns on LootPowerOptIn)");
                }
            }
        }
    }

    /** The rule of one drop: an addition no bonus multiplies, while the one who killed or broke has the step active. */
    private Map<String, Object> rule(Quest q, Step s, Node n, Binding b, String item, String game) {
        Map<String, Object> sources = new LinkedHashMap<>();
        if ("lists".equals(n.text("from"))) {
            sources.put("lists", n.ids("ids").stream().map(i -> named(i, game)).toList());
        } else {
            Map<String, Object> which = which(b.things().get(n.text("thing")), "mobs".equals(n.text("from")), game);
            sources.put(n.text("from"), "blocks".equals(n.text("from")) ? Map.of("selector", which) : which);
        }
        Map<String, Object> when = new LinkedHashMap<>();
        when.put("type", "questgenerator.step");
        when.put("quest", q.fullId());
        when.put("step", s.id());
        when.put("is", "active");
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("kind", "add");
        r.put("sources", sources);
        r.put("item", named(item, game));
        r.put("count", List.of(n.whole("min"), n.whole("max")));
        r.put("chance", n.fields().get("chance"));
        r.put("unique", true);
        r.put("when", when);
        return r;
    }

    /** A thing's ids and tags. A tag the game itself can look up becomes its ids: the drop engine has tags of its own. */
    private Map<String, Object> which(Binding.ThingBinding t, boolean mobs, String game) {
        Set<String> ids = new TreeSet<>();
        List<String> tags = new ArrayList<>();
        if (t != null) {
            for (String one : new String[] {t.block(), t.npc()}) {
                if (one != null) ids.add(named(one, game));
            }
            for (Binding.Match m : t.match() == null ? List.<Binding.Match>of() : t.match()) {
                if (m.block() != null) ids.add(named(m.block(), game));
                if (m.npc() != null) ids.add(named(m.npc(), game));
                if (m.tag() == null) continue;
                List<String> has = d.game.tagged(mobs, m.tag());
                if (has.isEmpty()) tags.add(m.tag());
                for (String i : has) ids.add(named(i, game));
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        if (!ids.isEmpty()) out.put("id", List.copyOf(ids));
        if (!tags.isEmpty()) out.put("tag", tags);
        return out;
    }

    private static String named(String id, String game) {
        return id.indexOf(':') >= 0 ? id : game + ":" + id;
    }
}
