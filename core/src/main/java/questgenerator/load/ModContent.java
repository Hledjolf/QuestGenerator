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
