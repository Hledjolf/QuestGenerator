package questgenerator.api;

import java.util.List;

/**
 * What a calendar mod registers with {@link QuestGeneratorApi#registerOccasionSource} (operators.md, "Register an
 * occasion source"; the same shape as Generous Operator's slot). QuestGenerator asks at registration, at startup, at
 * each in-game day change, and when told {@link QuestGeneratorApi#occasionsChanged()}; it works out which occurrences
 * started and ended by comparing answers.
 */
public interface OccasionSource {
    /** The occasions on today. Never null. */
    List<Occasion> occasionsToday();
}
