package questgenerator.hytale;

import questgenerator.run.Pos;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import questgenerator.model.Giver;

/**
 * Placed givers (quest-format.md 9, {@code place}): for every giver with {@code place: spawn}, one NPC of
 * its role is put near world spawn the first time it loads, and recorded by its entity id like any quest spawn, so
 * it's never placed twice. {@code place: prefab} waits for Hal's Mapper's prefab finder. Operators move one with
 * {@code /quest giver place <giver> here} and take it away with {@code /quest giver remove <giver>}; once removed, it
 * isn't placed again by itself. A quest pack's own command root has the same for its giver ({@code /tutorial giver here | remove}).
 */
final class Guide {
    /** Givers with {@code place: prefab} not placed yet: the plugin asks Hal's Mapper where (its tick). */
    final List<questgenerator.model.Giver> waitingForPrefab = new java.util.concurrent.CopyOnWriteArrayList<>();

    /** The Guide while it was QuestGenerator's own (builds B to F): its NPC is retired at the next boot. */
    static final String OLD_GUIDE = "Hledjolf:QuestGenerator/guide";
    /** Where the first stands, from the world spawn: a few blocks aside, so it isn't in the way of arrivals. */
    static final double[] OFFSET = { 3, 0, 3 };
    /** Each further giver placed at spawn stands this much further along X. */
    static final double STEP = 3;

    /** A giver's NPC as placed: its entity id (null when none), and whether an operator took it away. */
    record Placed(String npc, boolean removed) {}

    private final Map<String, Placed> placed = new TreeMap<>();

    synchronized String npc(String giver) {
        Placed p = placed.get(giver);
        return p == null ? null : p.npc();
    }

    synchronized Map<String, Placed> all() {
        return new LinkedHashMap<>(placed);
    }

    /** At boot: a nameplate on every recorded giver's NPC, placed before nameplates existed. World thread. */
    synchronized void nameplates(Map<String, Giver> givers) {
        placed.forEach((id, p) -> {
            Giver g = givers.get(id);
            if (p.npc() != null && g != null) HytaleHost.nameplateLater(p.npc(), g.name());
        });
    }

    /** From the save: {@code givers}, or build E's {@code guide} and {@code guideRemoved}. */
    synchronized void restore(Map<String, Object> saved) {
        placed.clear();
        if (saved.get("givers") instanceof Map<?, ?> g) {
            for (Map.Entry<?, ?> e : g.entrySet()) {
                if (e.getValue() instanceof Map<?, ?> m) {
                    placed.put(String.valueOf(e.getKey()), new Placed(m.get("npc") instanceof String s ? s : null, Boolean.TRUE.equals(m.get("removed"))));
                }
            }
        } else if (saved.containsKey("guide") || saved.containsKey("guideRemoved")) {
            placed.put(OLD_GUIDE, new Placed(saved.get("guide") instanceof String s ? s : null, Boolean.TRUE.equals(saved.get("guideRemoved"))));
        }
    }

    /** For the save. */
    synchronized Map<String, Object> save() {
        Map<String, Object> out = new TreeMap<>();
        placed.forEach((k, v) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("npc", v.npc());
            m.put("removed", v.removed());
            out.put(k, m);
        });
        return out;
    }

    /**
     * At boot, on the world thread: places every giver that should stand somewhere and was never placed (nor
     * removed). Returns lines for the log.
     */
    synchronized List<String> ensure(Map<String, Giver> givers) {
        return ensure(givers, id -> {});
    }

    /**
     * As {@link #ensure(Map)}; {@code removeLater} takes an NPC that couldn't be removed now (its chunk isn't
     * loaded). QuestGenerator's own old Guide, from before the split, is retired: HytaleTutorial's places its own.
     */
    synchronized List<String> ensure(Map<String, Giver> givers, java.util.function.Consumer<String> removeLater) {
        List<String> out = new java.util.ArrayList<>();
        Placed old = placed.get(OLD_GUIDE);
        if (old != null && !givers.containsKey(OLD_GUIDE)) {
            placed.remove(OLD_GUIDE);
            if (old.npc() != null && !HytaleHost.removeNow(old.npc())) removeLater.accept(old.npc());
            out.add("QuestGenerator's old Guide is retired (the Guide is HytaleTutorial's now)" + (old.npc() == null ? "." : ": its NPC " + old.npc() + " is removed."));
        }
        int k = 0;
        for (Giver g : givers.values()) {
            if ("none".equals(g.place())) continue;
            int slot = "spawn".equals(g.place()) ? k++ : 0;
            Placed p = placed.get(g.fullId());
            if (p != null && (p.npc() != null || p.removed())) continue;
            if ("prefab".equals(g.place())) {
                if (!waitingForPrefab.contains(g)) waitingForPrefab.add(g);
                out.add(g.fullId() + " waits for Hal's Mapper to find the nearest " + g.prefabKind() + " to the world spawn.");
                continue;
            }
            Pos s = HytaleHost.spawnPoint();
            if (s == null) {
                out.add(g.fullId() + " wasn't placed: no world spawn.");
                continue;
            }
            out.add(place(g, new Pos(s.world(), s.x() + OFFSET[0] + slot * STEP, s.y() + OFFSET[1], s.z() + OFFSET[2]), true, removeLater));
        }
        return out;
    }

    /**
     * Places a giver's NPC at a spot, on that spot's world's thread. {@code removeLater} takes its old one when it
     * isn't in this world or its chunk isn't loaded: the world it stands in removes it. Returns a line for the log or
     * the operator.
     */
    synchronized String place(Giver g, Pos at, boolean ground, java.util.function.Consumer<String> removeLater) {
        String role = g.npc().get("hytale");
        if (role == null) return g.fullId() + " has no Hytale role to place.";
        String old = npc(g.fullId());
        String id = HytaleHost.spawnRole(role, at, ground);
        if (id == null) {
            return g.fullId() + " couldn't be placed at " + at.text() + (HytaleHost.hasRole(role) ? ": its ground isn't loaded."
                    : ": its role " + role + " isn't loaded.") + (old == null ? "" : " It stays where it was.");
        }
        if (old != null && !HytaleHost.removeNow(old)) removeLater.accept(old);
        HytaleHost.nameplateLater(id, g.name());
        placed.put(g.fullId(), new Placed(id, false));
        return g.fullId() + " stands at " + at.text() + " (" + id + ").";
    }

    /** Takes a giver's NPC away for good (until placed again). */
    synchronized String remove(String giver, QuestGeneratorPlugin plugin) {
        String id = npc(giver);
        placed.put(giver, new Placed(null, true));
        if (id == null) return "There's no " + giver + " to remove.";
        plugin.host().remove(id);
        return giver + " is gone. /quest giver place " + giver + " here puts it back.";
    }
}
