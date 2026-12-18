package questgenerator.api;

import java.util.List;

/**
 * One active step of an {@link ActiveQuest} (API 1.3).
 *
 * @param number     the step's place in the quest, from 1
 * @param stepName   its journal line in the player's language, or its id when it has none
 * @param needs      what the Quest Log shows under it, without the word "Needs:", or null
 * @param canAdvance whether {@link QuestGeneratorApi#advanceStep} would complete it (for a choice step, with one of
 *                   its options)
 * @param reason     why it can't be advanced, as plain text; null when it can
 * @param options    a choice step's open options, in the quest's order; empty for a plain step
 */
public record ActiveStep(int number, String stepId, String stepName, String needs, boolean canAdvance, String reason,
        List<StepOption> options) {
    public ActiveStep {
        options = options == null ? List.of() : List.copyOf(options);
    }

    /** A plain step: no options. */
    public ActiveStep(int number, String stepId, String stepName, String needs, boolean canAdvance, String reason) {
        this(number, stepId, stepName, needs, canAdvance, reason, List.of());
    }
}
