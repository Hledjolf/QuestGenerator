package questgenerator.construct;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Writes a constructor draft out as a quest file in the format (quest-format.md), with its binding inline and its
 * text as keys of its own ({@code default.<id>.*}) whose words go into the {@code default} pack's language file.
 * The quest is a line of steps, each waiting for the one before, ending in {@code done} with the final reward.
 *
 * <p>Readings (constructor.md, section 3): a step with a time limit fails when it runs out, and a
 * failed step ends the quest as failed; "Talk to" and "Hand in" spawn their NPC at the step's place, unharmable,
 * because a constructor quest has no giver of its own in 1.0.0; "Find the treasure" is met by opening the chest,
 * buried or not; a mode can change a treasure's {@code hidden}, a step's {@code reward} (a kit per mode), a
 * route's {@code light}, and leave a step out ({@code skip}: a Treasure Map's Medium has no route, only the chest's
 * X, Y, Z in the Quest Log); a route with {@code light} lights its next checkpoint and marks it on the map.
 */
public final class Compiler {
    private Compiler() {}

    /** The mod constructor-made quests belong to. */
    public static final String MOD = "default";

    /** A reward picker value that names a boon (a BuffEffects effect) rather than a kit: {@code boon:<effect id>}. */
    public static final String BOON = "boon:";

    /** The quest file and its words. */
    public record Compiled(Map<String, Object> quest, Map<String, String> texts) {}

    public static Compiled compile(Map<String, Object> d, String id, String game, Words w) {
        Build b = new Build(d, id, game, w);
        return new Compiled(b.quest(), b.texts);
    }

    /** The text key prefix of a quest's own words. */
    public static String keyPrefix(String id) {
        return MOD + "." + id + ".";
    }

    private static final class Build {
        final Map<String, Object> d;
        final String id;
        final String game;
        final Words w;
        final Map<String, String> texts = new LinkedHashMap<>();
        final Map<String, Object> things = new LinkedHashMap<>();
        final Map<String, Object> boundThings = new LinkedHashMap<>();
        final Map<String, Object> aliases = new LinkedHashMap<>();
        final Map<String, Object> places = new LinkedHashMap<>();
        final List<Object> cleanup = new ArrayList<>();
        boolean rewards;
        boolean boons;
        /** The quest's final kit, when it goes in the last step's treasure chest instead of coming at the end. */
        String finalFill;

        Build(Map<String, Object> d, String id, String game, Words w) {
            this.d = d;
            this.id = id;
            this.game = game;
            this.w = w;
        }

        String key(String suffix, String words) {
            String k = keyPrefix(id) + suffix;
            texts.put(k, words);
            return k;
        }

