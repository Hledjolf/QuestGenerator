package questgenerator.run;

import questgenerator.model.Quest;

/**
 * Who a quest instance belongs to ("instance ownership as a scope key plus a participant set"): a scope
 * and a key within it. The instance's participants are the set of players taking part; tallies, credit and the
 * {@code finish} rule work on that set the same way whatever the scope.
 *
 * <ul>
 * <li>{@code personal}: the key is the one player it's for; the participant set is that player.</li>
 * <li>{@code shared}: the key is {@code ""}, the server; participants join and leave.</li>
 * </ul>
 * A later {@code group} scope is a third key (the group's id) with the same rules; nothing else here changes.
 *
 * @param scope {@code personal} or {@code shared}
 * @param key   the owner within the scope: a player id, or {@code ""} for the server
 */
public record Owner(String scope, String key) {

    public static final String PERSONAL = "personal";
    public static final String SHARED = "shared";
    public static final Owner SERVER = new Owner(SHARED, "");

    public Owner {
        if (key == null) key = "";
    }

    /** The owner of a quest's instance for a player: the player, for a personal quest; the server, for a shared one. */
    public static Owner of(Quest q, String player) {
        if (q.isShared()) return SERVER;
        if (player == null) throw new IllegalArgumentException("a personal quest belongs to a player");
        return new Owner(PERSONAL, player);
    }

    /** Whether one player owns it alone, so the participant set is just them. */
    public boolean single() {
        return PERSONAL.equals(scope);
    }

    /** The player who owns it alone, or null when it's owned by a scope with participants (the server, a group). */
    public String player() {
        return single() ? key : null;
    }

    /**
     * The {@code finish} rule (3.5) for this owner: when the participant set is one player, it's done when they
     * are, so {@code first}; otherwise the quest's own rule.
     */
    public String finish(Quest q) {
        return single() ? "first" : q.scope().finish();
    }

    @Override
    public String toString() {
        return single() ? key : scope;
    }
}
