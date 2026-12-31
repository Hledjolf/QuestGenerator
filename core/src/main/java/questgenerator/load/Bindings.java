package questgenerator.load;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import questgenerator.model.Binding;
import questgenerator.model.Node;
import questgenerator.model.Problem;
import questgenerator.model.Quest;
import questgenerator.model.Walk;

/** Reads binding bodies (quest-format.md, section 4), in binding files or inline, and checks them against a quest. */
final class Bindings {
    private Bindings() {}

    /** Reads {@code things} and {@code places}; the caller reads the rest and calls {@link Ctx#finish()}. */
    static Binding body(Ctx b, String mod, String file, String quest, String game, boolean inline) {
        Map<String, Binding.ThingBinding> things = new LinkedHashMap<>();
        Ctx t = b.obj("things", true);
        if (t != null) {
            for (String name : t.map.keySet()) {
                Ctx body = Ctx.of(t.raw(name), t.at(name), b.r, "a thing's binding");
                if (body == null) continue;
                Binding.ThingBinding tb = thing(body);
                if (tb != null) things.put(name, tb);
            }
        }
        Map<String, Binding.Place> places = new LinkedHashMap<>();
        for (Map.Entry<String, Ctx> e : b.entries("places", "place").entrySet()) {
            Binding.Place p = place(e.getValue());
            if (p != null) places.put(e.getKey(), p);
        }
        if (inline) b.finish();
        return new Binding(mod, file, quest, game, things, places, inline, b.ptr);
    }

    private static Binding.ThingBinding thing(Ctx c) {
        String form = c.oneOf("item", "pick", "block", "npc", "match");
        Binding.ThingBinding out = null;
        if (!"match".equals(form)) {
            c.notHere("spawn", "goes with an NPC description (\"match\")");
            c.raw("spawn");
        }
        if ("item".equals(form)) {
            out = new Binding.ThingBinding(c.str("item", true), null, null, null, null, null, c.ptr);
        } else if ("block".equals(form)) {
            out = new Binding.ThingBinding(null, null, c.str("block", true), null, null, null, c.ptr);
        } else if ("npc".equals(form)) {
            out = new Binding.ThingBinding(null, null, null, c.str("npc", true), null, null, c.ptr);
        } else if ("pick".equals(form)) {
            List<Binding.Pick> picks = new ArrayList<>();
            List<Ctx> list = c.objList("pick", true);
            if (list.isEmpty()) c.invalid("pick", "\"pick\" lists at least one item");
            for (Ctx p : list) {
                String item = p.str("item", true);
                Long w = p.whole("weight", 1L, false, 1);
                p.finish();
                if (item != null) picks.add(new Binding.Pick(item, w == null ? 1 : w));
            }
            out = new Binding.ThingBinding(null, picks, null, null, null, null, c.ptr);
        } else if ("match".equals(form)) {
            List<Binding.Match> match = new ArrayList<>();
            List<Ctx> list = c.objList("match", true);
            if (list.isEmpty()) c.invalid("match", "\"match\" lists at least one id or tag");
            for (Ctx m : list) {
                String which = m.oneOf("item", "block", "npc", "tag");
                if (which != null) {
                    String v = m.str(which, true);
                    match.add(new Binding.Match("item".equals(which) ? v : null, "block".equals(which) ? v : null,
                            "npc".equals(which) ? v : null, "tag".equals(which) ? v : null));
                }
                for (String f : new String[] {"item", "block", "npc", "tag"}) m.raw(f);
                m.finish();
            }
            String spawn = c.has("spawn") ? c.str("spawn", true) : null;
            c.raw("spawn");
            out = new Binding.ThingBinding(null, null, null, null, match, spawn, c.ptr);
            if (out.kinds().isEmpty()) {
                c.invalid("match", "a \"match\" set is all items, all blocks or all NPC roles (tags may go with any); \"spawn\" goes with NPCs");
            }
        }
        for (String f : new String[] {"item", "pick", "block", "npc", "match"}) c.raw(f);
        c.finish();
        return out;
    }

    private static Binding.Place place(Ctx p) {
        Object at = p.raw("at");
        List<Double> coords = new ArrayList<>();
        if (at instanceof List<?> l && l.size() >= 2 && l.size() <= 3) {
            for (Object e : l) {
                if (e instanceof Long n) coords.add(n.doubleValue());
                else if (e instanceof Double x) coords.add(x);
            }
        }
        if (coords.size() < 2 || !(at instanceof List<?> l2) || coords.size() != l2.size()) {
            p.invalid(at == null ? null : "at", "a place's \"at\" is a position: a list of numbers, one per coordinate");
            coords = null;
        }
        String world = p.has("world") ? p.str("world", true) : null; // the run's own world
        p.raw("world");
        p.finish();
        return coords == null ? null : new Binding.Place(coords, world);
    }

