package questgenerator.model;

import java.util.List;

/**
 * A step of the quest graph (quest-format.md, section 7).
 *
 * @param terminal   {@code complete}, {@code failed}, or null
 * @param need       how many objectives (or, with {@code pick: any}, options) must be met; 0 means all
 * @param objectives objectives as {@link Node}s, typed by {@code type}
 * @param choices    the step's options (7.4); a step has objectives or choices, not both
 * @param pick       {@code one} or {@code any}, with choices
 * @param chooseFor  {@code instance} or {@code player}, with choices on a shared quest; else null
 * @param drops      items that drop only for players on this step, as {@link Node}s of type {@code drop}: {@code from}
 *                   ({@code mobs}, {@code blocks} or {@code lists}), {@code thing} or {@code ids}, {@code item},
 *                   {@code min}, {@code max} and {@code chance} (a {@link Double})
 */
public record Step(String id, Condition requires, String terminal, List<Node> objectives, List<Option> choices,
        String pick, String chooseFor, long need, Condition completesOn, Condition failsIf, Timer timer,
        List<Node> onStart, List<Node> onComplete, List<Node> onFail, List<Reward> rewards, String journal,
        boolean repeatable, List<String> replaces, List<Node> drops, String pointer) {

    public boolean isTerminal() {
        return terminal != null;
    }

    public boolean hasChoices() {
        return !choices.isEmpty();
    }

    public boolean pickAny() {
        return "any".equals(pick);
    }

    public Option option(String optionId) {
        for (Option o : choices) {
            if (o.id().equals(optionId)) return o;
        }
        return null;
    }

    /** Whether anything can complete it: an objective, a choice, {@code completes_on}, or a completing timer. */
    public boolean canComplete() {
        return !objectives.isEmpty() || !choices.isEmpty() || completesOn != null
                || (timer != null && "complete".equals(timer.onExpire()));
    }

    /**
     * Whether anything can fail it: {@code fails_if}, a {@code perform} whose block is lost, or a timer that fails on
     * expiry or when the player leaves.
     */
    public boolean canFail(boolean personal) {
        if (failsIf != null) return true;
        for (Node o : objectives) {
            if ("perform".equals(o.type()) && "fail".equals(o.text("if_lost"))) return true;
        }
        for (Option o : choices) {
            if ("perform".equals(o.on().type()) && "fail".equals(o.on().text("if_lost"))) return true;
        }
        if (timer == null) return false;
        return "fail".equals(timer.onExpire()) || (personal && "fail".equals(timer.offline()));
    }

    /** Section 7.1. */
    public record Timer(Duration duration, String onExpire, String offline, String display, String effect) {}

    /**
     * Section 7.3.
     *
     * @param kits  the kit, or a kit and its seasonal variants, in order
     * @param to    {@code all}, {@code top} or {@code who}
     * @param tally with {@code top}: the number fact players are ranked by
     * @param ties  with {@code top}: {@code all} or {@code none}
     * @param who   with {@code who}: the condition, per participant
     * @param effect   a boon instead of a kit (boons.md): a BuffEffects effect id; then {@code kits} is empty
     * @param duration with {@code effect}: its length, or null for the effect's own
     * @param strength with {@code effect}: its strength, or null for the effect's own
     */
    public record Reward(List<String> kits, String to, long n, String tally, String ties, Condition who,
            String reason, String pointer, String effect, questgenerator.model.Duration duration, Double strength) {

        public Reward(List<String> kits, String to, long n, String tally, String ties, Condition who, String reason, String pointer) {
            this(kits, to, n, tally, ties, who, reason, pointer, null, null, null);
        }

        /** What it gives, for logs: the kit (or kits), or the boon. */
        public String gives() {
            return effect != null ? "boon " + effect : String.valueOf(kits);
        }
    }

    /**
     * An option of a step with choices (7.4).
     *
     * @param on     what chooses it: an objective, or a node of type {@code picked} (only a {@code choose} action)
     * @param closes options closed for good when this one is chosen, each as {@code <step>/<option>}
     */
    public record Option(String id, Node on, Condition requires, String show, String hint, boolean hidden,
            List<String> closes, List<Node> actions, List<Reward> rewards, String journal, String pointer) {

        public boolean picked() {
            return "picked".equals(on.type());
        }
    }
}