        Map<String, Object> quest() {
            Map<String, Object> q = new LinkedHashMap<>();
            q.put("format", "questgenerator.quests");
            q.put("format_version", "1.0");
            q.put("kind", "quest");
            q.put("id", id);
            q.put("type", "side");
            String name = Draft.str(d, "name");
            q.put("title", key("title", name == null || name.isBlank() ? id : name));
            q.put("summary", key("summary", summary()));
            q.put("zone", Draft.whole(d, "zone", 1));
            q.put("band", Draft.str(d, "band") == null ? "errand" : Draft.str(d, "band"));
            boolean shared = "shared".equals(Draft.str(d, "scope"));
            q.put("scope", shared ? Draft.map("progress", "shared", "setup", "shared", "join", "all-online", "finish", "each")
                    : Draft.map("progress", "personal"));
            q.put("availability", availability());
            long limit = Draft.whole(d, "time_limit", 0);
            if (limit > 0) q.put("time_limit", limit + "s");
            Map<String, Object> modes = modes();
            if (modes != null) q.put("modes", modes);

            List<Map<String, Object>> drafts = Draft.steps(d);
            // A treasure quest's treasure is in the chest (quest-format.md 8, fill): the final kit fills the
            // last step's chest when that's a treasure without a kit of its own, and isn't given again at the end.
            Map<String, Object> last = drafts.isEmpty() ? null : drafts.get(drafts.size() - 1);
            if (last != null && StepKind.of(Draft.str(last, "kind")) == StepKind.TREASURE && kitOf(Draft.str(last, "reward")) == null) {
                finalFill = kitOf(Draft.str(d, "reward"));
            }
            List<Object> steps = new ArrayList<>();
            List<Object> timed = new ArrayList<>();
            for (int n = 0; n < drafts.size(); n++) {
                Map<String, Object> s = step(n, drafts.get(n));
                if (s.containsKey("timer")) timed.add(Draft.map("type", "step", "step", s.get("id"), "is", "failed"));
                steps.add(s);
            }
            Map<String, Object> done = new LinkedHashMap<>();
            done.put("id", "done");
            done.put("terminal", "complete");
            if (!drafts.isEmpty()) done.put("requires", after(drafts.size()));
            done.put("on_start", List.of(Draft.map("do", "message", "line", key("done", w.say("questgenerator.constructor.say.done", name == null ? id : name)))));
            if (finalFill != null) rewards = true;
            List<Object> finalReward = finalFill != null ? List.of() : rewards(Draft.str(d, "reward"), "reward");
            if (!finalReward.isEmpty()) done.put("rewards", finalReward);
            steps.add(done);
            if (!timed.isEmpty()) {
                Map<String, Object> lost = new LinkedHashMap<>();
                lost.put("id", "lost");
                lost.put("terminal", "failed");
                lost.put("requires", timed.size() == 1 ? timed.get(0) : Draft.map("type", "any", "of", timed));
                lost.put("on_start", List.of(Draft.map("do", "message", "line", key("lost", w.say("questgenerator.constructor.say.lost")))));
                steps.add(lost);
            }
            List<String> engines = new ArrayList<>();
            if (rewards) engines.add("rewards");
            if (boons) engines.add("effects");
            if (!engines.isEmpty()) q.put("engines", engines);
            if (!things.isEmpty()) q.put("things", things);
            if (!aliases.isEmpty()) q.put("aliases", aliases);
            q.put("steps", steps);
            if (!cleanup.isEmpty()) q.put("cleanup", cleanup);
            Map<String, Object> binding = new LinkedHashMap<>();
            binding.put("things", boundThings);
            if (!places.isEmpty()) binding.put("places", places);
            q.put("bindings", Draft.map(game, binding));
            return q;
        }

        String summary() {
            String s = Draft.str(d, "summary");
            if (s != null && !s.isBlank()) return s;
            List<Map<String, Object>> steps = Draft.steps(d);
            return steps.isEmpty() ? w.say("questgenerator.constructor.say.empty") : Sentences.step(d, steps.get(0), w);
        }

        Map<String, Object> availability() {
            Map<String, Object> a = new LinkedHashMap<>();
            String gate = Draft.str(d, "gate");
            if ("occasion".equals(gate) && Draft.str(d, "occasion") != null) {
                a.put("start", "auto");
                a.put("occasion", Draft.str(d, "occasion"));
            } else {
                a.put("start", "command");
            }
            String repeat = Draft.str(d, "repeat");
            if (repeat != null && !"once".equals(repeat)) a.put("repeat", "occasion".equals(gate) && "daily".equals(repeat) ? "per-occurrence" : repeat);
            Object cond = gate(gate);
            if (cond != null) a.put("requires", cond);
            return a;
        }

        static Object gate(String gate) {
            if (gate == null) return null;
            return switch (gate) {
                case "night" -> Draft.map("type", "is_night");
                case "day" -> Draft.map("type", "not", "of", Draft.map("type", "is_night"));
                case "rain" -> Draft.map("type", "weather", "category", List.of("core:rain"));
                case "underground" -> Draft.map("type", "zone", "tag", List.of("core:cave"));
                default -> null;
            };
        }

