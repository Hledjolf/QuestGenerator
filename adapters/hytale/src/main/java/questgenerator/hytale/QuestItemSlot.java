package questgenerator.hytale;

import generousoperator.api.GenerousOperatorApi;
import generousoperator.api.MissingItem;
import generousoperator.api.QuestItemSource;
import java.util.ArrayList;
import java.util.List;
import questgenerator.api.QuestGeneratorApi;

/**
 * QuestGenerator as Generous Operator's quest-item source (its gifts.md "Registration slots"): operators see
 * players' missing quest items in Generous Operator's window and replace them. The only class that names Generous
 * Operator's registration types. QuestGenerator requires Generous Operator, so it has set up before our setup().
 *
 * <p>The calls go to {@link QuestGeneratorApi}, which hops to the quests' thread; before QuestGenerator has booted
 * there are no items to list.
 */
final class QuestItemSlot {
    private QuestItemSlot() {}

    /** Registers our source; false if Generous Operator isn't set up (or is too old to have the slot). */
    static boolean register() {
        try {
            return GenerousOperatorApi.registerQuestItemSource(new Source());
        } catch (LinkageError e) {
            return false;
        }
    }

    /** Takes our source away again (Generous Operator also drops it when we shut down). */
    static void unregister() {
        try {
            GenerousOperatorApi.registerQuestItemSource(null);
        } catch (LinkageError | RuntimeException ignored) {
            // Generous Operator is gone already.
        }
    }

    /** Our record to Generous Operator's: the same fields in the same order. */
    static MissingItem map(questgenerator.api.MissingItem m) {
        String kind = MissingItem.GATHERED.equals(m.kind()) ? MissingItem.GATHERED : MissingItem.GIVEN;
        return new MissingItem(m.questMod(), m.questId(), m.questName(), m.stepNumber(), m.stepId(), m.stepName(), kind,
                m.kit(), m.itemId(), m.count(), m.why());
    }

    private static final class Source implements QuestItemSource {
        @Override
        public List<MissingItem> missingQuestItems(String playerId, boolean includeGathered) {
            QuestGeneratorApi api = QuestGeneratorApi.get();
            if (api == null) return List.of();
            List<MissingItem> out = new ArrayList<>();
            for (questgenerator.api.MissingItem m : api.missingQuestItems(playerId, includeGathered)) out.add(map(m));
            return out;
        }

        @Override
        public void questItemReplaced(String playerId, String questMod, String questId, String stepId, String kind,
                String kitOrItemId, long count, String giverName) {
            QuestGeneratorApi api = QuestGeneratorApi.get();
            if (api != null) api.questItemReplaced(playerId, questMod, questId, stepId, kind, kitOrItemId, count, giverName);
        }
    }
}
