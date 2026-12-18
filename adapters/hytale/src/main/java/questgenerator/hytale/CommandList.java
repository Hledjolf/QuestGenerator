package questgenerator.hytale;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Every form of {@code /quest}, in one place: {@code /quest help} prints it, and the build writes it to
 * {@code docs/commands.json} for the ecosystem's command list ({@link #main}). No game classes, so the build can run it.
 */
final class CommandList {
    private CommandList() {}

    /** Who may use a form. */
    static final String PLAYER = "player";
    static final String OPERATOR = "operator";

    record Arg(String name, String type, boolean required, String description) {}

    /**
     * One form. {@code since} is the version it first shipped in, or null when it's designed but not built yet.
     * {@code help} is false for a form {@code /quest help} leaves out (one not built).
     */
    record Cmd(String name, List<String> aliases, String summary, String usage, String who, String since, String description,
            List<Arg> args, List<String> examples, List<Cmd> sub) {
        boolean built() {
            return since != null;
        }
    }

    private static Arg arg(String name, String type, boolean required, String description) {
        return new Arg(name, type, required, description);
    }

    private static Cmd sub(String name, String summary, String usage, String who, String since, String description, List<Arg> args, List<String> examples) {
        return new Cmd(name, List.of(), summary, usage, who, since, description, args, examples, List.of());
    }

    private static Cmd sub(String name, String summary, String usage, String who, String since, String description, List<Arg> args, List<String> examples,
            List<Cmd> under) {
        return new Cmd(name, List.of(), summary, usage, who, since, description, args, examples, under);
    }

    private static final Arg QUEST = arg("quest", "quest id", true, "A quest's id, as `/quest list` shows it (`Hledjolf:QuestGenerator/sample-errand`, or just `sample-errand` when only one mod has it). A name that's nearly right is answered with the nearest ones.");
    private static final Arg GIVER = arg("giver", "giver id", true, "The giver's id, from its mod's quest files.");
    private static final Arg PLAYER_NAMED = arg("player", "player name", true, "An online player's name. `reset` also takes a player's UUID, for one who's offline.");