        Map<String, Object> modes() {
            List<String> on = Draft.modesOn(d);
            if (on.isEmpty()) return null;
            List<Object> list = new ArrayList<>();
            for (String m : Draft.MODES) {
                boolean later = Draft.modeLater(d, m);
                if (!on.contains(m) && !later) continue;
                Map<String, Object> mode = Draft.map("id", m, "title", "questgenerator.constructor.mode." + m);
                // A mode that needs a mod (the template's mode_requires; quest-format.md 3.7).
                String needs = Draft.modeNeeds(d, m);
                if (needs != null) mode.put("requires", Draft.map("type", "installed", "mod", needs));
                // Coming later (Treasure is Easy only in 1.0.0): listed, greyed with its note, never startable.
                if (later) {
                    mode.put("available", false);
                    mode.put("note", Draft.LATER_NOTE);
                }
                list.add(mode);
            }
            String def = Draft.str(d, "default_mode");
            if (def == null || !on.contains(def)) def = on.contains("medium") ? "medium" : on.get(0);
            return Draft.map("list", list, "default", def, "chosen_by", "player");
        }

        /** A reward picker value that's a kit (not a boon), or null. */
        static String kitOf(String reward) {
            return reward == null || reward.isBlank() || reward.startsWith(BOON) ? null : reward;
        }

        List<Object> rewards(String kit, String suffix) {
            List<Object> out = new ArrayList<>();
            if (kit == null || kit.isBlank()) return out;
            String name = Draft.str(d, "name");
            Object reason = key(suffix + ".reason", w.say("questgenerator.constructor.say.reason", name == null ? id : name));
            // A boon (boons.md 5: the reward picker lists kits and boons side by side) is "boon:<effect id>".
            if (kit.startsWith(BOON)) {
                boons = true;
                out.add(Draft.map("effect", kit.substring(BOON.length()), "to", "all", "reason", reason));
                return out;
            }
            rewards = true;
            out.add(Draft.map("kit", kit, "to", "all", "reason", reason));
            return out;
        }

        /** The step being compiled (0-based), for places that refer to the steps before it. */
        int current;

