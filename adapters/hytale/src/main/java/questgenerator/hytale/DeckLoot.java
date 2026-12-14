package questgenerator.hytale;

import hledjolf.loot.api.Loot;
import hledjolf.loot.api.Registered;
import questgenerator.run.Game;

/**
 * CommandDeck's loot rules (its loot 1.x, CommandDeck 1.4.1 and later), for a step's {@code drops}. The only class naming
 * {@code hledjolf.loot.api}: an older CommandDeck doesn't have it, so it's touched only through {@link #find}.
 */
final class DeckLoot implements Game.Loot {
    private final Loot loot;

    private DeckLoot(Loot loot) {
        this.loot = loot;
    }

    /** The loot rules, or null when this CommandDeck has none. */
    static DeckLoot find() {
        try {
            Loot l = Loot.lookup();
            return l != null && l.apiVersion().startsWith("1.") ? new DeckLoot(l) : null;
        } catch (LinkageError old) {
            return null;
        }
    }

    @Override
    public String rule(String owner, String name, String json) {
        Registered r = loot.registerRule(owner, name, json);
        return r.ok() ? null : r.reason();
    }

    @Override
    public void removeAll(String owner) {
        loot.removeAll(owner);
    }
}
