package questgenerator.run;

import java.util.HashMap;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * "New Quest" and "Quest Complete" (release-1.0.md, "The Quest Log": Banners). A quest's start is told to its
 * participants online; its end to every credited player: a banner for those online and a chat line at the next login
 * for the rest (saved); a failed or abandoned quest gets a chat line only. Tests say "[Try it] Quest complete"; silent
 * quests say nothing, and {@code banners} says which of the rest are shown.
 */
final class Banners {
    private final Director d;

    Banners(Director d) {
        this.d = d;
    }

    static final String STARTED = "questgenerator.banner.started";
    static final String COMPLETED = "questgenerator.banner.completed";
    static final String FAILED = "questgenerator.banner.failed";
    static final String TRY_COMPLETE = "questgenerator.banner.try_complete";

    /** Chat lines for credited players who were offline when a quest completed: {banner key, title key}, by player. */
    private final Map<String, List<String[]>> later = new HashMap<>();

    void started(Instance in) {
        if (in.test || in.quest.silent() || !"all".equals(in.quest.banners())) return;
        Set<String> online = new HashSet<>(d.game.online());
        for (String p : in.participants()) {
            if (online.contains(p)) d.game.banner(p, STARTED, in.quest.title(), Game.Banner.LIGHT, d.fill(null, p, null));
        }
    }

    void ended(Instance in) {
        if (in.quest.silent()) return;
        List<String> credited = new ArrayList<>(in.participants());
        if (in.starter != null && !credited.contains(in.starter)) credited.add(0, in.starter);
        if (in.test) {
            if (in.state() == Instance.State.COMPLETE) d.tell(credited, null, TRY_COMPLETE, null, null);
            return;
        }
        if ("none".equals(in.quest.banners())) return;
        Set<String> online = new HashSet<>(d.game.online());
        for (String p : credited) {
            if (in.state() == Instance.State.COMPLETE) {
                if (online.contains(p)) d.game.banner(p, COMPLETED, in.quest.title(), Game.Banner.MAJOR, d.fill(null, p, null));
                else later.computeIfAbsent(p, k -> new ArrayList<>()).add(new String[] {COMPLETED, in.quest.title()});
            } else if (online.contains(p)) {
                d.game.banner(p, FAILED, in.quest.title(), Game.Banner.CHAT, d.fill(null, p, null));
            }
        }
    }

    /** A player is back: the completions they missed, in chat. */
    void tellMissed(String player) {
        List<String[]> lines = later.remove(player);
        if (lines == null) return;
        for (String[] l : lines) d.game.banner(player, l[0], l[1], Game.Banner.CHAT, d.fill(null, player, null));
    }

    /** The lines still waiting, for the save: player to [[banner, title], ...]. */
    Map<String, Object> save() {
        Map<String, Object> out = new TreeMap<>();
        later.forEach((p, l) -> {
            List<Object> keep = new ArrayList<>();
            for (String[] x : l) keep.add(List.of(x[0], x[1]));
            out.put(p, keep);
        });
        return out;
    }

    void restore(Object saved) {
        if (!(saved instanceof Map<?, ?> m)) return;
        m.forEach((p, l) -> {
            if (!(l instanceof List<?> list)) return;
            for (Object o : list) {
                if (o instanceof List<?> x && x.size() == 2) {
                    later.computeIfAbsent(String.valueOf(p), k -> new ArrayList<>()).add(new String[] {String.valueOf(x.get(0)), String.valueOf(x.get(1))});
                }
            }
        });
    }
}
