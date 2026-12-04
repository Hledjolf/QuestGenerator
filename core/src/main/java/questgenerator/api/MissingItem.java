package questgenerator.api;

/**
 * One quest item a player is missing (operators.md, "For mod authors"): for Generous Operator to replace.
 *
 * @param questMod   the quest's mod id ({@code Hledjolf:CalendarSeasons})
 * @param questId    the quest's local id
 * @param questName  the quest's title, in the player's language
 * @param stepNumber the step's place in the quest, from 1
 * @param stepId     the step's id
 * @param stepName   the step's journal line in the player's language, or its id when it has none
 * @param kind       {@code given} (a quest item from a kit) or {@code gathered} (an item the player was meant to get)
 * @param kit        for {@code given}: the kit's id, qualified ({@code <mod>/<kit>}) when the quest gave it bare
 * @param itemId     for {@code gathered}: the game's item id; for {@code given}, the item the kit gives, if known
 * @param count      how many are missing
 * @param why        a short reason: "not in inventory", "holds 2 of 5"
 */
public record MissingItem(String questMod, String questId, String questName, int stepNumber, String stepId, String stepName,
        String kind, String kit, String itemId, long count, String why) {}