    /** The forms of {@code /quest}, as players and operators type them. */
    static final List<Cmd> FORMS = List.of(
            sub("log", "Open your Quest Log", "/quest [log]", PLAYER, "1.0.0",
                    "`/quest` alone does the same. The Quest Log has your active, offered and completed quests, the server's showcase quests, and buttons to start, track, start over or ask for a lost item again.",
                    List.of(), List.of("/quest")),
            sub("help", "List the forms of /quest", "/quest help", PLAYER, "1.0.0", null, List.of(), List.of()),
            sub("status", "Running quests and their steps", "/quest status [player]", PLAYER, "1.0.0",
                    "Each running quest with its run number, mode and active steps, and how far each objective is. Anyone can see their own; an operator can name another player.",
                    List.of(arg("player", "player name", false, "Operators only: whose quests to show.")), List.of("/quest status", "/quest status Ada")),
            sub("track", "Show a quest on screen", "/quest track [quest]", PLAYER, "1.0.0",
                    "Without a quest, lists what you track.",
                    List.of(arg("quest", "quest id", false, "The quest to show on screen.")), List.of("/quest track sample-errand"), List.of(
                            sub("off", "Take a quest off the screen", "/quest track off <quest>", PLAYER, "1.0.0", null, List.of(QUEST), List.of()),
                            sub("count", "Set how many quests you track on screen", "/quest track count <1-3>", PLAYER, "1.0.0",
                                    "Up to the most the server allows.", List.of(arg("count", "1 to 3", true, "How many.")), List.of("/quest track count 2")),
                            sub("most", "Set the most quests anyone can track on screen", "/quest track most <1-3>", OPERATOR, "1.0.0", null,
                                    List.of(arg("count", "1 to 3", true, "How many.")), List.of("/quest track most 3")))),
            sub("list", "List the loaded quests", "/quest list [mod]", OPERATOR, "1.0.0",
                    "Every quest the server loaded, with the mod it's from. Quests that can't run here (a mod they need is missing) say why.",
                    List.of(arg("mod", "mod id", false, "Only that mod's quests, such as `Hledjolf:HytaleTutorial`, or `default` for the server's own.")), List.of("/quest list", "/quest list default")),
            sub("start", "Start a quest", "/quest start <quest> [player] [mode]", OPERATOR, "1.0.0",
                    "For you when you name no player. A quest for everyone together starts for the server. A quest with modes takes one, such as `easy`.",
                    List.of(QUEST, arg("player", "player name", false, "Who it starts for."), arg("mode", "mode", false, "The quest's mode, such as `easy` or `medium`.")),
                    List.of("/quest start sample-errand", "/quest start sample-hunt Ada easy")),
            sub("stop", "End a running quest, as failed, and clean up", "/quest stop <quest> [player]", OPERATOR, "1.0.0",
                    "Whatever the quest placed or spawned is taken away, and its quest items are taken back. Without a player it stops everyone's run of that quest.",
                    List.of(QUEST, arg("player", "player name", false, "Whose run to stop.")), List.of("/quest stop sample-errand Ada"), List.of(
                            sub("all", "Stop every quest a player has running", "/quest stop all <player>", OPERATOR, "1.1.0",
                                    "Their own quests, not ones done with everyone.", List.of(PLAYER_NAMED), List.of("/quest stop all Ada")))),
            sub("reset", "Forget a player's run of a quest, so it can be taken again", "/quest reset <quest> [player]", OPERATOR, "1.0.0",
                    "Its history and the player's facts from it are forgotten, finished, failed or running.",
                    List.of(QUEST, PLAYER_NAMED), List.of("/quest reset sample-errand Ada"), List.of(
                            sub("all", "Forget every finished quest of a player's", "/quest reset all <player>", OPERATOR, "1.1.0",
                                    "Their part in quests done with everyone too (the server's own record of those stays). Running quests carry on.",
                                    List.of(PLAYER_NAMED), List.of("/quest reset all Ada")))),
            sub("advance", "Advance a player's run past a stuck step", "/quest advance <player> <quest> [step[/option]]", OPERATOR, "1.2.0",
                    "Completes an active step as if its objectives were met: its own actions and rewards come with it, objectives that take items take nothing, and the steps after it start. For a step that can't go on by itself, such as one whose block was lost and waits for an operator. A shared quest moves on for everyone in it. Without a step, the one active step. A step that's a choice is named with the option to take, as `fight/won`: it's taken as though the player had chosen it. A step that isn't active, has failed or ends the quest is refused, with the active ones named, and so is a choice without an option, with its options named. The run remembers it, and a playtest plan reads the step as skipped, not passed.",
                    List.of(PLAYER_NAMED, QUEST, arg("step", "step id", false, "The step's id, as `/quest status` shows it; for a choice, followed by `/` and the option's id.")), List.of("/quest advance Ada sample-search-and-sift", "/quest advance Ada sample-search-and-sift break", "/quest advance Ada sample-fight fight/won")),
            sub("step", "Advance a player's run past a stuck step (another name for advance)", "/quest step <player> <quest> [step[/option]]", OPERATOR, "1.1.0",
                    "The same as `/quest advance`. Since 1.2.0 the step may be left out when only one is active, and a choice takes its option as `step/option`.",
                    List.of(PLAYER_NAMED, QUEST, arg("step", "step id", false, "The step's id, as `/quest status` shows it.")), List.of("/quest step Ada sample-search-and-sift break")),
            sub("reissue", "Give a quest item a player lost again", "/quest reissue <player> <quest> [item]", OPERATOR, "1.1.0",
                    "Through Generous Operator, within its daily limit, as the player's own \"I lost my ...\" button does, but without looking for it first. Without an item, it lists what the player can have again.",
                    List.of(PLAYER_NAMED, QUEST, arg("item", "item name", false, "The quest item's name in the quest.")), List.of("/quest reissue Ada sample-errand", "/quest reissue Ada sample-errand letter")),
            sub("creatures", "List what counts as any wild creature (hytale:creature)", "/quest creatures [role]", OPERATOR, "1.2.0",
                    "Which mods' creature files are read, the groups and roles they name and leave out, and every role on this server that counts. With a role, whether it counts and why.",
                    List.of(arg("role", "NPC role id", false, "One role, such as `Lobster`.")), List.of("/quest creatures", "/quest creatures Lobster")),
            sub("giver", "Place a quest giver's NPC, or take it away", "/quest giver place <giver> [here] | remove <giver>", OPERATOR, "1.0.0", null,
                    List.of(), List.of(), List.of(
                            sub("place", "Place a quest giver's NPC", "/quest giver place <giver> [here]", OPERATOR, "1.0.0",
                                    "Near world spawn, or where you stand with `here`. It stays across restarts.", List.of(GIVER), List.of()),
                            sub("remove", "Take a quest giver's NPC away", "/quest giver remove <giver>", OPERATOR, "1.0.0", null, List.of(GIVER), List.of()))),
            sub("construct", "Open the quest constructor", "/quest construct [quest]", OPERATOR, "1.0.0",
                    "Build a quest from a template, try it, and save it to this server. With a quest saved from it, opens that one. Players with the constructor's own permission can use it too.",
                    List.of(arg("quest", "quest id", false, "A quest saved from the constructor.")), List.of("/quest construct")),
            sub("save", "Save running quests now", "/quest save", OPERATOR, "1.0.0", null, List.of(), List.of()),
            sub("reload", "Read the quest files again", "/quest reload", OPERATOR, "1.0.0", "Running quests carry on. A quest pack's new command name waits for a restart.", List.of(), List.of()),
            sub("move", "Move a quest's movable place to where you stand", "/quest move <quest> <alias>", OPERATOR, null,
                    "For a place a quest marks `movable`. The move is kept for this server across restarts and updates.",
                    List.of(QUEST, arg("alias", "alias", true, "The place's name in the quest.")), List.of()));

