package questgenerator.construct;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The quest written out (constructor.md, section 5, left pane): generated from the draft after every edit, from the
 * step kinds' sentence templates ({@code questgenerator.constructor.say.*}), as SpellCrafter's stat block is. The
 * same sentences are the journal lines a step gets when its author leaves them empty.
 */
public final class Sentences {
    private Sentences() {}

    private static final String K = "questgenerator.constructor.";

    /** The whole quest, line by line: name, how it's offered, modes, the numbered steps, the reward. */
    public static List<String> writtenOut(Map<String, Object> d, Words w) {
        List<String> out = new ArrayList<>();
        String name = Draft.str(d, "name");
        out.add(name == null || name.isBlank() ? w.say(K + "say.unnamed") : name);
        String scope = w.say(K + ("shared".equals(Draft.str(d, "scope")) ? "scope.shared" : "scope.personal"));
        String repeat = w.say(K + "repeat." + (Draft.str(d, "repeat") == null ? "once" : Draft.str(d, "repeat")));
        out.add(w.say(K + "say.offered", scope, repeat));
        String gate = Draft.str(d, "gate");
        if (gate != null && !"none".equals(gate)) {
            out.add("occasion".equals(gate) ? w.say(K + "say.gate.occasion", String.valueOf(Draft.str(d, "occasion")))
                    : w.say(K + "say.gate." + gate));
        }
        List<String> modes = Draft.modesOn(d);
        if (!modes.isEmpty()) {
            List<String> names = new ArrayList<>();
            for (String m : modes) names.add(w.say(K + "mode." + m));
            out.add(w.say(K + "say.modes", String.join(", ", names)));
        }
        List<Map<String, Object>> steps = Draft.steps(d);
        for (int n = 0; n < steps.size(); n++) {
            Map<String, Object> s = steps.get(n);
            StringBuilder b = new StringBuilder();
            b.append(n + 1).append(". ").append(step(d, s, w));
            b.append(modeNote(d, n, s, w));
            long limit = Draft.whole(s, "time_limit", 0);
            if (limit > 0) b.append(' ').append(w.say(K + "say.time_limit", time(limit, w)));
            String reward = Draft.str(s, "reward");
            if (reward != null && !reward.isBlank()) b.append(' ').append(w.say(K + "say.step_reward", reward));
            out.add(b.toString());
        }
        if (steps.isEmpty()) out.add(w.say(K + "say.empty"));
        long limit = Draft.whole(d, "time_limit", 0);
        if (limit > 0) out.add(w.say(K + "say.quest_limit", time(limit, w)));
        String reward = Draft.str(d, "reward");
        out.add(reward == null || reward.isBlank() ? w.say(K + "say.no_reward") : w.say(K + "say.reward", reward));
        return out;
    }

    /** One step as a sentence: "Find 8 Eggs hidden within 16 blocks of where you start." */
    public static String step(Map<String, Object> d, Map<String, Object> s, Words w) {
        StepKind kind = StepKind.of(Draft.str(s, "kind"));
        if (kind == null) return w.say(K + "say.unknown");
        long count = Draft.whole(s, "count", 1);
        return switch (kind) {
            case GOTO -> w.say(K + "say.goto", place(d, Draft.obj(s, "place"), w));
            case ROUTE -> w.say(K + "say.route", place(d, Draft.obj(s, "from"), w), place(d, Draft.obj(s, "to"), w))
                    + (Draft.flag(s, "checkpoints") ? " " + w.say(K + "say.checkpoints") : "");
            case FIND -> {
                Map<String, Object> area = Draft.obj(s, "area");
                yield w.say(K + "say.find", count, w.item(Draft.str(s, "item")), Draft.whole(area, "radius", 24),
                        place(d, area == null ? null : Draft.obj(area, "centre"), w));
            }
            case GATHER -> w.say(K + "say.gather", count, w.item(Draft.str(s, "item")));
            case HAND_IN -> w.say(K + "say.hand_in", count, w.item(Draft.str(s, "item")), w.npc(Draft.str(s, "npc")), place(d, Draft.obj(s, "place"), w));
            case TALK -> w.say(K + "say.talk", w.npc(Draft.str(s, "npc")), place(d, Draft.obj(s, "place"), w));
            case USE -> w.say(K + "say.use", w.block(Draft.str(s, "block")), place(d, Draft.obj(s, "place"), w));
            case DEFEAT -> w.say(K + "say.defeat", count, w.npc(Draft.str(s, "npc")));
            case TREASURE -> w.say(K + ("buried".equals(Draft.str(s, "hidden")) ? "say.treasure.buried" : "say.treasure.open"),
                    w.block(Draft.str(s, "chest")), place(d, Draft.obj(s, "place"), w));
            case WAIT -> w.say(K + "say.wait", time(Draft.whole(s, "seconds", 30), w));
        };
    }

