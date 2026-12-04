package questgenerator.load;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import questgenerator.model.Binding;
import questgenerator.model.Condition;
import questgenerator.model.Dialogue;
import questgenerator.model.Giver;
import questgenerator.model.Node;

/** Reads binding, giver and dialogue files (quest-format.md, sections 4, 9 and 10). */
final class OtherReaders {
    private OtherReaders() {}

    static Binding binding(Ctx b) {
        String quest = b.id("quest", true);
        String game = b.id("game", true);
        if (quest != null) b.r.id = quest;
        Binding out = Bindings.body(b, b.r.mod, b.r.file, quest, game, false);
        b.finish();
        return quest == null || game == null ? null : out;
    }

    static Giver giver(Ctx g) {
        String id = g.id("id", true);
        if (id != null) g.r.id = id;
        Map<String, String> npc = new LinkedHashMap<>();
        Ctx n = g.obj("npc", true);
        if (n != null) {
            for (String game : n.map.keySet()) {
                if (!Names.isLocalId(game)) {
                    n.invalid(game, "\"" + game + "\" isn't a game name (hytale, necesse, ...)");
                    n.raw(game);
                    continue;
                }
                String role = n.str(game, true);
                if (role != null) npc.put(game, role);
            }
            if (n.map.isEmpty()) n.invalid(null, "\"npc\" names the NPC role for at least one game: { \"hytale\": \"<role id>\" }");
            n.finish();
        }
        List<String> offers = g.idList("offers", false, false);
        if (offers != null) {
            for (int k = 0; k < offers.size(); k++) g.refAt(Reading.RefKind.QUEST, offers.get(k), Ctx.child(g.at("offers"), k), Set.of("giver"), null);
        }
        String trigger = g.choice("trigger", "use", "use", "approach");
        Long radius = 6L;
        if ("approach".equals(trigger)) radius = g.whole("radius", 6L, false, 1);
        else {
            g.notHere("radius", "goes with \"trigger\": \"approach\"");
            g.raw("radius");
        }
        String pick = g.choice("pick", "menu", "menu", "random");
        String dialogue = null;
        if (g.has("dialogue")) {
            dialogue = g.id("dialogue", true);
            if (dialogue != null) g.refAt(Reading.RefKind.DIALOGUE, dialogue, g.at("dialogue"), Set.of(), null);
        } else {
            g.raw("dialogue");
            if ("menu".equals(pick) && offers != null) g.invalid(null, "a giver with \"pick\": \"menu\" offers its quests through a \"dialogue\"");
            if (offers == null) g.invalid(null, "a giver with no offers only talks, so it needs a \"dialogue\"");
        }
        var cooldown = g.duration("cooldown", false);
        // 9, 2026-11-13: where QuestGenerator places this giver's NPC if none exists.
        String place = g.choice("place", "none", "none", "spawn", "prefab");
        String prefabKind = null;
        if ("prefab".equals(place)) {
            prefabKind = g.str("prefab_kind", true);
        } else {
            g.notHere("prefab_kind", "goes with \"place\": \"prefab\"");
            g.raw("prefab_kind");
        }
        if (!"none".equals(place) && npc.isEmpty()) g.invalid("place", "a placed giver needs its \"npc\" role");
        // 9, 2026-11-15: the name over the NPC's head; else the role's own name key.
        String name = g.textKey("name", false);
        g.finish();
        if (id == null) return null;
        return new Giver(g.r.mod, g.r.file, id, npc, offers == null ? List.of() : offers, trigger,
                radius == null ? 6 : radius, pick, dialogue, cooldown, place, prefabKind, name);
    }

    static Dialogue dialogue(Ctx d) {
        String id = d.id("id", true);
        if (id != null) d.r.id = id;
        String quest = d.has("quest") ? d.id("quest", true) : null;
        d.raw("quest");
        if (quest != null) d.r.dialogueQuest = quest;
        List<Dialogue.Entry> entries = new ArrayList<>();
        List<String[]> nodeRefs = new ArrayList<>();
        List<Ctx> es = d.objList("entries", true);
        if (d.has("entries") && es.isEmpty()) d.invalid("entries", "a dialogue has at least one entry");
        for (Ctx e : es) {
            Condition req = Parts.condition(e, "requires", false);
            String node = e.id("node", true);
            if (node != null) nodeRefs.add(new String[] {node, e.at("node")});
            e.finish();
            if (node != null) entries.add(new Dialogue.Entry(req, node));
        }
        Map<String, Dialogue.DialogueNode> nodes = new LinkedHashMap<>();
        Map<String, Ctx> ns = d.entries("nodes", "node");
        if (!d.has("nodes")) d.invalid(null, "\"nodes\" is required here");
        else if (ns.isEmpty() && d.map.get("nodes") instanceof Map<?, ?> m && m.isEmpty()) d.invalid("nodes", "a dialogue has at least one node");
        for (Map.Entry<String, Ctx> e : ns.entrySet()) {
            Ctx n = e.getValue();
            String line = n.textKey("line", true);
            List<Dialogue.Choice> choices = new ArrayList<>();
            for (Ctx c : n.objList("choices", false)) {
                String cl = c.textKey("line", true);
                Condition req = Parts.condition(c, "requires", false);
                String hint = c.textKey("hint", false);
                String keyword = c.textKey("keyword", false);
                var cooldown = c.duration("cooldown", false);
                List<Node> actions = Parts.actions(c, "actions", Parts.Place.DIALOGUE, null);
                String go = null;
                if (c.has("goto")) {
                    go = c.id("goto", true);
                    if (go != null) nodeRefs.add(new String[] {go, c.at("goto")});
                } else {
                    c.raw("goto");
                }
                String offer = null;
                if (c.has("offer")) {
                    offer = c.id("offer", true);
                    if (offer != null) c.refAt(Reading.RefKind.QUEST, offer, c.at("offer"), Set.of("offer:" + (id == null ? "" : id)), null);
                } else {
                    c.raw("offer");
                }
                // 10, 2026-11-13: a list of quests to start, the Guide's "[more]".
                String list = c.has("list") ? c.choice("list", null, "server", "offered") : null;
                if (list != null && offer != null) c.invalid("list", "a choice either offers one quest or opens a list, not both");
                c.finish();
                choices.add(new Dialogue.Choice(cl, req, hint, keyword, cooldown, actions, go, offer, c.ptr, list));
            }
            n.finish();
            nodes.put(e.getKey(), new Dialogue.DialogueNode(e.getKey(), line, choices));
        }
        d.finish();
        for (String[] ref : nodeRefs) {
            if (!nodes.containsKey(ref[0])) {
                d.r.refuse(questgenerator.model.Problem.UNKNOWN_REF, ref[1], "\"" + ref[0] + "\" isn't a node of this dialogue");
            }
        }
        return id == null ? null : new Dialogue(d.r.mod, d.r.file, id, quest, entries, nodes);
    }
}
