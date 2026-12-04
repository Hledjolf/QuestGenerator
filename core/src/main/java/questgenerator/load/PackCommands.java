package questgenerator.load;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import questgenerator.json.Json;

/**
 * A quest pack's own command root (operators.md, "A quest pack's own commands"; 2026-11-14): the pack ships
 * {@code questgenerator/commands.json}, and its players type {@code /tutorial} where they'd type {@code /quest}, for
 * that pack's content only. This reads and checks the file; the adapter registers the root with the game.
 *
 * <pre>{ "format": "questgenerator.commands", "format_version": "0.1", "root": "tutorial", "giver": "guide", "quests": "all" }</pre>
 */
public final class PackCommands {
    public static final String FORMAT = "questgenerator.commands";
    public static final String FILE = "commands.json";

    private PackCommands() {
    }

    /**
     * One pack's commands.
     *
     * @param mod    the pack's mod id
     * @param root   the command's name, lower case, without the slash
     * @param giver  the pack giver's full id, or null
     * @param quests the pack's quests the root reaches, by full id, in file order
     */
    public record PackCommand(String mod, String root, String giver, List<String> quests) {
        /**
         * A quest named by its short id, its full id, or a prefix of its short id unique within the pack. Returns
         * the full id, or null; {@code why} gets the reason when it's null.
         */
        public String quest(String given, List<String> why) {
            if (given == null || given.isBlank()) {
                why.add("Name a quest: " + shortIds());
                return null;
            }
            String g = given.toLowerCase(Locale.ROOT);
            for (String q : quests) {
                if (q.equalsIgnoreCase(given) || Names.localOf(q).equalsIgnoreCase(given)) return q;
            }
            List<String> found = new ArrayList<>();
            for (String q : quests) {
                if (Names.localOf(q).toLowerCase(Locale.ROOT).startsWith(g)) found.add(q);
            }
            if (found.size() == 1) return found.get(0);
            why.add(found.isEmpty() ? "No quest \"" + given + "\" here: " + shortIds()
                    : "\"" + given + "\" could be " + String.join(", ", found.stream().map(Names::localOf).toList()) + ".");
            return null;
        }

        /** The quests' short ids, comma-separated. */
        public String shortIds() {
            return String.join(", ", quests.stream().map(Names::localOf).toList());
        }
    }

    /** What reading one pack's file gave: its commands (null if refused) and the problems, in plain words. */
    public record Result(PackCommand command, List<String> problems) {}

    /**
     * Reads a pack's {@code commands.json}.
     *
     * @param mod    the pack's mod id
     * @param json   the file's text
     * @param quests the pack's loaded quests, by full id
     * @param givers the pack's loaded givers, by local id
     */
    public static Result read(String mod, String json, Collection<String> quests, Collection<String> givers) {
        List<String> problems = new ArrayList<>();
        Map<String, Object> m;
        try {
            m = Json.parseObject(json);
        } catch (RuntimeException e) {
            problems.add(FILE + " isn't JSON: " + e.getMessage());
            return new Result(null, problems);
        }
        if (!FORMAT.equals(m.get("format"))) {
            problems.add(FILE + ": \"format\" must be \"" + FORMAT + "\"");
            return new Result(null, problems);
        }
        Object version = m.get("format_version");
        if (!(version instanceof String v) || !v.startsWith("0.")) {
            problems.add(FILE + ": \"format_version\" must be \"0.1\" (this QuestGenerator reads 0.x)");
            return new Result(null, problems);
        }
        for (String k : m.keySet()) {
            if (!List.of("format", "format_version", "root", "giver", "quests").contains(k)) problems.add(FILE + ": \"" + k + "\" isn't a field here (ignored)");
        }
        String root = m.get("root") instanceof String r ? r.trim() : null;
        if (root == null || root.isEmpty() || !root.chars().allMatch(c -> Character.isLetterOrDigit(c) && c < 128 || c == '-')) {
            problems.add(FILE + ": \"root\" is the command's name: letters, digits and -, without the slash");
            return new Result(null, problems);
        }
        root = root.toLowerCase(Locale.ROOT);
        if (root.equals("quest")) {
            problems.add(FILE + ": \"quest\" is QuestGenerator's own command");
            return new Result(null, problems);
        }
        String giver = null;
        if (m.get("giver") != null) {
            if (!(m.get("giver") instanceof String g) || !givers.contains(g)) {
                problems.add(FILE + ": \"giver\" must be one of the pack's givers (" + String.join(", ", givers) + ")");
                return new Result(null, problems);
            }
            giver = mod + "/" + g;
        }
        List<String> list = new ArrayList<>();
        Object qs = m.get("quests");
        if (qs == null || "all".equals(qs)) {
            list.addAll(quests);
        } else if (qs instanceof List<?> l) {
            for (Object o : l) {
                String full = o instanceof String s ? (s.indexOf('/') < 0 ? mod + "/" + s : s) : null;
                if (full == null || !quests.contains(full)) problems.add(FILE + ": \"" + o + "\" isn't one of the pack's quests (left out)");
                else list.add(full);
            }
        } else {
            problems.add(FILE + ": \"quests\" is \"all\" or a list of the pack's quest ids");
            return new Result(null, problems);
        }
        return new Result(new PackCommand(mod, root, giver, List.copyOf(list)), problems);
    }
}
