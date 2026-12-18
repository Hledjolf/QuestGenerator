package questgenerator.run;

import java.util.ArrayList;
import java.util.List;
import questgenerator.model.Step;

/**
 * Operators carrying a stuck player on: what a player's quests are doing now, and advancing one step as if its
 * objectives were met ({@code /quest advance}, and the progress source another mod's operator window asks). Texts are
 * text keys and the quest log's lines; the adapter words them.
 */
public final class Progress {
    private Progress() {}

    /**
     * One of a player's active quests.
     *
     * @param title   the quest's title key
     * @param shared  whether everyone in it moves on together (a shared or group quest)
     * @param players how many players are in this run
     */
    public record QuestView(String mod, String id, String fullId, String title, boolean shared, int players, long instance,
            List<StepView> steps) {}

    /**
     * An active step.
     *
     * @param number     its place in the quest, from 1
     * @param journal    its journal key, or null
     * @param needs      what the quest log shows under it (its "Needs:" lines)
     * @param canAdvance whether an operator can advance it now (a choice step, with one of its options)
     * @param why        why not, when they can't; else null
     * @param options    a choice step's options an operator could take, in the quest's order; empty for a plain step
     */
    public record StepView(int number, String id, String journal, List<QuestLog.Line> needs, boolean canAdvance, String why,
            List<Step.Option> options) {}

    /**
     * What an advance did.
     *
     * @param refusal        why it wasn't done (naming the active steps), or null when it was
     * @param step           the step advanced, or null
     * @param started        the steps that started because of it
     * @param questCompleted whether the quest ended complete with it
     */
    public record Advanced(String refusal, long instance, String step, List<String> started, boolean questCompleted) {
        public boolean ok() {
            return refusal == null;
        }
    }

    /** The player's active quests (silent ones and tests aren't), in the order they started. */
    public static List<QuestView> active(Engine e, String player) {
        List<QuestView> out = new ArrayList<>();
        for (Instance in : e.running()) {
            if (in.test || in.quest.silent() || !in.running() || !in.participants().contains(player) && !player.equals(in.starter)) continue;
            List<StepView> steps = new ArrayList<>();
            List<Step> all = in.quest.steps();
            for (int k = 0; k < all.size(); k++) {
                Step s = all.get(k);
                if (in.step(s.id()) != Instance.StepState.ACTIVE || s.isTerminal()) continue;
                String why = in.cantAdvance(s.id());
                List<Step.Option> options = new ArrayList<>();
                for (Step.Option o : s.choices()) {
                    if (in.cantAdvance(s.id() + "/" + o.id()) == null) options.add(o);
                }
                // A choice can't be advanced as it is, but can with any of its open options.
                if (!s.choices().isEmpty() && !options.isEmpty()) why = null;
                steps.add(new StepView(k + 1, s.id(), s.journal(), QuestLog.stepLines(e, in, s, player), why == null, why, List.copyOf(options)));
            }
            out.add(new QuestView(in.quest.mod(), in.quest.id(), in.quest.fullId(), in.quest.title(), in.quest.isShared(),
                    Math.max(1, in.participants().size()), in.id, steps));
        }
        return out;
    }

    /** The player's running instance of a quest, or null. */
    public static Instance runOf(Engine e, String player, String fullId) {
        for (Instance in : e.running()) {
            if (!in.test && in.running() && in.quest.fullId().equals(fullId) && (in.participants().contains(player) || player.equals(in.starter))) return in;
        }
        return null;
    }

    /** Advances a player's step of a quest; with no step, the one active step (refused when there are several). */
    public static Advanced advance(Engine e, String player, String fullId, String step, String operator) {
        Instance in = runOf(e, player, fullId);
        if (in == null) return new Advanced(fullId + " isn't running for this player", 0, step, List.of(), false);
        return advance(in, step, operator);
    }

    /** Advances a step of a run; with no step, its one active step. */
    public static Advanced advance(Instance in, String step, String operator) {
        if (step == null) {
            List<String> active = in.advanceable();
            if (active.size() != 1) {
                return new Advanced(active.isEmpty() ? "no step can be advanced now"
                        : "several steps are active; name one (active: " + String.join(", ", active) + ")", in.id, null, List.of(), false);
            }
            step = active.get(0);
        }
        List<String> before = activeSteps(in);
        String why = in.advance(step, operator);
        if (why != null) return new Advanced(why, in.id, step, List.of(), false);
        List<String> started = activeSteps(in);
        started.removeAll(before);
        return new Advanced(null, in.id, step, started, in.state() == Instance.State.COMPLETE);
    }

    private static List<String> activeSteps(Instance in) {
        List<String> out = new ArrayList<>();
        for (Step s : in.quest.steps()) {
            if (in.step(s.id()) == Instance.StepState.ACTIVE) out.add(s.id());
        }
        return out;
    }

    /** The player's active quests in the player's language, for another mod's operator window (API 1.3). */
    public static List<questgenerator.api.ActiveQuest> worded(Engine e, String player) {
        Host h = e.host();
        List<questgenerator.api.ActiveQuest> out = new ArrayList<>();
        for (QuestView q : active(e, player)) {
            List<questgenerator.api.ActiveStep> steps = new ArrayList<>();
            for (StepView s : q.steps()) {
                List<String> needs = new ArrayList<>();
                for (QuestLog.Line l : s.needs()) {
                    if (l.text() == null) continue;
                    String t = l.label(h.text(player, l.text()));
                    if (l.need() > 0 && !QuestLog.Line.countsItself(t)) t += ": " + l.have() + "/" + l.need();
                    needs.add(t);
                }
                List<questgenerator.api.StepOption> options = new ArrayList<>();
                for (Step.Option o : s.options()) options.add(new questgenerator.api.StepOption(o.id(), o.show() == null ? null : h.text(player, o.show())));
                steps.add(new questgenerator.api.ActiveStep(s.number(), s.id(), s.journal() == null ? s.id() : h.text(player, s.journal()),
                        needs.isEmpty() ? null : String.join("; ", needs), s.canAdvance(), s.why(), options));
            }
            out.add(new questgenerator.api.ActiveQuest(q.mod(), q.id(), h.text(player, q.title()), q.shared(), q.players(), steps));
        }
        return out;
    }

    /**
     * {@link #advance(Engine, String, String, String, String)} as the API answers it: the option, for a choice step, is
     * its own argument, and a step id is never read as {@code step/option}.
     */
    public static questgenerator.api.AdvanceResult advanceFor(Engine e, String player, String questMod, String questId, String step,
            String option, String operator) {
        if (step != null && step.contains("/")) {
            return new questgenerator.api.AdvanceResult(false, List.of(), false, "\"" + step + "\" isn't a step id; pass the option as optionId");
        }
        if (option != null) {
            if (step == null) {
                Instance in = runOf(e, player, questMod + "/" + questId);
                List<String> active = in == null ? List.of() : in.advanceable();
                if (active.size() == 1) step = active.get(0);
                else if (in != null) return new questgenerator.api.AdvanceResult(false, List.of(), false, "name the step the option is for");
            }
            if (step != null) step = step + "/" + option;
        }
        Advanced a = advance(e, player, questMod + "/" + questId, step, operator);
        return new questgenerator.api.AdvanceResult(a.ok(), a.started(), a.questCompleted(), a.refusal());
    }
}