        Map<String, Object> step(int n, Map<String, Object> s) {
            current = n;
            String sid = "s" + (n + 1);
            StepKind kind = StepKind.of(Draft.str(s, "kind"));
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("id", sid);
            String sentence = Sentences.step(d, s, w);
            String journal = Draft.str(s, "journal");
            out.put("journal", key(sid + ".journal", journal == null || journal.isBlank() ? sentence : journal));
            // A step left out in some modes (Treasure's Medium has no route) starts only in the others.
            Object inMode = skipModes(n).isEmpty() ? null : Draft.map("type", "not", "of", modeIs(skipModes(n)));
            Object before = n > 0 ? after(n) : null;
            Object requires = before == null ? inMode : inMode == null ? before : Draft.map("type", "all", "of", List.of(before, inMode));
            if (requires != null) out.put("requires", requires);
            List<Object> onStart = new ArrayList<>();
            Map<String, Object> o = new LinkedHashMap<>();
            switch (kind) {
                case GOTO -> {
                    o.put("type", "reach");
                    o.put("at", location(sid, Draft.obj(s, "place")));
                    o.put("within", Draft.whole(s, "within", 4));
                }
                case ROUTE -> {
                    String route = sid + "_route";
                    Map<String, Object> r = new LinkedHashMap<>();
                    r.put("kind", "route");
                    r.put("fill", "halsmapper");
                    r.put("from", location(sid + "_from", Draft.obj(s, "from")));
                    r.put("to", location(sid + "_to", Draft.obj(s, "to")));
                    // How Hal's Mapper picks the way (its keys, passed through unread): the Treasure template asks
                    // as Hal's Mapper's own hunt does, so the checkpoints lead outward to a spot fit for a chest.
                    Map<String, Object> query = Draft.obj(s, "query");
                    if (query != null && !query.isEmpty()) r.put("query", query);
                    aliases.put(route, r);
                    o.put("type", "reach");
                    o.put("route", route);
                    o.put("within", 6L);
                    o.put("order", Draft.flag(s, "checkpoints") ? "in_order" : "any");
                    // light: the next checkpoint glows and is marked on the map, in the modes that light it.
                    List<String> lit = new ArrayList<>();
                    boolean always = inModes(n, "light", String.valueOf(Draft.flag(s, "light")), "true", lit);
                    if (always || !lit.isEmpty()) {
                        Map<String, Object> glow = Draft.map("do", "highlight", "alias", route + ".next");
                        Map<String, Object> mark = Draft.map("do", "marker", "alias", route + ".next", "style", "exact");
                        if (!always) {
                            glow.put("if", modeIs(lit));
                            mark.put("if", modeIs(lit));
                        }
                        onStart.add(glow);
                        onStart.add(mark);
                    }
                }
                case FIND -> {
                    String group = sid + "_hidden";
                    Map<String, Object> area = Draft.obj(s, "area");
                    String areaAlias = sid + "_area";
                    Map<String, Object> al = new LinkedHashMap<>();
                    al.put("kind", "area");
                    al.put("shape", "sphere");
                    al.put("centre", location(sid + "_centre", area == null ? null : Draft.obj(area, "centre")));
                    al.put("radius", area == null ? 24L : Draft.whole(area, "radius", 24));
                    aliases.put(areaAlias, al);
                    onStart.add(Draft.map("do", "spawn_items", "id", group, "thing", item(Draft.str(s, "item")), "count", Draft.whole(s, "count", 1), "in", areaAlias));
                    cleanup.add(Draft.map("do", "despawn", "spawns", List.of(group)));
                    o.put("type", "find");
                    o.put("spawns", List.of(group));
                    o.put("count", Draft.whole(s, "count", 1));
                }
                case GATHER -> {
                    o.put("type", "collect");
                    o.put("thing", item(Draft.str(s, "item")));
                    o.put("count", Draft.whole(s, "count", 1));
                }
                case HAND_IN -> {
                    o.put("type", "turn_in");
                    o.put("thing", item(Draft.str(s, "item")));
                    o.put("count", Draft.whole(s, "count", 1));
                    o.put("to", npcAlias(sid, s));
                }
                case TALK -> {
                    o.put("type", "use");
                    o.put("target", npcAlias(sid, s));
                }
                case USE -> {
                    o.put("type", "use");
                    o.put("block", block(Draft.str(s, "block")));
                    o.put("at", location(sid, Draft.obj(s, "place")));
                    o.put("within", Draft.whole(s, "within", 4));
                }
                case DEFEAT -> {
                    o.put("type", "kill");
                    o.put("thing", npc(Draft.str(s, "npc")));
                    o.put("count", Draft.whole(s, "count", 1));
                }
                case TREASURE -> {
                    String at = location(sid, Draft.obj(s, "place"));
                    String chest = block(Draft.str(s, "chest"));
                    // The chest holds the treasure: the step's own kit (in each mode), else (the last step) the
                    // quest's final one. One place_block per way it differs between the modes.
                    boolean lastStep = n == Draft.steps(d).size() - 1;
                    Map<String, String> hiddenBy = Draft.byMode(d, n, "hidden", Draft.str(s, "hidden"));
                    Map<String, String> rewardBy = Draft.byMode(d, n, "reward", Draft.str(s, "reward"));
                    Map<String, List<String>> ways = new LinkedHashMap<>();
                    if (hiddenBy.isEmpty()) {
                        ways.put(Draft.str(s, "hidden") + "|" + nullable(chestFill(Draft.str(s, "reward"), lastStep)), List.of());
                    } else {
                        for (String m : hiddenBy.keySet()) {
                            ways.computeIfAbsent(hiddenBy.get(m) + "|" + nullable(chestFill(rewardBy.get(m), lastStep)), k -> new ArrayList<>()).add(m);
                        }
                    }
                    for (Map.Entry<String, List<String>> way : ways.entrySet()) {
                        int bar = way.getKey().indexOf('|');
                        String hidden = way.getKey().substring(0, bar), fill = way.getKey().substring(bar + 1);
                        Map<String, Object> pb = Draft.map("do", "place_block", "block", chest, "at", at, "bury", "buried".equals(hidden));
                        if (!fill.isEmpty()) {
                            pb.put("fill", fill);
                            rewards = true;
                        }
                        if (ways.size() > 1) pb.put("if", modeIs(way.getValue()));
                        onStart.add(pb);
                    }
                    o.put("type", "use");
                    o.put("block", chest);
                    o.put("at", at);
                    o.put("within", 4L);
                }
                case WAIT -> {
                    o.put("type", "wait");
                    o.put("for", Draft.whole(s, "seconds", 30) + "s");
                }
            }
            o.put("show", key(sid + ".show", Sentences.show(d, s, w)));
            String hint = Draft.str(s, "hint");
            if (hint != null && !hint.isBlank()) o.put("hint", key(sid + ".hint", hint));
            if (!onStart.isEmpty()) out.put("on_start", onStart);
            out.put("objectives", List.of(o));
            long limit = Draft.whole(s, "time_limit", 0);
            if (limit > 0) out.put("timer", Draft.map("duration", limit + "s", "on_expire", "fail"));
            // A treasure's own kit went in its chest; a boon is still the step's reward. Each mode may name its own.
            List<Object> r = stepRewards(n, s, sid, kind == StepKind.TREASURE);
            if (!r.isEmpty()) out.put("rewards", r);
            return out;
        }

