package questgenerator.load;

import java.util.List;
import java.util.Map;
import questgenerator.model.Binding;
import questgenerator.model.Dialogue;
import questgenerator.model.Giver;
import questgenerator.model.Problem;
import questgenerator.model.Quest;

/**
 * What loading one mod's {@code questgenerator/} files produced.
 *
 * @param quests    the quests that passed, by id
 * @param bindings  for each loaded quest, its bindings by game name (file and inline alike)
 * @param givers    the givers that passed, by id
 * @param dialogues the dialogues that passed, by id
 * @param refused   the ids (or, with no id, the files) refused, each with at least one refusal in {@code problems}
 * @param ignored   files whose {@code format} isn't this one
 * @param problems  every refusal and warning, each naming its file, id and pointer
 * @param hashes    for each loaded quest, a hash of its definition (its file and its binding files): instances
 *                  record it, so a changed definition is noticed after an update (quest-model.md)
 */
public record ModContent(String mod, Map<String, Quest> quests, Map<String, Map<String, Binding>> bindings,
        Map<String, Giver> givers, Map<String, Dialogue> dialogues, List<String> refused, List<String> ignored,
        List<Problem> problems, Map<String, String> hashes) {

    public boolean anyRefused() {
        return !refused.isEmpty();
    }

    /** Every loaded quest's full id. */
    public List<String> questIds() {
        List<String> out = new java.util.ArrayList<>();
        for (Quest q : quests.values()) out.add(q.fullId());
        return out;
    }

    /** The full ids of the loaded quests that aren't silent (the ones a pack's command root can list). */
    public List<String> listedQuestIds() {
        List<String> out = new java.util.ArrayList<>();
        for (Quest q : quests.values()) {
            if (!q.silent()) out.add(q.fullId());
        }
        return out;
    }

    /** The refusals, one line each (the operator's warnings). */
    public List<String> refusalLines() {
        List<String> out = new java.util.ArrayList<>();
        for (Problem p : problems) {
            if (p.refused()) out.add(p.line());
        }
        return out;
    }

    /** The warnings that didn't refuse anything, one line each ({@code check} lines in {@code quests.log}). */
    public List<String> checkLines() {
        List<String> out = new java.util.ArrayList<>();
        for (Problem p : problems) {
            if (!p.refused()) out.add(p.line());
        }
        return out;
    }

    /** One line per problem, then a summary line. */
    public String describe() {
        StringBuilder b = new StringBuilder();
        int warnings = 0;
        for (Problem p : problems) {
            b.append(p.line()).append('\n');
            if (!p.refused()) warnings++;
        }
        b.append(mod).append(": ").append(quests.size()).append(quests.size() == 1 ? " quest" : " quests").append(", ")
                .append(givers.size()).append(givers.size() == 1 ? " giver" : " givers").append(", ")
                .append(dialogues.size()).append(dialogues.size() == 1 ? " dialogue" : " dialogues").append(" loaded");
        if (!refused.isEmpty()) b.append("; refused: ").append(String.join(", ", refused));
        if (warnings > 0) b.append("; ").append(warnings).append(warnings == 1 ? " warning" : " warnings");
        return b.append('\n').toString();
    }
}
