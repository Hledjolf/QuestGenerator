package questgenerator.model;

import java.util.List;
import java.util.Map;

/**
 * A dialogue tree (quest-format.md, section 10).
 *
 * @param quest the quest whose facts, steps, options, aliases and quest items it may name, or null
 */
public record Dialogue(String mod, String file, String id, String quest, List<Entry> entries,
        Map<String, DialogueNode> nodes) {

    /** When the dialogue opens, the first entry whose condition holds (or has none) picks the first node. */
    public record Entry(Condition requires, String node) {}

    public record DialogueNode(String id, String line, List<Choice> choices) {}

    /**
     * @param hint    shown greyed with this when blocked or on cooldown, if hints are on; else hidden
     * @param keyword said in chat near the NPC, picks the choice
     */
    public record Choice(String line, Condition requires, String hint, String keyword, Duration cooldown,
            List<Node> actions, String gotoNode, String offer, String pointer, String list) {

        public Choice(String line, Condition requires, String hint, String keyword, Duration cooldown,
                List<Node> actions, String gotoNode, String offer, String pointer) {
            this(line, requires, hint, keyword, cooldown, actions, gotoNode, offer, pointer, null);
        }
    }
}