        /** What a treasure chest is filled with: a kit (not a boon), else the quest's final kit for the last step. */
        String chestFill(String reward, boolean lastStep) {
            String kit = kitOf(reward);
            return kit != null ? kit : lastStep ? finalFill : null;
        }

        static String nullable(String s) {
            return s == null ? "" : s;
        }

        /**
         * A step's rewards: its own, or with modes, each mode's ({@code overrides.<mode>.<n>.reward}), given in that
         * mode only ({@code to: who}). Kits that went in a treasure's chest aren't given again.
         */
        List<Object> stepRewards(int n, Map<String, Object> s, String sid, boolean chest) {
            Map<String, String> by = Draft.byMode(d, n, "reward", Draft.str(s, "reward"));
            if (by.isEmpty() || new java.util.HashSet<>(by.values()).size() == 1) {
                String kit = by.isEmpty() ? Draft.str(s, "reward") : by.values().iterator().next();
                return chest && kitOf(kit) != null ? List.of() : rewards(kit, sid);
            }
            Map<String, List<String>> modes = new LinkedHashMap<>();
            by.forEach((m, k) -> {
                if (k != null && !k.isBlank() && !(chest && kitOf(k) != null)) modes.computeIfAbsent(k, x -> new ArrayList<>()).add(m);
            });
            List<Object> out = new ArrayList<>();
            for (Map.Entry<String, List<String>> e : modes.entrySet()) {
                for (Object o : rewards(e.getKey(), sid)) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> r = (Map<String, Object>) o;
                    r.put("to", "who");
                    r.put("who", modeIs(e.getValue()));
                    out.add(r);
                }
            }
            return out;
        }

        /**
         * Whether a step field has {@code value} in every mode (or, without modes, in its own); otherwise the modes
         * where it has it are added to {@code into}.
         */
        boolean inModes(int n, String field, String own, String value, List<String> into) {
            Map<String, String> by = Draft.byMode(d, n, field, own);
            if (by.isEmpty()) return value.equals(own);
            by.forEach((m, v) -> {
                if (value.equals(v)) into.add(m);
            });
            return into.size() == by.size();
        }

        /** The modes switched on in which step {@code n} (0-based) is left out ({@code overrides.<mode>.<n+1>.skip}). */
        List<String> skipModes(int n) {
            List<String> out = new ArrayList<>();
            Draft.byMode(d, n, Draft.SKIP, null).forEach((m, v) -> {
                if ("true".equals(v)) out.add(m);
            });
            return out;
        }

        static Object modeIs(List<String> modes) {
            List<Object> any = new ArrayList<>();
            for (String m : modes) any.add(Draft.map("type", "fact", "fact", "mode", "op", "eq", "value", m));
            return any.size() == 1 ? any.get(0) : Draft.map("type", "any", "of", any);
        }

