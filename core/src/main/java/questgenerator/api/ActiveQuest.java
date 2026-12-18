package questgenerator.api;

import java.util.List;

/**
 * One quest a player is on, for an operator's window (API 1.3; the same fields as Generous Operator's).
 *
 * @param questMod  the quest's mod id ({@code Hledjolf:CalendarSeasons})
 * @param questId   the quest's local id
 * @param questName the quest's title, in the player's language
 * @param shared    whether everyone in it moves on together; {@code players} counts them (1 for a personal quest)
 * @param steps     its active steps, in the quest's order
 */
public record ActiveQuest(String questMod, String questId, String questName, boolean shared, int players, List<ActiveStep> steps) {
    public ActiveQuest {
        steps = steps == null ? List.of() : List.copyOf(steps);
    }
}