    /** The step's line in the Quest Log, short: "Eggs found". */
    public static String show(Map<String, Object> d, Map<String, Object> s, Words w) {
        StepKind kind = StepKind.of(Draft.str(s, "kind"));
        if (kind == null) return "";
        return switch (kind) {
            case GOTO -> w.say(K + "show.goto", place(d, Draft.obj(s, "place"), w));
            case ROUTE -> w.say(K + "show.route");
            case FIND -> w.say(K + "show.find", w.item(Draft.str(s, "item")));
            case GATHER -> w.say(K + "show.gather", w.item(Draft.str(s, "item")));
            case HAND_IN -> w.say(K + "show.hand_in", w.item(Draft.str(s, "item")), w.npc(Draft.str(s, "npc")));
            case TALK -> w.say(K + "show.talk", w.npc(Draft.str(s, "npc")));
            case USE -> w.say(K + "show.use", w.block(Draft.str(s, "block")));
            case DEFEAT -> w.say(K + "show.defeat", w.npc(Draft.str(s, "npc")));
            case TREASURE -> w.say(K + "show.treasure", w.block(Draft.str(s, "chest")));
            case WAIT -> w.say(K + "show.wait", time(Draft.whole(s, "seconds", 30), w));
        };
    }

    /** Where a place is, in words. */
    public static String place(Map<String, Object> d, Map<String, Object> p, Words w) {
        String from = p == null ? "start" : String.valueOf(p.getOrDefault("from", "start"));
        String base = switch (from) {
            case "spawn" -> w.say(K + "place.spawn");
            case "here" -> {
                Map<String, Object> at = Draft.obj(Draft.places(d), String.valueOf(p.get("place")));
                List<?> xyz = at != null && at.get("at") instanceof List<?> l ? l : List.of();
                yield xyz.size() == 3 ? w.say(K + "place.here", round(xyz.get(0)), round(xyz.get(1)), round(xyz.get(2))) : w.say(K + "place.unset");
            }
            case "site" -> {
                Object kind = Draft.obj(p, "site") == null ? "chamber" : Draft.obj(p, "site").get("kind");
                if (kind instanceof List<?> l) kind = l.isEmpty() ? "chamber" : l.get(0);
                yield w.say(K + "place.site." + kind);
            }
            case "route" -> w.say(K + "place.route");
            case "prefab" -> w.say(K + "place.prefab", String.valueOf(p.get("prefab")));
            case "nearest" -> w.say(K + "place.nearest." + String.valueOf(Draft.obj(p, "nearest") == null ? "spawner" : Draft.obj(p, "nearest").get("kind")));
            default -> w.say(K + ("shared".equals(Draft.str(d, "scope")) ? "place.spawn" : "place.start"));
        };
        if (p != null && p.get("offset") instanceof List<?> off && off.size() == 3) {
            long dist = Math.round(Math.sqrt(sq(off.get(0)) + sq(off.get(2))));
            if (dist > 0) return w.say(K + "place.offset", dist, base);
        }
        return base;
    }

    /** "(Easy: in the open.)" where a mode changes the step. */
    static String modeNote(Map<String, Object> d, int n, Map<String, Object> s, Words w) {
        StringBuilder b = new StringBuilder();
        // "(Medium: left out.)".
        Draft.byMode(d, n, Draft.SKIP, null).forEach((m, v) -> {
            if ("true".equals(v)) b.append(" (").append(w.say(K + "mode." + m)).append(": ").append(w.say(K + "mode.skipped")).append(')');
        });
        if (StepKind.of(Draft.str(s, "kind")) != StepKind.TREASURE) return b.toString();
        Map<String, String> by = Draft.byMode(d, n, "hidden", Draft.str(s, "hidden"));
        String own = Draft.str(s, "hidden");
        for (Map.Entry<String, String> e : by.entrySet()) {
            if (e.getValue().equals(own)) continue;
            b.append(" (").append(w.say(K + "mode." + e.getKey())).append(": ").append(w.say(K + "hidden." + e.getValue())).append(')');
        }
        return b.toString();
    }

    static String time(long s, Words w) {
        if (s >= 3600 && s % 3600 == 0) return w.say(K + "time.hours", s / 3600);
        if (s >= 60 && s % 60 == 0) return w.say(K + "time.minutes", s / 60);
        return w.say(K + "time.seconds", s);
    }

    private static long round(Object v) {
        return v instanceof Number n ? Math.round(n.doubleValue()) : 0;
    }

    private static double sq(Object v) {
        double x = v instanceof Number n ? n.doubleValue() : 0;
        return x * x;
    }
}
