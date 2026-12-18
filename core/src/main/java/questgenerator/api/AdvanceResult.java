package questgenerator.api;

import java.util.List;

/**
 * What {@link QuestGeneratorApi#advanceStep} did (API 1.3).
 *
 * @param ok             whether the step was completed
 * @param started        the steps that started after it
 * @param questCompleted whether the quest ended complete with it
 * @param reason         why it was refused, as plain text for the operator; null when ok
 */
public record AdvanceResult(boolean ok, List<String> started, boolean questCompleted, String reason) {
    public AdvanceResult {
        started = started == null ? List.of() : List.copyOf(started);
    }
}
