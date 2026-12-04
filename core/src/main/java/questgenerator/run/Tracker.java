package questgenerator.run;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Which quests each player tracks on screen (release-1.0.md, "The Quest Log": "Track quests on screen ... The
 * player chooses how many to track, 1 to 3, operators set the most"). The adapter mirrors the tracked quests'
 * current steps into the game's own tracker; this class only decides which quests those are.
 *
 * <ul>
 * <li>A quest that starts for a player is tracked at once, newest first; past the player's count, the oldest
 * tracked quest drops off the screen (still in the Quest Log).</li>
 * <li>The player tracks or untracks a quest by hand, and picks their count (1 to the operators' most).</li>
 * <li>A quest that ends is dropped.</li>
 * </ul>
 * Saved with the server's quests ({@link #save}, {@link #restore}).
 */
public final class Tracker {
    /** The most quests anyone can track: the tracker's room on screen. */
    public static final int CAP = 3;
    /** A player's count until they pick one. */
    public static final int DEFAULT_COUNT = 1;

    private int most = CAP;
    /** Per player: tracked quests' full ids, newest first. */
    private final Map<String, List<String>> tracked = new HashMap<>();
    /** Per player: how many they want on screen. */
    private final Map<String, Integer> counts = new HashMap<>();
    /** Per player: running quests already seen, so only a new start is tracked by itself. */
    private final Map<String, Set<String>> seen = new HashMap<>();

    /** The operators' most (1 to {@link #CAP}). */
    public int most() {
        return most;
    }

    /** Sets the operators' most; players' counts above it are lowered. Returns the value kept. */
    public int setMost(int n) {
        most = Math.max(1, Math.min(CAP, n));
        for (String p : new ArrayList<>(tracked.keySet())) trim(p);
        return most;
    }

    /** How many quests the player has on screen at most. */
    public int count(String player) {
        return Math.min(most, counts.getOrDefault(player, DEFAULT_COUNT));
    }

    /** The player's count (1 to the operators' most). Returns the value kept. */
    public int setCount(String player, int n) {
        int kept = Math.max(1, Math.min(most, n));
        counts.put(player, kept);
        trim(player);
        return kept;
    }

    /** The player's tracked quests, newest first. */
    public List<String> tracked(String player) {
        return List.copyOf(tracked.getOrDefault(player, List.of()));
    }

    public boolean isTracked(String player, String quest) {
        return tracked.getOrDefault(player, List.of()).contains(quest);
    }

    /** Tracks a quest (to the front) or stops tracking it. */
    public void track(String player, String quest, boolean on) {
        List<String> l = tracked.computeIfAbsent(player, k -> new ArrayList<>());
        l.remove(quest);
        if (on) l.add(0, quest);
        trim(player);
    }

    /**
     * Brings the tracked lists up to date with what runs: a newly started quest is tracked, an ended one dropped.
     * Called once a tick, before the mirror is drawn.
     *
     * @param active per player, the full ids of their running, shown quests (the Quest Log's Active tab), oldest first
     */
    public void update(Map<String, List<String>> active) {
        for (Map.Entry<String, List<String>> a : active.entrySet()) {
            String p = a.getKey();
            Set<String> now = new HashSet<>(a.getValue());
            Set<String> before = seen.computeIfAbsent(p, k -> new HashSet<>());
            for (String q : a.getValue()) {
                if (before.add(q)) track(p, q, true);
            }
            before.retainAll(now);
            List<String> l = tracked.get(p);
            if (l != null) l.retainAll(now);
        }
    }

    /** What to show for the player: their tracked quests among {@code active}, newest first. */
    public List<QuestLog.Entry> shown(String player, List<QuestLog.Entry> active) {
        Map<String, QuestLog.Entry> byId = new LinkedHashMap<>();
        for (QuestLog.Entry e : active) byId.put(e.quest(), e);
        List<QuestLog.Entry> out = new ArrayList<>();
        for (String q : tracked.getOrDefault(player, List.of())) {
            QuestLog.Entry e = byId.get(q);
            if (e != null && out.size() < count(player)) out.add(e);
        }
        return out;
    }

    /** Forgets a player's tracked quests for one quest (an operator's reset). */
    public void forget(String player, String quest) {
        List<String> l = tracked.get(player);
        if (l != null) l.remove(quest);
        Set<String> s = seen.get(player);
        if (s != null) s.remove(quest);
    }

    private void trim(String player) {
        List<String> l = tracked.get(player);
        if (l == null) return;
        int n = count(player);
        while (l.size() > n) l.remove(l.size() - 1);
    }

    public Map<String, Object> save() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("most", (long) most);
        Map<String, Object> t = new TreeMap<>();
        tracked.forEach((p, l) -> {
            if (!l.isEmpty()) t.put(p, new ArrayList<>(l));
        });
        m.put("tracked", t);
        Map<String, Object> c = new TreeMap<>();
        counts.forEach((p, n) -> c.put(p, (long) n));
        m.put("counts", c);
        Map<String, Object> s = new TreeMap<>();
        seen.forEach((p, set) -> {
            if (!set.isEmpty()) s.put(p, new ArrayList<>(new java.util.TreeSet<>(set)));
        });
        m.put("seen", s);
        return m;
    }

    public void restore(Object saved) {
        if (!(saved instanceof Map<?, ?> m)) return;
        if (m.get("most") instanceof Number n) most = Math.max(1, Math.min(CAP, n.intValue()));
        if (m.get("counts") instanceof Map<?, ?> c) {
            c.forEach((p, n) -> {
                if (n instanceof Number x) counts.put(String.valueOf(p), Math.max(1, Math.min(CAP, x.intValue())));
            });
        }
        if (m.get("tracked") instanceof Map<?, ?> t) {
            t.forEach((p, l) -> {
                if (l instanceof List<?> list) {
                    List<String> out = new ArrayList<>();
                    for (Object o : list) out.add(String.valueOf(o));
                    tracked.put(String.valueOf(p), out);
                }
            });
        }
        if (m.get("seen") instanceof Map<?, ?> s) {
            s.forEach((p, l) -> {
                if (l instanceof List<?> list) {
                    Set<String> out = new HashSet<>();
                    for (Object o : list) out.add(String.valueOf(o));
                    seen.put(String.valueOf(p), out);
                }
            });
        }
        for (String p : new ArrayList<>(tracked.keySet())) trim(p);
    }
}
