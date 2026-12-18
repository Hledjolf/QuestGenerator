package questgenerator.api;

/**
 * One option of a choice step, for an operator to advance it by (API 1.3).
 *
 * @param optionId   its id, as {@link QuestGeneratorApi#advanceStep}'s {@code optionId} takes it
 * @param optionName its label in the player's language, or null when it has none
 */
public record StepOption(String optionId, String optionName) {}