    /** Checks a binding against its quest's things: every thing bound ({@code unbound_thing}), with the right form. */
    static void check(Binding b, Quest q, Reading r) {
        for (Map.Entry<String, Binding.ThingBinding> e : b.things().entrySet()) {
            Quest.Thing t = q.things().get(e.getKey());
            String where = Ctx.child(Ctx.child(b.pointer(), "things"), e.getKey());
            if (t == null) {
                r.refuse(Problem.UNKNOWN_REF, where, "the quest \"" + q.id() + "\" has no thing \"" + e.getKey() + "\"");
            } else if (!e.getValue().kinds().contains(t.kind())) {
                r.refuse(Problem.INVALID, where, "\"" + e.getKey() + "\" is " + ("item".equals(t.kind()) || "items".equals(t.kind()) ? "an " : "a ") + t.kind() + " thing; bind it with "
                        + switch (t.kind()) {
                            case "item" -> "\"item\" or \"pick\"";
                            case "items" -> "\"match\" (item ids and tags)";
                            case "block" -> "\"block\", or \"match\" (block ids and tags)";
                            default -> "\"npc\", or \"match\" (roles and tags) with \"spawn\" if the quest spawns it";
                        });
            }
        }
        // Any wild creature (<game>:creature) is a list of NPC roles: it matches nothing on an item or a block.
        String creature = b.game() + ":" + Creatures.TAG;
        for (Map.Entry<String, Binding.ThingBinding> e : b.things().entrySet()) {
            Quest.Thing t = q.things().get(e.getKey());
            for (Binding.Match m : e.getValue().match() == null ? List.<Binding.Match>of() : e.getValue().match()) {
                if (m.tag() == null) continue;
                String where = Ctx.child(Ctx.child(b.pointer(), "things"), e.getKey());
                if (m.tag().equals(creature) && t != null && !"npc".equals(t.kind())) {
                    r.refuse(Problem.INVALID, where, "\"" + creature + "\" is any wild creature, for an npc thing; \"" + e.getKey() + "\" is a " + t.kind() + " thing");
                } else if (m.tag().equals(creature + "s") || m.tag().equals(Creatures.TAG)) {
                    r.warn(Problem.INVALID, where, "\"" + m.tag() + "\" is no tag, so it matches nothing; any wild creature is \"" + creature + "\"");
                }
            }
        }
        for (Quest.Thing t : q.things().values()) {
            if (!b.things().containsKey(t.name())) {
                r.refuse(Problem.UNBOUND_THING, Ctx.child(b.pointer(), "things"), "the " + b.game() + " binding doesn't bind \"" + t.name() + "\"");
            }
        }
        // A step's drop is one item: a pick would be a list of its own.
        for (questgenerator.model.Step s : q.steps()) {
            for (Node n : s.drops()) {
                Binding.ThingBinding tb = b.things().get(n.text("item"));
                if (tb != null && tb.item() == null) {
                    r.refuse(Problem.INVALID, Ctx.child(Ctx.child(b.pointer(), "things"), n.text("item")), "step \"" + s.id() + "\" drops \"" + n.text("item") + "\", so it binds one item: { \"item\": \"<item id>\" }");
                }
            }
        }
        // An NPC the quest spawns needs a role to spawn; one it swaps to needs exactly one role.
        Map<String, String> spawned = new LinkedHashMap<>();
        for (Node a : q.aliases().values()) {
            if ("npc".equals(a.type()) && "spawn".equals(a.text("fill")) && a.text("thing") != null) spawned.putIfAbsent(a.text("thing"), "spawn");
        }
        for (Node a : Walk.actions(q)) {
            if ("spawn_npcs".equals(a.type()) && a.text("thing") != null) spawned.putIfAbsent(a.text("thing"), "spawn");
            if ("swap_role".equals(a.type()) && a.text("to") != null) spawned.put(a.text("to"), "swap");
        }
        for (Map.Entry<String, String> e : spawned.entrySet()) {
            Binding.ThingBinding tb = b.things().get(e.getKey());
            if (tb == null || tb.npc() != null) continue;
            String where = Ctx.child(Ctx.child(b.pointer(), "things"), e.getKey());
            if ("swap".equals(e.getValue())) {
                r.refuse(Problem.INVALID, where, "the quest swaps an NPC to \"" + e.getKey() + "\", so it binds one role: { \"npc\": \"<role id>\" }");
            } else if (tb.spawn() == null) {
                r.refuse(Problem.INVALID, where, "the quest spawns \"" + e.getKey() + "\", but this description has no \"spawn\" role, so it can only be found");
            }
        }
    }
}