    /** The root command. */
    static final Cmd ROOT = new Cmd("quest", List.of(), "Quests: the Quest Log, and operators' commands for running quests",
            "/quest [form] ...", PLAYER, "1.0.0",
            "Players open their Quest Log and see their own quests. Everything else needs the `" + QuestCommand.OPERATOR + "` permission, or the console. "
                    + "A quest pack can add its own command name (a tutorial's `/tutorial`, say), which opens the Quest Log on that pack's quests.",
            List.of(), List.of("/quest", "/quest status"), FORMS);

    /** {@code /quest help}: one line per form that's built, its subforms after it. */
    static List<String> help() {
        List<String> out = new ArrayList<>();
        for (Cmd c : FORMS) help(c, out);
        return out;
    }

    private static void help(Cmd c, List<String> out) {
        if (!c.built()) return;
        if (!c.args().isEmpty() || c.sub().isEmpty()) out.add(c.usage() + ": " + c.summary() + (OPERATOR.equals(c.who()) ? " (operators)" : ""));
        for (Cmd s : c.sub()) help(s, out);
    }

    // ---- docs/commands.json -------------------------------------------------------------------------------------

    /**
     * A form's status in a build of {@code current}: planned when it isn't built; released when it shipped in an earlier
     * version, or in this one when this is a release build; else dev.
     */
    static String status(Cmd c, String current) {
        if (!c.built()) return "planned";
        int k = compare(c.since(), current);
        return k < 0 || (k == 0 && !current.contains("+") && !current.contains("-")) ? "released" : "dev";
    }

    /** Compares dotted versions by number, ignoring anything after {@code +} or {@code -}. */
    static int compare(String a, String b) {
        String[] x = a.replaceAll("[+-].*", "").split("\\.");
        String[] y = b.replaceAll("[+-].*", "").split("\\.");
        for (int k = 0; k < Math.max(x.length, y.length); k++) {
            int p = k < x.length ? Integer.parseInt(x[k]) : 0;
            int q = k < y.length ? Integer.parseInt(y[k]) : 0;
            if (p != q) return Integer.compare(p, q);
        }
        return 0;
    }

    static Map<String, Object> entry(Cmd c, String current) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", c.name());
        if (!c.aliases().isEmpty()) m.put("aliases", c.aliases());
        m.put("summary", c.summary());
        m.put("usage", c.usage());
        m.put("who", c.who());
        m.put("status", status(c, current));
        if (c.since() != null) m.put("since", c.since());
        if (c.description() != null) m.put("description", c.description());
        if (!c.args().isEmpty()) {
            List<Object> args = new ArrayList<>();
            for (Arg a : c.args()) {
                Map<String, Object> j = new LinkedHashMap<>();
                j.put("name", a.name());
                j.put("type", a.type());
                j.put("required", a.required());
                j.put("description", a.description());
                args.add(j);
            }
            m.put("args", args);
        }
        if (!c.examples().isEmpty()) m.put("examples", c.examples());
        List<Object> sub = new ArrayList<>();
        for (Cmd s : c.sub()) sub.add(entry(s, current));
        m.put("sub", sub);
        return m;
    }

    /** The whole file, for a build of {@code version} (a release, or {@code <release>+dev.<n>} on its way). */
    static Map<String, Object> file(String version, String updated) {
        Map<String, Object> hytale = new LinkedHashMap<>();
        hytale.put("version", version);
        hytale.put("commands", List.of(entry(ROOT, version)));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("schema", 1);
        m.put("mod", "QuestGenerator");
        m.put("updated", updated);
        m.put("source", "build");
        m.put("games", Map.of("hytale", hytale));
        return m;
    }

    /** {@code CommandList <version> <file>}: writes the list, indented. */
    public static void main(String[] args) throws IOException {
        if (args.length != 2) throw new IllegalArgumentException("usage: CommandList <version> <file>");
        String updated = OffsetDateTime.now().truncatedTo(ChronoUnit.SECONDS).toString();
        StringBuilder b = new StringBuilder();
        indented(file(args[0], updated), "", b);
        Files.writeString(Path.of(args[1]), b.append('\n').toString(), StandardCharsets.UTF_8);
    }

    private static void indented(Object v, String pad, StringBuilder b) {
        String in = pad + "  ";
        if (v instanceof Map<?, ?> m) {
            if (m.isEmpty()) { b.append("{}"); return; }
            b.append("{\n");
            int k = 0;
            for (Map.Entry<?, ?> e : m.entrySet()) {
                b.append(in).append(questgenerator.json.Json.write(String.valueOf(e.getKey()))).append(": ");
                indented(e.getValue(), in, b);
                b.append(++k < m.size() ? ",\n" : "\n");
            }
            b.append(pad).append('}');
        } else if (v instanceof List<?> l) {
            if (l.isEmpty()) { b.append("[]"); return; }
            if (l.stream().allMatch(x -> x instanceof String)) { b.append(questgenerator.json.Json.write(l)); return; }
            b.append("[\n");
            for (int k = 0; k < l.size(); k++) {
                b.append(in);
                indented(l.get(k), in, b);
                b.append(k + 1 < l.size() ? ",\n" : "\n");
            }
            b.append(pad).append(']');
        } else {
            b.append(questgenerator.json.Json.write(v));
        }
    }
}