        /** The condition that steps 1 to {@code k} are behind the player: each complete, or left out in this mode. */
        Object after(int k) {
            Object complete = Draft.map("type", "step", "step", "s" + k, "is", "complete");
            List<String> skip = skipModes(k - 1);
            if (skip.isEmpty()) return complete;
            Object leftOut = k == 1 ? modeIs(skip) : Draft.map("type", "all", "of", List.of(modeIs(skip), after(k - 1)));
            return Draft.map("type", "any", "of", List.of(complete, leftOut));
        }

        /** A location alias for a place value; returns its name. */
        String location(String name, Map<String, Object> place) {
            Map<String, Object> a = new LinkedHashMap<>();
            a.put("kind", "location");
            String from = place == null ? "start" : String.valueOf(place.getOrDefault("from", "start"));
            switch (from) {
                case "spawn" -> a.put("anchor", "world-spawn");
                case "here" -> {
                    String p = Draft.str(place, "place");
                    a.put("anchor", "place");
                    a.put("place", p);
                    Object at = Draft.places(d).get(p);
                    if (at != null) places.put(p, at);
                }
                case "site" -> {
                    a.put("anchor", "site");
                    a.put("site", place.get("site"));
                }
                case "prefab" -> {
                    a.put("anchor", "prefab");
                    a.put("prefab", List.of(String.valueOf(place.get("prefab"))));
                }
                case "nearest" -> {
                    a.put("anchor", "nearest");
                    a.put("nearest", place.get("nearest"));
                }
                // The end of the route before this step (Hal's Mapper's hunt: the chest where the checkpoints lead).
                case "route" -> {
                    String route = null;
                    List<Map<String, Object>> drafts = Draft.steps(d);
                    for (int k = Math.min(current, drafts.size()) - 1; k >= 0 && route == null; k--) {
                        if (StepKind.of(Draft.str(drafts.get(k), "kind")) == StepKind.ROUTE) route = "s" + (k + 1) + "_route";
                    }
                    if (route != null) {
                        a.put("anchor", "alias");
                        a.put("of", route + ".last");
                        a.put("movable", false);
                    } else {
                        a.put("anchor", "shared".equals(Draft.str(d, "scope")) ? "world-spawn" : "player");
                    }
                }
                // A shared quest has no starting player: "where it starts" is the world spawn.
                default -> a.put("anchor", "shared".equals(Draft.str(d, "scope")) ? "world-spawn" : "player");
            }
            if (place != null && place.get("offset") instanceof List<?> off && off.size() == 3) a.put("offset", off);
            aliases.put(name, a);
            return name;
        }

        String npcAlias(String sid, Map<String, Object> s) {
            String name = sid + "_npc";
            Map<String, Object> a = new LinkedHashMap<>();
            a.put("kind", "npc");
            a.put("thing", npc(Draft.str(s, "npc")));
            a.put("fill", "spawn");
            a.put("at", location(sid + "_npc_at", Draft.obj(s, "place")));
            a.put("within", 3L);
            a.put("unharmable", true);
            a.put("refill", "respawn-home");
            aliases.put(name, a);
            return name;
        }

        String item(String gameId) {
            return thing("item", gameId);
        }

        String npc(String gameId) {
            return thing("npc", gameId);
        }

        String block(String gameId) {
            return thing("block", gameId);
        }

        private String thing(String kind, String gameId) {
            for (Map.Entry<String, Object> e : boundThings.entrySet()) {
                if (e.getValue() instanceof Map<?, ?> m && gameId != null && gameId.equals(m.get(kind)) && things.get(e.getKey()) instanceof Map<?, ?> t
                        && kind.equals(t.get("kind"))) return e.getKey();
            }
            String name = kind + (things.size() + 1);
            things.put(name, Draft.map("kind", kind));
            boundThings.put(name, Draft.map(kind, gameId == null ? "" : gameId));
            return name;
        }
    }
}
